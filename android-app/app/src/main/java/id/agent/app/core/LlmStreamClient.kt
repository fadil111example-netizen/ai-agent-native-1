package id.agent.app.core

import id.agent.app.data.Protocol
import id.agent.app.data.ProviderConfig
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Satu tool yang dikirim ke model (format netral, dikonversi ke Anthropic/OpenAI). */
data class LlmTool(val name: String, val description: String, val inputSchema: JSONObject)

/** Satu blok konten dalam riwayat percakapan yang dikirim ke model. */
sealed class LlmBlock {
    data class Text(val text: String) : LlmBlock()
    data class Image(val base64: String, val mediaType: String) : LlmBlock()
    data class ToolUse(val id: String, val name: String, val input: JSONObject) : LlmBlock()
    data class ToolResult(val toolUseId: String, val content: String, val isError: Boolean = false) : LlmBlock()
}

data class LlmMessage(val role: String, val blocks: List<LlmBlock>)

/** Hasil akhir satu giliran model. */
data class LlmTurn(
    val text: String,
    val toolUses: List<LlmBlock.ToolUse>,
    val stopReason: String,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val model: String = ""
)

interface LlmStreamCallback {
    /** Potongan teks jawaban. */
    fun onText(delta: String) {}
    /** Potongan reasoning/thinking (model reasoning seperti DeepSeek R1, GLM, Claude thinking). */
    fun onThinking(delta: String) {}
    /** Info singkat aktivitas (mis. "memanggil tool", retry). */
    fun onStatus(status: String) {}
}

class LlmHttpException(val code: Int, message: String) : Exception(message)

/** Cache sederhana untuk menghindari fetch model berulang saat aplikasi dibuka. */
object ModelCache {
    private val cache = HashMap<String, List<String>>()
    fun get(key: String): List<String>? = cache[key]
    fun put(key: String, models: List<String>) { cache[key] = models }
}

/**
 * Mesin HTTP/SSE streaming native Android.
 * Mendukung dua protokol sekaligus:
 *  - Anthropic Messages API  (/v1/messages, event SSE content_block_delta)
 *  - OpenAI Chat Completions (/v1/chat/completions, delta streaming + tool_calls)
 * Tanpa dependensi SDK resmi — cukup OkHttp + org.json.
 */
class LlmStreamClient {

    // -----------------------------------------------------------------------
    // URL helper
    // -----------------------------------------------------------------------

    private fun base(cfg: ProviderConfig): String = cfg.baseUrl.trim().trimEnd('/').ifEmpty { error("Base URL provider belum diisi.") }

    private fun isAnthropicNative(base: String, protocol: Protocol): Boolean =
        protocol == Protocol.ANTHROPIC || base.contains("anthropic.com")

    fun messagesEndpoint(cfg: ProviderConfig): String {
        val b = base(cfg)
        return when {
            b.endsWith("/messages") -> b
            isAnthropicNative(b, cfg.protocol) && b.endsWith("/v1") -> "$b/messages"
            isAnthropicNative(b, cfg.protocol) -> "$b/v1/messages"
            else -> "$b/chat/completions"
        }
    }

    fun modelsEndpoint(cfg: ProviderConfig): String {
        val b = base(cfg)
        return when {
            b.endsWith("/models") -> b
            isAnthropicNative(b, cfg.protocol) && b.endsWith("/v1") -> "$b/models"
            isAnthropicNative(b, cfg.protocol) -> "$b/v1/models"
            b.endsWith("/v1") || b.endsWith("/v4") || b.endsWith("/api/v1") -> "$b/models"
            b.endsWith("/api") -> "$b/v1/models"
            else -> "$b/v1/models"
        }
    }

    // -----------------------------------------------------------------------
    // Streaming satu giliran model
    // -----------------------------------------------------------------------

