package id.agent.app.provider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class Protocol { ANTHROPIC, OPENAI }

data class Provider(
    val id: String, val name: String, val baseUrl: String, val protocol: Protocol,
    val keys: List<String>, val enabled: Boolean = false,
    val mainModel: String = "", val fastModel: String = "", val models: List<String> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("baseUrl", baseUrl)
        .put("protocol", protocol.name).put("keys", JSONArray(keys)).put("enabled", enabled)
        .put("mainModel", mainModel).put("fastModel", fastModel).put("models", JSONArray(models))

    companion object {
        fun fromJson(o: JSONObject) = Provider(
            o.getString("id"), o.getString("name"), o.getString("baseUrl"),
            Protocol.valueOf(o.getString("protocol")), o.getJSONArray("keys").strings(),
            o.optBoolean("enabled"), o.optString("mainModel"), o.optString("fastModel"),
            o.optJSONArray("models")?.strings() ?: emptyList(),
        )
    }
}

fun JSONArray.strings(): List<String> = List(length()) { getString(it) }

data class TestResult(val ok: Boolean, val ms: Long, val message: String)

object Net {
    val JSON = "application/json".toMediaType()
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
    }
}

/** Anthropic: base URL TANPA /v1 (mis. https://openrouter.ai/api); "/v1" ditambahkan otomatis. */
fun apiUrl(base: String, path: String): String {
    val b = base.trim().trimEnd('/')
    return if (Regex("/v\\d+$").containsMatchIn(b)) b + path else "$b/v1$path"
}

/** HTTPS wajib, kecuali alamat lokal atau jaringan pribadi (Ollama dan sejenisnya). */
fun urlAllowed(url: String): Boolean {
    val u = url.trim().toHttpUrlOrNull() ?: return false
    if (u.isHttps) return true
    val h = u.host
    if (h == "localhost" || h.endsWith(".local")) return true
    val p = h.split('.').mapNotNull { it.toIntOrNull() }
    if (p.size != 4) return false
    return p[0] == 10 || p[0] == 127 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31)
}

fun Request.Builder.auth(p: Provider, key: String): Request.Builder {
    header("Authorization", "Bearer $key")
    if (p.protocol == Protocol.ANTHROPIC) { header("x-api-key", key); header("anthropic-version", "2023-06-01") }
    return this
}
