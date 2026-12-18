package id.agent.app.tools

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import id.agent.app.data.AgentSettings
import id.agent.app.data.PrefsStore
import java.io.File
import java.io.IOException

/** Satu entri jawaban operasi berkas. */
data class FileOpResult(val ok: Boolean, val message: String, val path: String = "")

/**
 * Router ruang kerja proyek.
 *
 * Mendukung dua jenis lokasi:
 *  - Folder Storage Access Framework (tree URI) yang dipilih pengguna lewat pemilih folder Android.
 *  - Path langsung di penyimpanan HP / SD Card (mis. /storage/emulated/0/Proyek atau /storage/XXXX-XXXX/).
 *
 * Semua path yang dipakai AI relatif terhadap folder proyek. Jika belum ada folder proyek,
 * "folder kerja" adalah direktori sandbox aplikasi: filesDir/workspace.
 */
class WorkspaceRouter(private val ctx: Context, private val prefs: PrefsStore) {

    private val app = ctx.applicationContext

    /** Folder kerja internal aplikasi (selalu bisa ditulis tanpa izin). */
    val sandbox: File get() = File(app.filesDir, "workspace").apply { mkdirs() }

    /** Folder sementara untuk lampiran, ekstraksi, hasil REA, dsb. */
    val workDir: File get() = File(app.filesDir, "work").apply { mkdirs() }

    // -----------------------------------------------------------------------
    // Konfigurasi root
    // -----------------------------------------------------------------------

    private fun settings(): AgentSettings = prefs.settings()