    /**
     * Menjalankan satu panggilan model secara streaming. Fungsi ini blocking dan
     * WAJIB dipanggil dari Dispatchers.IO. Melempar exception bila koneksi gagal.
     */
    fun stream(
        cfg: ProviderConfig,
        model: String,
        system: String,
        messages: List<LlmMessage>,
        tools: List<LlmTool>,
        temperature: Double,
        maxTokens: Int,
        callback: LlmStreamCallback,
        callRef: (okhttp3.Call) -> Unit = {}
    ): LlmTurn {
        if (model.isBlank()) throw IllegalStateException("Model belum dipilih. Buka Pengaturan > Provider lalu pilih model.")
        val anthropic = isAnthropicNative(base(cfg), cfg.protocol)
        return if (anthropic) streamAnthropic(cfg, model, system, messages, tools, temperature, maxTokens, callback, callRef)
        else streamOpenAi(cfg, model, system, messages, tools, temperature, maxTokens, callback, callRef)
    }

    // ---------------------------- Anthropic --------------------------------

    private fun anthropicMessages(messages: List<LlmMessage>): JSONArray {
        val arr = JSONArray()
        for (m in messages) {
            // Anthropic tidak menerima pesan kosong.
            val blocks = JSONArray()
            for (b in m.blocks) when (b) {
                is LlmBlock.Text -> if (b.text.isNotBlank()) blocks.put(JSONObject().put("type", "text").put("text", b.text))
                is LlmBlock.Image -> blocks.put(
                    JSONObject().put("type", "image").put(
                        "source", JSONObject().put("type", "base64").put("media_type", b.mediaType).put("data", b.base64)
                    )
                )
                is LlmBlock.ToolUse -> blocks.put(
                    JSONObject().put("type", "tool_use").put("id", b.id).put("name", b.name).put("input", b.input)
                )
                is LlmBlock.ToolResult -> blocks.put(
                    JSONObject().put("type", "tool_result").put("tool_use_id", b.toolUseId).put("content", b.content)
                        .put("is_error", b.isError)
                )
            }
            if (blocks.length() == 0) continue
            // Gabungkan dua pesan berurutan dengan role sama.
            if (arr.length() > 0) {
                val prev = arr.optJSONObject(arr.length() - 1)
                if (prev != null && prev.optString("role") == m.role) {
                    val prevContent = prev.optJSONArray("content")!!
                    for (i in 0 until blocks.length()) prevContent.put(blocks.get(i))
                    continue
                }
            }
            arr.put(JSONObject().put("role", m.role).put("content", blocks))
        }
        return arr
    }

