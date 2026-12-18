package id.agent.app.agent

import android.content.Context
import id.agent.app.mcp.McpClientManager
import id.agent.app.provider.Net
import kotlinx.coroutines.*
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.zip.ZipFile

data class Diff(val path: String, val old: String, val new: String)
data class ToolResult(val text: String, val isError: Boolean = false, val diff: Diff? = null)

/** props: awalan "#" = angka, "?" = boolean, selain itu teks. */
fun toolDef(name: String, desc: String, props: Map<String, String>, req: List<String>): JSONObject {
    val p = JSONObject()
    props.forEach { (k, v) ->
        val type = when { v.startsWith("#") -> "integer"; v.startsWith("?") -> "boolean"; else -> "string" }
        p.put(k, JSONObject().put("type", type).put("description", v.trimStart('#', '?')))
    }
    return JSONObject().put("name", name).put("description", desc).put(
        "input_schema", JSONObject().put("type", "object").put("properties", p).put("required", JSONArray(req)))
}

class AgentToolExecutor(private val ctx: Context, private val mcp: McpClientManager) {
    private val rea = NativeReaEngine(ctx)
    private val skip = setOf(".git", "build", "node_modules", ".gradle", ".idea")

    fun definitions(): JSONArray {
        val d = listOf(
            toolDef("read", "Read a text file with line numbers.", mapOf("path" to "File path", "offset" to "#First line (1-based)", "limit" to "#Max lines"), listOf("path")),
            toolDef("write", "Create or overwrite a file.", mapOf("path" to "File path", "content" to "Full file content"), listOf("path", "content")),
            toolDef("edit", "Replace exact text in a file. old_string must be unique unless replace_all.", mapOf("path" to "File path", "old_string" to "Exact text to replace", "new_string" to "Replacement", "replace_all" to "?Replace every occurrence"), listOf("path", "old_string", "new_string")),
            toolDef("grep", "Regex search through files in a directory.", mapOf("pattern" to "Regex", "path" to "Directory (default: project)", "glob" to "File name filter, e.g. *.kt", "ignore_case" to "?Case-insensitive"), listOf("pattern")),
            toolDef("list", "List a directory.", mapOf("path" to "Directory (default: project)"), emptyList()),
            toolDef("shell", "Run a shell command (Android sh) in the project folder.", mapOf("command" to "Command line", "timeout_s" to "#Timeout seconds (default 120)"), listOf("command")),
            toolDef("webfetch", "Fetch a web page and return it as Markdown.", mapOf("url" to "http(s) URL"), listOf("url")),
            toolDef("websearch", "Search the web and return titles, links and snippets.", mapOf("query" to "Search query"), listOf("query")),
            toolDef("audit", "Scan a folder for hardcoded secrets and risky code/config patterns.", mapOf("path" to "Directory (default: project)"), emptyList()),
            toolDef("archive", "List entries of a .zip/.apk/.jar, or read one text entry.", mapOf("path" to "Archive path", "entry" to "Entry to read (omit to list)", "filter" to "Substring filter when listing"), listOf("path")),
        ) + rea.definitions()
        return JSONArray(d)
    }

    suspend fun mcpDefinitions(): JSONArray = mcp.toolDefs(mcp.allTools())

    /** Pasangan (kategori aturan, argumen) untuk PermissionPolicy.decide. */
    fun permissionKey(name: String, input: JSONObject): Pair<String, String> = when {
        name.startsWith("mcp__") -> "mcp" to name
        name == "write" || name == "edit" -> "edit" to input.optString("path")
        name == "shell" -> "shell" to input.optString("command")
        name == "webfetch" -> "webfetch" to input.optString("url")
        name == "websearch" -> "websearch" to input.optString("query")
        else -> "read" to input.optString("path")
    }

    /** Path di luar folder proyek (butuh izin external_directory), atau null. */
    fun externalDir(name: String, input: JSONObject, root: File): String? {
        val p = input.optString("path")
        if (p.isEmpty() || name in setOf("shell", "webfetch", "websearch") || name.startsWith("mcp__")) return null
        val f = resolve(root, p); val r = root.canonicalFile
        return if (f == r || f.path.startsWith(r.path + "/")) null else f.path
    }

