package id.agent.app.provider

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.TreeMap

sealed class LlmEvent {
    data class Text(val delta: String) : LlmEvent()
    data class Thinking(val delta: String) : LlmEvent()
    data class ToolUse(val id: String, val name: String, val input: JSONObject) : LlmEvent()
    data class Done(val stopReason: String, val inputTokens: Int, val outputTokens: Int) : LlmEvent()
    data class Error(val message: String, val code: Int = 0) : LlmEvent()
}

/**
 * Format pesan internal = gaya Anthropic (blok text / tool_use / tool_result).
 * Untuk protokol OpenAI, pesan dan tool diterjemahkan otomatis.
 */
class LlmStreamClient {
    fun stream(
        p: Provider, key: String, model: String, system: String,
        messages: JSONArray, tools: JSONArray,
    ): Flow<LlmEvent> = flow {
        if (!urlAllowed(p.baseUrl)) { emit(LlmEvent.Error("URL harus https://")); return@flow }
        val anthropic = p.protocol == Protocol.ANTHROPIC
        val body = if (anthropic) anthropicBody(model, system, messages, tools) else openAiBody(model, system, messages, tools)
        val req = Request.Builder()
            .url(apiUrl(p.baseUrl, if (anthropic) "/messages" else "/chat/completions"))
            .auth(p, key).header("Accept", "text/event-stream")
            .post(body.toString().toRequestBody(Net.JSON)).build()
        val call = Net.http.newCall(req)
        coroutineScope {
            val guard = launch { try { awaitCancellation() } finally { call.cancel() } }
            try {
                call.execute().use { res ->
                    if (!res.isSuccessful) {
                        emit(LlmEvent.Error("HTTP ${res.code}: ${res.body?.string().orEmpty().take(300)}", res.code))
                    } else if (anthropic) parseAnthropic(res.body!!.source())
                    else parseOpenAi(res.body!!.source())
                }
            } catch (e: IOException) {
                if (isActive) emit(LlmEvent.Error(e.message ?: "Koneksi gagal"))
            } finally { guard.cancel() }
        }
    }.flowOn(Dispatchers.IO)

    private fun anthropicBody(model: String, system: String, messages: JSONArray, tools: JSONArray) =
        JSONObject().put("model", model).put("max_tokens", 8192).put("stream", true)
            .put("system", system).put("messages", messages).also { if (tools.length() > 0) it.put("tools", tools) }

    private fun openAiBody(model: String, system: String, messages: JSONArray, tools: JSONArray): JSONObject {
        val out = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        for (i in 0 until messages.length()) {
            val m = messages.getJSONObject(i); val role = m.getString("role"); val c = m.get("content")
            if (c is String) { out.put(JSONObject().put("role", role).put("content", c)); continue }
            val blocks = c as JSONArray
            val text = StringBuilder(); val calls = JSONArray(); val results = mutableListOf<JSONObject>()
            for (j in 0 until blocks.length()) {
                val b = blocks.getJSONObject(j)
                when (b.optString("type")) {
                    "text" -> text.append(b.optString("text"))
                    "tool_use" -> calls.put(JSONObject().put("id", b.getString("id")).put("type", "function")
                        .put("function", JSONObject().put("name", b.getString("name"))
                            .put("arguments", b.getJSONObject("input").toString())))
                    "tool_result" -> results.add(JSONObject().put("role", "tool")
                        .put("tool_call_id", b.getString("tool_use_id")).put("content", blockText(b.opt("content"))))
                }
            }
            results.forEach { out.put(it) }
            if (role == "assistant") {
                val a = JSONObject().put("role", "assistant")
                    .put("content", if (text.isEmpty() && calls.length() > 0) JSONObject.NULL else text.toString())
                if (calls.length() > 0) a.put("tool_calls", calls)
                out.put(a)
            } else if (text.isNotEmpty()) out.put(JSONObject().put("role", "user").put("content", text.toString()))
        }
        val body = JSONObject().put("model", model).put("stream", true).put("messages", out)
            .put("stream_options", JSONObject().put("include_usage", true))
        if (tools.length() > 0) {
            val t = JSONArray()
            for (i in 0 until tools.length()) {
                val d = tools.getJSONObject(i)
                t.put(JSONObject().put("type", "function").put("function", JSONObject()
                    .put("name", d.getString("name")).put("description", d.optString("description"))
                    .put("parameters", d.getJSONObject("input_schema"))))
            }
            body.put("tools", t)
        }
        return body
    }

    private fun blockText(c: Any?): String = when (c) {
        is String -> c
        is JSONArray -> (0 until c.length()).joinToString("\n") { c.getJSONObject(it).optString("text") }
        else -> c?.toString().orEmpty()
    }

