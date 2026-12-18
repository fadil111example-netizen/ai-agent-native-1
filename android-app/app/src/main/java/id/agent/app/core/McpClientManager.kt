package id.agent.app.core

import id.agent.app.data.McpServerConfig
import id.agent.app.data.McpToolInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Hasil discovery tool dari sebuah server MCP. */
data class McpDiscovery(
    val ok: Boolean,
    val tools: List<McpToolInfo>,
    val message: String,
    val latencyMs: Long = 0,
    val transport: String = ""
)

/** Hasil pemanggilan satu tool MCP. */
data class McpCallResult(val ok: Boolean, val text: String, val isError: Boolean = false)

/**
 * Klien MCP native Android (tanpa SDK Node.js).
 *
 * Mendukung dua transport yang dipakai server MCP modern:
 *  1. Streamable HTTP (MCP 2025-03-26): POST JSON-RPC ke URL, respons JSON atau SSE.
 *  2. HTTP + SSE lama (MCP 2024-11-05): GET SSE → event "endpoint" → POST JSON-RPC.
 *
 * Alur: initialize → notifications/initialized → tools/list → tools/call.
 */
class McpClientManager {

    private val client: OkHttpClient = Net.http.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(75, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    private data class Session(val sessionId: String?, val protocolVersion: String, val legacyPostUrl: String? = null)

    private val sessions = HashMap<String, Session>()
    private val ids = AtomicLong(1)

    // -----------------------------------------------------------------------
    // Public API
    // -----------------------------------------------------------------------

    /** Uji koneksi + tarik seluruh daftar tool dari server MCP. */
    suspend fun discover(server: McpServerConfig): McpDiscovery = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        if (server.url.isBlank()) return@withContext McpDiscovery(false, emptyList(), "URL endpoint MCP belum diisi.")
        try {
            val tools = try {
                discoverStreamable(server)
            } catch (e: McpHttpError) {
                if (e.code == 405 || e.code == 404 || e.code == 400 || e.code == 406) discoverLegacy(server)
                else throw e
            } catch (e: IOException) {
                // Beberapa server hanya mendukung SSE lama.
                try { discoverLegacy(server) } catch (_: Exception) { throw e }
            }
            McpDiscovery(true, tools, "Terhubung. ${tools.size} tool ditemukan.", System.currentTimeMillis() - start, "http")
        } catch (e: McpHttpError) {
            McpDiscovery(false, emptyList(), e.message ?: "Gagal terhubung ke MCP server.", System.currentTimeMillis() - start)
        } catch (e: Exception) {
            McpDiscovery(false, emptyList(), Net.friendlyError(e), System.currentTimeMillis() - start)
        }
    }

    /** Memanggil sebuah tool di server MCP. */
    suspend fun callTool(server: McpServerConfig, toolName: String, arguments: JSONObject): McpCallResult =
        withContext(Dispatchers.IO) {
            if (server.url.isBlank()) return@withContext McpCallResult(false, "URL MCP belum diisi.", true)
            try {
                val text = callStreamable(server, toolName, arguments)
                McpCallResult(true, text, false)
            } catch (e: McpHttpError) {
                // Sesi kedaluwarsa → coba sekali lagi dengan sesi baru.
                if (e.code == 400 || e.code == 404) {
                    sessions.remove(server.id)
                    val retry = runCatching { callStreamable(server, toolName, arguments) }
                    if (retry.isSuccess) return@withContext McpCallResult(true, retry.getOrThrow(), false)
                }
                McpCallResult(false, e.message ?: "Panggilan MCP gagal.", true)
            } catch (e: Exception) {
                val legacy = runCatching { callLegacy(server, toolName, arguments) }
                if (legacy.isSuccess) McpCallResult(true, legacy.getOrThrow(), false)
                else McpCallResult(false, Net.friendlyError(e), true)
            }
        }

    fun clearSessions() = sessions.clear()

    // -----------------------------------------------------------------------
    // Streamable HTTP
    // -----------------------------------------------------------------------

    private class McpHttpError(val code: Int, message: String) : Exception(message)

    private fun requestBuilder(server: McpServerConfig, url: String = server.url): Request.Builder {
        val b = Request.Builder().url(url)
        server.headers.forEach { (k, v) -> if (k.isNotBlank()) b.header(k, v) }
        return b
    }