    private fun resolve(root: File, p: String): File = (if (p.startsWith("/")) File(p) else File(root, p)).canonicalFile

    suspend fun execute(name: String, input: JSONObject, root: File, onOutput: (String) -> Unit = {}): ToolResult =
        withContext(Dispatchers.IO) {
            try {
                when {
                    name.startsWith("mcp__") -> {
                        val t = mcp.allTools().firstOrNull { it.id == name } ?: error("Tool MCP tidak ditemukan: $name")
                        ToolResult(mcp.call(t, input))
                    }
                    name.startsWith("rea_") -> ToolResult(rea.run(name, resolve(root, input.getString("path")), input))
                    else -> when (name) {
                        "read" -> read(resolve(root, input.getString("path")), input)
                        "write" -> write(resolve(root, input.getString("path")), input.getString("content"))
                        "edit" -> edit(resolve(root, input.getString("path")), input)
                        "grep" -> grep(root, input)
                        "list" -> list(resolve(root, input.optString("path", ".").ifEmpty { "." }))
                        "shell" -> shell(input.getString("command"), root, input.optInt("timeout_s", 120).coerceIn(1, 900), onOutput)
                        "webfetch" -> ToolResult(webFetch(input.getString("url")))
                        "websearch" -> ToolResult(webSearch(input.getString("query")))
                        "audit" -> ToolResult(audit(resolve(root, input.optString("path", ".").ifEmpty { "." })))
                        "archive" -> ToolResult(archive(resolve(root, input.getString("path")), input.optString("entry"), input.optString("filter")))
                        else -> ToolResult("Tool tidak dikenal: $name", true)
                    }
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { ToolResult("Error: ${e.message ?: e.javaClass.simpleName}", true) }
        }

    private fun binary(f: File): Boolean = f.inputStream().use { s ->
        val b = ByteArray(4096); val n = s.read(b); (0 until n.coerceAtLeast(0)).any { b[it].toInt() == 0 }
    }

    private fun read(f: File, i: JSONObject): ToolResult {
        require(f.isFile) { "Bukan file: ${f.path}" }
        if (binary(f)) error("File biner. Pakai archive, rea_strings, atau rea_dex.")
        val off = i.optInt("offset", 1).coerceAtLeast(1); val lim = i.optInt("limit", 2000).coerceIn(1, 5000)
        val lines = f.useLines { s -> s.drop(off - 1).take(lim).toList() }
        return ToolResult(lines.mapIndexed { n, l -> "${off + n}\t${l.take(2000)}" }.joinToString("\n").take(100_000))
    }

    private fun write(f: File, content: String): ToolResult {
        val old = if (f.isFile) f.readText() else ""
        f.parentFile?.mkdirs(); f.writeText(content)
        return ToolResult("Ditulis ${f.path} (${content.length} karakter)", diff = Diff(f.path, old, content))
    }

    private fun edit(f: File, i: JSONObject): ToolResult {
        require(f.isFile) { "Bukan file: ${f.path}" }
        val old = i.getString("old_string"); val new = i.getString("new_string")
        require(old.isNotEmpty() && old != new) { "old_string kosong atau sama dengan new_string" }
        val text = f.readText(); var n = 0; var at = text.indexOf(old)
        while (at >= 0) { n++; at = text.indexOf(old, at + old.length) }
        if (n == 0) error("old_string tidak ditemukan")
        val all = i.optBoolean("replace_all")
        if (n > 1 && !all) error("old_string ditemukan $n kali; tambah konteks atau pakai replace_all")
        f.writeText(if (all) text.replace(old, new) else text.replaceFirst(old, new))
        return ToolResult("Diedit ${f.path} ($n penggantian)", diff = Diff(f.path, old, new))
    }

    private fun globRegex(g: String): Regex? = if (g.isEmpty()) null else
        Regex(g.split("*").joinToString(".*") { Regex.escape(it) }, RegexOption.IGNORE_CASE)

    private fun grep(root: File, i: JSONObject): ToolResult {
        val re = Regex(i.getString("pattern"), if (i.optBoolean("ignore_case")) setOf(RegexOption.IGNORE_CASE) else emptySet())
        val base = resolve(root, i.optString("path", ".").ifEmpty { "." }); val glob = globRegex(i.optString("glob"))
        val out = ArrayList<String>()
        base.walkTopDown().onEnter { it.name !in skip }.filter { it.isFile && it.length() < 2_000_000 }.forEach { f ->
            if (out.size >= 200 || (glob != null && !glob.matches(f.name)) || binary(f)) return@forEach
            f.useLines { ls -> ls.forEachIndexed { n, l -> if (out.size < 200 && re.containsMatchIn(l)) out.add("${f.relativeTo(base).path}:${n + 1}: ${l.trim().take(200)}") } }
        }
        return ToolResult(if (out.isEmpty()) "Tidak ada hasil" else out.joinToString("\n") + if (out.size >= 200) "\n[dipotong di 200 hasil]" else "")
    }

    private fun list(d: File): ToolResult {
        require(d.isDirectory) { "Bukan folder: ${d.path}" }
        val l = d.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })).orEmpty()
        return ToolResult(l.take(500).joinToString("\n") { if (it.isDirectory) "d ${it.name}/" else "f ${it.name} (${it.length()} B)" }.ifEmpty { "(kosong)" })
    }

    private suspend fun shell(cmd: String, root: File, t: Int, onOutput: (String) -> Unit): ToolResult = coroutineScope {
        val p = ProcessBuilder("/system/bin/sh", "-c", cmd).directory(root).redirectErrorStream(true).start()
        val sb = StringBuilder()
        val reader = launch(Dispatchers.IO) {
            runCatching { p.inputStream.bufferedReader().forEachLine { l -> synchronized(sb) { if (sb.length < 30_000) sb.append(l).append('\n') }; onOutput(l) } }
        }
        try {
            val finished = withTimeoutOrNull(t * 1000L) { reader.join(); true } != null
            if (!finished) { p.destroyForcibly(); synchronized(sb) { sb.append("[timeout ${t}s]\n") } }
            val code = withContext(Dispatchers.IO) { p.waitFor() }
            ToolResult("exit=$code\n$sb", isError = code != 0)
        } finally { p.destroyForcibly(); reader.cancel() }
    }

    private fun get(url: String): Pair<String, String> {
        require(url.startsWith("http://") || url.startsWith("https://")) { "Hanya http(s)" }
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Android) AgentApp/2.0").build()
        return Net.http.newCall(req).execute().use { r ->
            check(r.isSuccessful) { "HTTP ${r.code}" }
            val text = r.body?.source()?.let { s -> s.request(2_000_000L); s.buffer.readUtf8(minOf(s.buffer.size, 2_000_000L)) }.orEmpty()
            r.header("Content-Type").orEmpty() to text
        }
    }

    private fun webFetch(url: String): String {
        val (type, body) = get(url)
        return (if ("html" in type || body.trimStart().startsWith("<")) htmlToMd(body) else body).take(60_000)
    }

    private fun htmlToMd(h: String): String {
        var s = h.replace(Regex("(?is)<(script|style|noscript|svg|head)[^>]*>.*?</\\1>"), "")
        s = s.replace(Regex("(?is)<pre[^>]*>(.*?)</pre>"), "\n```\n$1\n```\n")
        for (n in 1..6) s = s.replace(Regex("(?is)<h$n[^>]*>(.*?)</h$n>"), "\n" + "#".repeat(n) + " $1\n")
        s = s.replace(Regex("(?is)<a [^>]*href=[\"']([^\"']*)[\"'][^>]*>(.*?)</a>"), "[$2]($1)")
        s = s.replace(Regex("(?i)<li[^>]*>"), "\n- ").replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</tr>"), "\n")
        s = s.replace(Regex("(?s)<[^>]+>"), "")
        s = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
        return s.replace(Regex("[ \\t]+\\n"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    /** Pencarian lewat halaman HTML DuckDuckGo (tanpa API key). Rapuh: jika gagal, pakai MCP pencarian. */
    private fun webSearch(q: String): String {
        val (_, html) = get("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(q, "UTF-8"))
        val links = Regex("(?is)<a[^>]*class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>").findAll(html).toList()
        val snips = Regex("(?is)class=\"result__snippet\"[^>]*>(.*?)</a>").findAll(html).map { it.groupValues[1] }.toList()
        if (links.isEmpty()) error("Hasil tidak terbaca; gunakan server MCP pencarian (Jina/Firecrawl).")
        fun clean(s: String) = s.replace(Regex("(?s)<[^>]+>"), "").replace("&amp;", "&").replace("&#x27;", "'").trim()
        return links.take(8).mapIndexed { n, m ->
            val raw = m.groupValues[1]; val real = Regex("uddg=([^&]+)").find(raw)?.groupValues?.get(1)?.let { URLDecoder.decode(it, "UTF-8") } ?: raw
            "${n + 1}. ${clean(m.groupValues[2])}\n   $real\n   ${clean(snips.getOrElse(n) { "" })}"
        }.joinToString("\n")
    }

    private val rules = listOf(
        Triple("TINGGI", "Kunci privat", Regex("-----BEGIN (RSA |EC |OPENSSH |)PRIVATE KEY-----")),
        Triple("TINGGI", "Kunci AWS", Regex("AKIA[0-9A-Z]{16}")),
        Triple("TINGGI", "Token/API key hardcoded", Regex("(?i)(api[_-]?key|secret|token|passw(or)?d)\\s*[:=]\\s*[\"'][A-Za-z0-9_\\-./+=]{16,}[\"']")),
        Triple("TINGGI", "Kunci provider (sk-/thk_/ghp_)", Regex("\\b(sk-[A-Za-z0-9]{20,}|thk_live_[A-Za-z0-9_]{20,}|ghp_[A-Za-z0-9]{30,})")),
        Triple("TINGGI", "TrustManager menerima semua sertifikat", Regex("checkServerTrusted\\([^)]*\\)\\s*\\{\\s*\\}|ALLOW_ALL_HOSTNAME_VERIFIER")),
        Triple("SEDANG", "Eksekusi perintah/dinamis", Regex("Runtime\\.getRuntime\\(\\)\\.exec|ProcessBuilder\\(|\\beval\\(")),
        Triple("SEDANG", "WebView JavaScript aktif", Regex("setJavaScriptEnabled\\(true\\)")),
        Triple("SEDANG", "Mode file dapat dibaca publik", Regex("MODE_WORLD_(READABLE|WRITEABLE)")),
        Triple("SEDANG", "Manifest: debuggable/allowBackup", Regex("android:(debuggable|allowBackup)=\"true\"")),
        Triple("RENDAH", "URL http:// tanpa enkripsi", Regex("\"http://(?!localhost|127\\.0\\.0\\.1|schemas\\.|www\\.w3\\.org)[^\"\\s]+\"")),
    )

    private fun audit(base: File): String {
        val out = ArrayList<String>(); val exts = setOf("kt", "java", "xml", "json", "js", "ts", "py", "gradle", "kts", "properties", "env", "yml", "yaml", "sh", "txt", "md")
        base.walkTopDown().onEnter { it.name !in skip }.filter { it.isFile && it.length() < 1_000_000 && (it.extension in exts || it.name.startsWith(".env")) }.forEach { f ->
            f.useLines { ls -> ls.forEachIndexed { n, l -> for ((sev, name, re) in rules) if (out.size < 100 && re.containsMatchIn(l)) out.add("[$sev] $name — ${f.relativeTo(base).path}:${n + 1}") } }
        }
        return if (out.isEmpty()) "Tidak ada temuan dari pola yang diperiksa." else "${out.size} temuan:\n" + out.joinToString("\n")
    }

    private fun archive(f: File, entry: String, filter: String): String = ZipFile(f).use { z ->
        if (entry.isEmpty()) {
            val l = z.entries().asSequence().filter { filter.isEmpty() || filter in it.name }.take(500).toList()
            "${l.size} entri:\n" + l.joinToString("\n") { "${it.name} (${it.size} B)" }
        } else {
            val e = z.getEntry(entry) ?: error("Entri tidak ada: $entry")
            val bytes = z.getInputStream(e).use { s -> val b = ByteArray(200_000); b.copyOf(s.read(b).coerceAtLeast(0)) }
            if (bytes.any { it.toInt() == 0 }) "Biner (${e.size} B). Pakai rea_manifest, rea_dex, atau rea_strings." else String(bytes, Charsets.UTF_8)
        }
    }
}
