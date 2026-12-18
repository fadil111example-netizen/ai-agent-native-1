package id.agent.app.tools

import id.agent.app.core.LlmTool
import id.agent.app.core.McpClientManager
import id.agent.app.core.Net
import id.agent.app.data.McpServerConfig
import id.agent.app.data.McpToolInfo
import id.agent.app.data.PrefsStore
import id.agent.app.rea.NativeReaEngine
import id.agent.app.rea.TermuxReaBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * Hasil satu eksekusi tool.
 *  - content  : teks yang dikirim balik ke model
 *  - isError  : true bila tool gagal / ditolak (model perlu tahu)
 *  - uiMeta   : data tambahan untuk UI (diff, daftar file diekstrak, dsb.)
 */
data class ToolOutcome(
    val content: String,
    val isError: Boolean = false,
    val uiMeta: JSONObject = JSONObject(),
    val durationMs: Long = 0,
    val ok: Boolean = true
)

/**
 * Eksekutor seluruh tool native Android (tanpa Node.js).
 * Dipanggil oleh AgentEngine; semua operasi berat berjalan di Dispatchers.IO.
 */
class AgentToolExecutor(
    private val prefs: PrefsStore,
    private val ws: WorkspaceRouter,
    private val rea: NativeReaEngine,
    private val mcp: McpClientManager,
    private val bridge: TermuxReaBridge
) {

    // -----------------------------------------------------------------------
    // Skema tool untuk model
    // -----------------------------------------------------------------------

    private fun schema(json: String): JSONObject = JSONObject(json)

    private fun tool(name: String, desc: String, params: String) = LlmTool(name, desc, schema(params))

    /** Seluruh definisi tool: bawaan + tool MCP aktif. */
    fun definitions(mcpTools: List<McpToolInfo>): List<LlmTool> {
        val list = mutableListOf(
            tool(
                "Read",
                "Membaca isi file teks/kode dengan nomor baris. Path relatif terhadap folder proyek.",
                """{"type":"object","properties":{"file_path":{"type":"string","description":"Path file relatif atau absolut."},"offset":{"type":"integer","description":"Baris awal (mulai 1)."},"limit":{"type":"integer","description":"Jumlah baris maksimum."}},"required":["file_path"]}"""
            ),
            tool(
                "Write",
                "Membuat file baru atau menimpa isi file dengan konten lengkap. Pakai append=true untuk menambah di akhir.",
                """{"type":"object","properties":{"file_path":{"type":"string"},"content":{"type":"string"},"append":{"type":"boolean","description":"Tambahkan ke akhir file alih-alih menimpa."}},"required":["file_path","content"]}"""
            ),
            tool(
                "Edit",
                "Mengganti bagian spesifik pada file. old_string harus sama persis dengan isi file dan unik (kecuali replace_all=true). Diff sebelum/sesudah ditampilkan otomatis di chat.",
                """{"type":"object","properties":{"file_path":{"type":"string"},"old_string":{"type":"string","description":"Teks lama yang akan diganti (harus sama persis)."},"new_string":{"type":"string","description":"Teks pengganti."},"replace_all":{"type":"boolean","description":"Ganti semua kemunculan."}},"required":["file_path","old_string","new_string"]}"""
            ),
            tool(
                "Grep",
                "Pencarian teks/regex cepat di seluruh file dalam folder proyek.",
                """{"type":"object","properties":{"pattern":{"type":"string","description":"Pola regex Java."},"path":{"type":"string","description":"Subfolder awal (opsional)."},"glob":{"type":"string","description":"Filter nama file, mis. *.kt atau *.json."},"max_results":{"type":"integer"}},"required":["pattern"]}"""
            ),
            tool(
                "Glob",
                "Mencari file berdasarkan pola nama/wildcard, mis. **/*.kt atau app/src/**/*.xml.",
                """{"type":"object","properties":{"pattern":{"type":"string"},"path":{"type":"string","description":"Folder awal (opsional)."}},"required":["pattern"]}"""
            ),
            tool(
                "ListDir",
                "Menampilkan isi sebuah folder di dalam proyek.",
                """{"type":"object","properties":{"path":{"type":"string","description":"Folder relatif; kosong = root proyek."},"limit":{"type":"integer"}}}"""
            ),
            tool(
                "Audit",
                "Memindai proyek untuk mendeteksi hardcoded API key/secret, kode berisiko, TODO/FIXME, dan file sensitif.",
                """{"type":"object","properties":{"path":{"type":"string","description":"Subfolder yang diaudit (opsional)."}}}"""
            ),
            tool(
                "Archive",
                "Membaca arsip .zip/.apk/.jar/.aar: list (isi), read (satu entri teks), extract (ekstrak ke folder), sqlite (inspeksi database di dalam arsip).",
                """{"type":"object","properties":{"action":{"type":"string","enum":["list","read","extract","sqlite"]},"path":{"type":"string","description":"Path arsip."},"entry":{"type":"string","description":"Nama entri untuk read/sqlite."},"prefix":{"type":"string","description":"Filter awalan entri."},"dest":{"type":"string","description":"Folder tujuan ekstraksi (relatif terhadap workspace)."}},"required":["action","path"]}"""
            ),
            tool(
                "Shell",
                "Menjalankan perintah shell Android (toybox sh) dengan output live. Bekerja di folder proyek.",
                """{"type":"object","properties":{"command":{"type":"string"},"cwd":{"type":"string","description":"Folder kerja relatif (opsional)."},"timeout_sec":{"type":"integer","description":"Batas waktu detik (maks 120)."}},"required":["command"]}"""
            ),
            tool(
                "WebSearch",
                "Mencari informasi terbaru di internet.",
                """{"type":"object","properties":{"query":{"type":"string"},"max_results":{"type":"integer"},"deep":{"type":"boolean","description":"Bila true, ikut ringkas isi halaman teratas."}},"required":["query"]}"""
            ),
            tool(
                "WebFetch",
                "Mengambil halaman web lalu mengubahnya menjadi Markdown yang bisa dibaca.",
                """{"type":"object","properties":{"url":{"type":"string"},"max_chars":{"type":"integer"}},"required":["url"]}"""
            ),
            tool(
                "Rea",
                "Reverse engineering native: struktur APK/arsip, manifest AXML, sertifikat, statistik DEX, cari kelas, dekompilasi method, ekstrak string/URL/secret, SQLite, HAR, laporan keamanan. Juga jembatan opsional REA Full di Termux.",
                """{"type":"object","properties":{"action":{"type":"string","enum":["overview","manifest","certs","dex_stats","classes","method","strings","sqlite","har","security","archive_list","archive_extract","termux_status","termux_tools","termux_call"]},"path":{"type":"string","description":"Path APK/ZIP/HAR/SQLite/arsip."},"query":{"type":"string"},"class_query":{"type":"string"},"method_query":{"type":"string"},"filter":{"type":"string"},"entry":{"type":"string"},"prefix":{"type":"string"},"dest":{"type":"string"},"tool":{"type":"string","description":"Nama tool REA Termux untuk termux_call."},"args":{"type":"object","description":"Argumen tool REA Termux."}},"required":["action"]}"""
            ),
            tool(
                "Mcp",
                "Mengelola dan memanggil server MCP: list (semua tool), search (cari tool), call (panggil tool), refresh (discovery ulang).",
                """{"type":"object","properties":{"action":{"type":"string","enum":["list","search","call","refresh"]},"server":{"type":"string","description":"Nama atau ID server MCP (untuk call/refresh)."},"tool":{"type":"string","description":"Nama tool MCP (boleh nama lengkap mcp__server__tool)."},"arguments":{"type":"object","description":"Argumen tool MCP."},"query":{"type":"string","description":"Kata kunci pencarian tool."}},"required":["action"]}"""
            )
        )
        // Tool MCP aktif didaftarkan langsung dengan nama qualified.
        mcpTools.forEach { t ->
            val s = runCatching { JSONObject(t.schema) }.getOrElse { JSONObject() }
            if (!s.has("type")) s.put("type", "object")
            if (!s.has("properties")) s.put("properties", JSONObject())
            val desc = buildString {
                append(t.description.ifBlank { t.title.ifBlank { t.name } }.take(600))
                append(" [MCP: ${t.serverName}]")
            }
            list += LlmTool(t.qualified, desc, s)
        }
        return list
    }

    // -----------------------------------------------------------------------
    // Eksekusi
    // -----------------------------------------------------------------------

    suspend fun execute(name: String, input: JSONObject, onOutput: (String) -> Unit = {}): ToolOutcome =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            try {
                when {
                    name.startsWith("mcp__") -> execMcpQualified(name, input, start)
                    else -> when (name) {
                        "Read" -> execRead(input, start)
                        "Write" -> execWrite(input, start)
                        "Edit" -> execEdit(input, start)
                        "Grep" -> execGrep(input, start)
                        "Glob" -> execGlob(input, start)
                        "ListDir" -> execListDir(input, start)
                        "Audit" -> execAudit(input, start)
                        "Archive" -> execArchive(input, start, onOutput)
                        "Shell" -> execShell(input, start, onOutput)
                        "WebSearch" -> execWebSearch(input, start)
                        "WebFetch" -> execWebFetch(input, start)
                        "Rea" -> execRea(input, start, onOutput)
                        "Mcp" -> execMcp(input, start)
                        else -> fail("Tool tidak dikenal: $name", start)
                    }
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                fail("Waktu eksekusi tool habis (timeout).", start)
            } catch (e: Exception) {
                fail(e.message ?: e.javaClass.simpleName, start)
            }
        }

    private fun ok(text: String, start: Long, meta: JSONObject = JSONObject()) =
        ToolOutcome(text, false, meta, System.currentTimeMillis() - start, true)

    private fun fail(message: String, start: Long, meta: JSONObject = JSONObject()) =
        ToolOutcome("GALAT: $message", true, meta, System.currentTimeMillis() - start, false)

    private fun truncate(text: String): String {
        val max = prefs.settings().maxToolOutput.coerceIn(1500, 40000)
        return if (text.length <= max) text else text.take(max) + "\n\n… (output dipotong: $max dari ${text.length} karakter)"
    }

    private fun failResult(res: FileOpResult, start: Long) = fail(res.message, start)

    // ---------------------------- Berkas -----------------------------------

    private fun execRead(input: JSONObject, start: Long): ToolOutcome {
        val path = input.req("file_path")
        val offset = input.optInt("offset", 1).coerceAtLeast(1)
        val limit = input.optInt("limit", 600).coerceIn(1, 2000)
        if (!ws.exists(path)) return fail("File tidak ditemukan: $path. Gunakan ListDir/Glob untuk melihat path yang tersedia.", start)
        val text = ws.read(path, offset, limit)
        return ok("Isi file $path (baris $offset…):\n$text", start)
    }

    private fun execWrite(input: JSONObject, start: Long): ToolOutcome {
        val path = input.req("file_path")
        val content = input.optString("content")
        val append = input.optBoolean("append", false)
        val res = ws.write(path, content, append)
        if (!res.ok) return fail(res.message, start)
        val meta = JSONObject()
            .put("type", "write").put("file", path).put("mode", if (append) "tambah" else "tulis")
            .put("bytes", content.toByteArray(Charsets.UTF_8).size).put("lines", content.count { it == '\n' } + 1)
            .put("preview", content.take(6000))
        return ok("${if (append) "Ditambahkan ke" else "Tersimpan"}: $path (${content.length} karakter).", start, meta)
    }

    private fun execEdit(input: JSONObject, start: Long): ToolOutcome {
        val path = input.req("file_path")
        val old = input.optString("old_string")
        val new = input.optString("new_string")
        if (old.isEmpty()) return fail("old_string tidak boleh kosong.", start)
        if (old == new) return fail("old_string dan new_string sama — tidak ada perubahan.", start)
        if (!ws.exists(path)) return fail("File tidak ditemukan: $path", start)
        val res = ws.replace(path, old, new, input.optBoolean("replace_all", false))
        if (!res.ok) return fail(res.message, start)
        val meta = JSONObject().put("type", "diff").put("file", path).put("old", old).put("new", new)
            .put("replaceAll", input.optBoolean("replace_all", false))
        return ok(res.message, start, meta)
    }

    private fun execGrep(input: JSONObject, start: Long): ToolOutcome {
        val pattern = input.req("pattern")
        val base = ws.sanitize(input.optString("path"))
        val glob = input.optString("glob").trim()
        val max = input.optInt("max_results", 80).coerceIn(1, 400)
        val regex = try { Pattern.compile(pattern, Pattern.CASE_INSENSITIVE) } catch (e: Exception) { return fail("Pola regex tidak valid: ${e.message}", start) }
        val globRe = if (glob.isBlank()) null else globToRegex(glob)
        val hits = mutableListOf<String>()
        var scanned = 0
        ws.walkFiles(base, maxFiles = 6000, maxFileBytes = 900 * 1024) { rel, _, isSaf ->
            if (hits.size >= max) return@walkFiles
            if (globRe != null && !globRe.matches(rel.substringAfterLast('/'))) return@walkFiles
            val fullRel = if (isSaf || base.isBlank()) rel else "$base/$rel"
            val text = runCatching {
                if (isSaf) {
                    val f = ws.materialize(fullRel, explicitSaf = true) ?: return@runCatching ""
                    if (f.length() > 900 * 1024) "" else f.readText()
                } else ws.readRaw(fullRel, explicitSaf = false)
            }.getOrNull() ?: return@walkFiles
            if (text.indexOf('\u0000') >= 0) return@walkFiles
            scanned++
            var lineNo = 0
            for (line in text.lineSequence()) {
                lineNo++
                if (regex.matcher(line).find()) {
                    hits += "$fullRel:$lineNo: ${line.trim().take(220)}"
                    if (hits.size >= max) break
                }
            }
        }
        if (hits.isEmpty()) return ok("Tidak ada yang cocok dengan pola \"$pattern\" (${scanned} file dipindai).", start)
        return ok("Ditemukan ${hits.size} kecocokan di ${scanned} file:\n\n" + hits.joinToString("\n"), start)
    }

    private fun execGlob(input: JSONObject, start: Long): ToolOutcome {
        val pattern = input.req("pattern")
        val base = ws.sanitize(input.optString("path"))
        val regex = globToRegex(pattern)
        val found = mutableListOf<String>()
        ws.walkFiles(base, maxFiles = 8000) { rel, size, isSaf ->
            val fullRel = if (isSaf || base.isBlank()) rel else "$base/$rel"
            if (found.size < 300 && (regex.matches(fullRel) || regex.matches(fullRel.substringAfterLast('/')))) {
                found += "$fullRel (${ArchiveReader.formatBytes(size)})"
            }
        }
        if (found.isEmpty()) return ok("Tidak ada file yang cocok dengan pola \"$pattern\" di ${base.ifBlank { "root proyek" }}.", start)
        return ok("Ditemukan ${found.size} file:\n" + found.joinToString("\n"), start)
    }

    private fun execListDir(input: JSONObject, start: Long): ToolOutcome {
        val path = ws.sanitize(input.optString("path"))
        val limit = input.optInt("limit", 300).coerceIn(1, 800)
        val entries = ws.listDir(path, limit = limit)
        if (entries.isEmpty()) return ok("Folder ${path.ifBlank { "(root)" }} kosong.", start)
        val sb = StringBuilder("Isi folder ${path.ifBlank { "(root proyek)" }} (${entries.size} entri):\n")
        entries.forEach { e ->
            sb.append(if (e.isDir) "📁 " else "📄 ").append(e.name)
            if (!e.isDir) sb.append("  [${ArchiveReader.formatBytes(e.size)}]")
            sb.append("\n")
        }
        return ok(sb.toString(), start)
    }

    // ---------------------------- Audit ------------------------------------

    private val secretPatterns: List<Pair<String, Regex>> = listOf(
        "AWS Access Key" to Regex("AKIA[0-9A-Z]{16}"),
        "Google API Key" to Regex("AIza[0-9A-Za-z_\\-]{35}"),
        "GitHub Token" to Regex("gh[pousr]_[A-Za-z0-9]{36,}"),
        "Stripe Secret" to Regex("sk_(live|test)_[0-9a-zA-Z]{20,}"),
        "OpenAI/OpenRouter Key" to Regex("sk-(or-v1-|proj-)?[A-Za-z0-9_\\-]{32,}"),
        "Slack Token" to Regex("xox[baprs]-[0-9A-Za-z\\-]{10,}"),
        "Private Key" to Regex("-----BEGIN (RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----"),
        "JWT" to Regex("eyJ[A-Za-z0-9_\\-]{10,}\\.[A-Za-z0-9_\\-]{10,}\\.[A-Za-z0-9_\\-]{6,}"),
        "Hardcoded Secret" to Regex("(?i)(api[_-]?key|secret[_-]?key|client[_-]?secret|access[_-]?token|auth[_-]?token|password)\\s*[:=]\\s*[\"'][^\"'\\s]{8,}[\"']")
    )
    private val riskyPatterns: List<Triple<String, Regex, String>> = listOf(
        Triple("Kriptografi lemah", Regex("(?i)(MessageDigest\\.getInstance\\(\\s*\"(MD5|SHA-1)\"|Cipher\\.getInstance\\(\\s*\"(DES|RC4|AES/ECB))"), "Gunakan SHA-256/AES-GCM."),
        Triple("WebView berisiko", Regex("(?i)setJavaScriptEnabled\\(\\s*true\\s*\\)|addJavascriptInterface\\("), "Pastikan hanya memuat konten tepercaya."),
        Triple("Keystore/TrustManager longgar", Regex("(?i)checkServerTrusted[^{]*\\{\\s*\\}|X509TrustManager\\s*\\(\\s*\\)\\s*\\{\\s*\\}"), "Verifikasi sertifikat dengan benar."),
        Triple("SQL mentah / rawQuery", Regex("(?i)(rawQuery|execSQL)\\s*\\([^)]*(\\+|format\\()"), "Gunakan parameter terikat (selectionArgs) untuk mencegah SQL injection."),
        Triple("Shell command injection", Regex("(?i)(Runtime\\.getRuntime\\(\\)\\.exec|ProcessBuilder)\\s*\\([^)]*(\\+|\\$\\{)"), "Hindari menyusun perintah dari input pengguna."),
        Triple("TLS dinonaktifkan", Regex("(?i)(TrustAll|ALLOW_ALL_HOSTNAME_VERIFIER|sslSocketFactory\\s*\\([^)]*trustAll|hostnameVerifier\\s*\\{[^}]*true)"), "Jangan mematikan verifikasi TLS."),
        Triple("Export aktif", Regex("(?i)android:exported\\s*=\\s*\"true\""), "Batasi komponen yang diekspor."),
        Triple("Cleartext HTTP", Regex("(?i)usesCleartextTraffic\\s*=\\s*\"true\"|http://(?!127\\.0\\.0\\.1|localhost|schemas\\.android\\.com|w3\\.org)"), "Gunakan HTTPS untuk endpoint produksi."),
        Triple("Secret di BuildConfig", Regex("(?i)buildConfigField\\([^)]*(KEY|SECRET|TOKEN|PASSWORD)[^)]*\"[^\"]{8,}\""), "Simpan rahasia di luar kode sumber.")
    )
    private val textExt = setOf(
        "kt", "kts", "java", "xml", "json", "js", "ts", "tsx", "jsx", "py", "md", "txt", "gradle", "properties",
        "yaml", "yml", "html", "htm", "css", "scss", "sh", "c", "h", "cpp", "cs", "go", "rs", "php", "rb", "swift", "dart", "sql", "toml", "ini", "cfg", "conf"
    )

    private fun execAudit(input: JSONObject, start: Long): ToolOutcome {
        val base = ws.sanitize(input.optString("path"))
        val secrets = mutableListOf<String>()
        val risky = mutableListOf<String>()
        val todos = mutableListOf<String>()
        val sensitive = mutableListOf<String>()
        var scanned = 0
        var totalBytes = 0L
        ws.walkFiles(base, maxFiles = 5000, maxFileBytes = 700 * 1024) { rel, size, isSaf ->
            val name = rel.substringAfterLast('/')
            val fullRel = if (isSaf || base.isBlank()) rel else "$base/$rel"
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext !in textExt && !name.startsWith(".env") && name != "Dockerfile") return@walkFiles
            if (name.startsWith(".env") && name != ".env.example") sensitive += fullRel
            if (ext == "jks" || ext == "keystore" || ext == "p12" || ext == "pem" || ext == "key") sensitive += fullRel
            val text = runCatching {
                if (isSaf) ws.materialize(fullRel, explicitSaf = true)?.takeIf { it.length() < 700 * 1024 }?.readText() ?: ""
                else ws.readRaw(fullRel, explicitSaf = false)
            }.getOrDefault("")
            if (text.isEmpty() || text.indexOf('\u0000') >= 0) return@walkFiles
            scanned++
            totalBytes += size
            var lineNo = 0
            for (line in text.lineSequence()) {
                lineNo++
                if (line.length > 2000) continue
                val trimmed = line.trim()
                for ((label, rx) in secretPatterns) {
                    if (rx.containsMatchIn(line) && !trimmed.startsWith("//") && !trimmed.startsWith("*")) {
                        val masked = trimmed.take(160).replace(Regex("([A-Za-z0-9_\\-]{6})[A-Za-z0-9_\\-]{6,}"), "$1••••")
                        secrets += "$fullRel:$lineNo [$label] $masked"
                    }
                }
                for ((label, rx, hint) in riskyPatterns) {
                    if (rx.containsMatchIn(line) && !trimmed.startsWith("//")) risky += "$fullRel:$lineNo [$label] ${trimmed.take(150)} — $hint"
                }
                if (Regex("\\b(TODO|FIXME|HACK|XXX)\\b").containsMatchIn(line)) todos += "$fullRel:$lineNo ${trimmed.take(140)}"
            }
        }
        val total = secrets.size + risky.size
        val sb = StringBuilder()
        sb.append("Laporan Audit Proyek — $scanned file dipindai (${ArchiveReader.formatBytes(totalBytes)})\n\n")
        sb.append("Ringkasan: ${secrets.size} kandidat secret, ${risky.size} pola berisiko, ${todos.size} catatan TODO/FIXME, ${sensitive.size} file sensitif.\n\n")
        sb.append("## 1. Kandidat Secret / Hardcoded Key (${secrets.size})\n")
        if (secrets.isEmpty()) sb.append("Tidak ada.\n") else secrets.take(80).forEach { sb.append("- $it\n") }
        sb.append("\n## 2. Pola Kode Berisiko (${risky.size})\n")
        if (risky.isEmpty()) sb.append("Tidak ada.\n") else risky.take(80).forEach { sb.append("- $it\n") }
        sb.append("\n## 3. File Sensitif (${sensitive.size})\n")
        if (sensitive.isEmpty()) sb.append("Tidak ada.\n") else sensitive.take(40).forEach { sb.append("- $it\n") }
        sb.append("\n## 4. TODO / FIXME (${todos.size})\n")
        if (todos.isEmpty()) sb.append("Tidak ada.\n") else todos.take(40).forEach { sb.append("- $it\n") }
        val meta = JSONObject().put("type", "audit").put("files", scanned).put("secrets", secrets.size).put("risky", risky.size).put("todos", todos.size)
        return ok(truncate(sb.toString()), start, meta)
    }

    // ---------------------------- Archive ----------------------------------

    private suspend fun execArchive(input: JSONObject, start: Long, onOutput: (String) -> Unit): ToolOutcome {
        val action = input.req("action").lowercase()
        val path = input.req("path")
        val file = ws.materialize(path) ?: return fail("Arsip tidak ditemukan atau bukan file: $path", start)
        return when (action) {
            "list" -> {
                val infos = ArchiveReader.list(file, limit = 500, prefix = input.optString("prefix"))
                val total = runCatching { ArchiveReader.totalEntries(file) }.getOrDefault(infos.size)
                val sb = StringBuilder("Isi ${file.name} (total $total entri, menampilkan ${infos.size}):\n")
                infos.forEach { e ->
                    sb.append(if (e.isDirectory) "📁 " else "📄 ").append(e.name)
                    if (!e.isDirectory) sb.append("  [${ArchiveReader.formatBytes(e.size)}]")
                    sb.append("\n")
                }
                ok(truncate(sb.toString()), start, JSONObject().put("type", "archive_list").put("file", path).put("entries", total))
            }
            "read" -> {
                val entry = input.optString("entry")
                if (entry.isBlank()) return fail("Sertakan parameter entry untuk action read.", start)
                val bytes = ArchiveReader.readEntry(file, entry, maxBytes = 1_500_000)
                val binary = bytes.any { it == 0.toByte() }
                if (binary) ok("Entri $entry adalah data biner (${ArchiveReader.formatBytes(bytes.size.toLong())}). Gunakan action extract lalu Rea untuk menganalisisnya.", start, JSONObject().put("type", "archive_read").put("binary", true))
                else ok("Isi entri $entry:\n\n" + String(bytes, Charsets.UTF_8), start, JSONObject().put("type", "archive_read").put("binary", false))
            }
            "extract" -> {
                val destRel = ws.sanitize(input.optString("dest")).ifBlank { "extracted_${file.nameWithoutExtension}" }
                val destDir = File(ws.root(), destRel)
                onOutput("Mengekstrak ${file.name} ke $destRel…")
                val report = ArchiveReader.extract(file, destDir, prefix = input.optString("prefix")) { onOutput(it) }
                if (!report.ok) return fail(report.message, start)
                val meta = JSONObject().put("type", "extract").put("dest", destRel).put("files", report.extractedFiles)
                    .put("bytes", report.extractedBytes).put("skipped", report.skipped).put("absolute", report.destination)
                ok("${report.message} Lokasi: $destRel (absolut: ${report.destination})", start, meta)
            }
            "sqlite" -> {
                val text = rea.sqliteFromApk(file, input.optString("entry").takeIf { it.isNotBlank() })
                ok(truncate(text), start, JSONObject().put("type", "sqlite").put("file", path))
            }
            else -> fail("Action Archive tidak dikenal: $action (pakai list/read/extract/sqlite).", start)
        }
    }

    // ---------------------------- Shell ------------------------------------

    private fun execShell(input: JSONObject, start: Long, onOutput: (String) -> Unit): ToolOutcome {
        val command = input.req("command")
        val timeoutSec = input.optInt("timeout_sec", 45).coerceIn(3, 120)
        val cwdRel = ws.sanitize(input.optString("cwd"))
        val workDir = if (cwdRel.isBlank()) ws.root() else File(ws.root(), cwdRel)
        if (!workDir.exists()) return fail("Folder kerja tidak ditemukan: $cwdRel", start)
        val proc = ProcessBuilder("sh", "-c", command)
            .directory(workDir)
            .redirectErrorStream(true)
            .apply {
                environment()["HOME"] = ws.sandbox.absolutePath
                environment()["TMPDIR"] = ws.workDir.absolutePath
            }
            .start()
        val output = StringBuilder()
        val reader = Thread {
            runCatching {
                proc.inputStream.bufferedReader().use { br ->
                    val buf = CharArray(1024)
                    while (true) {
                        val n = br.read(buf)
                        if (n < 0) break
                        val piece = String(buf, 0, n)
                        synchronized(output) { output.append(piece) }
                        onOutput(piece)
                    }
                }
            }
        }.apply { isDaemon = true; name = "shell-reader"; start() }
        val finished = proc.waitFor(timeoutSec.toLong(), TimeUnit.SECONDS)
        if (!finished) {
            runCatching { proc.destroyForcibly() }
            reader.join(1200)
            val partial = synchronized(output) { output.toString() }
            val meta = JSONObject().put("type", "shell").put("command", command).put("cwd", cwdRel).put("exit", -1).put("timeout", true)
            return ToolOutcome("GALAT: Perintah melebihi batas waktu ${timeoutSec}s dan dihentikan.\n\nOutput sejauh ini:\n" + truncate(partial), true, meta, System.currentTimeMillis() - start, false)
        }
        reader.join(2000)
        val code = proc.exitValue()
        val out = synchronized(output) { output.toString() }
        val meta = JSONObject().put("type", "shell").put("command", command).put("cwd", cwdRel.ifBlank { "." }).put("exit", code).put("timeout", false)
        val body = if (out.isBlank()) "(tidak ada output)" else truncate(out.trimEnd())
        return if (code == 0) ok("Perintah selesai (exit 0) di ${cwdRel.ifBlank { "root proyek" }}:\n$body", start, meta)
        else ToolOutcome("Perintah selesai dengan kode keluar $code:\n$body", true, meta, System.currentTimeMillis() - start, false)
    }

    // ---------------------------- Web --------------------------------------

    private fun execWebSearch(input: JSONObject, start: Long): ToolOutcome {
        val query = input.req("query")
        val max = input.optInt("max_results", 6).coerceIn(1, 10)
        val res = WebTools.search(query, max, input.optBoolean("deep", false))
        return if (res.ok) ok(res.text, start, JSONObject().put("type", "websearch").put("query", query).put("results", res.results.size))
        else fail(res.text, start)
    }

    private fun execWebFetch(input: JSONObject, start: Long): ToolOutcome {
        val url = input.req("url")
        val max = input.optInt("max_chars", 14000).coerceIn(1000, 40000)
        val res = WebTools.fetchPage(url, max)
        if (!res.ok) return fail("Gagal mengambil $url — ${res.message}", start)
        val head = "Judul: ${res.title.ifBlank { "(tanpa judul)" }}\nURL akhir: ${res.url}\nStatus: ${res.status}\n\n"
        return ok(head + res.markdown, start, JSONObject().put("type", "webfetch").put("url", res.url).put("title", res.title))
    }

    // ---------------------------- REA --------------------------------------

    private suspend fun execRea(input: JSONObject, start: Long, onOutput: (String) -> Unit): ToolOutcome {
        val action = input.req("action").lowercase()
        val path = input.optString("path")
        val termuxReady = prefs.settings().reaAutoUse

        if (action.startsWith("termux_")) {
            if (!termuxReady) return fail("Penggunaan REA Termux oleh AI sedang dimatikan. Aktifkan switch \"Izinkan AI memakai REA Termux\" di layar REA Lab. (REA Built-in tetap bisa dipakai.)", start)
            return when (action) {
                "termux_status" -> {
                    val st = bridge.test()
                    if (st.ok) ok(st.message, start, JSONObject().put("type", "rea").put("action", action))
                    else fail(st.message, start)
                }
                "termux_tools" -> {
                    val q = input.optString("query")
                    var cached = bridge.cached()
                    if (cached.isEmpty()) {
                        onOutput("Menghubungkan ke REA Termux…")
                        val d = bridge.discoverTools()
                        if (!d.ok) return fail(d.message, start)
                        cached = d.tools
                    }
                    val hits = bridge.searchTools(q, 40)
                    val sb = StringBuilder("Tool REA Termux untuk \"${q.ifBlank { "*" }}\" (${hits.size} dari ${cached.size}):\n")
                    hits.forEach { t -> sb.append("- ${t.name}: ${t.description.replace(Regex("\\s+"), " ").take(180)}\n") }
                    if (hits.isEmpty()) sb.append("Tidak ada tool yang cocok. Coba kata kunci lain (bahasa Inggris lebih akurat).\n")
                    ok(truncate(sb.toString()), start, JSONObject().put("type", "rea").put("action", action))
                }
                "termux_call" -> {
                    val tool = input.req("tool")
                    val args = input.optJSONObject("args") ?: JSONObject()
                    onOutput("Memanggil tool REA: $tool…")
                    val res = bridge.call(tool, args)
                    if (res.ok) ok(truncate(res.text), start, JSONObject().put("type", "rea").put("action", action).put("tool", tool))
                    else fail(res.text, start)
                }
                else -> fail("Action REA tidak dikenal: $action", start)
            }
        }

        val file = if (path.isBlank()) null else ws.materialize(path)
        return try {
            when (action) {
                "overview", "security" -> {
                    if (file == null) return fail("Sertakan parameter path ke file APK/ZIP di workspace.", start)
                    onOutput("Menganalisis ${file.name}…")
                    val o = rea.overview(file.absolutePath)
                    if (!o.ok) return fail(o.message, start)
                    val text = if (action == "security") rea.securityReport(o) else rea.renderOverview(o)
                    ok(truncate(text), start, JSONObject().put("type", "rea").put("action", action).put("file", path))
                }
                "manifest" -> {
                    if (file == null) return fail("Sertakan parameter path ke file APK.", start)
                    ok(truncate(rea.manifestFrom(file)), start, JSONObject().put("type", "rea").put("action", action).put("file", path))
                }
                "certs" -> {
                    if (file == null) return fail("Sertakan parameter path ke file APK.", start)
                    ok(truncate(rea.renderCerts(rea.certificates(file))), start, JSONObject().put("type", "rea").put("action", action).put("file", path))
                }
                "dex_stats" -> {
                    if (file == null) return fail("Sertakan parameter path ke file APK.", start)
                    ok(truncate(rea.dexStats(file.absolutePath)), start, JSONObject().put("type", "rea").put("action", action).put("file", path))
                }
                "classes" -> {
                    if (file == null) return fail("Sertakan parameter path ke file APK.", start)
                    val query = input.optString("query").ifBlank { input.optString("class_query") }
                    val res = rea.findClasses(file.absolutePath, query, 120)
                    if (!res.ok) return fail(res.message, start)
                    val sb = StringBuilder("${res.message}\n")
                    res.classes.forEach { (dex, c) ->
                        sb.append("- ${c.javaName}  ($dex)")
                        if (c.methods.isNotEmpty()) sb.append("  [${c.methods.size} method]")
                        sb.append("\n")
                    }
                    ok(truncate(sb.toString()), start, JSONObject().put("type", "rea").put("action", action).put("file", path))
                }
                "method" -> {
                    if (file == null) return fail("Sertakan parameter path ke file APK.", start)
                    val cq = input.optString("class_query").ifBlank { input.optString("query") }
                    if (cq.isBlank()) return fail("Sertakan class_query (nama kelas/paket).", start)
                    ok(truncate(rea.decompileMethod(file.absolutePath, cq, input.optString("method_query"))), start, JSONObject().put("type", "rea").put("action", action).put("file", path))
                }
                "strings" -> {
                    if (file == null) return fail("Sertakan parameter path ke file APK.", start)
                    ok(truncate(rea.extractStrings(file.absolutePath, input.optString("filter"), 300, onOutput)), start, JSONObject().put("type", "rea").put("action", action).put("file", path))
                }
                "sqlite" -> {
                    if (file == null) return fail("Sertakan parameter path ke file .db/.sqlite atau APK.", start)
                    val text = if (SqliteInspector.isSqlite(file)) rea.inspectSqlite(file) else rea.sqliteFromApk(file, input.optString("entry").takeIf { it.isNotBlank() })
                    ok(truncate(text), start, JSONObject().put("type", "rea").put("action", action).put("file", path))
                }
                "har" -> {
                    if (file == null) return fail("Sertakan parameter path ke file .har.", start)
                    ok(truncate(rea.analyzeHar(file)), start, JSONObject().put("type", "rea").put("action", action).put("file", path))
                }
                "archive_list" -> {
                    if (file == null) return fail("Sertakan parameter path ke arsip.", start)
                    ok(truncate(rea.listArchive(file.absolutePath, 600)), start, JSONObject().put("type", "rea").put("action", action).put("file", path))
                }
                "archive_extract" -> {
                    if (file == null) return fail("Sertakan parameter path ke arsip.", start)
                    val destRel = ws.sanitize(input.optString("dest")).ifBlank { "extracted_${file.nameWithoutExtension}" }
                    val report = ArchiveReader.extract(file, File(ws.root(), destRel), prefix = input.optString("prefix")) { onOutput(it) }
                    if (!report.ok) return fail(report.message, start)
                    val meta = JSONObject().put("type", "extract").put("dest", destRel).put("files", report.extractedFiles)
                        .put("bytes", report.extractedBytes).put("skipped", report.skipped).put("absolute", report.destination)
                    ok("${report.message} Lokasi: $destRel", start, meta)
                }
                else -> fail("Action REA tidak dikenal: $action", start)
            }
        } catch (e: Exception) {
            fail("REA gagal: ${e.message ?: e.javaClass.simpleName}", start)
        }
    }

    // ---------------------------- MCP --------------------------------------

    private suspend fun execMcp(input: JSONObject, start: Long): ToolOutcome {
        val action = input.req("action").lowercase()
        val servers = prefs.mcpServers()
        return when (action) {
            "list" -> {
                val tools = prefs.allMcpTools()
                if (tools.isEmpty()) return ok("Belum ada tool MCP aktif. Tambahkan server di menu MCP Server lalu jalankan Tes & Ambil Tools.", start)
                val sb = StringBuilder("Tool MCP aktif (${tools.size}):\n")
                tools.forEach { t -> sb.append("- ${t.qualified} — ${t.description.replace(Regex("\\s+"), " ").take(140)}\n") }
                ok(truncate(sb.toString()), start)
            }
            "search" -> {
                val q = input.optString("query").trim().lowercase()
                if (q.isBlank()) return fail("Sertakan query pencarian.", start)
                val hits = prefs.allMcpTools().filter { it.name.lowercase().contains(q) || it.title.lowercase().contains(q) || it.description.lowercase().contains(q) }
                val sb = StringBuilder("Hasil pencarian tool MCP \"$q\" (${hits.size}):\n")
                if (hits.isEmpty()) sb.append("Tidak ada. Gunakan Mcp action=list untuk melihat semua tool.\n")
                else hits.take(30).forEach { t -> sb.append("- ${t.qualified}${if (t.description.isNotBlank()) " — " + t.description.replace(Regex("\\s+"), " ").take(160) else ""}\n") }
                ok(sb.toString(), start)
            }
            "refresh" -> {
                val target = input.optString("server").trim()
                val list = servers.filter { it.enabled && (target.isBlank() || it.name.equals(target, true) || it.id == target) }
                if (list.isEmpty()) return fail("Server MCP tidak ditemukan: ${target.ifBlank { "(kosong)" }}", start)
                val sb = StringBuilder()
                for (s in list) {
                    val d = mcp.discover(s)
                    if (d.ok) prefs.saveMcpTools(s.id, d.tools)
                    sb.append("- ${s.name}: ${if (d.ok) "${d.tools.size} tool (${d.latencyMs} ms)" else d.message}\n")
                }
                ok(sb.toString(), start)
            }
            "call" -> {
                val serverRef = input.req("server")
                val toolName = input.req("tool")
                val args = input.optJSONObject("arguments") ?: JSONObject()
                val info = prefs.allMcpTools().firstOrNull {
                    it.qualified.equals(toolName, true) || (it.serverName.equals(serverRef, true) || it.serverId == serverRef) && it.name == toolName
                }
                val server = servers.firstOrNull { it.id == (info?.serverId ?: serverRef) || it.name.equals(serverRef, true) }
                    ?: return fail("Server MCP '$serverRef' tidak ditemukan atau tidak aktif.", start)
                val realName = info?.name ?: toolName
                val res = mcp.callTool(server, realName, args)
                if (res.ok) ok(truncate(res.text), start, JSONObject().put("type", "mcp").put("server", server.name).put("tool", realName))
                else fail(res.text, start)
            }
            else -> fail("Action Mcp tidak dikenal: $action (pakai list/search/call/refresh).", start)
        }
    }

    /** Memanggil tool MCP lewat nama qualified mcp__server__tool. */
    private suspend fun execMcpQualified(qualified: String, input: JSONObject, start: Long): ToolOutcome {
        val info = prefs.allMcpTools().firstOrNull { it.qualified == qualified }
            ?: return fail("Tool MCP $qualified tidak ditemukan. Mungkin server dinonaktifkan — cek menu MCP Server.", start)
        val server = prefs.mcpServers().firstOrNull { it.id == info.serverId && it.enabled }
            ?: return fail("Server MCP untuk $qualified tidak aktif.", start)
        val res = mcp.callTool(server, info.name, input)
        return if (res.ok) ok(truncate(res.text), start, JSONObject().put("type", "mcp").put("server", server.name).put("tool", info.name))
        else fail(res.text, start)
    }

    // ---------------------------- Utilitas ---------------------------------

    private fun JSONObject.req(key: String): String {
        val v = optString(key).trim()
        if (v.isEmpty()) error("Parameter '$key' wajib diisi.")
        return v
    }

    private fun globToRegex(glob: String): Regex {
        val sb = StringBuilder("^")
        var i = 0
        val g = glob.replace('\\', '/')
        while (i < g.length) {
            val c = g[i]
            when {
                c == '*' && i + 1 < g.length && g[i + 1] == '*' -> {
                    if (i + 2 < g.length && g[i + 2] == '/') { sb.append("(?:.*/)?"); i += 3 } else { sb.append(".*"); i += 2 }
                }
                c == '*' -> { sb.append("[^/]*"); i++ }
                c == '?' -> { sb.append("[^/]"); i++ }
                c == '{' -> {
                    val end = g.indexOf('}', i)
                    if (end > i) {
                        sb.append("(?:").append(g.substring(i + 1, end).split(',').joinToString("|") { Regex.escape(it) }).append(")")
                        i = end + 1
                    } else { sb.append("\\{"); i++ }
                }
                else -> { sb.append(Regex.escape(c.toString())); i++ }
            }
        }
        sb.append("$")
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }
}
