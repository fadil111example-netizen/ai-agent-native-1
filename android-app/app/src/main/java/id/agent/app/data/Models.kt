package id.agent.app.data

import org.json.JSONArray
import org.json.JSONObject

/** Format protokol API yang dipakai provider AI. */
enum class Protocol(val label: String) {
    ANTHROPIC("Anthropic Messages API"),
    OPENAI("OpenAI Chat Completions API");

    companion object {
        fun from(s: String?) = entries.firstOrNull { it.name == s } ?: OPENAI
    }
}

/** Konfigurasi satu provider AI (OpenRouter, DeepSeek, GLM, MiniMax, Ollama, Anthropic, custom). */
data class ProviderConfig(
    val id: String = "default",
    val name: String = "Provider",
    val baseUrl: String = "",
    val apiKey: String = "",
    val protocol: Protocol = Protocol.OPENAI,
    val mainModel: String = "",
    val fastModel: String = "",
    val models: List<String> = emptyList(),
    /** Header tambahan, satu per baris dengan format `Nama: Nilai`. */
    val extraHeaders: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("baseUrl", baseUrl).put("apiKey", apiKey)
        .put("protocol", protocol.name).put("mainModel", mainModel).put("fastModel", fastModel)
        .put("models", JSONArray(models)).put("extraHeaders", extraHeaders)

    fun headers(): List<Pair<String, String>> = extraHeaders.lineSequence()
        .map { it.trim() }.filter { it.contains(':') }
        .map { it.substringBefore(':').trim() to it.substringAfter(':').trim() }
        .filter { it.first.isNotEmpty() }.toList()

    companion object {
        fun fromJson(o: JSONObject): ProviderConfig {
            val list = mutableListOf<String>()
            o.optJSONArray("models")?.let { a -> for (i in 0 until a.length()) list += a.optString(i) }
            return ProviderConfig(
                id = o.optString("id", "default"),
                name = o.optString("name", "Provider"),
                baseUrl = o.optString("baseUrl", ""),
                apiKey = o.optString("apiKey", ""),
                protocol = Protocol.from(o.optString("protocol")),
                mainModel = o.optString("mainModel", ""),
                fastModel = o.optString("fastModel", ""),
                models = list,
                extraHeaders = o.optString("extraHeaders", "")
            )
        }
    }
}

/** Kebijakan izin per tool atau global. */
enum class PermissionMode(val label: String, val short: String) {
    ASK("Tanya dulu", "Tanya"),
    ALLOW("Izinkan sesi ini", "Izinkan"),
    DENY("Tolak", "Tolak");

    companion object {
        fun from(s: String?) = entries.firstOrNull { it.name == s } ?: ASK
    }
}

/** Satu tool bawaan beserta metadata untuk layar izin. */
data class ToolSpec(
    val name: String,
    val label: String,
    val desc: String,
    val defaultMode: PermissionMode,
    val group: String
)

object ToolCatalog {
    val builtins: List<ToolSpec> = listOf(
        ToolSpec("Read", "Baca File", "Membaca isi file teks/kode dengan nomor baris.", PermissionMode.ALLOW, "Berkas"),
        ToolSpec("Write", "Tulis File", "Membuat file baru atau menimpa isi file.", PermissionMode.ASK, "Berkas"),
        ToolSpec("Edit", "Edit File", "Mengganti bagian spesifik file dan menampilkan diff.", PermissionMode.ASK, "Berkas"),
        ToolSpec("Grep", "Cari Teks", "Pencarian teks / regex cepat di seluruh folder proyek.", PermissionMode.ALLOW, "Berkas"),
        ToolSpec("Glob", "Cari Nama File", "Menemukan file berdasarkan pola nama seperti **/*.kt.", PermissionMode.ALLOW, "Berkas"),
        ToolSpec("ListDir", "Daftar Folder", "Menampilkan isi sebuah folder.", PermissionMode.ALLOW, "Berkas"),
        ToolSpec("Audit", "Audit Proyek", "Memindai proyek: hardcoded API key, bug berisiko, kode bermasalah.", PermissionMode.ALLOW, "Berkas"),
        ToolSpec("Archive", "Arsip & APK", "Melihat isi dan mengekstrak .zip, .apk, .jar, .aar.", PermissionMode.ALLOW, "Berkas"),
        ToolSpec("Shell", "Shell Android", "Menjalankan perintah shell Linux/Android dengan output live.", PermissionMode.ASK, "Sistem"),
        ToolSpec("WebSearch", "Pencarian Web", "Mencari informasi terbaru di internet.", PermissionMode.ALLOW, "Web"),
        ToolSpec("WebFetch", "Ambil Halaman Web", "Mengambil halaman web lalu mengubahnya menjadi Markdown.", PermissionMode.ALLOW, "Web"),
        ToolSpec("Rea", "REA Lab", "Reverse engineering APK/DEX/Manifest/Sertifikat/SQLite/HAR.", PermissionMode.ASK, "Reverse Engineering"),
        ToolSpec("Mcp", "MCP Server", "Memanggil tool dari server MCP (mis. Context7) yang aktif.", PermissionMode.ASK, "MCP")
    )

