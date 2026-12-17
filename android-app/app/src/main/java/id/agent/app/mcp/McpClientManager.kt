package id.agent.app.mcp

import android.content.Context
import id.agent.app.provider.Net
import id.agent.app.provider.urlAllowed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class McpServer(
    val id: String, val name: String, val url: String,
    val headers: Map<String, String> = emptyMap(), val enabled: Boolean = true,
)

data class McpTool(
    val serverId: String, val serverName: String, val name: String,
    val description: String, val schema: JSONObject,
) {
    /** Nama yang dilihat model: mcp__server__tool (aman untuk API, maks 64 karakter). */
    val id: String get() = "mcp__${slug(serverName)}__${slug(name)}".take(64)
    private fun slug(s: String) = s.replace(Regex("[^A-Za-z0-9_-]"), "_")
}

data class McpResult(val ok: Boolean, val message: String, val tools: List<McpTool>)

/** Klien MCP "Streamable HTTP" (JSON-RPC lewat POST; balasan JSON atau SSE). */
class McpClientManager(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("mcp", Context.MODE_PRIVATE)
    private val http = Net.http
    private val ready = ConcurrentHashMap.newKeySet<String>()
    private val sessions = ConcurrentHashMap<String, String>()
    private val rpcId = AtomicInteger(1)
    @Volatile private var cache: Pair<Long, List<McpTool>>? = null

    fun servers(): List<McpServer> = runCatching {
        val a = JSONArray(prefs.getString("list", "[]"))
        List(a.length()) {
            val o = a.getJSONObject(it); val h = o.optJSONObject("headers") ?: JSONObject()
            McpServer(o.getString("id"), o.getString("name"), o.getString("url"),
                h.keys().asSequence().associateWith { k -> h.getString(k) }, o.optBoolean("enabled", true))
        }
    }.getOrDefault(emptyList())

    private fun write(l: List<McpServer>) {
        val a = JSONArray(l.map {
            JSONObject().put("id", it.id).put("name", it.name).put("url", it.url)
                .put("headers", JSONObject(it.headers)).put("enabled", it.enabled)
        })
        prefs.edit().putString("list", a.toString()).apply(); cache = null
    }

    fun save(s: McpServer) {
        val l = servers().toMutableList(); val i = l.indexOfFirst { it.id == s.id }
        if (i >= 0) l[i] = s else l.add(s)
        write(l)
    }

    fun delete(id: String) = write(servers().filterNot { it.id == id })
    fun setEnabled(id: String, on: Boolean) = write(servers().map { if (it.id == id) it.copy(enabled = on) else it })

    suspend fun discover(s: McpServer): McpResult = withContext(Dispatchers.IO) {
        runCatching {
            reinit(s)
            val tools = listTools(s)
            McpResult(true, "Terhubung: ${tools.size} tool ditemukan", tools)
        }.getOrElse { McpResult(false, it.message ?: "Gagal terhubung", emptyList()) }
    }

    /** Semua tool dari server yang aktif (di-cache 5 menit; server yang gagal dilewati). */
    suspend fun allTools(force: Boolean = false): List<McpTool> = withContext(Dispatchers.IO) {
        cache?.takeIf { !force && System.currentTimeMillis() - it.first < 300_000 }?.let { return@withContext it.second }
        val all = servers().filter { it.enabled }.flatMap { s ->
            runCatching { if (s.id !in ready) reinit(s); listTools(s) }.getOrDefault(emptyList())
        }
        cache = System.currentTimeMillis() to all
        all
    }

    /** Definisi tool untuk dikirim ke model (format Anthropic). */
    fun toolDefs(tools: List<McpTool>): JSONArray = JSONArray(tools.map {
        JSONObject().put("name", it.id).put("description", "[MCP ${it.serverName}] ${it.description}".take(900))
            .put("input_schema", it.schema)
    })

    suspend fun call(tool: McpTool, args: JSONObject): String = withContext(Dispatchers.IO) {
        val s = servers().firstOrNull { it.id == tool.serverId } ?: error("Server MCP tidak ditemukan")
        val params = JSONObject().put("name", tool.name).put("arguments", args)
        val r = try {
            if (s.id !in ready) reinit(s)
            rpc(s, "tools/call", params)
        } catch (e: Exception) { reinit(s); rpc(s, "tools/call", params) }
        val parts = r.optJSONArray("content")
        val text = if (parts == null) r.toString() else (0 until parts.length()).joinToString("\n") {
            val p = parts.getJSONObject(it)
            if (p.optString("type") == "text") p.optString("text") else "[${p.optString("type")}]"
        }
        if (r.optBoolean("isError")) "ERROR: $text" else text
    }

    private fun reinit(s: McpServer) {
        ready.remove(s.id); sessions.remove(s.id)
        require(urlAllowed(s.url)) { "URL MCP harus https://" }
        rpc(s, "initialize", JSONObject().put("protocolVersion", "2025-03-26").put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", "agent").put("version", "2.0")))
        rpc(s, "notifications/initialized", JSONObject(), notify = true)
        ready.add(s.id)
    }

    private fun listTools(s: McpServer): List<McpTool> {
        val out = mutableListOf<McpTool>(); var cursor: String? = null; var guard = 0
        do {
            val r = rpc(s, "tools/list", JSONObject().also { p -> cursor?.let { p.put("cursor", it) } })
            val a = r.optJSONArray("tools") ?: JSONArray()
            for (i in 0 until a.length()) {
                val t = a.getJSONObject(i)
                out.add(McpTool(s.id, s.name, t.getString("name"), t.optString("description"),
                    t.optJSONObject("inputSchema") ?: JSONObject().put("type", "object")))
            }
            cursor = r.optString("nextCursor").ifEmpty { null }
        } while (cursor != null && ++guard < 10)
        return out
    }

    private fun rpc(s: McpServer, method: String, params: JSONObject, notify: Boolean = false): JSONObject {
        val id = if (notify) null else rpcId.getAndIncrement()
        val b = JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params)
        if (id != null) b.put("id", id)
        val rb = Request.Builder().url(s.url).header("Accept", "application/json, text/event-stream")
            .post(b.toString().toRequestBody(Net.JSON))
        s.headers.forEach { (k, v) -> rb.header(k, v) }
        sessions[s.id]?.let { rb.header("Mcp-Session-Id", it) }
        return http.newCall(rb.build()).execute().use { res ->
            res.header("Mcp-Session-Id")?.let { sessions[s.id] = it }
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) error("HTTP ${res.code}: ${text.take(200)}")
            if (id == null) return@use JSONObject()
            val msg = if ("text/event-stream" in res.header("Content-Type").orEmpty()) sseReply(text, id) else JSONObject(text)
            msg.optJSONObject("error")?.let { error(it.optString("message", "Kesalahan MCP")) }
            msg.optJSONObject("result") ?: JSONObject()
        }
    }

    private fun sseReply(text: String, id: Int): JSONObject = text.lineSequence()
        .filter { it.startsWith("data:") }
        .mapNotNull { runCatching { JSONObject(it.removePrefix("data:").trim()) }.getOrNull() }
        .firstOrNull { it.optInt("id", -1) == id } ?: error("Tidak ada balasan dari server MCP")
}