    private fun treeUri(): Uri? = settings().workspaceUri.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }

    private fun directRoot(): File? = settings().workspacePath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() && it.isDirectory }

    fun hasSaf(): Boolean = treeUri() != null

    fun hasPath(): Boolean = directRoot() != null

    /** Apakah ruang kerja nyata sudah dipilih (SAF atau path)? */
    fun isConfigured(): Boolean = hasSaf() || hasPath()

    fun describe(): String = when {
        hasSaf() && hasPath() -> "SAF (${treeUri()}) + path ${directRoot()!!.absolutePath}"
        hasSaf() -> "SAF: ${treeUri()}"
        hasPath() -> "Folder HP: ${directRoot()!!.absolutePath}"
        else -> "Belum diatur — memakai sandbox aplikasi"
    }

    fun root(): File = directRoot() ?: sandbox

    fun setSaf(uri: Uri) = prefs.saveSettings(prefs.settings().copy(workspaceUri = uri.toString(), workspacePath = ""))

    fun setPath(path: String) {
        val f = File(path.trim())
        require(f.exists() && f.isDirectory) { "Folder tidak ditemukan: $path" }
        prefs.saveSettings(prefs.settings().copy(workspacePath = f.absolutePath, workspaceUri = ""))
    }

    fun clearRoot() = prefs.saveSettings(prefs.settings().copy(workspaceUri = "", workspacePath = ""))

    // -----------------------------------------------------------------------
    // Resolusi path
    // -----------------------------------------------------------------------

    /** Membersihkan path relatif agar tidak bisa keluar dari root proyek. */
    fun sanitize(rel: String): String {
        val parts = rel.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        val stack = ArrayDeque<String>()
        for (p in parts) {
            if (p == "..") { if (stack.isNotEmpty()) stack.removeLast() } else stack.addLast(p)
        }
        return stack.joinToString("/")
    }

    private fun isAbsolute(p: String) = p.startsWith("/") || p.startsWith("file://")

    private fun absoluteFile(path: String): File = File(path.removePrefix("file://"))

    private fun treeRootDoc(): DocumentFile? {
        val uri = treeUri() ?: return null
        return DocumentFile.fromTreeUri(app, uri)
    }

    /** Mencari DocumentFile berdasarkan path relatif (atau absolut di dalam tree). */
    private fun findDoc(rel: String): DocumentFile? {
        val root = treeRootDoc() ?: return null
        val clean = sanitize(rel)
        if (clean.isEmpty()) return root
        var cur = root
        for (seg in clean.split('/')) {
            cur = cur.findFile(seg) ?: return null
        }
        return cur
    }

    private fun findDocByAbs(abs: String): DocumentFile? {
        // Coba cocokkan dengan document ID tree (primary:Folder/Sub).
        val uri = treeUri() ?: return null
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        val rel = when {
            abs == treeId -> ""
            abs.startsWith("$treeId/") -> abs.removePrefix("$treeId/")
            else -> return null
        }
        return findDoc(rel)
    }

    /** Menentukan apakah sebuah path harus ditangani via SAF. */
    private fun useSaf(path: String, explicitSaf: Boolean? = null): Boolean {
        if (explicitSaf == true) return true
        if (explicitSaf == false) return false
        val root = directRoot()
        if (root != null && !hasSaf()) return false
        if (!hasSaf()) return false
        if (!isAbsolute(path)) return true
        // Path absolut hanya lewat SAF bila berada di dalam tree.
        val treeId = treeUri()?.let { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() } ?: return false
        val f = absoluteFile(path)
        val treePath = treeId.substringAfter(':', "")
        return treePath.isNotEmpty() && (f.path == treePath || f.path.startsWith("$treePath/"))
    }

    // -----------------------------------------------------------------------
    // Baca
    // -----------------------------------------------------------------------

    fun exists(path: String, explicitSaf: Boolean? = null): Boolean {
        if (useSaf(path, explicitSaf)) return findDoc(resolveSafPath(path))?.exists() == true
        val f = if (isAbsolute(path)) absoluteFile(path) else File(root(), path)
        return f.exists()
    }

    private fun resolveSafPath(path: String): String {
        if (!isAbsolute(path)) return path
        val abs = absoluteFile(path).path
        val treeId = treeUri()?.let { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() } ?: ""
        val treePath = treeId.substringAfter(':', "")
        return if (abs == treePath) "" else abs.removePrefix("$treePath/")
    }

    /**
     * Membaca file sebagai teks dengan nomor baris opsional.
     * @param explicitSaf paksa mode SAF (true) / filesystem (false); null = otomatis.
     */
    fun read(path: String, offset: Int = 1, limit: Int = 2000, explicitSaf: Boolean? = null): String {
        val safeLimit = limit.coerceIn(1, 5000)
        if (useSaf(path, explicitSaf)) {
            val safPath = resolveSafPath(path)
            val doc = findDoc(safPath) ?: throw IOException("File tidak ditemukan di folder proyek (SAF): $path")
            require(!doc.isDirectory) { "$path adalah folder, bukan file." }
            val text = app.contentResolver.openInputStream(doc.uri)?.use { it.bufferedReader().readText() }
                ?: throw IOException("Tidak bisa membuka $path")
            return numberLines(text, offset, safeLimit)
        }
        val f = if (isAbsolute(path)) absoluteFile(path) else File(root(), sanitize(path))
        if (!f.exists()) throw IOException("File tidak ditemukan: ${f.path}")
        require(!f.isDirectory) { "$path adalah folder, bukan file." }
        val text = readTextSmart(f)
        return numberLines(text, offset, safeLimit)
    }

    /** Membaca file sebagai byte (dipakai untuk gambar/lampiran). */
    fun readBytes(path: String, explicitSaf: Boolean? = null): ByteArray {
        if (useSaf(path, explicitSaf)) {
            val doc = findDoc(resolveSafPath(path)) ?: throw IOException("File tidak ditemukan: $path")
            return app.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() } ?: throw IOException("Tidak bisa membaca $path")
        }
        val f = if (isAbsolute(path)) absoluteFile(path) else File(root(), sanitize(path))
        return f.readBytes()
    }

    private fun readTextSmart(f: File): String {
        val bytes = f.inputStream().use { input ->
            val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(32 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf); if (n < 0) break
                total += n
                if (total > 2_000_000) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        if (bytes.any { it == 0.toByte() }) {
            return "[Berkas biner ${f.name} — ${bytes.size} byte; tidak ditampilkan sebagai teks. Gunakan tool Archive atau Rea.]"
        }
        return String(bytes, Charsets.UTF_8)
    }

    private fun numberLines(text: String, offset: Int, limit: Int): String {
        val lines = text.split('\n')
        if (offset > lines.size) return "(File hanya memiliki ${lines.size} baris)"
        val from = (offset - 1).coerceAtLeast(0)
        val to = (from + limit).coerceAtMost(lines.size)
        val sb = StringBuilder()
        for (i in from until to) sb.append(i + 1).append("→").append(lines[i].trimEnd('\r')).append('\n')
        if (to < lines.size) sb.append("\n… masih ada ${lines.size - to} baris lagi (pakai offset=${to + 1}).")
        return sb.toString()
    }

    /** Membaca mentah tanpa nomor baris. */
    fun readRaw(path: String, explicitSaf: Boolean? = null): String {
        if (useSaf(path, explicitSaf)) {
            val doc = findDoc(resolveSafPath(path)) ?: throw IOException("File tidak ditemukan: $path")
            return app.contentResolver.openInputStream(doc.uri)?.bufferedReader()?.use { it.readText() } ?: ""
        }
        val f = if (isAbsolute(path)) absoluteFile(path) else File(root(), sanitize(path))
        return readTextSmart(f)
    }

    // -----------------------------------------------------------------------
    // Tulis & Edit
    // -----------------------------------------------------------------------

    private fun parentRel(rel: String): String = rel.substringBeforeLast('/', "")

    private fun createSafFile(rel: String): DocumentFile? {
        val clean = sanitize(rel)
        val root = treeRootDoc() ?: return null
        val dirRel = parentRel(clean)
        val fileName = clean.substringAfterLast('/')
        var dir = root
        if (dirRel.isNotEmpty()) {
            for (seg in dirRel.split('/')) {
                dir = dir.findFile(seg) ?: dir.createDirectory(seg) ?: return null
            }
        }
        return dir.findFile(fileName) ?: dir.createFile("application/octet-stream", fileName)
    }

    fun write(path: String, content: String, append: Boolean = false, explicitSaf: Boolean? = null): FileOpResult {
        val clean = path
        if (useSaf(path, explicitSaf)) {
            val doc = createSafFile(clean) ?: return FileOpResult(false, "Gagal membuat file di folder SAF: $path")
            val mode = if (append) "wa" else "wt"
            app.contentResolver.openOutputStream(doc.uri, mode)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                ?: return FileOpResult(false, "Tidak bisa menulis ke $path")
            return FileOpResult(true, "Tersimpan: ${doc.name} (${content.length} karakter)", doc.uri.toString())
        }
        val f = if (isAbsolute(path)) absoluteFile(path) else File(root(), sanitize(path))
        f.parentFile?.mkdirs()
        if (append) f.appendText(content) else f.writeText(content)
        return FileOpResult(true, "Tersimpan: ${f.name} (${content.length} karakter)", f.absolutePath)
    }

    /** Mengganti string spesifik di file. Mengembalikan pesan sukses/gagal. */
    fun replace(path: String, oldString: String, newString: String, replaceAll: Boolean = false, explicitSaf: Boolean? = null): FileOpResult {
        require(oldString.isNotEmpty()) { "old_string tidak boleh kosong." }
        val current = readRaw(path, explicitSaf)
        val normalized = current.replace("\r\n", "\n")
        val target = oldString.replace("\r\n", "\n")
        val replacement = newString.replace("\r\n", "\n")
        val count = Regex(Regex.escape(target)).findAll(normalized).count()
        if (count == 0) return FileOpResult(false, "Teks lama tidak ditemukan di $path. Baca ulang file dan pastikan teks sama persis.")
        if (count > 1 && !replaceAll) return FileOpResult(false, "Teks lama ditemukan $count kali di $path. Perjelas konteks atau pakai replace_all=true.")
        val updated = if (replaceAll) normalized.replace(target, replacement) else normalized.replaceFirst(target, replacement)
        val res = write(path, updated, explicitSaf = explicitSaf)
        return if (res.ok) FileOpResult(true, "Berhasil mengedit $path (${if (replaceAll) count else 1} penggantian).", res.path) else res
    }

    fun delete(path: String, explicitSaf: Boolean? = null): FileOpResult {
        if (useSaf(path, explicitSaf)) {
            val doc = findDoc(resolveSafPath(path)) ?: return FileOpResult(false, "Tidak ditemukan: $path")
            return if (doc.delete()) FileOpResult(true, "Dihapus: $path") else FileOpResult(false, "Gagal menghapus: $path")
        }
        val f = if (isAbsolute(path)) absoluteFile(path) else File(root(), sanitize(path))
        return if (f.exists() && f.delete()) FileOpResult(true, "Dihapus: $path") else FileOpResult(false, "Gagal menghapus: $path")
    }

    // -----------------------------------------------------------------------
    // Daftar isi folder
    // -----------------------------------------------------------------------

    data class Entry(val name: String, val relPath: String, val isDir: Boolean, val size: Long)

    /** Daftar isi folder (relatif terhadap root proyek). */
    fun listDir(rel: String = "", explicitSaf: Boolean? = null, limit: Int = 500): List<Entry> {
        val out = mutableListOf<Entry>()
        if (useSaf(rel, explicitSaf)) {
            val doc = findDoc(resolveSafPath(rel)) ?: throw IOException("Folder tidak ditemukan: $rel")
            for (c in doc.listFiles()) {
                val name = c.name ?: continue
                val childRel = if (rel.isBlank()) name else rel.trimEnd('/') + "/" + name
                out += Entry(name, childRel, c.isDirectory, c.length())
            }
        } else {
            val dir = if (isAbsolute(rel)) absoluteFile(rel) else File(root(), sanitize(rel))
            if (!dir.exists()) throw IOException("Folder tidak ditemukan: ${dir.path}")
            if (!dir.isDirectory) throw IOException("${dir.path} bukan folder.")
            dir.listFiles()?.forEach { f ->
                val childRel = if (rel.isBlank()) f.name else rel.trimEnd('/') + "/" + f.name
                out += Entry(f.name, childRel, f.isDirectory, if (f.isFile) f.length() else 0L)
            }
        }
        return out.sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() })).take(limit)
    }

    /**
     * Menelusuri seluruh file di root proyek (rekursif). Melewati folder berat seperti
     * .git, node_modules, build, .gradle. Melewati file lebih besar dari maxFileBytes.
     */
    fun walkFiles(
        startRel: String = "",
        explicitSaf: Boolean? = null,
        maxFiles: Int = 4000,
        maxFileBytes: Long = 1024 * 1024,
        skipDirs: Set<String> = DEFAULT_SKIP,
        onFile: (path: String, size: Long, isSaf: Boolean) -> Unit
    ): Int {
        var count = 0
        val saf = useSaf(startRel, explicitSaf)
        if (saf) {
            val rootDoc = findDoc(resolveSafPath(startRel)) ?: return 0
            fun walk(doc: DocumentFile, rel: String) {
                if (count >= maxFiles) return
                for (c in doc.listFiles()) {
                    if (count >= maxFiles) return
                    val name = c.name ?: continue
                    val childRel = if (rel.isBlank()) name else "$rel/$name"
                    if (c.isDirectory) { if (name !in skipDirs) walk(c, childRel) }
                    else { count++; onFile(childRel, c.length(), true) }
                }
            }
            walk(rootDoc, startRel)
        } else {
            val rootDir = if (isAbsolute(startRel)) absoluteFile(startRel) else File(root(), sanitize(startRel))
            if (!rootDir.exists()) return 0
            val stack = ArrayDeque<File>(); stack.add(rootDir)
            val canonicalRoot = rootDir.canonicalFile
            while (stack.isNotEmpty() && count < maxFiles) {
                val dir = stack.removeLast()
                val children = dir.listFiles() ?: continue
                for (f in children) {
                    if (count >= maxFiles) break
                    if (f.isDirectory) {
                        if (f.name in skipDirs) continue
                        stack.add(f)
                    } else {
                        if (f.length() > maxFileBytes) continue
                        val rel = runCatching { f.canonicalFile.relativeTo(canonicalRoot).path }.getOrElse { f.name }
                        count++
                        onFile(rel.replace('\\', '/'), f.length(), false)
                    }
                }
            }
        }
        return count
    }

    /** Mencari file .apk/.zip/.jar di root proyek atau path yang diberikan. */
    fun findArchives(baseRel: String = "", explicitSaf: Boolean? = null, limit: Int = 30): List<String> {
        val found = mutableListOf<String>()
        walkFiles(baseRel, explicitSaf, maxFiles = 5000, maxFileBytes = 600L * 1024 * 1024) { path, _, _ ->
            if (found.size < limit && ArchiveReader.isArchive(path)) found += path
        }
        return found
    }

    /** Menyalin DocumentFile (SAF) ke file cache agar bisa diproses tool native (zip, REA, lampiran). */
    fun copySafToTemp(doc: DocumentFile): File {
        val name = (doc.name ?: "file").replace(Regex("[^\\w.\\-]"), "_")
        val out = File(workDir, "attachments").apply { mkdirs() }.resolve("${System.currentTimeMillis()}_$name")
        app.contentResolver.openInputStream(doc.uri)?.use { input -> out.outputStream().use { input.copyTo(it) } }
            ?: error("Tidak bisa membaca lampiran.")
        return out
    }

    /** Menyalin URI konten ke file cache (blocking, panggil dari Dispatchers.IO). */
    fun copyUriToTemp(uri: Uri): File {
        val meta = DocumentFile.fromSingleUri(app, uri)
        val name = (meta?.name ?: "lampiran_${System.currentTimeMillis()}").replace(Regex("[^\\w.\\-]"), "_")
        val out = File(workDir, "attachments").apply { mkdirs() }.resolve("${System.currentTimeMillis()}_$name")
        app.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } }
            ?: error("Tidak bisa membaca berkas yang dipilih.")
        return out
    }

    /** Path absolut untuk sebuah file hasil ekstraksi di dalam workDir. */
    fun extractionDir(name: String): File = File(workDir, "extracted").apply { mkdirs() }.resolve(name + "_" + System.currentTimeMillis().toString(36))

    /**
     * Mengubah sebuah path (relatif/absolut, mode SAF maupun path langsung) menjadi File fisik
     * yang bisa dibaca library Java (ZipFile, REA, SQLite, dsb.). Untuk file SAF, isinya
     * disalin ke folder sementara workDir. Mengembalikan null bila file tidak ditemukan.
     */
    fun materialize(path: String, explicitSaf: Boolean? = null): File? {
        if (path.isBlank()) return null
        if (useSaf(path, explicitSaf)) {
            val doc = findDoc(resolveSafPath(path)) ?: return null
            if (!doc.exists() || doc.isDirectory) return null
            return runCatching { copySafToTemp(doc) }.getOrNull()
        }
        val f = if (isAbsolute(path)) absoluteFile(path) else File(root(), sanitize(path))
        return if (f.isFile) f else null
    }

    /** Mengembalikan File apa adanya bila path sudah berupa file fisik; selain itu lewat materialize. */
    fun materializeOrThrow(path: String, explicitSaf: Boolean? = null): File =
        materialize(path, explicitSaf) ?: throw IOException("Berkas tidak ditemukan: $path")

    companion object {
        val DEFAULT_SKIP = setOf(
            ".git", ".gradle", "build", "node_modules", ".idea", ".dart_tool", "Pods", "__pycache__",
            ".cache", "dist", ".next", ".venv", "venv", ".tox", "intermediates", "generated"
        )
    }
}
