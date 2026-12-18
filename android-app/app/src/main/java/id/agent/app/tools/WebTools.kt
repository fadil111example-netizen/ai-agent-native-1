package id.agent.app.tools

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/** Hasil pencarian web: daftar ringkas + konten halaman teratas bila tersedia. */
data class WebSearchResult(val ok: Boolean, val text: String, val results: List<SearchHit> = emptyList())

data class SearchHit(val title: String, val url: String, val snippet: String)

/**
 * Tool web native: pencarian internet dan pengambilan halaman → Markdown.
 * Tidak membutuhkan API key. Sumber pencarian: DuckDuckGo HTML + Wikipedia API (fallback).
 */
object WebTools {

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val ua = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    // -----------------------------------------------------------------------
    // WebSearch
    // -----------------------------------------------------------------------

    fun search(query: String, maxResults: Int = 6, deep: Boolean = false): WebSearchResult {
        if (query.isBlank()) return WebSearchResult(false, "Kata kunci pencarian kosong.")
        val hits = mutableListOf<SearchHit>()
        runCatching { hits += ddgHtml(query) }
        if (hits.isEmpty()) runCatching { hits += ddgLite(query) }
        if (hits.isEmpty()) runCatching { hits += wikipedia(query) }
        if (hits.isEmpty()) {
            return WebSearchResult(false, "Tidak ada hasil pencarian untuk \"$query\". Coba kata kunci lain (mis. dalam bahasa Inggris).")
        }
        val sb = StringBuilder("Hasil pencarian untuk: \"$query\"\n\n")
        val top = hits.take(maxResults.coerceIn(1, 10))
        top.forEachIndexed { i, h ->
            sb.append("${i + 1}. ${h.title}\n   ${h.url}\n")
            if (h.snippet.isNotBlank()) sb.append("   ${h.snippet.take(320)}\n")
            sb.append("\n")
        }
        if (deep) {
            sb.append("=== RINGKASAN HALAMAN TERATAS ===\n\n")
            for (h in top.take(2)) {
                val page = runCatching { fetchPage(h.url) }.getOrNull()
                if (page != null && page.ok) {
                    sb.append("## ${h.title}\nSumber: ${h.url}\n").append(page.markdown.take(4500)).append("\n\n")
                }
            }
        }
        return WebSearchResult(true, sb.toString().trim(), top)
    }

    private fun ddgHtml(query: String): List<SearchHit> {
        val url = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")
        val html = get(url, accept = "text/html")
        val out = mutableListOf<SearchHit>()
        val pattern = Pattern.compile("<a[^>]+class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", Pattern.DOTALL)
        val snippets = Pattern.compile("<a[^>]+class=\"result__snippet\"[^>]*>(.*?)</a>", Pattern.DOTALL)
        val m = pattern.matcher(html)
        val snips = mutableListOf<String>()
        val sm = snippets.matcher(html)
        while (sm.find()) snips += stripHtml(sm.group(1)!!)
        var idx = 0
        while (m.find() && out.size < 12) {
            val rawUrl = m.group(1)!!
            val title = stripHtml(m.group(2)!!)
            val href = cleanDdgUrl(rawUrl)
            if (href.startsWith("http") && title.isNotBlank() && !href.contains("duckduckgo.com/y.js")) {
                out += SearchHit(title, href, snips.getOrElse(idx) { "" })
            }
            idx++
        }
        return out
    }

    private fun ddgLite(query: String): List<SearchHit> {
        val url = "https://lite.duckduckgo.com/lite/?q=" + URLEncoder.encode(query, "UTF-8")
        val html = get(url, accept = "text/html")
        val out = mutableListOf<SearchHit>()
        val link = Pattern.compile("<a[^>]+href=\"([^\"]+)\"[^>]*class=\"result-link\"[^>]*>(.*?)</a>", Pattern.DOTALL)
        val m = link.matcher(html)
        while (m.find() && out.size < 12) {
            val href = cleanDdgUrl(m.group(1)!!)
            val title = stripHtml(m.group(2)!!)
            if (href.startsWith("http") && title.isNotBlank()) out += SearchHit(title, href, "")
        }
        return out
    }