    private fun streamAnthropic(
        cfg: ProviderConfig, model: String, system: String, messages: List<LlmMessage>,
        tools: List<LlmTool>, temperature: Double, maxTokens: Int,
        cb: LlmStreamCallback, callRef: (okhttp3.Call) -> Unit
    ): LlmTurn {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", maxTokens)
            .put("stream", true)
            .put("temperature", temperature.coerceIn(0.0, 1.0))
            .put("system", system)
            .put("messages", anthropicMessages(messages))
        if (tools.isNotEmpty()) {
            val ta = JSONArray()
            tools.forEach { t ->
                ta.put(JSONObject().put("name", t.name).put("description", t.description).put("input_schema", t.inputSchema))
            }
            body.put("tools", ta)
        }

        val req = Request.Builder().url(messagesEndpoint(cfg)).post(Net.jsonBody(body.toString()))
            .header("anthropic-version", "2023-06-01")
            .header("Accept", "text/event-stream")
        if (cfg.apiKey.isNotBlank()) req.header("x-api-key", cfg.apiKey.trim())
        cfg.headers().forEach { (k, v) -> req.header(k, v) }

        val call = Net.streamHttp.newCall(req.build())
        callRef(call)
        call.execute().use { res ->
            if (!res.isSuccessful) {
                val err = Net.describeHttpError(res.code, res.bodyText())
                if (res.code == 400 && err.contains("model", true) && err.contains("not", true)) throw LlmHttpException(res.code, err)
                throw LlmHttpException(res.code, err)
            }
            val source = res.body?.source() ?: throw IOException("Respons kosong dari provider.")
            val text = StringBuilder(); val thinking = StringBuilder()
            val toolBuffers = LinkedHashMap<Int, Pair<String, StringBuilder>>() // index -> (name, json)
            val toolIds = HashMap<Int, String>()
            var stop = "end_turn"; var inTok = 0; var outTok = 0; var outModel = model
            val pendingTools = HashMap<Int, Pair<String, String>>() // id -> (name, initial json)

            while (true) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val ev = runCatching { JSONObject(data) }.getOrNull() ?: continue
                when (ev.optString("type")) {
                    "message_start" -> {
                        val msg = ev.optJSONObject("message")
                        outModel = msg?.optString("model")?.ifBlank { model } ?: model
                        inTok += msg?.optJSONObject("usage")?.optInt("input_tokens") ?: 0
                    }
                    "content_block_start" -> {
                        val idx = ev.optInt("index")
                        val block = ev.optJSONObject("content_block")
                        when (block?.optString("type")) {
                            "text" -> { val t = block.optString("text"); if (t.isNotEmpty()) { text.append(t); cb.onText(t) } }
                            "thinking" -> { val t = block.optString("thinking"); if (t.isNotEmpty()) { thinking.append(t); cb.onThinking(t) } }
                            "tool_use" -> {
                                val id = block.optString("id").ifBlank { "toolu_${System.nanoTime()}" }
                                val name = block.optString("name")
                                toolIds[idx] = id
                                val initial = block.optJSONObject("input")?.toString()?.takeIf { it != "{}" && it.isNotBlank() && it != "null" } ?: ""
                                toolBuffers[idx] = name to StringBuilder(initial)
                            }
                        }
                    }
                    "content_block_delta" -> {
                        val idx = ev.optInt("index")
                        val d = ev.optJSONObject("delta") ?: continue
                        when (d.optString("type")) {
                            "text_delta" -> { val t = d.optString("text"); if (t.isNotEmpty()) { text.append(t); cb.onText(t) } }
                            "thinking_delta" -> { val t = d.optString("thinking"); if (t.isNotEmpty()) { thinking.append(t); cb.onThinking(t) } }
                            "input_json_delta" -> {
                                val partial = d.optString("partial_json")
                                if (partial.isNotEmpty()) toolBuffers[idx]?.second?.append(partial)
                            }
                        }
                    }
                    "content_block_stop" -> {
                        val idx = ev.optInt("index")
                        val buf = toolBuffers[idx] ?: continue
                        val id = toolIds[idx] ?: "toolu_${System.nanoTime()}"
                        val input = runCatching { JSONObject(buf.second.toString().ifBlank { "{}" }) }.getOrElse { JSONObject() }
                        pendingTools[idx] = id to JSONObject().put("name", buf.first).put("input", input).toString()
                    }
                    "message_delta" -> {
                        ev.optJSONObject("delta")?.optString("stop_reason")?.let { if (it.isNotBlank()) stop = it }
                        outTok += ev.optJSONObject("usage")?.optInt("output_tokens") ?: 0
                    }
                    "error" -> {
                        val msg = ev.optJSONObject("error")?.optString("message") ?: ev.toString()
                        throw IOException("Provider error: $msg")
                    }
                }
            }

            val uses = pendingTools.toSortedMap().values.map { pair ->
                val o = JSONObject(pair.second)
                LlmBlock.ToolUse(pair.first, o.getString("name"), o.optJSONObject("input") ?: JSONObject())
            }
            if (thinking.isNotBlank()) cb.onStatus("reasoning")
            return LlmTurn(text.toString(), uses, stop, inTok, outTok, outModel)
        }
    }

    // ------------------------------ OpenAI ---------------------------------

    private fun openAiMessages(system: String, messages: List<LlmMessage>): JSONArray {
        val arr = JSONArray()
        if (system.isNotBlank()) arr.put(JSONObject().put("role", "system").put("content", system))
        for (m in messages) {
            if (m.role == "assistant") {
                val text = m.blocks.filterIsInstance<LlmBlock.Text>().joinToString("") { it.text }
                val calls = m.blocks.filterIsInstance<LlmBlock.ToolUse>()
                val o = JSONObject().put("role", "assistant")
                if (text.isNotBlank()) o.put("content", text) else o.put("content", JSONObject.NULL)
                if (calls.isNotEmpty()) {
                    val tcs = JSONArray()
                    calls.forEach { c ->
                        tcs.put(
                            JSONObject().put("id", c.id).put("type", "function").put(
                                "function", JSONObject().put("name", c.name).put("arguments", c.input.toString())
                            )
                        )
                    }
                    o.put("tool_calls", tcs)
                }
                arr.put(o)
            } else {
                // user: teks + gambar + tool_result
                val texts = m.blocks.filterIsInstance<LlmBlock.Text>()
                val images = m.blocks.filterIsInstance<LlmBlock.Image>()
                val results = m.blocks.filterIsInstance<LlmBlock.ToolResult>()
                results.forEach { r ->
                    arr.put(
                        JSONObject().put("role", "tool").put("tool_call_id", r.toolUseId)
                            .put("content", (if (r.isError) "[ERROR] " else "") + r.content)
                    )
                }
                if (texts.isNotEmpty() || images.isNotEmpty()) {
                    if (images.isEmpty()) {
                        arr.put(JSONObject().put("role", "user").put("content", texts.joinToString("\n\n") { it.text }))
                    } else {
                        val parts = JSONArray()
                        texts.forEach { if (it.text.isNotBlank()) parts.put(JSONObject().put("type", "text").put("text", it.text)) }
                        images.forEach {
                            parts.put(
                                JSONObject().put("type", "image_url").put(
                                    "image_url", JSONObject().put("url", "data:${it.mediaType};base64,${it.base64}")
                                )
                            )
                        }
                        arr.put(JSONObject().put("role", "user").put("content", parts))
                    }
                }
            }
        }
        return arr
    }

    private fun streamOpenAi(
        cfg: ProviderConfig, model: String, system: String, messages: List<LlmMessage>,
        tools: List<LlmTool>, temperature: Double, maxTokens: Int,
        cb: LlmStreamCallback, callRef: (okhttp3.Call) -> Unit
    ): LlmTurn {
        val body = JSONObject()
            .put("model", model)
            .put("stream", true)
            .put("temperature", temperature)
            .put("max_tokens", maxTokens)
            .put("messages", openAiMessages(system, messages))
        if (tools.isNotEmpty()) {
            val ta = JSONArray()
            tools.forEach { t ->
                ta.put(
                    JSONObject().put("type", "function").put(
                        "function", JSONObject().put("name", t.name).put("description", t.description).put("parameters", t.inputSchema)
                    )
                )
            }
            body.put("tools", ta)
            body.put("tool_choice", "auto")
        }

        val req = Request.Builder().url(messagesEndpoint(cfg)).post(Net.jsonBody(body.toString()))
            .header("Accept", "text/event-stream").bearer(cfg.apiKey)
        cfg.headers().forEach { (k, v) -> req.header(k, v) }

        val call = Net.streamHttp.newCall(req.build())
        callRef(call)
        call.execute().use { res ->
            if (!res.isSuccessful) {
                throw LlmHttpException(res.code, Net.describeHttpError(res.code, res.bodyText()))
            }
            val source = res.body?.source() ?: throw IOException("Respons kosong dari provider.")
            val text = StringBuilder()
            val toolAcc = LinkedHashMap<Int, Triple<String, String, StringBuilder>>() // index -> (id, name, args)
            var finish = "stop"; var inTok = 0; var outTok = 0; var outModel = model

            while (true) {
                val line = source.readUtf8Line() ?: break
                if (line.isBlank() || line.startsWith(":")) continue
                if (!line.startsWith("data:")) {
                    // Sebagian provider mengirim JSON penuh tanpa prefix "data:".
                    if (line.trimStart().startsWith("{")) {
                        handleOpenAiChunk(line.trim(), text, toolAcc, cb, { f -> finish = f }, { i, o, m ->
                            inTok += i; outTok += o; if (m.isNotBlank()) outModel = m
                        })
                    }
                    continue
                }
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                handleOpenAiChunk(data, text, toolAcc, cb, { f -> finish = f }, { i, o, m ->
                    inTok += i; outTok += o; if (m.isNotBlank()) outModel = m
                })
            }

            val uses = toolAcc.toSortedMap().values.map { (id, name, args) ->
                val input = runCatching { JSONObject(args.toString().ifBlank { "{}" }) }.getOrElse { JSONObject() }
                LlmBlock.ToolUse(id.ifBlank { "call_${System.nanoTime()}" }, name, input)
            }
            val stop = if (uses.isNotEmpty()) "tool_use" else finish
            return LlmTurn(text.toString(), uses, stop, inTok, outTok, outModel)
        }
    }

    private fun handleOpenAiChunk(
        data: String, text: StringBuilder,
        toolAcc: LinkedHashMap<Int, Triple<String, String, StringBuilder>>,
        cb: LlmStreamCallback,
        onFinish: (String) -> Unit,
        onUsage: (Int, Int, String) -> Unit
    ) {
        val json = runCatching { JSONObject(data) }.getOrNull() ?: return
        json.optJSONObject("error")?.let { throw IOException("Provider error: ${it.optString("message", it.toString())}") }
        val choices = json.optJSONArray("choices")
        if (choices != null && choices.length() > 0) {
            val c = choices.optJSONObject(0) ?: JSONObject()
            val delta = c.optJSONObject("delta") ?: JSONObject()
            val content = delta.opt("content")
            if (content is String && content.isNotEmpty()) { text.append(content); cb.onText(content) }
            val reasoning = delta.optString("reasoning_content").ifBlank { delta.optString("reasoning") }
            if (reasoning.isNotEmpty()) cb.onThinking(reasoning)
            delta.optJSONArray("tool_calls")?.let { tcs ->
                for (i in 0 until tcs.length()) {
                    val tc = tcs.optJSONObject(i) ?: continue
                    val idx = tc.optInt("index", i)
                    val fn = tc.optJSONObject("function") ?: JSONObject()
                    val prev = toolAcc[idx]
                    val id = tc.optString("id").ifBlank { prev?.first ?: "" }
                    val name = fn.optString("name").ifBlank { prev?.second ?: "" }
                    val sb = prev?.third ?: StringBuilder()
                    val argsDelta = fn.optString("arguments")
                    if (argsDelta.isNotEmpty()) sb.append(argsDelta)
                    toolAcc[idx] = Triple(id, name, sb)
                }
            }
            c.optString("finish_reason").takeIf { it.isNotBlank() && it != "null" }?.let(onFinish)
        }
        json.optJSONObject("usage")?.let { u ->
            val out = u.optInt("completion_tokens")
            onUsage(u.optInt("prompt_tokens"), out, json.optString("model"))
        }
    }

    // -----------------------------------------------------------------------
    // Fetch Models (/v1/models)
    // -----------------------------------------------------------------------

    /** Mengambil daftar model dari endpoint /models provider (format OpenAI maupun Anthropic). */
    fun fetchModels(cfg: ProviderConfig): List<String> {
        val url = modelsEndpoint(cfg)
        val req = Request.Builder().url(url).get().header("Accept", "application/json")
        if (isAnthropicNative(base(cfg), cfg.protocol)) {
            req.header("anthropic-version", "2023-06-01")
            if (cfg.apiKey.isNotBlank()) req.header("x-api-key", cfg.apiKey.trim())
            if (cfg.apiKey.isNotBlank()) req.bearer(cfg.apiKey)
        } else req.bearer(cfg.apiKey)
        cfg.headers().forEach { (k, v) -> req.header(k, v) }

        Net.shortHttp.newCall(req.build()).execute().use { res ->
            if (!res.isSuccessful) throw LlmHttpException(res.code, Net.describeHttpError(res.code, res.bodyText()))
            val raw = res.bodyText()
            val models = parseModelList(raw)
            if (models.isEmpty()) throw IOException("Endpoint merespons, tetapi daftar model kosong.")
            ModelCache.put(url, models)
            return models
        }
    }

    fun parseModelList(raw: String): List<String> {
        val out = LinkedHashSet<String>()
        runCatching {
            val trimmed = raw.trim()
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    (o.optString("id").ifBlank { o.optString("name") }).takeIf { it.isNotBlank() }?.let { out += it }
                }
                return out.toList()
            }
            val root = JSONObject(trimmed)
            // Format standar: { "data": [ { "id": "..." } ] }
            val data = root.optJSONArray("data") ?: root.optJSONArray("models") ?: root.optJSONArray("items")
            if (data != null) {
                for (i in 0 until data.length()) {
                    val item = data.opt(i)
                    when (item) {
                        is String -> out += item
                        is JSONObject -> {
                            val id = item.optString("id").ifBlank { item.optString("name") }.ifBlank { item.optString("model") }
                            if (id.isNotBlank()) out += id
                        }
                    }
                }
            }
            // Ollama native: { "models": [ { "name": "llama3:8b" } ] } sudah tertangani di atas.
            if (out.isEmpty() && root.has("data")) {
                val o = root.optJSONObject("data")
                o?.keys()?.forEach { out += it }
            }
        }
        return out.toList()
    }

    // -----------------------------------------------------------------------
    // Test koneksi
    // -----------------------------------------------------------------------

    data class TestResult(val ok: Boolean, val message: String, val latencyMs: Long, val modelsFound: Int = 0)

    /**
     * Menguji latensi dan validitas API key. Jika model tersedia, melakukan panggilan
     * kecil non-stream; bila tidak, cukup memanggil /models untuk memverifikasi auth.
     */
    fun testConnection(cfg: ProviderConfig): TestResult {
        val start = System.currentTimeMillis()
        if (cfg.baseUrl.isBlank()) return TestResult(false, "Base URL masih kosong.", 0)
        if (cfg.apiKey.isBlank() && !cfg.baseUrl.contains("localhost") && !cfg.baseUrl.contains("127.0.0.1") && !cfg.baseUrl.contains("10.0.2.2")) {
            return TestResult(false, "API Key masih kosong.", 0)
        }
        return try {
            val models = runCatching { fetchModels(cfg) }.getOrNull()
            val model = cfg.mainModel.ifBlank { models?.firstOrNull() ?: "" }
            if (model.isNotBlank()) {
                val msgs = listOf(LlmMessage("user", listOf(LlmBlock.Text("Balas satu kata: OK"))))
                stream(cfg, model, "Jawab singkat.", msgs, emptyList(), 0.0, 16, object : LlmStreamCallback {})
            } else {
                throw IOException("Tidak ada model untuk diuji. Isi Model Utama atau tekan Fetch Models.")
            }
            val ms = System.currentTimeMillis() - start
            TestResult(true, "Terhubung! Balasan model diterima dalam ${ms} ms.", ms, models?.size ?: 0)
        } catch (e: LlmHttpException) {
            // Sebagian endpoint /models tidak diizinkan tetapi chat tetap bisa; coba chat langsung.
            if (e.code == 404 || e.code == 405) {
                return try {
                    val model = cfg.mainModel.ifBlank { return TestResult(false, e.message ?: "Gagal", System.currentTimeMillis() - start) }
                    val msgs = listOf(LlmMessage("user", listOf(LlmBlock.Text("OK"))))
                    stream(cfg, model, "Jawab singkat.", msgs, emptyList(), 0.0, 8, object : LlmStreamCallback {})
                    TestResult(true, "Terhubung lewat chat dalam ${System.currentTimeMillis() - start} ms.", System.currentTimeMillis() - start)
                } catch (e2: Exception) {
                    TestResult(false, e2.message ?: "Gagal", System.currentTimeMillis() - start)
                }
            }
            TestResult(false, e.message ?: "Gagal", System.currentTimeMillis() - start)
        } catch (e: Exception) {
            TestResult(false, Net.friendlyError(e), System.currentTimeMillis() - start)
        }
    }
}