    fun spec(name: String): ToolSpec? =
        builtins.firstOrNull { it.name == name } ?: builtins.firstOrNull { name.startsWith(it.name) }
}

/** Semua preferensi aplikasi yang bisa diubah pengguna. */
data class AgentSettings(
    val theme: String = "system",          // system | dark | light
    val workspaceUri: String = "",         // folder proyek utama (Storage Access Framework)
    val workspacePath: String = "",        // alternatif: path langsung (mis. /storage/emulated/0/...)
    val autoApproveAll: Boolean = false,   // Autonomous Mode
    val maxSteps: Int = 24,
    val temperature: Double = 0.6,
    val maxToolOutput: Int = 9000,
    val reaAutoUse: Boolean = false,       // izinkan AI memanggil REA Termux otomatis
    val reaBaseUrl: String = "http://127.0.0.1:7860",
    val reaApiKey: String = "",
    val customInstructions: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("theme", theme).put("workspaceUri", workspaceUri).put("workspacePath", workspacePath)
        .put("autoApproveAll", autoApproveAll).put("maxSteps", maxSteps).put("temperature", temperature)
        .put("maxToolOutput", maxToolOutput).put("reaAutoUse", reaAutoUse).put("reaBaseUrl", reaBaseUrl)
        .put("reaApiKey", reaApiKey).put("customInstructions", customInstructions)

    companion object {
        fun fromJson(o: JSONObject) = AgentSettings(
            theme = o.optString("theme", "system"),
            workspaceUri = o.optString("workspaceUri", ""),
            workspacePath = o.optString("workspacePath", ""),
            autoApproveAll = o.optBoolean("autoApproveAll", false),
            maxSteps = o.optInt("maxSteps", 24).coerceIn(4, 80),
            temperature = o.optDouble("temperature", 0.6),
            maxToolOutput = o.optInt("maxToolOutput", 9000).coerceIn(1500, 40000),
            reaAutoUse = o.optBoolean("reaAutoUse", false),
            reaBaseUrl = o.optString("reaBaseUrl", "http://127.0.0.1:7860"),
            reaApiKey = o.optString("reaApiKey", ""),
            customInstructions = o.optString("customInstructions", "")
        )
    }
}

/** Konfigurasi server MCP (remote HTTP/SSE atau bridge Termux localhost). */
data class McpServerConfig(
    val id: String = "",
    val name: String = "",
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val enabled: Boolean = true,
    val builtin: Boolean = false,
    val transport: String = "auto"   // auto | http | sse
) {
    fun toJson(): JSONObject {
        val h = JSONObject(); headers.forEach { (k, v) -> h.put(k, v) }
        return JSONObject().put("id", id).put("name", name).put("url", url).put("headers", h)
            .put("enabled", enabled).put("builtin", builtin).put("transport", transport)
    }

    companion object {
        fun fromJson(o: JSONObject): McpServerConfig {
            val h = linkedMapOf<String, String>()
            o.optJSONObject("headers")?.let { j -> j.keys().forEach { k -> h[k] = j.optString(k) } }
            return McpServerConfig(
                id = o.optString("id"),
                name = o.optString("name"),
                url = o.optString("url"),
                headers = h,
                enabled = o.optBoolean("enabled", true),
                builtin = o.optBoolean("builtin", false),
                transport = o.optString("transport", "auto")
            )
        }
    }
}

