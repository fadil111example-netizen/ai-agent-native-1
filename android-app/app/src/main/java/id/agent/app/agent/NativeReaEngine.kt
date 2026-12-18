package id.agent.app.agent

import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.zip.ZipFile

/** REA bawaan: analisis statis ringan tanpa Node.js dan tanpa Termux. */
class NativeReaEngine(private val ctx: Context) {
    fun definitions() = listOf(
        toolDef("rea_manifest", "Decode AndroidManifest.xml (binary AXML) from an .apk or a raw manifest file.", mapOf("path" to "APK or AXML file"), listOf("path")),
        toolDef("rea_signature", "Show package info and signing certificate fingerprints of an .apk.", mapOf("path" to "APK file"), listOf("path")),
        toolDef("rea_dex", "List classes (and optionally methods) in classes.dex of an apk/jar or a .dex file.", mapOf("path" to "APK/JAR/DEX", "filter" to "Substring of class name", "methods" to "?Also list methods", "limit" to "#Max classes (default 300)"), listOf("path")),
        toolDef("rea_strings", "Extract URLs, IPs, emails and (optionally) strings matching a regex from a file or all entries of an apk/zip.", mapOf("path" to "File or archive", "pattern" to "Regex to match strings", "min_len" to "#Min string length (default 6)"), listOf("path")),
        toolDef("rea_sqlite", "Inspect a SQLite database (read-only). Default lists tables; only SELECT/PRAGMA allowed.", mapOf("path" to "Database file", "sql" to "SELECT or PRAGMA statement"), listOf("path")),
        toolDef("rea_har", "Summarize a .har capture: requests, hosts, status codes.", mapOf("path" to "HAR file"), listOf("path")),
    )

    fun run(name: String, f: File, i: JSONObject): String {
        require(f.isFile) { "Bukan file: ${f.path}" }
        return when (name) {
            "rea_manifest" -> manifest(f)
            "rea_signature" -> signature(f)
            "rea_dex" -> dex(f, i.optString("filter"), i.optBoolean("methods"), i.optInt("limit", 300).coerceIn(1, 3000))
            "rea_strings" -> strings(f, i.optString("pattern"), i.optInt("min_len", 6).coerceIn(3, 64))
            "rea_sqlite" -> sqlite(f, i.optString("sql").ifBlank { "SELECT name, sql FROM sqlite_master" })
            "rea_har" -> har(f)
            else -> error("Tool REA tidak dikenal: $name")
        }
    }

    private fun isZip(f: File) = f.inputStream().use { it.read() == 0x50 && it.read() == 0x4B }

    private fun manifest(f: File): String {
        val bytes = if (isZip(f)) ZipFile(f).use { z ->
            val e = z.getEntry("AndroidManifest.xml") ?: error("AndroidManifest.xml tidak ada")
            z.getInputStream(e).use { it.readBytes() }
        } else f.readBytes()
        return Axml.decode(bytes)
    }

