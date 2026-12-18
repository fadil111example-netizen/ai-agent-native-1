package id.agent.app.rea

import id.agent.app.core.McpCallResult
import id.agent.app.core.McpClientManager
import id.agent.app.core.McpDiscovery
import id.agent.app.data.McpServerConfig
import id.agent.app.data.McpToolInfo
import id.agent.app.data.PrefsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Status koneksi ke jembatan REA Full (morluto/rea) di Termux. */
data class ReaBridgeStatus(
    val ok: Boolean,
    val message: String,
    val latencyMs: Long = 0,
    val toolCount: Int = 0,
    val endpoint: String = ""
)

/**
 * Jembatan OPSIONAL ke REA Full (morluto/rea) yang berjalan di Termux.
 *
 * `rea mcp` asli berbicara lewat stdio, sedangkan aplikasi Android tidak bisa memanggil
 * proses stdio di Termux secara langsung. Karena itu jembatan ini menghubungi server
 * HTTP MCP lokal (default http://127.0.0.1:7860) yang meneruskan perintah ke `rea-agents`.
 *
 * REA Built-in (NativeReaEngine) tetap berjalan 100% di dalam APK tanpa Termux.
 * Jumlah tool REA sangat besar, sehingga daftar tool diambil on-demand (cari dulu, panggil kemudian).
 */
class TermuxReaBridge(private val prefs: PrefsStore, private val mcp: McpClientManager) {

    @Volatile private var workingUrl: String? = null
    @Volatile private var cachedTools: List<McpToolInfo> = emptyList()

    fun baseUrl(): String = prefs.settings().reaBaseUrl.trim().trimEnd('/').ifEmpty { "http://127.0.0.1:7860" }

    fun cached(): List<McpToolInfo> = cachedTools

    fun activeEndpoint(): String = workingUrl ?: baseUrl()

    /** Kandidat endpoint MCP yang dicoba berurutan. */
    fun candidates(): List<String> {
        val base = baseUrl()
        val out = LinkedHashSet<String>()
        if (base.endsWith("/mcp") || base.endsWith("/sse") || base.endsWith("/messages")) {
            out += base
        } else {
            out += "$base/mcp"
            out += "$base/sse"
            out += base
        }
        return out.toList()
    }

    private fun configFor(url: String): McpServerConfig {
        val s = prefs.settings()
        val headers = linkedMapOf<String, String>()
        if (s.reaApiKey.isNotBlank()) headers["Authorization"] = "Bearer ${s.reaApiKey.trim()}"
        return McpServerConfig(
            id = "rea_" + Integer.toHexString(url.hashCode()),
            name = "rea",
            url = url,
            headers = headers,
            enabled = true,
            builtin = true
        )
    }

    /** Menguji koneksi dan menarik daftar tool dari kandidat endpoint pertama yang berhasil. */
    suspend fun discoverTools(): McpDiscovery = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val tried = mutableListOf<String>()
        var lastMessage: String? = null
        for (url in candidates()) {
            val res = mcp.discover(configFor(url))
            if (res.ok) {
                workingUrl = url
                cachedTools = res.tools
                val ms = System.currentTimeMillis() - start
                return@withContext res.copy(
                    message = "Terhubung ke REA Termux di $url — ${res.tools.size} tool ditemukan ($ms ms).",
                    latencyMs = ms
                )
            }
            tried += url
            lastMessage = res.message
        }
        McpDiscovery(false, emptyList(), hintFor(tried, lastMessage), System.currentTimeMillis() - start)
    }

    private fun hintFor(tried: List<String>, lastMessage: String?): String {
        val detail = lastMessage?.takeIf { it.isNotBlank() } ?: "tidak ada respons"
        return "Tidak bisa terhubung ke REA Termux. Endpoint yang dicoba: ${tried.joinToString(", ")}. " +
            "Pastikan server bridge sudah berjalan di Termux (buka panduan di REA Lab), lalu tekan Tes Koneksi lagi. " +
            "REA Built-in tetap bisa dipakai tanpa Termux. Detail: $detail"
    }

    suspend fun test(): ReaBridgeStatus {
        val res = discoverTools()
        return ReaBridgeStatus(res.ok, res.message, res.latencyMs, res.tools.size, workingUrl ?: baseUrl())
    }

    /** Memanggil satu tool REA Termux. Bila gagal karena sesi kedaluwarsa, coba hubungkan ulang sekali. */
    suspend fun call(tool: String, args: JSONObject): McpCallResult {
        var url = workingUrl
        if (url == null) {
            val d = discoverTools()
            url = if (d.ok) workingUrl else null
        }
        if (url == null) {
            return McpCallResult(false, "REA Termux belum terhubung. Jalankan server bridge di Termux lalu tes koneksi di REA Lab.", true)
        }
        var res = mcp.callTool(configFor(url), tool, args)
        if (!res.ok) {
            val d = discoverTools()
            val w = workingUrl
            if (d.ok && w != null && w != url) res = mcp.callTool(configFor(w), tool, args)
        }
        return res
    }

    /** Mencari tool REA Termux berdasarkan nama/deskripsi (untuk mode on-demand). */
    fun searchTools(query: String, limit: Int = 40): List<McpToolInfo> {
        val q = query.trim().lowercase()
        val list = if (q.isEmpty()) cachedTools else cachedTools.filter {
            it.name.lowercase().contains(q) || it.description.lowercase().contains(q)
        }
        return list.take(limit)
    }

    /** Panduan setup Termux berbahasa Indonesia. */
    fun setupGuide(): String = """
### Panduan Singkat REA Full (Termux) — Opsional

REA Built-in sudah berjalan di dalam APK tanpa Termux. Bagian ini hanya perlu bila Anda ingin
memakai `rea-agents` (Node.js) untuk analisis yang lebih berat.

1. Pasang **Termux** (versi F-Droid), lalu jalankan:
   ```
   pkg update && pkg upgrade -y
   pkg install nodejs-lts git python -y
   ```
2. Pasang REA:
   ```
   npm i -g rea-agents
   rea setup
   ```
3. `rea mcp` bawaan berbicara lewat **stdio**, sehingga tidak bisa dipanggil langsung oleh aplikasi Android.
   Jalankan server **HTTP MCP** lokal di port `7860` yang meneruskan permintaan ke `rea-agents`
   (bridge HTTP/SSE). Jika Anda sudah memiliki skrip bridge sendiri, cukup jalankan di Termux:
   ```
   node ~/rea-bridge.js   # pastikan mendengarkan di http://127.0.0.1:7860
   ```
4. Kembali ke aplikasi, isi **Base URL** `http://127.0.0.1:7860`, lalu tekan **Tes Koneksi**.
   Aplikasi otomatis mencoba endpoint `/mcp`, `/sse`, lalu base URL.

**Catatan penting**
- Daftar tool REA sangat besar (puluhan ribu token). Karena itu AI tidak menerima semuanya sekaligus:
  AI akan memakai aksi `termux_tools` (dengan kata kunci) untuk mencari tool lalu `termux_call` untuk memanggilnya.
- Aktifkan switch **"Izinkan AI memakai REA Termux"** agar AI boleh memanggil bridge ini. Bila mati,
  Anda tetap bisa memakainya secara manual dari layar ini.
- Bridge hanya mendengarkan di perangkat ini (`127.0.0.1`). Jangan membuka port ke internet.
""".trimIndent()
}
