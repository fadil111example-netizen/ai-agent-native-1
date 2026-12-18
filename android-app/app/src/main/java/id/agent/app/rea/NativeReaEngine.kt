package id.agent.app.rea

import id.agent.app.core.Net
import id.agent.app.data.PrefsStore
import id.agent.app.tools.ArchiveReader
import id.agent.app.tools.HarAnalyzer
import id.agent.app.tools.SqliteInspector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

/** Ringkasan APK yang siap ditampilkan di UI maupun dikirim ke AI. */
data class ApkOverview(
    val ok: Boolean,
    val message: String,
    val file: File? = null,
    val packageName: String = "",
    val versionName: String = "",
    val versionCode: String = "",
    val minSdk: String = "",
    val targetSdk: String = "",
    val appLabel: String = "",
    val permissions: List<String> = emptyList(),
    val dangerousPermissions: List<String> = emptyList(),
    val activities: List<String> = emptyList(),
    val services: List<String> = emptyList(),
    val receivers: List<String> = emptyList(),
    val providers: List<String> = emptyList(),
    val exportedComponents: List<String> = emptyList(),
    val manifestXml: String = "",
    val certificates: List<CertInfo> = emptyList(),
    val dexFiles: List<DexFileSummary> = emptyList(),
    val findings: List<StringFinding> = emptyList(),
    val nativeLibs: List<String> = emptyList(),
    val assetCount: Int = 0,
    val resourceCount: Int = 0,
    val sqliteFiles: List<String> = emptyList(),
    val iconEntries: List<String> = emptyList()
)

data class DexFileSummary(val name: String, val size: Long, val dexVersion: String, val classCount: Int, val methodCount: Int, val stringCount: Int, val classes: List<DexClass>)

/** Hasil pencarian kelas / method di seluruh DEX. */
data class DexSearchResult(val ok: Boolean, val message: String, val classes: List<Pair<String, DexClass>>)

/**
 * REA Built-in Android (Native): reverse engineering ringan-menengah 100% di dalam APK.
 * Tidak membutuhkan Node.js, Termux, JADX, maupun apktool.
 */
class NativeReaEngine(private val prefs: PrefsStore, private val cacheDir: File? = null) {

    private fun tempDir(): File {
        val dir = cacheDir ?: File(System.getProperty("java.io.tmpdir") ?: ".")
        if (!dir.exists()) runCatching { dir.mkdirs() }
        return dir
    }

    // -----------------------------------------------------------------------
    // Overview
    // -----------------------------------------------------------------------