    @Suppress("DEPRECATION")
    private fun signature(f: File): String {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val pi = pm.getPackageArchiveInfo(f.path, flags) ?: error("APK tidak bisa dibaca")
        val sigs = if (Build.VERSION.SDK_INT >= 28) pi.signingInfo?.apkContentsSigners?.toList().orEmpty() else pi.signatures?.toList().orEmpty()
        val ver = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        val sb = StringBuilder("package: ${pi.packageName}\nversi: ${pi.versionName} ($ver)\n")
        if (sigs.isEmpty()) sb.append("tidak ada tanda tangan terbaca\n")
        for (s in sigs) {
            val c = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(s.toByteArray())) as X509Certificate
            sb.append("subjek: ${c.subjectX500Principal}\nberlaku s/d: ${c.notAfter}\n")
            for (alg in listOf("SHA-256", "SHA-1"))
                sb.append("$alg: " + MessageDigest.getInstance(alg).digest(c.encoded).joinToString(":") { "%02X".format(it) } + "\n")
        }
        return sb.toString()
    }

    private fun dex(f: File, filter: String, methods: Boolean, limit: Int): String {
        val files = if (isZip(f)) ZipFile(f).use { z ->
            z.entries().asSequence().filter { Regex("classes\\d*\\.dex").matches(it.name) }
                .map { it.name to z.getInputStream(it).use { s -> s.readBytes() } }.toList()
        } else listOf(f.name to f.readBytes())
        if (files.isEmpty()) error("Tidak ada classes.dex")
        return files.joinToString("\n\n") { (n, b) -> "== $n ==\n" + Dex.classes(b, filter, methods, limit) }
    }

    private fun printable(b: Int) = b in 0x20..0x7E

    private fun asciiRuns(data: ByteArray, min: Int, out: MutableCollection<String>, cap: Int) {
        var start = -1
        for (i in 0..data.size) {
            val ok = i < data.size && printable(data[i].toInt() and 0xFF)
            if (ok && start < 0) start = i
            if (!ok && start >= 0) { if (i - start >= min && out.size < cap) out.add(String(data, start, i - start, Charsets.ISO_8859_1)); start = -1 }
        }
    }

    private fun strings(f: File, pattern: String, min: Int): String {
        val all = LinkedHashSet<String>()
        if (isZip(f)) ZipFile(f).use { z -> z.entries().asSequence().filter { !it.isDirectory && it.size in 1..8_000_000 }.forEach { e ->
            asciiRuns(z.getInputStream(e).use { it.readBytes() }, min, all, 400_000)
        } } else asciiRuns(f.inputStream().use { it.readBytes() }, min, all, 400_000)
        val url = Regex("https?://[\\w.\\-:/?#\\[\\]@!$&'()*+,;=%~]+"); val ip = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d+)?\\b")
        val mail = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.-]+")
        val urls = all.flatMap { url.findAll(it).map { m -> m.value }.toList() }.distinct()
        val ips = all.flatMap { ip.findAll(it).map { m -> m.value }.toList() }.distinct().filter { x -> x.substringBefore(':').split('.').all { p -> p.toInt() <= 255 } }
        val mails = all.flatMap { mail.findAll(it).map { m -> m.value }.toList() }.distinct()
        val sb = StringBuilder("string unik: ${all.size}\n")
        sb.append("\nURL (${urls.size}):\n").append(urls.take(100).joinToString("\n"))
        sb.append("\n\nIP (${ips.size}):\n").append(ips.take(50).joinToString("\n"))
        sb.append("\n\nEmail (${mails.size}):\n").append(mails.take(50).joinToString("\n"))
        if (pattern.isNotEmpty()) {
            val re = Regex(pattern, RegexOption.IGNORE_CASE); val hit = all.filter { re.containsMatchIn(it) }
            sb.append("\n\nCocok '$pattern' (${hit.size}):\n").append(hit.take(100).joinToString("\n") { it.take(200) })
        }
        return sb.toString()
    }

    private fun sqlite(f: File, sql: String): String {
        require(Regex("(?is)^\\s*(select|pragma|with)\\b").containsMatchIn(sql)) { "Hanya SELECT/PRAGMA/WITH" }
        val db = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY)
        db.use {
            it.rawQuery(sql, null).use { c ->
                val sb = StringBuilder(c.columnNames.joinToString(" | ") + "\n"); var n = 0
                while (c.moveToNext() && n < 100) {
                    sb.append((0 until c.columnCount).joinToString(" | ") { k ->
                        if (c.getType(k) == android.database.Cursor.FIELD_TYPE_BLOB) "[blob ${c.getBlob(k).size}]" else c.getString(k).orEmpty().take(200)
                    }).append('\n'); n++
                }
                return sb.append("($n baris)").toString()
            }
        }
    }

    private fun har(f: File): String {
        val es = JSONObject(f.readText()).getJSONObject("log").getJSONArray("entries")
        val hosts = HashMap<String, Int>(); val codes = HashMap<Int, Int>(); val sb = StringBuilder("${es.length()} request\n")
        for (i in 0 until es.length()) {
            val e = es.getJSONObject(i); val rq = e.getJSONObject("request"); val st = e.getJSONObject("response").optInt("status")
            val url = rq.getString("url"); hosts.merge(url.substringAfter("://").substringBefore('/'), 1, Int::plus); codes.merge(st, 1, Int::plus)
            if (i < 100) sb.append("${rq.getString("method")} $st ${e.optDouble("time").toInt()}ms $url\n".take(300))
        }
        return sb.append("\nHost teratas: ").append(hosts.entries.sortedByDescending { it.value }.take(15).joinToString { "${it.key}(${it.value})" })
            .append("\nStatus: ").append(codes.entries.sortedBy { it.key }.joinToString { "${it.key}×${it.value}" }).toString()
    }
}