    private fun headerCaseInsensitive(res: Response, name: String): String? =
        res.headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    private fun postRpc(server: McpServerConfig, url: String, payload: JSONObject, session: Session?): Response {
        val b = requestBuilder(server, url)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json, text/event-stream")
        session?.sessionId?.takeIf { it.isNotBlank() }?.let { b.header("Mcp-Session-Id", it) }
        if (session != null) b.header("MCP-Protocol-Version", session.protocolVersion)
        return client.newCall(b.build()).execute()
    }

    private fun parseRpcPayload(raw: String, id: Long): JSONObject? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("{")) {
            val o = runCatching { JSONObject(trimmed) }.getOrNull()
            if (o != null && (o.opt("id") == id || o.has("error") || o.has("result"))) return o
        }
        // Body SSE: ambil semua baris data: dan cari JSON dengan id yang cocok.
        var fallback: JSONObject? = null
        for (line in trimmed.lineSequence()) {
            if (!line.startsWith("data:")) continue
            val data = line.removePrefix("data:").trim()
            if (data.isEmpty()) continue
            val o = runCatching { JSONObject(data) }.getOrNull() ?: continue
            if (o.opt("id") != null && o.optLong("id") == id) return o
            if (o.has("error") || o.has("result")) fallback = o
        }
        return fallback
    }

    private fun extractRpcResult(res: Response, id: Long, what: String): JSONObject {
        val raw = res.body?.string() ?: ""
        if (!res.isSuccessful) {
            val msg = when (res.code) {
                401 -> "MCP menolak: API key / header Authorization tidak valid (HTTP 401)."
                403 -> "MCP menolak akses (HTTP 403). Periksa header atau API key."
                404 -> "Endpoint MCP tidak ditemukan (HTTP 404). Periksa URL."
                else -> "MCP HTTP ${res.code}: ${raw.take(200)}"
            }
            throw McpHttpError(res.code, msg)
        }
        val json = parseRpcPayload(raw, id) ?: throw IOException("Respons MCP untuk $what tidak valid.")
        json.optJSONObject("error")?.let { err ->
            throw IOException("MCP error ${err.optInt("code")}: ${err.optString("message", err.toString())}")
        }
        return json.optJSONObject("result") ?: JSONObject()
    }

    private fun initializeStreamable(server: McpServerConfig, force: Boolean = false): Session {
        if (!force) sessions[server.id]?.let { return it }
        val initId = ids.getAndIncrement()
        val params = JSONObject()
            .put("protocolVersion", "2025-03-26")
            .put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", "agent-ai-android").put("version", "2.0.0"))
        val payload = JSONObject().put("jsonrpc", "2.0").put("id", initId).put("method", "initialize").put("params", params)
        val session = postRpc(server, server.url, payload, null).use { res ->
            val sid = headerCaseInsensitive(res, "Mcp-Session-Id")
            val result = extractRpcResult(res, initId, "initialize")
            val ver = result.optString("protocolVersion").ifBlank { "2025-03-26" }
            Session(sid, ver)
        }
        // notifications/initialized (tanpa id, server membalas 202/204)
        runCatching {
            val note = JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized")
            postRpc(server, server.url, note, session).use { /* abaikan body */ }
        }
        sessions[server.id] = session
        return session
    }

    private fun discoverStreamable(server: McpServerConfig): List<McpToolInfo> {
        // Coba sesi tersimpan dulu; bila gagal, buat sesi baru.
        val existing = sessions[server.id]
        val session = existing ?: initializeStreamable(server, force = true)
        return try {
            listToolsStreamable(server, session)
        } catch (e: McpHttpError) {
            if (existing != null) {
                sessions.remove(server.id)
                listToolsStreamable(server, initializeStreamable(server, force = true))
            } else throw e
        } catch (e: IOException) {
            if (existing != null) {
                sessions.remove(server.id)
                listToolsStreamable(server, initializeStreamable(server, force = true))
            } else throw e
        }
    }

    private fun listToolsStreamable(server: McpServerConfig, session: Session): List<McpToolInfo> {
        val out = mutableListOf<McpToolInfo>()
        var cursor: String? = null
        var page = 0
        do {
            val id = ids.getAndIncrement()
            val params = JSONObject()
            cursor?.let { params.put("cursor", it) }
            val payload = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", "tools/list").put("params", params)
            val result = postRpc(server, server.url, payload, session).use { extractRpcResult(it, id, "tools/list") }
            val arr = result.optJSONArray("tools") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                out += toToolInfo(server, t)
            }
            cursor = result.optString("nextCursor").takeIf { it.isNotBlank() }
            page++
        } while (cursor != null && page < 20)
        return out
    }

    private fun toToolInfo(server: McpServerConfig, t: JSONObject): McpToolInfo {
        val annotations = t.optJSONObject("annotations")
        val schema = t.optJSONObject("inputSchema") ?: t.optJSONObject("input_schema") ?: JSONObject()
        return McpToolInfo(
            serverId = server.id,
            serverName = server.name,
            name = t.optString("name"),
            title = annotations?.optString("title")?.takeIf { it.isNotBlank() }
                ?: t.optString("title").takeIf { it.isNotBlank() } ?: t.optString("name"),
            description = t.optString("description"),
            schema = schema.toString(),
            readOnly = annotations?.optBoolean("readOnlyHint", false) ?: false
        )
    }

    private fun callStreamable(server: McpServerConfig, toolName: String, arguments: JSONObject): String {
        val session = sessions[server.id] ?: initializeStreamable(server, force = true)
        val id = ids.getAndIncrement()
        val params = JSONObject().put("name", toolName).put("arguments", arguments)
        val payload = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", "tools/call").put("params", params)
        return postRpc(server, server.url, payload, session).use { res ->
            val result = extractRpcResult(res, id, "tools/call")
            renderCallResult(result)
        }
    }

    private fun renderCallResult(result: JSONObject): String {
        val sb = StringBuilder()
        val content = result.optJSONArray("content")
        if (content != null) {
            for (i in 0 until content.length()) {
                val c = content.optJSONObject(i) ?: continue
                when (c.optString("type")) {
                    "text" -> sb.append(c.optString("text")).append("\n")
                    "image" -> sb.append("[gambar ${c.optString("mimeType")} diterima dari MCP]\n")
                    "resource" -> {
                        val r = c.optJSONObject("resource")
                        sb.append(r?.optString("text")?.ifBlank { null } ?: "[resource ${r?.optString("uri")}]").append("\n")
                    }
                    else -> sb.append(c.toString()).append("\n")
                }
            }
        }
        if (sb.isBlank()) {
            val structured = result.opt("structuredContent")
            sb.append(structured?.toString() ?: result.toString())
        }
        return sb.toString().trim()
    }

    // -----------------------------------------------------------------------
    // HTTP + SSE lama (2024-11-05)
    // -----------------------------------------------------------------------

    private class SseEvent(val event: String, val data: String)

    private inner class LegacySession(private val server: McpServerConfig) {
        val queue = LinkedBlockingQueue<SseEvent>()
        @Volatile var postUrl: String? = null
        @Volatile var closed = false
        private var call: Call? = null

        fun start() {
            val req = requestBuilder(server).header("Accept", "text/event-stream").header("Cache-Control", "no-cache").get().build()
            call = client.newCall(req)
            Thread {
                try {
                    call?.execute()?.use { res ->
                        if (!res.isSuccessful) {
                            queue.put(SseEvent("__error__", "HTTP ${res.code}: ${Net.describeHttpError(res.code, res.bodyText())}"))
                            return@use
                        }
                        val src = res.body?.source() ?: return@use
                        var event = "message"
                        val data = StringBuilder()
                        while (!closed) {
                            val line = src.readUtf8Line() ?: break
                            when {
                                line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                                line.startsWith("data:") -> { if (data.isNotEmpty()) data.append("\n"); data.append(line.removePrefix("data:").trim()) }
                                line.isEmpty() -> {
                                    if (data.isNotEmpty()) queue.put(SseEvent(event, data.toString()))
                                    event = "message"; data.clear()
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (!closed) runCatching { queue.put(SseEvent("__error__", Net.friendlyError(e))) }
                }
            }.apply { isDaemon = true; name = "mcp-sse"; start() }
        }

        fun resolveEndpoint(data: String): String {
            val raw = data.trim().trim('"')
            return when {
                raw.startsWith("http://") || raw.startsWith("https://") -> raw
                raw.startsWith("/") -> {
                    val u = URI(server.url)
                    "${u.scheme}://${u.authority}$raw"
                }
                else -> server.url.trimEnd('/') + "/" + raw
            }
        }

        fun await(id: Long, timeoutMs: Long = 25_000): JSONObject {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val ev = queue.poll(250, TimeUnit.MILLISECONDS) ?: continue
                if (ev.event == "__error__") throw IOException(ev.data)
                if (ev.event == "endpoint") { postUrl = resolveEndpoint(ev.data); continue }
                val o = runCatching { JSONObject(ev.data) }.getOrNull() ?: continue
                if (o.opt("id") != null && o.optLong("id") == id) return o
            }
            throw IOException("Waktu tunggu respons SSE MCP habis.")
        }

        fun waitPostUrl(timeoutMs: Long = 15000): String {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (postUrl == null && System.currentTimeMillis() < deadline) {
                val ev = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                if (ev.event == "__error__") throw IOException(ev.data)
                if (ev.event == "endpoint") postUrl = resolveEndpoint(ev.data)
            }
            return postUrl ?: throw IOException("Server SSE tidak mengirim event endpoint.")
        }

        fun close() {
            closed = true
            runCatching { call?.cancel() }
        }
    }

    private fun legacyRequest(
        server: McpServerConfig, postUrl: String, payload: JSONObject?, sessionId: String? = null
    ): Response {
        val b = requestBuilder(server, postUrl).header("Accept", "application/json, text/event-stream")
        if (payload == null) b.post("".toRequestBody("application/json".toMediaType()))
        else b.post(payload.toString().toRequestBody("application/json".toMediaType()))
        sessionId?.takeIf { it.isNotBlank() }?.let { b.header("Mcp-Session-Id", it) }
        return client.newCall(b.build()).execute()
    }

    private fun discoverLegacy(server: McpServerConfig): List<McpToolInfo> {
        val s = LegacySession(server)
        s.start()
        try {
            val postUrl = s.waitPostUrl()
            val initId = ids.getAndIncrement()
            val init = JSONObject().put("jsonrpc", "2.0").put("id", initId).put("method", "initialize").put(
                "params", JSONObject().put("protocolVersion", "2024-11-05").put("capabilities", JSONObject())
                    .put("clientInfo", JSONObject().put("name", "agent-ai-android").put("version", "2.0.0"))
            )
            legacyRequest(server, postUrl, init).use { /* respons lewat SSE */ }
            val initResp = s.await(initId)
            initResp.optJSONObject("error")?.let { throw IOException("MCP error: ${it.optString("message")}") }
            legacyRequest(server, postUrl, JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized")).use { }
            val listId = ids.getAndIncrement()
            legacyRequest(server, postUrl, JSONObject().put("jsonrpc", "2.0").put("id", listId).put("method", "tools/list").put("params", JSONObject())).use { }
            val resp = s.await(listId)
            resp.optJSONObject("error")?.let { throw IOException("MCP error: ${it.optString("message")}") }
            val arr = resp.optJSONObject("result")?.optJSONArray("tools") ?: JSONArray()
            val out = mutableListOf<McpToolInfo>()
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out += toToolInfo(server, it) }
            sessions[server.id] = Session(null, "2024-11-05", postUrl)
            return out
        } finally {
            s.close()
        }
    }

    private fun callLegacy(server: McpServerConfig, toolName: String, arguments: JSONObject): String {
        val s = LegacySession(server)
        s.start()
        try {
            val postUrl = s.waitPostUrl()
            val initId = ids.getAndIncrement()
            legacyRequest(server, postUrl, JSONObject().put("jsonrpc", "2.0").put("id", initId).put("method", "initialize").put(
                "params", JSONObject().put("protocolVersion", "2024-11-05").put("capabilities", JSONObject())
                    .put("clientInfo", JSONObject().put("name", "agent-ai-android").put("version", "2.0.0"))
            )).use { }
            s.await(initId)
            legacyRequest(server, postUrl, JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized")).use { }
            val callId = ids.getAndIncrement()
            legacyRequest(server, postUrl, JSONObject().put("jsonrpc", "2.0").put("id", callId).put("method", "tools/call")
                .put("params", JSONObject().put("name", toolName).put("arguments", arguments))).use { }
            val resp = s.await(callId)
            resp.optJSONObject("error")?.let { throw IOException("MCP error: ${it.optString("message")}") }
            return renderCallResult(resp.optJSONObject("result") ?: JSONObject())
        } finally {
            s.close()
        }
    }
}
