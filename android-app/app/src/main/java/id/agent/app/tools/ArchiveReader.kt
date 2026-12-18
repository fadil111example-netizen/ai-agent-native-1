package id.agent.app.tools

import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Ringkasan satu entri arsip. */
data class ArchiveEntryInfo(
    val name: String,
    val size: Long,
    val compressedSize: Long,
    val isDirectory: Boolean
)

data class ExtractReport(
    val ok: Boolean,
    val message: String,
    val extractedFiles: Int = 0,
    val extractedBytes: Long = 0,
    val skipped: Int = 0,
    val destination: String = ""
)

/**
 * Pembaca arsip native (.zip, .apk, .jar, .aar) — 100% Java/Kotlin, tanpa unzip/Node.js.
 * Aman dari path traversal (zip-slip) dan membatasi ukuran agar tahan zip bomb.
 */
object ArchiveReader {

    private val ARCHIVE_EXT = listOf(".zip", ".apk", ".jar", ".aar", ".xapk", ".apks")

    fun isArchive(name: String): Boolean = ARCHIVE_EXT.any { name.lowercase().endsWith(it) }

    fun isArchive(file: File): Boolean = file.isFile && isArchive(file.name)

    /** Membuka ZipFile dengan fallback encoding (UTF-8 → GBK) untuk arsip buatan Windows. */
    fun open(file: File): ZipFile {
        val utf = runCatching { ZipFile(file, Charsets.UTF_8) }.getOrNull()
        if (utf != null) {
            val garbled = utf.entries().asSequence().take(80).any { it.name.contains('\uFFFD') }
            if (!garbled) return utf
            runCatching { utf.close() }
        }
        return runCatching { ZipFile(file, charset("GBK")) }.getOrElse { ZipFile(file) }
    }

    private fun entries(zip: ZipFile): List<ZipEntry> {
        val list = ArrayList<ZipEntry>(zip.size().coerceAtLeast(16))
        val e = zip.entries()
        while (e.hasMoreElements()) list += e.nextElement()
        return list
    }

    /** Menampilkan daftar isi arsip. */
    fun list(file: File, limit: Int = 600, prefix: String = ""): List<ArchiveEntryInfo> {
        if (!file.isFile) error("Arsip tidak ditemukan: ${file.absolutePath}")
        open(file).use { zip ->
            return entries(zip).asSequence()
                .filter { prefix.isBlank() || it.name.startsWith(prefix) }
                .take(limit)
                .map { ArchiveEntryInfo(it.name, it.size.coerceAtLeast(0), it.compressedSize.coerceAtLeast(0), it.isDirectory) }
                .toList()
        }
    }

    fun totalEntries(file: File): Int = open(file).use { it.size() }

    /** Membaca satu entri sebagai byte (dibatasi maxBytes). */
    fun readEntry(file: File, entryName: String, maxBytes: Int = 4 * 1024 * 1024): ByteArray =
        open(file).use { zip ->
            val entry = zip.getEntry(entryName) ?: zip.getEntry(entryName.trimStart('/'))
            ?: error("Entri '$entryName' tidak ada di dalam arsip.")
            zip.getInputStream(entry).use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    total += n
                    if (total > maxBytes) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        }

    /**
     * Mengekstrak arsip ke folder tujuan dengan proteksi zip-slip.
     * @param destDir folder tujuan (dibuat bila belum ada)
     */
    fun extract(
        file: File,
        destDir: File,
        prefix: String = "",
        maxFiles: Int = 6000,
        maxBytes: Long = 250L * 1024 * 1024,
        maxSingleEntryBytes: Long = 64L * 1024 * 1024,
        onProgress: (String) -> Unit = {}
    ): ExtractReport {
        if (!file.isFile) return ExtractReport(false, "Arsip tidak ditemukan: ${file.absolutePath}")
        destDir.mkdirs()
        val canonicalDest = destDir.canonicalFile
        var files = 0; var bytes = 0L; var skipped = 0
        try {
            open(file).use { zip ->
                val all = entries(zip)
                for (entry in all) {
                    if (prefix.isNotBlank() && !entry.name.startsWith(prefix)) continue
                    if (entry.isDirectory) continue
                    if (files >= maxFiles || bytes >= maxBytes) { skipped++; continue }
                    // Zip-slip guard: tolak nama yang keluar dari folder tujuan.
                    val cleanName = entry.name.replace('\\', '/').trimStart('/')
                    if (cleanName.contains("..") || cleanName.startsWith("/")) { skipped++; continue }
                    val target = File(canonicalDest, cleanName).canonicalFile
                    if (!target.path.startsWith(canonicalDest.path + File.separator) && target != canonicalDest) { skipped++; continue }
                    target.parentFile?.mkdirs()
                    val limit = minOf(entry.size.takeIf { it > 0 } ?: maxSingleEntryBytes, maxSingleEntryBytes)
                    val written = zip.getInputStream(entry).use { input ->
                        var w = 0L
                        FileOutputStream(target).use { out ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val n = input.read(buf); if (n < 0) break
                                w += n
                                if (w > limit) break
                                out.write(buf, 0, n)
                            }
                        }
                        w
                    }
                    if (written > limit) { target.delete(); skipped++; continue }
                    bytes += written
                    files++
                    if (files % 40 == 0) onProgress("Mengekstrak… $files file")
                }
            }
            return ExtractReport(true, "Ekstraksi selesai: $files file (${formatBytes(bytes)}).", files, bytes, skipped, canonicalDest.path)
        } catch (e: Exception) {
            return ExtractReport(false, "Gagal mengekstrak: ${e.message ?: e.javaClass.simpleName}", files, bytes, skipped, canonicalDest.path)
        }
    }

    /** Menghitung SHA-256 file. */
    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun formatBytes(b: Long): String = when {
        b < 1024 -> "$b B"
        b < 1024 * 1024 -> "%.1f KB".format(b / 1024.0)
        b < 1024L * 1024 * 1024 -> "%.2f MB".format(b / (1024.0 * 1024))
        else -> "%.2f GB".format(b / (1024.0 * 1024 * 1024))
    }
}