    private fun wikipedia(query: String): List<SearchHit> {
        val url = "https://id.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=6&srsearch=" +
            URLEncoder.encode(query, "UTF-8")
        val text = get(url, accept = "application/json")
        val arr = JSONObject(text).optJSONObject("query")?.optJSONArray("search") ?: JSONArray()
        val out = mutableListOf<SearchHit>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title")
            out += SearchHit(title, "https://id.wikipedia.org/wiki/" + URLEncoder.encode(title.replace(' ', '_'), "UTF-8"), stripHtml(o.optString("snippet")))
        }
        return out
    }

    private fun cleanDdgUrl(raw: String): String {
        val decoded = raw.replace("&amp;", "&")
        if (decoded.contains("uddg=")) {
            val enc = decoded.substringAfter("uddg=").substringBefore('&')
            return runCatching { URLDecoder.decode(enc, "UTF-8") }.getOrDefault(decoded)
        }
        if (decoded.startsWith("//")) return "https:$decoded"
        return decoded
    }

    // -----------------------------------------------------------------------
    // WebFetch
    // -----------------------------------------------------------------------

    data class FetchResult(val ok: Boolean, val url: String, val title: String, val markdown: String, val status: Int = 0, val message: String = "")

    fun fetchPage(rawUrl: String, maxChars: Int = 16000): FetchResult {
        val url = normalizeUrl(rawUrl)
        return try {
            val req = Request.Builder().url(url).header("User-Agent", ua)
                .header("Accept", "text/html,application/xhtml+xml,text/plain,application/json;q=0.9,*/*;q=0.5")
                .header("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7").get().build()
            http.newCall(req).execute().use { res ->
                val finalUrl = res.request.url.toString()
                val type = res.header("Content-Type") ?: ""
                val raw = res.body?.string() ?: ""
                if (!res.isSuccessful) return FetchResult(false, finalUrl, "", "", res.code, "HTTP ${res.code} ${res.message}")
                val md = when {
                    type.contains("application/json") -> "```json\n" + runCatching { JSONObject(raw).toString(2) }.getOrDefault(raw.take(8000)) + "\n```"
                    type.contains("text/html") || raw.trimStart().startsWith("<") -> htmlToMarkdown(raw, maxChars)
                    else -> raw.take(maxChars)
                }
                val title = runCatching { Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE).matcher(raw).let { if (it.find()) stripHtml(it.group(1)!!) else "" } }.getOrDefault("")
                FetchResult(true, finalUrl, title, md, res.code)
            }
        } catch (e: Exception) {
            FetchResult(false, url, "", "", 0, id.agent.app.core.Net.friendlyError(e))
        }
    }

    private fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        return if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
    }

    private fun get(url: String, accept: String): String {
        val req = Request.Builder().url(url).header("User-Agent", ua).header("Accept", accept).header("Accept-Language", "id-ID,id;q=0.9,en;q=0.8").get().build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IOException("HTTP ${res.code}")
            return res.body?.string() ?: ""
        }
    }

    // -----------------------------------------------------------------------
    // HTML → Markdown (native, tanpa dependensi)
    // -----------------------------------------------------------------------

    fun htmlToMarkdown(html: String, maxChars: Int = 16000): String {
        var s = html
        // Buang bagian yang tidak terlihat.
        s = s.replace(Regex("(?is)<!--.*?-->"), "")
        s = s.replace(Regex("(?is)<(script|style|noscript|svg|canvas|template|iframe|head|nav|footer|form|aside)\\b[^>]*>.*?</\\1>"), " ")
        s = s.replace(Regex("(?is)<head\\b[^>]*>.*?</head>"), " ")

        // Heading.
        for (level in 1..6) {
            s = s.replace(Regex("(?is)<h$level\\b[^>]*>(.*?)</h$level>")) { m -> "\n\n" + "#".repeat(level) + " " + cleanInline(m.groupValues[1]) + "\n\n" }
        }
        // Kode blok & inline.
        s = s.replace(Regex("(?is)<pre\\b[^>]*>(.*?)</pre>")) { m -> "\n\n```\n" + stripHtml(m.groupValues[1]).trim() + "\n```\n\n" }
        s = s.replace(Regex("(?is)<code\\b[^>]*>(.*?)</code>")) { m -> "`" + stripHtml(m.groupValues[1]).trim() + "`" }
        // Tabel (sederhana): baris <tr> → baris markdown.
        s = s.replace(Regex("(?is)<tr\\b[^>]*>(.*?)</tr>")) { m ->
            val cells = mutableListOf<String>()
            val cellPattern = Pattern.compile("(?is)<t[hd]\\b[^>]*>(.*?)</t[hd]>")
            val cm = cellPattern.matcher(m.groupValues[1])
            while (cm.find()) cells += cleanInline(cm.groupValues[1]).replace("|", "\\|")
            if (cells.isEmpty()) "" else "\n| " + cells.joinToString(" | ") + " |\n"
        }
        // Daftar.
        s = s.replace(Regex("(?is)<li\\b[^>]*>(.*?)</li>")) { m -> "\n- " + cleanInline(m.groupValues[1]) + "\n" }
        // Blok paragraf / div / br.
        s = s.replace(Regex("(?is)</(p|div|section|article|blockquote|ul|ol|table|h[1-6])>"), "\n\n")
        s = s.replace(Regex("(?is)<br\\s*/?>"), "\n")
        s = s.replace(Regex("(?is)<hr\\s*/?>"), "\n\n---\n\n")
        // Tautan & gambar.
        s = s.replace(Regex("(?is)<a\\b[^>]*href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>")) { m ->
            val href = m.groupValues[1]; val text = cleanInline(m.groupValues[2])
            if (text.isBlank()) "" else if (href.startsWith("http")) "[$text]($href)" else text
        }
        s = s.replace(Regex("(?is)<img\\b[^>]*alt=[\"']([^\"']*)[\"'][^>]*>")) { m -> if (m.groupValues[1].isBlank()) "" else "[gambar: ${m.groupValues[1]}]" }
        // Tebal / miring.
        s = s.replace(Regex("(?is)<(strong|b)\\b[^>]*>(.*?)</\\1>")) { m -> "**" + cleanInline(m.groupValues[2]) + "**" }
        s = s.replace(Regex("(?is)<(em|i)\\b[^>]*>(.*?)</\\1>")) { m -> "*" + cleanInline(m.groupValues[2]) + "*" }
        // Sisa tag.
        s = s.replace(Regex("(?is)<[^>]+>"), " ")
        s = decodeEntities(s)
        // Rapikan baris.
        s = s.lines().joinToString("\n") { it.trim().replace(Regex("[ \\t]+"), " ") }
        s = s.replace(Regex("\\n{3,}"), "\n\n")
        s = s.replace(Regex("\\|\\s*\\n\\s*\\|"), "|\n|")
        s = s.trim()
        return if (s.length > maxChars) s.take(maxChars) + "\n\n… (terpotong, total ${s.length} karakter)" else s
    }

    private fun cleanInline(html: String): String =
        decodeEntities(html.replace(Regex("(?is)<[^>]+>"), " ")).replace(Regex("\\s+"), " ").trim()

    fun stripHtml(html: String): String = cleanInline(html)

    private fun decodeEntities(s: String): String {
        var out = s
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&hellip;", "…")
            .replace("&mdash;", "—").replace("&ndash;", "–").replace("&copy;", "©").replace("&raquo;", "»").replace("&laquo;", "«")
        // Numerik: &#123; dan &#x1F600;
        out = Regex("&#(x?)([0-9a-fA-F]+);").replace(out) { m ->
            val code = runCatching {
                if (m.groupValues[1].isNotEmpty()) m.groupValues[2].toInt(16) else m.groupValues[2].toInt()
            }.getOrDefault(-1)
            if (code > 0 && code <= 0x10FFFF) String(Character.toChars(code)) else ""
        }
        return out
    }
}