    private suspend fun FlowCollector<LlmEvent>.parseAnthropic(src: BufferedSource) {
        val tools = HashMap<Int, Pair<String, String>>(); val json = HashMap<Int, StringBuilder>()
        var stop = "end_turn"; var inTok = 0; var outTok = 0
        while (true) {
            val line = src.readUtf8Line() ?: break
            if (!line.startsWith("data:")) continue
            val payload = line.removePrefix("data:").trim()
            if (payload.isEmpty()) continue
            val d = JSONObject(payload)
            when (d.optString("type")) {
                "message_start" -> inTok = d.optJSONObject("message")?.optJSONObject("usage")?.optInt("input_tokens") ?: 0
                "content_block_start" -> {
                    val b = d.getJSONObject("content_block")
                    if (b.optString("type") == "tool_use") {
                        val i = d.getInt("index"); tools[i] = b.getString("id") to b.getString("name"); json[i] = StringBuilder()
                    }
                }
                "content_block_delta" -> {
                    val delta = d.getJSONObject("delta")
                    when (delta.optString("type")) {
                        "text_delta" -> emit(LlmEvent.Text(delta.getString("text")))
                        "thinking_delta" -> emit(LlmEvent.Thinking(delta.getString("thinking")))
                        "input_json_delta" -> json[d.getInt("index")]?.append(delta.getString("partial_json"))
                    }
                }
                "content_block_stop" -> {
                    val i = d.getInt("index")
                    tools.remove(i)?.let { (id, name) ->
                        val raw = json.remove(i)?.toString().orEmpty().ifBlank { "{}" }
                        emit(LlmEvent.ToolUse(id, name, runCatching { JSONObject(raw) }.getOrDefault(JSONObject())))
                    }
                }
                "message_delta" -> {
                    d.optJSONObject("delta")?.optString("stop_reason")?.takeIf { it.isNotEmpty() }?.let { stop = it }
                    outTok = d.optJSONObject("usage")?.optInt("output_tokens") ?: outTok
                }
                "error" -> { emit(LlmEvent.Error(d.optJSONObject("error")?.optString("message") ?: "Error dari provider")); return }
            }
        }
        emit(LlmEvent.Done(stop, inTok, outTok))
    }

    private class Acc(var id: String, var name: String, val args: StringBuilder = StringBuilder())

    private suspend fun FlowCollector<LlmEvent>.parseOpenAi(src: BufferedSource) {
        val calls = TreeMap<Int, Acc>()
        var stop = "end_turn"; var inTok = 0; var outTok = 0
        while (true) {
            val line = src.readUtf8Line() ?: break
            if (!line.startsWith("data:")) continue
            val payload = line.removePrefix("data:").trim()
            if (payload.isEmpty()) continue
            if (payload == "[DONE]") break
            val d = JSONObject(payload)
            d.optJSONObject("usage")?.let { inTok = it.optInt("prompt_tokens", inTok); outTok = it.optInt("completion_tokens", outTok) }
            val ch = d.optJSONArray("choices")?.optJSONObject(0) ?: continue
            val delta = ch.optJSONObject("delta")
            if (delta != null) {
                for (k in listOf("reasoning_content", "reasoning")) {
                    if (!delta.isNull(k)) delta.optString(k).takeIf { it.isNotEmpty() }?.let { emit(LlmEvent.Thinking(it)) }
                }
                if (!delta.isNull("content")) delta.optString("content").takeIf { it.isNotEmpty() }?.let { emit(LlmEvent.Text(it)) }
                val tc = delta.optJSONArray("tool_calls")
                if (tc != null) for (i in 0 until tc.length()) {
                    val t = tc.getJSONObject(i); val idx = t.optInt("index", i)
                    val a = calls.getOrPut(idx) { Acc("call_$idx", "") }
                    t.optString("id").takeIf { it.isNotEmpty() }?.let { a.id = it }
                    t.optJSONObject("function")?.let { f ->
                        f.optString("name").takeIf { it.isNotEmpty() }?.let { a.name = it }
                        a.args.append(f.optString("arguments"))
                    }
                }
            }
            if (!ch.isNull("finish_reason")) stop = when (ch.optString("finish_reason")) {
                "tool_calls" -> "tool_use"; "length" -> "max_tokens"; else -> "end_turn"
            }
        }
        for (a in calls.values) {
            val input = runCatching { JSONObject(a.args.toString().ifBlank { "{}" }) }.getOrDefault(JSONObject())
            emit(LlmEvent.ToolUse(a.id, a.name, input))
        }
        emit(LlmEvent.Done(if (calls.isNotEmpty()) "tool_use" else stop, inTok, outTok))
    }
}
