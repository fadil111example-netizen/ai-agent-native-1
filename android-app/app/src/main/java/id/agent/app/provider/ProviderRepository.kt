package id.agent.app.provider

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Daftar provider tersimpan di penyimpanan privat aplikasi (tidak ikut backup). */
class ProviderRepository(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("providers", Context.MODE_PRIVATE)
    private val http = Net.http

    fun all(): List<Provider> = runCatching {
        val a = JSONArray(prefs.getString("list", "[]"))
        List(a.length()) { Provider.fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun write(l: List<Provider>) =
        prefs.edit().putString("list", JSONArray(l.map { it.toJson() }).toString()).apply()

    fun active(): Provider? = all().firstOrNull { it.enabled }

    fun save(p: Provider) {
        val l = all().toMutableList()
        val i = l.indexOfFirst { it.id == p.id }
        if (i >= 0) l[i] = p else l.add(p)
        write(l)
    }

    fun delete(id: String) = write(all().filterNot { it.id == id })
    fun activate(id: String) = write(all().map { it.copy(enabled = it.id == id) })

    suspend fun fetchModels(p: Provider): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            require(urlAllowed(p.baseUrl)) { "URL harus https:// (atau alamat lokal)" }
            val key = p.keys.firstOrNull() ?: error("Belum ada API key")
            val req = Request.Builder().url(apiUrl(p.baseUrl, "/models")).auth(p, key).build()
            http.newCall(req).execute().use { res ->
                val txt = res.body?.string().orEmpty()
                check(res.isSuccessful) { "HTTP ${res.code}: ${txt.take(200)}" }
                val root = JSONTokener(txt).nextValue()
                val arr: JSONArray = if (root is JSONArray) root
                else (root as JSONObject).optJSONArray("data") ?: error("Format daftar model tidak dikenal")
                List(arr.length()) { val e = arr.get(it); if (e is JSONObject) e.optString("id") else e.toString() }
                    .filter { it.isNotBlank() }.sorted()
            }
        }
    }

    /** Model kosong: hanya cek kunci lewat /models. Model terisi: kirim chat kecil. */
    suspend fun test(p: Provider, model: String): TestResult = withContext(Dispatchers.IO) {
        if (!urlAllowed(p.baseUrl)) return@withContext TestResult(false, 0, "URL harus https://")
        val key = p.keys.firstOrNull() ?: return@withContext TestResult(false, 0, "Belum ada API key")
        val t0 = System.currentTimeMillis()
        runCatching {
            val req = if (model.isBlank()) Request.Builder().url(apiUrl(p.baseUrl, "/models")).auth(p, key).build()
            else {
                val body = JSONObject().put("model", model).put("max_tokens", 8)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "hi")))
                val path = if (p.protocol == Protocol.ANTHROPIC) "/messages" else "/chat/completions"
                Request.Builder().url(apiUrl(p.baseUrl, path)).auth(p, key)
                    .post(body.toString().toRequestBody(Net.JSON)).build()
            }
            http.newCall(req).execute().use { res ->
                val ms = System.currentTimeMillis() - t0
                if (res.isSuccessful) TestResult(true, ms, "Terhubung ($ms ms)")
                else TestResult(false, ms, "HTTP ${res.code}: ${res.body?.string().orEmpty().take(200)}")
            }
        }.getOrElse { TestResult(false, System.currentTimeMillis() - t0, it.message ?: "Gagal") }
    }
}