/** Judul + deskripsi satu tool MCP hasil discovery. */
data class McpToolInfo(
    val serverId: String,
    val serverName: String,
    val name: String,
    val title: String = "",
    val description: String = "",
    val schema: String = "{}",
    val readOnly: Boolean = false
) {
    /** Nama unik yang dikirim ke model: mcp__<server>__<tool>. */
    val qualified: String
        get() = "mcp__${sanitize(serverName)}__${sanitize(name)}"

    companion object {
        fun sanitize(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "x" }
    }
}

/** Skill kustom: file skill.md yang disuntikkan ke konteks instruksi agent. */
data class Skill(
    val id: String,
    val name: String,
    val description: String = "",
    val content: String = "",
    val enabled: Boolean = true
) {
    fun toJson() = JSONObject().put("id", id).put("name", name).put("description", description)
        .put("content", content).put("enabled", enabled)

    companion object {
        fun fromJson(o: JSONObject) = Skill(
            id = o.optString("id"), name = o.optString("name"), description = o.optString("description"),
            content = o.optString("content"), enabled = o.optBoolean("enabled", true)
        )
    }
}

/** Perintah pintasan kustom yang dipicu dengan mengetik "/". */
data class CustomCommand(
    val id: String,
    val trigger: String,        // tanpa garis miring, mis. "audit-apk"
    val title: String = "",
    val description: String = "",
    val prompt: String = "",
    val enabled: Boolean = true,
    val builtin: Boolean = false
) {
    val slash: String get() = "/$trigger"

    fun toJson() = JSONObject().put("id", id).put("trigger", trigger).put("title", title)
        .put("description", description).put("prompt", prompt).put("enabled", enabled).put("builtin", builtin)

    companion object {
        fun fromJson(o: JSONObject) = CustomCommand(
            id = o.optString("id"), trigger = o.optString("trigger"), title = o.optString("title"),
            description = o.optString("description"), prompt = o.optString("prompt"),
            enabled = o.optBoolean("enabled", true), builtin = o.optBoolean("builtin", false)
        )
    }
}

/** Preset provider populer agar pengguna tinggal isi API key. */
data class ProviderPreset(
    val name: String,
    val baseUrl: String,
    val protocol: Protocol,
    val mainModel: String = "",
    val fastModel: String = "",
    val hint: String = ""
)

object Providers {
    val presets: List<ProviderPreset> = listOf(
        ProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", Protocol.OPENAI, hint = "Ratusan model: Claude, GPT, Gemini, DeepSeek, Qwen, dll."),
        ProviderPreset("DeepSeek", "https://api.deepseek.com", Protocol.OPENAI, "deepseek-chat", "deepseek-chat", "Model reasoning: deepseek-reasoner"),
        ProviderPreset("Z.AI GLM", "https://api.z.ai/api/paas/v4", Protocol.OPENAI, "glm-4.6", "glm-4.5-flash", "GLM Coding Plan juga mendukung endpoint Anthropic."),
        ProviderPreset("MiniMax", "https://api.minimax.io/v1", Protocol.OPENAI, "MiniMax-M2", "MiniMax-Text-01", "Platform internasional MiniMax."),
        ProviderPreset("Anthropic", "https://api.anthropic.com", Protocol.ANTHROPIC, "claude-sonnet-4-5", "claude-haiku-4-5", "Opsional; butuh API key Anthropic."),
        ProviderPreset("Ollama (lokal)", "http://127.0.0.1:11434/v1", Protocol.OPENAI, hint = "Jalankan `ollama serve` di perangkat/PC yang sama."),
        ProviderPreset("LM Studio (lokal)", "http://127.0.0.1:1234/v1", Protocol.OPENAI, hint = "Aktifkan server lokal di LM Studio."),
        ProviderPreset("Custom", "", Protocol.OPENAI, hint = "Endpoint apa pun yang kompatibel OpenAI atau Anthropic.")
    )
}
