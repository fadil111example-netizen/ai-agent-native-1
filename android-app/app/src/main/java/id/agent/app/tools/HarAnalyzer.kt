package id.agent.app.tools

import id.agent.app.rea.StringExtractor
import org.json.JSONArray
import org.json.JSONObject

/** Satu pasangan header/query HAR yang menarik. */
data class HarEndpoint(val method: String, val url: String, val status: Int, val mime: String, val host: String, val tokens: List<String>)

/** Ringkasan file HAR (HTTP Archive). */
data class HarSummary(
    val ok: Boolean,
    val message: String,
    val totalRequests: Int = 0,
    val hosts: List<Pair<String, Int>> = emptyList(),
    val endpoints: List<HarEndpoint> = emptyList(),
    val secretHeaders: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
    val pages: List<String> = emptyList()
)

/** Penganalisa file .har (rekaman traffic HTTP) native. */
object HarAnalyzer {

    fun isHar(text: String): Boolean = text.trimStart().startsWith("{") && text.contains("\"log\"") && (text.contains("\"entries\"") || text.contains("\"creator\""))

    fun analyze(raw: String, maxEndpoints: Int = 300): HarSummary {
        return try {
            val root = JSONObject(raw)
            val log = root.optJSONObject("log") ?: return HarSummary(false, "Struktur HAR tidak valid: tidak ada objek 'log'.")
            val entries = log.optJSONArray("entries") ?: JSONArray()
            val pagesArr = log.optJSONArray("pages")
            val pages = mutableListOf<String>()
            if (pagesArr != null) for (i in 0 until pagesArr.length()) pagesArr.optJSONObject(i)?.optString("title")?.takeIf { it.isNotBlank() }?.let { pages += it }

            val hosts = LinkedHashMap<String, Int>()
            val endpoints = mutableListOf<HarEndpoint>()
            val secretHeaders = LinkedHashSet<String>()
            val allHosts = LinkedHashSet<String>()

            for (i in 0 until entries.length()) {
                val e = entries.optJSONObject(i) ?: continue
                val req = e.optJSONObject("request") ?: continue
                val res = e.optJSONObject("response") ?: JSONObject()
                val url = req.optString("url")
                val host = runCatching { java.net.URI(url).host ?: "" }.getOrDefault("")
                if (host.isNotBlank()) { hosts[host] = (hosts[host] ?: 0) + 1; allHosts += host }

                val method = req.optString("method", "GET").uppercase()
                val status = res.optInt("status")
                val mime = res.optJSONObject("content")?.optString("mimeType")?.substringBefore(';') ?: ""

                val tokens = mutableListOf<String>()
                req.optJSONArray("headers")?.let { hs ->
                    for (h in 0 until hs.length()) {
                        val o = hs.optJSONObject(h) ?: continue
                        val name = o.optString("name")
                        val value = o.optString("value")
                        val lname = name.lowercase()
                        if (value.length in 6..600) {
                            if (lname == "authorization" || lname == "cookie" || lname.contains("token") || lname.contains("api-key") || lname.contains("apikey") || lname.contains("secret")) {
                                val kind = when {
                                    value.startsWith("Bearer ", true) -> "Bearer ${value.removePrefix("Bearer ").removePrefix("bearer ").take(18)}…"
                                    lname == "cookie" -> "Cookie (${value.length} char)"
                                    else -> value.take(18) + "…"
                                }
                                tokens += "$name: $kind"
                                secretHeaders += "${req.optString("method")} $host — $name"
                            }
                        }
                    }
                }
                req.optJSONArray("queryString")?.let { qs ->
                    for (q in 0 until qs.length()) {
                        val o = qs.optJSONObject(q) ?: continue
                        val n = o.optString("name").lowercase()
                        if (n.contains("key") || n.contains("token") || n.contains("sig") || n.contains("secret") || n.contains("auth")) {
                            tokens += "?${o.optString("name")}=${o.optString("value").take(14)}…"
                            secretHeaders += "$method $host — query ${o.optString("name")}"
                        }
                    }
                }
                req.optJSONObject("postData")?.optString("text")?.let { body ->
                    if (body.isNotBlank()) {
                        StringExtractor.detectSecrets(body)?.let { (kind, v) -> tokens += "Body $kind: $v"; secretHeaders += "$method $host — body $kind" }
                    }
                }
                if (endpoints.size < maxEndpoints) endpoints += HarEndpoint(method, url, status, mime, host, tokens)
            }
            HarSummary(
                ok = true,
                message = "HAR valid: ${entries.length()} request, ${hosts.size} host.",
                totalRequests = entries.length(),
                hosts = hosts.entries.sortedByDescending { it.value }.map { it.key to it.value },
                endpoints = endpoints,
                secretHeaders = secretHeaders.take(80).toList(),
                domains = allHosts.take(100).toList(),
                pages = pages.take(20)
            )
        } catch (e: Exception) {
            HarSummary(false, "Gagal membaca HAR: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun render(s: HarSummary, maxChars: Int = 8000): String {
        if (!s.ok) return s.message
        val sb = StringBuilder(s.message).append("\n\n")
        if (s.pages.isNotEmpty()) sb.append("Halaman direkam: ${s.pages.joinToString("; ")}\n\n")
        sb.append("## Host teratas\n")
        s.hosts.take(25).forEach { (h, c) -> sb.append("- $h ($c request)\n") }
        sb.append("\n## Endpoint & API (${s.endpoints.size})\n")
        s.endpoints.take(140).forEach { e ->
            sb.append("- [${e.method}] ${e.url.take(180)} → ${e.status}${if (e.mime.isNotBlank()) " (${e.mime})" else ""}\n")
            e.tokens.forEach { t -> sb.append("    • $t\n") }
        }
        if (s.secretHeaders.isNotEmpty()) {
            sb.append("\n## Header/Token sensitif\n")
            s.secretHeaders.take(50).forEach { sb.append("- $it\n") }
        }
        val text = sb.toString()
        return if (text.length > maxChars) text.take(maxChars) + "\n… terpotong" else text
    }
}