    suspend fun overview(apkPath: String, maxFindings: Int = 120): ApkOverview = withContext(Dispatchers.IO) {
        val file = File(apkPath)
        if (!file.isFile) return@withContext ApkOverview(false, "File APK tidak ditemukan: $apkPath")
        try {
            ZipFile(file).use { zip ->
                val names = mutableListOf<String>()
                val e = zip.entries()
                while (e.hasMoreElements()) names += e.nextElement().name
                val dexNames = names.filter { it.matches(Regex("classes\\d*\\.dex")) }.sorted()
                val nativeLibs = names.filter { it.startsWith("lib/") && it.endsWith(".so") }.sorted().take(80)
                val iconEntries = names.filter { it.startsWith("res/") && Regex("(ic_launcher|mipmap|icon).*\\.(png|webp)$", RegexOption.IGNORE_CASE).containsMatchIn(it) }.take(12)
                val resourceCount = names.count { it.startsWith("res/") }
                val assetCount = names.count { it.startsWith("assets/") }

                // --- Manifest ---
                var pkg = ""; var verName = ""; var verCode = ""; var minSdk = ""; var targetSdk = ""; var label = ""
                val perms = mutableListOf<String>(); val acts = mutableListOf<String>(); val svcs = mutableListOf<String>()
                val rcvs = mutableListOf<String>(); val provs = mutableListOf<String>(); val exported = mutableListOf<String>()
                var manifestXml = "(AndroidManifest.xml tidak ditemukan)"
                runCatching {
                    val entry = zip.getEntry("AndroidManifest.xml") ?: return@runCatching
                    val raw = zip.getInputStream(entry).use { it.readBytes() }
                    val root = AxmlDecoder.decode(raw)
                    manifestXml = root.toXml().take(60000)
                    pkg = root.attr("package") ?: ""
                    verName = root.attr("versionName") ?: ""
                    verCode = root.attr("versionCode") ?: ""
                    root.attr("label")?.let { if (!it.startsWith("@")) label = it }
                    root.child("uses-sdk")?.let { sdk -> minSdk = sdk.attr("minSdkVersion") ?: ""; targetSdk = sdk.attr("targetSdkVersion") ?: "" }
                    root.childrenOf("uses-permission").forEach { p -> p.attr("name")?.let { perms += it } }
                    root.childrenOf("uses-permission-sdk-23").forEach { p -> p.attr("name")?.let { perms += it } }
                    root.childrenOf("permission").forEach { _ -> }
                    val app = root.child("application")
                    if (app != null) {
                        if (label.isBlank()) app.attr("label")?.takeIf { !it.startsWith("@") }?.let { label = it }
                        fun collect(tag: String, out: MutableList<String>) {
                            app.childrenOf(tag).forEach { n ->
                                val name = n.attr("name") ?: return@forEach
                                out += name
                                val exp = n.attr("exported") == "true"
                                val hasIntent = n.child("intent-filter") != null
                                if (exp || (hasIntent && n.attr("exported") == null)) exported += "$tag: $name"
                            }
                        }
                        collect("activity", acts); collect("activity-alias", acts); collect("service", svcs)
                        collect("receiver", rcvs); collect("provider", provs)
                    }
                }

                // --- Sertifikat ---
                val certs = runCatching { ApkSignatureVerifier.verify(file) }.getOrDefault(emptyList())

                // --- DEX + string ---
                val dexSummaries = mutableListOf<DexFileSummary>()
                val allStrings = ArrayList<String>()
                for (dn in dexNames.take(12)) {
                    runCatching {
                        val bytes = zip.getInputStream(zip.getEntry(dn)).use { it.readBytes() }
                        if (!DexParser.isDex(bytes)) return@runCatching
                        val parsed = DexParser.parse(bytes)
                        dexSummaries += DexFileSummary(dn, bytes.size.toLong(), parsed.version, parsed.classCount, parsed.methodCount, parsed.stringCount, parsed.classes)
                        // Ambil string yang berpotensi menarik saja agar hemat memori.
                        for (s in parsed.strings) if (s.length in 6..3000 && (s.contains("://") || s.contains("/") || s.contains("=") || s.contains(".") || s.contains("key", true) || s.contains("token", true))) allStrings += s
                    }
                }
                val findings = if (allStrings.isNotEmpty()) StringExtractor.fromStrings(allStrings).take(maxFindings) else emptyList()
                val sqliteFiles = runCatching { SqliteInspector.sqliteEntriesIn(file) }.getOrDefault(emptyList())
                val dangerous = perms.filter { it in DANGEROUS_PERMS }

                ApkOverview(
                    ok = true, message = "Analisis selesai: ${dexSummaries.size} DEX, ${dexSummaries.sumOf { it.classCount }} kelas, ${perms.size} izin.",
                    file = file, packageName = pkg, versionName = verName, versionCode = verCode, minSdk = minSdk, targetSdk = targetSdk,
                    appLabel = label, permissions = perms.distinct(), dangerousPermissions = dangerous,
                    activities = acts, services = svcs, receivers = rcvs, providers = provs, exportedComponents = exported,
                    manifestXml = manifestXml, certificates = certs, dexFiles = dexSummaries, findings = findings,
                    nativeLibs = nativeLibs, assetCount = assetCount, resourceCount = resourceCount, sqliteFiles = sqliteFiles,
                    iconEntries = iconEntries
                )
            }
        } catch (e: Exception) {
            ApkOverview(false, "Gagal menganalisis APK: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Render overview menjadi Markdown ringkas untuk konteks AI. */
    fun renderOverview(o: ApkOverview, maxChars: Int = 12000): String {
        if (!o.ok) return o.message
        val sb = StringBuilder()
        sb.append("# Ringkasan APK: ${o.file?.name}\n\n")
        sb.append("| Properti | Nilai |\n|---|---|\n")
        sb.append("| Nama aplikasi | ${o.appLabel.ifBlank { "(tidak diketahui)" }} |\n")
        sb.append("| Package | ${o.packageName} |\n")
        sb.append("| Versi | ${o.versionName} (code ${o.versionCode}) |\n")
        sb.append("| SDK | min ${o.minSdk} / target ${o.targetSdk} |\n")
        sb.append("| DEX | ${o.dexFiles.size} file, ${o.dexFiles.sumOf { it.classCount }} kelas, ${o.dexFiles.sumOf { it.methodCount }} method |\n")
        sb.append("| Resource | ${o.resourceCount} entri res/, ${o.assetCount} aset |\n\n")

        sb.append("## Izin (${o.permissions.size})\n")
        if (o.dangerousPermissions.isNotEmpty()) {
            sb.append("### Izin berbahaya\n")
            o.dangerousPermissions.forEach { sb.append("- $it\n") }
            sb.append("\n")
        }
        o.permissions.forEach { sb.append("- $it\n") }
        if (o.exportedComponents.isNotEmpty()) {
            sb.append("\n## Komponen diekspor (${o.exportedComponents.size})\n")
            o.exportedComponents.take(40).forEach { sb.append("- $it\n") }
        }
        sb.append("\n## Sertifikat (${o.certificates.size})\n")
        o.certificates.forEach { c ->
            sb.append("- Subject: ${c.subject}\n  Issuer: ${c.issuer}\n  SHA-256: ${c.sha256}\n  Berlaku: ${c.notBefore} s/d ${c.notAfter}\n  Skema: ${c.scheme}${if (c.isDebug) " (DEBUG!)" else ""}\n")
        }
        if (o.nativeLibs.isNotEmpty()) {
            sb.append("\n## Library native (${o.nativeLibs.size})\n")
            o.nativeLibs.take(30).forEach { sb.append("- $it\n") }
        }
        if (o.sqliteFiles.isNotEmpty()) {
            sb.append("\n## Database SQLite di dalam APK\n")
            o.sqliteFiles.forEach { sb.append("- $it\n") }
        }
        sb.append("\n## Temuan string/kunci (${o.findings.size})\n")
        o.findings.forEach { sb.append("- [${it.category}] ${it.value}\n") }
        return if (sb.length > maxChars) sb.toString().take(maxChars) + "\n… terpotong" else sb.toString()
    }

    // -----------------------------------------------------------------------
    // Daftar isi arsip
    // -----------------------------------------------------------------------

    fun listArchive(path: String, limit: Int = 600): String {
        val f = File(path)
        return try {
            val infos = ArchiveReader.list(f, limit)
            val sb = StringBuilder("Isi ${f.name} (${ArchiveReader.totalEntries(f)} entri, menampilkan ${infos.size}):\n")
            infos.forEach { e ->
                sb.append(if (e.isDirectory) "📁 " else "📄 ").append(e.name)
                if (!e.isDirectory) sb.append("  [${ArchiveReader.formatBytes(e.size)}]")
                sb.append("\n")
            }
            sb.toString()
        } catch (e: Exception) { "Gagal membaca arsip: ${e.message}" }
    }

    // -----------------------------------------------------------------------
    // Manifest
    // -----------------------------------------------------------------------

    fun manifestFrom(apk: File): String = try {
        ZipFile(apk).use { zip ->
            val entry = zip.getEntry("AndroidManifest.xml") ?: return "AndroidManifest.xml tidak ada di APK."
            val raw = zip.getInputStream(entry).use { it.readBytes() }
            if (AxmlDecoder.isBinaryXml(raw)) AxmlDecoder.decode(raw).toXml() else String(raw, Charsets.UTF_8)
        }
    } catch (e: Exception) { "Gagal decode manifest: ${e.message}" }

    // -----------------------------------------------------------------------
    // Cari kelas / method
    // -----------------------------------------------------------------------

    suspend fun findClasses(apk: String, query: String, limit: Int = 100): DexSearchResult = withContext(Dispatchers.IO) {
        try {
            ZipFile(File(apk)).use { zip ->
                val names = mutableListOf<String>()
                val e = zip.entries()
                while (e.hasMoreElements()) { val n = e.nextElement().name; if (n.matches(Regex("classes\\d*\\.dex"))) names += n }
                val hits = mutableListOf<Pair<String, DexClass>>()
                for (dn in names.sorted()) {
                    val bytes = zip.getInputStream(zip.getEntry(dn)).use { it.readBytes() }
                    if (!DexParser.isDex(bytes)) continue
                    val parsed = DexParser.parse(bytes)
                    val found = DexParser.filterClasses(parsed, query, limit)
                    found.forEach { hits += dn to it }
                    if (hits.size >= limit) break
                }
                DexSearchResult(true, "Ditemukan ${hits.size} kelas untuk \"${query.ifBlank { "*" }}\".", hits.take(limit))
            }
        } catch (e: Exception) { DexSearchResult(false, "Gagal mencari kelas: ${e.message}", emptyList()) }
    }

    /** Mendekomposisi method sederhana dengan heuristik bytecode (string yang dirujuk, jumlah instruksi invoke). */
    suspend fun decompileMethod(apk: String, classQuery: String, methodQuery: String = ""): String = withContext(Dispatchers.IO) {
        val res = findClasses(apk, classQuery, 6)
        if (!res.ok || res.classes.isEmpty()) return@withContext "Kelas tidak ditemukan: $classQuery"
        val sb = StringBuilder()
        for ((dexName, cls) in res.classes) {
            sb.append("// $dexName — ${cls.javaName}").append(if (cls.superClass != null) " extends ${DexParser.descriptorToJava(cls.superClass)}" else "").append("\n")
            sb.append("// source: ${cls.sourceFile ?: "?"}\n")
            sb.append("public class ${cls.javaName.substringAfterLast('.')} {\n")
            val methods = if (methodQuery.isBlank()) cls.methods.take(40) else cls.methods.filter { it.contains(methodQuery, true) }.take(40)
            if (methods.isEmpty()) sb.append("    // (method tidak ditemukan)\n")
            for (m in methods) sb.append("    ").append(m).append("\n")
            if (cls.fields.isNotEmpty()) {
                sb.append("\n    // field:\n")
                cls.fields.take(25).forEach { sb.append("    ").append(it).append("\n") }
            }
            sb.append("}\n\n")
        }
        sb.append("Catatan: signature method diambil dari tabel method_ids DEX. Untuk dekompilasi penuh gunakan REA Full (Termux/JADX).")
        sb.toString()
    }

    // -----------------------------------------------------------------------
    // Sertifikat
    // -----------------------------------------------------------------------

    fun certificates(apk: File): List<CertInfo> = runCatching { ApkSignatureVerifier.verify(apk) }.getOrDefault(emptyList())

    fun renderCerts(certs: List<CertInfo>): String {
        if (certs.isEmpty()) return "Tidak ada sertifikat v1 yang bisa dibaca. APK mungkin hanya ditandatangani dengan skema v2/v3."
        val sb = StringBuilder()
        certs.forEachIndexed { i, c ->
            sb.append("## Sertifikat ${i + 1} (${c.fileName})\n")
            sb.append("- Subject : ${c.subject}\n- Issuer  : ${c.issuer}\n- Serial  : ${c.serial}\n- Algoritma: ${c.algorithm}${if (c.keyBits > 0) " (${c.keyBits} bit)" else ""}\n")
            sb.append("- Berlaku : ${c.notBefore} s/d ${c.notAfter}\n- SHA-256 : ${c.sha256}\n- MD5     : ${c.md5}\n- Skema   : ${c.scheme}\n")
            if (c.isDebug) sb.append("- ⚠️ Sertifikat DEBUG — APK tidak ditandatangani untuk rilis.\n")
            sb.append("\n")
        }
        return sb.toString()
    }

    // -----------------------------------------------------------------------
    // Ekstrak string / URL / endpoint / secret
    // -----------------------------------------------------------------------

    suspend fun extractStrings(apk: String, filter: String = "", max: Int = 300, onProgress: (String) -> Unit = {}): String = withContext(Dispatchers.IO) {
        try {
            ZipFile(File(apk)).use { zip ->
                val dexNames = mutableListOf<String>()
                val e = zip.entries()
                while (e.hasMoreElements()) { val n = e.nextElement().name; if (n.matches(Regex("classes\\d*\\.dex"))) dexNames += n }
                val all = ArrayList<String>()
                dexNames.sorted().forEachIndexed { idx, dn ->
                    onProgress("Memindai $dn (${idx + 1}/${dexNames.size})…")
                    runCatching {
                        val bytes = zip.getInputStream(zip.getEntry(dn)).use { it.readBytes() }
                        if (DexParser.isDex(bytes)) {
                            val p = DexParser.parse(bytes)
                            for (s in p.strings) if (s.length in 5..3000) all += s
                        }
                    }
                }
                val findings = StringExtractor.fromStrings(all)
                val f = filter.trim().lowercase()
                val filtered = if (f.isEmpty()) findings else findings.filter { it.category.lowercase().contains(f) || it.value.lowercase().contains(f) }
                val sb = StringBuilder("Ekstraksi string dari ${File(apk).name}: ${all.size} string dipindai, ${filtered.size} temuan.\n\n")
                filtered.take(max).groupBy { it.category }.forEach { (cat, list) ->
                    sb.append("## $cat (${list.size})\n")
                    list.take(max).forEach { sb.append("- ${it.value}\n") }
                    sb.append("\n")
                }
                sb.toString().take(14000)
            }
        } catch (e: Exception) { "Gagal ekstrak string: ${e.message}" }
    }

    // -----------------------------------------------------------------------
    // DEX
    // -----------------------------------------------------------------------

    suspend fun dexStats(apk: String): String = withContext(Dispatchers.IO) {
        try {
            ZipFile(File(apk)).use { zip ->
                val sb = StringBuilder("## Statistik DEX\n\n| File | Versi | Ukuran | Kelas | Method | String |\n|---|---|---|---|---|---|\n")
                val e = zip.entries()
                while (e.hasMoreElements()) {
                    val en = e.nextElement()
                    if (!en.name.matches(Regex("classes\\d*\\.dex"))) continue
                    val bytes = zip.getInputStream(en).use { it.readBytes() }
                    if (!DexParser.isDex(bytes)) continue
                    val p = DexParser.parse(bytes)
                    sb.append("| ${en.name} | ${p.version} | ${ArchiveReader.formatBytes(bytes.size.toLong())} | ${p.classCount} | ${p.methodCount} | ${p.stringCount} |\n")
                }
                sb.append("\nCatatan: penghitung method memakai jumlah method_ids (termasuk referensi).\n")
                sb.toString()
            }
        } catch (e: Exception) { "Gagal membaca DEX: ${e.message}" }
    }

    fun topPackages(summaries: List<DexFileSummary>, limit: Int = 25): List<Pair<String, Int>> {
        val map = HashMap<String, Int>()
        summaries.forEach { s -> s.classes.forEach { c -> val p = c.packageName.ifBlank { "(default)" }; map[p] = (map[p] ?: 0) + 1 } }
        return map.entries.sortedByDescending { it.value }.take(limit).map { it.key to it.value }
    }

    // -----------------------------------------------------------------------
    // SQLite & HAR
    // -----------------------------------------------------------------------

    fun inspectSqlite(file: File, maxRows: Int = 15): String = SqliteInspector.render(SqliteInspector.inspect(file, maxRows, tempDir()))

    /** Mengekstrak database SQLite dari APK lalu menginspeksinya. */
    suspend fun sqliteFromApk(apk: File, entryName: String?, maxRows: Int = 15): String = withContext(Dispatchers.IO) {
        val entries = SqliteInspector.sqliteEntriesIn(apk)
        if (entries.isEmpty()) return@withContext "Tidak ada database SQLite di dalam ${apk.name}."
        val target = entryName?.takeIf { it.isNotBlank() } ?: entries.first()
        try {
            val bytes = ArchiveReader.readEntry(apk, target, maxBytes = 32 * 1024 * 1024)
            val tmp = File(tempDir(), "rea_db_${System.currentTimeMillis()}.db")
            tmp.writeBytes(bytes)
            val text = SqliteInspector.render(SqliteInspector.inspect(tmp, maxRows, tempDir()))
            tmp.delete()
            "Database: $target\n\n$text"
        } catch (e: Exception) { "Gagal membaca database $target: ${e.message}" }
    }

    fun analyzeHar(text: String): String = HarAnalyzer.render(HarAnalyzer.analyze(text))
    fun analyzeHar(file: File): String = analyzeHar(file.readText())

    // -----------------------------------------------------------------------
    // Laporan keamanan otomatis
    // -----------------------------------------------------------------------

    fun securityReport(o: ApkOverview): String {
        if (!o.ok) return o.message
        val sb = StringBuilder("# Laporan Keamanan APK\n\n")
        val issues = mutableListOf<Pair<String, String>>() // severity to text
        if (o.certificates.any { it.isDebug }) issues += "KRITIS" to "APK ditandatangani dengan sertifikat DEBUG."
        if (o.certificates.any { it.scheme.contains("TIDAK VALID") }) issues += "KRITIS" to "Digest tanda tangan v1 tidak cocok dengan isi APK (kemungkinan dimodifikasi)."
        if (o.permissions.any { it.endsWith("MANAGE_EXTERNAL_STORAGE") }) issues += "TINGGI" to "Meminta MANAGE_EXTERNAL_STORAGE (akses penuh penyimpanan)."
        if (o.permissions.any { it.endsWith("SYSTEM_ALERT_WINDOW") }) issues += "SEDANG" to "Meminta SYSTEM_ALERT_WINDOW (tampil di atas aplikasi lain)."
        if (o.permissions.any { it.endsWith("REQUEST_INSTALL_PACKAGES") }) issues += "TINGGI" to "Bisa memasang paket aplikasi lain (REQUEST_INSTALL_PACKAGES)."
        if (o.permissions.any { it.endsWith("READ_SMS") || it.endsWith("RECEIVE_SMS") }) issues += "TINGGI" to "Mengakses SMS — risiko pencurian OTP."
        if (o.permissions.any { it.endsWith("ACCESSIBILITY_SERVICE") } ) issues += "TINGGI" to "Menggunakan Accessibility Service."
        if (o.exportedComponents.isNotEmpty()) issues += "SEDANG" to "${o.exportedComponents.size} komponen diekspor tanpa izin eksplisit — periksa validasi input."
        val secrets = o.findings.filter { it.category !in setOf("URL", "WebSocket", "Endpoint", "IP") }
        if (secrets.isNotEmpty()) issues += "TINGGI" to "${secrets.size} kandidat kredensial/secret ditemukan di string DEX."
        val plainHttp = o.findings.filter { it.category == "URL" && it.value.startsWith("http://") && !it.value.contains("127.0.0.1") && !it.value.contains("localhost") && !it.value.contains("schemas.android.com") && !it.value.contains("w3.org") }
        if (plainHttp.isNotEmpty()) issues += "SEDANG" to "${plainHttp.size} URL memakai HTTP polos (tanpa enkripsi)."
        if (o.targetSdk.toIntOrNull()?.let { it < 30 } == true) issues += "SEDANG" to "targetSdk ${o.targetSdk} sudah lama (di bawah 30)."

        if (issues.isEmpty()) sb.append("Tidak ada masalah keamanan signifikan yang terdeteksi dari analisa statis.\n\n")
        else {
            sb.append("## Temuan (${issues.size})\n")
            issues.sortedBy { severityOrder(it.first) }.forEach { sb.append("- **[${it.first}]** ${it.second}\n") }
            sb.append("\n")
        }
        sb.append("## Detail izin berbahaya\n")
        if (o.dangerousPermissions.isEmpty()) sb.append("- Tidak ada izin berbahaya yang dikenal.\n")
        else o.dangerousPermissions.forEach { sb.append("- $it\n") }
        sb.append("\n## Kandidat secret\n")
        if (secrets.isEmpty()) sb.append("- Tidak ditemukan.\n") else secrets.take(40).forEach { sb.append("- [${it.category}] ${it.value}\n") }
        sb.append("\n## URL HTTP polos\n")
        if (plainHttp.isEmpty()) sb.append("- Tidak ada.\n") else plainHttp.take(20).forEach { sb.append("- ${it.value}\n") }
        return sb.toString()
    }

    private fun severityOrder(s: String) = when (s) { "KRITIS" -> 0; "TINGGI" -> 1; "SEDANG" -> 2; else -> 3 }

    companion object {
        val DANGEROUS_PERMS = setOf(
            "android.permission.READ_SMS", "android.permission.RECEIVE_SMS", "android.permission.SEND_SMS",
            "android.permission.READ_CALL_LOG", "android.permission.WRITE_CALL_LOG", "android.permission.CALL_PHONE",
            "android.permission.READ_CONTACTS", "android.permission.WRITE_CONTACTS", "android.permission.RECORD_AUDIO",
            "android.permission.CAMERA", "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_BACKGROUND_LOCATION",
            "android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE", "android.permission.MANAGE_EXTERNAL_STORAGE",
            "android.permission.SYSTEM_ALERT_WINDOW", "android.permission.REQUEST_INSTALL_PACKAGES", "android.permission.READ_PHONE_STATE",
            "android.permission.PROCESS_OUTGOING_CALLS", "android.permission.GET_ACCOUNTS", "android.permission.BODY_SENSORS",
            "android.permission.ACCESS_FINE_LOCATION", "android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO",
            "android.permission.POST_NOTIFICATIONS", "android.permission.BIND_ACCESSIBILITY_SERVICE", "android.permission.QUERY_ALL_PACKAGES"
        )
    }
}