/** Decoder AndroidManifest biner (AXML) ke teks XML. */
object Axml {
    fun decode(data: ByteArray): String {
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        require(data.size > 8 && b.getShort(0).toInt() == 3) { "Bukan XML biner Android (AXML)" }
        var strings = listOf<String>(); val ns = HashMap<String, String>(); val sb = StringBuilder(); var depth = 0
        fun str(i: Int) = strings.getOrElse(i) { "" }
        fun name(nsIdx: Int, n: Int) = (if (nsIdx >= 0) ns[str(nsIdx)]?.let { "$it:" } ?: "" else "") + str(n)
        var pos = b.getShort(2).toInt() and 0xFFFF
        while (pos + 8 <= data.size) {
            val type = b.getShort(pos).toInt() and 0xFFFF; val size = b.getInt(pos + 4)
            if (size <= 0) break
            when (type) {
                0x0001 -> strings = pool(b, pos)
                0x0100 -> ns[str(b.getInt(pos + 20))] = str(b.getInt(pos + 16))
                0x0102 -> {
                    val count = b.getShort(pos + 28).toInt() and 0xFFFF
                    sb.append("  ".repeat(depth)).append('<').append(name(b.getInt(pos + 16), b.getInt(pos + 20)))
                    if (depth == 0) ns.forEach { (u, p) -> sb.append(" xmlns:$p=\"$u\"") }
                    for (k in 0 until count) {
                        val a = pos + 36 + k * 20; val t = b.get(a + 15).toInt() and 0xFF; val raw = b.getInt(a + 8); val d = b.getInt(a + 16)
                        val v = when (t) {
                            0x03 -> str(raw); 0x12 -> if (d != 0) "true" else "false"; 0x10 -> d.toString()
                            0x01 -> "@0x%08x".format(d); 0x04 -> java.lang.Float.intBitsToFloat(d).toString(); else -> "0x%x".format(d)
                        }
                        sb.append(' ').append(name(b.getInt(a), b.getInt(a + 4))).append("=\"").append(v).append('"')
                    }
                    sb.append(">\n"); depth++
                }
                0x0103 -> { depth = (depth - 1).coerceAtLeast(0); sb.append("  ".repeat(depth)).append("</").append(name(b.getInt(pos + 16), b.getInt(pos + 20))).append(">\n") }
            }
            pos += size
        }
        return sb.toString()
    }

    private fun pool(b: ByteBuffer, pos: Int): List<String> {
        val count = b.getInt(pos + 8); val utf8 = (b.getInt(pos + 16) and 0x100) != 0
        val start = b.getInt(pos + 20); val hdr = b.getShort(pos + 2).toInt() and 0xFFFF
        return List(count) { i -> readStr(b, pos + start + b.getInt(pos + hdr + i * 4), utf8) }
    }

    private fun readStr(b: ByteBuffer, off: Int, utf8: Boolean): String {
        var p = off
        if (utf8) {
            p += if ((b.get(p).toInt() and 0x80) != 0) 2 else 1
            var len = b.get(p).toInt() and 0xFF
            if ((len and 0x80) != 0) { len = ((len and 0x7F) shl 8) or (b.get(p + 1).toInt() and 0xFF); p += 2 } else p += 1
            return String(ByteArray(len) { b.get(p + it) }, Charsets.UTF_8)
        }
        var len = b.getShort(p).toInt() and 0xFFFF; p += 2
        if ((len and 0x8000) != 0) { len = ((len and 0x7FFF) shl 16) or (b.getShort(p).toInt() and 0xFFFF); p += 2 }
        return buildString { for (k in 0 until len) append(b.getChar(p + k * 2)) }
    }
}

/** Pembaca struktur classes.dex (daftar kelas dan method). */
object Dex {
    fun classes(data: ByteArray, filter: String, methods: Boolean, limit: Int): String {
        require(data.size > 112 && String(data, 0, 3) == "dex") { "Bukan file dex" }
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val strOff = b.getInt(60); val typeOff = b.getInt(68); val methOff = b.getInt(92)
        val clsCount = b.getInt(96); val clsOff = b.getInt(100)
        fun uleb(p: IntArray): Int { var r = 0; var s = 0; while (true) { val x = data[p[0]++].toInt() and 0xFF; r = r or ((x and 0x7F) shl s); if (x and 0x80 == 0) return r; s += 7 } }
        fun str(i: Int): String { val p = intArrayOf(b.getInt(strOff + i * 4)); uleb(p); var e = p[0]; while (data[e].toInt() != 0) e++; return String(data, p[0], e - p[0], Charsets.UTF_8) }
        fun type(i: Int) = str(b.getInt(typeOff + i * 4))
        val sb = StringBuilder(); var shown = 0; var total = 0
        for (c in 0 until clsCount) {
            val def = clsOff + c * 32; val cn = type(b.getInt(def))
            if (filter.isNotEmpty() && filter !in cn) continue
            total++
            if (shown >= limit) continue
            shown++; sb.append(cn).append('\n')
            val dataOff = b.getInt(def + 24)
            if (methods && dataOff != 0) {
                val p = intArrayOf(dataOff); val sf = uleb(p); val inf = uleb(p); val dm = uleb(p); val vm = uleb(p)
                repeat((sf + inf) * 2) { uleb(p) }
                for (group in listOf(dm, vm)) { var idx = 0
                    repeat(group) { idx += uleb(p); uleb(p); uleb(p); sb.append("  .").append(str(b.getInt(methOff + idx * 8 + 4))).append('\n') } }
            }
        }
        return sb.append("($shown dari $total kelas)").toString()
    }
}
