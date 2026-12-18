package id.agent.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Penyimpanan preferensi lokal (SharedPreferences) untuk semua konfigurasi aplikasi:
 * daftar provider, provider aktif, izin per-tool, server MCP, mode REA, dan setelan umum.
 * Semua data tetap di HP pengguna — tidak ada server perantara.
 */
class PrefsStore(ctx: Context) {
    private val prefs = ctx.applicationContext.getSharedPreferences("agent_prefs", Context.MODE_PRIVATE)

    // ---------- Setelan umum ----------
    fun settings(): AgentSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AgentSettings()
        return runCatching { AgentSettings.fromJson(JSONObject(raw)) }.getOrDefault(AgentSettings())
    }

    fun saveSettings(s: AgentSettings) {
        prefs.edit().putString(KEY_SETTINGS, s.toJson().toString()).apply()
    }

    // ---------- Provider AI ----------
    fun providers(): List<ProviderConfig> {
        val raw = prefs.getString(KEY_PROVIDERS, "[]") ?: "[]"
        val out = mutableListOf<ProviderConfig>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) out += ProviderConfig.fromJson(arr.getJSONObject(i))
        }
        if (out.isEmpty()) out += ProviderConfig(
            id = "openrouter", name = "OpenRouter", baseUrl = "https://openrouter.ai/api/v1", protocol = Protocol.OPENAI
        )
        return out
    }

    fun saveProviders(list: List<ProviderConfig>) {
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_PROVIDERS, arr.toString()).apply()
        if (activeProviderId().let { id -> list.none { it.id == id } }) {
            prefs.edit().putString(KEY_ACTIVE_PROVIDER, list.firstOrNull()?.id ?: "").apply()
        }
    }

    fun upsertProvider(cfg: ProviderConfig) {
        val list = providers().toMutableList()
        val idx = list.indexOfFirst { it.id == cfg.id }
        if (idx >= 0) list[idx] = cfg else list += cfg
        val hadActive = prefs.getString(KEY_ACTIVE_PROVIDER, null)
        saveProviders(list)
        if (hadActive.isNullOrBlank()) prefs.edit().putString(KEY_ACTIVE_PROVIDER, cfg.id).apply()
    }

    fun deleteProvider(id: String) {
        val list = providers().filterNot { it.id == id }.toMutableList()
        if (list.isEmpty()) list += ProviderConfig(id = "openrouter", name = "OpenRouter", baseUrl = "https://openrouter.ai/api/v1")
        saveProviders(list)
    }

    fun activeProviderId(): String = prefs.getString(KEY_ACTIVE_PROVIDER, "") ?: ""

    fun setActiveProvider(id: String) = prefs.edit().putString(KEY_ACTIVE_PROVIDER, id).apply()

    fun activeProvider(): ProviderConfig {
        val all = providers()
        return all.firstOrNull { it.id == activeProviderId() } ?: all.first()
    }

    // ---------- Izin tool ----------
    fun toolPermission(tool: String): PermissionMode {
        val raw = prefs.getString(KEY_PERMISSIONS, "{}") ?: "{}"
        val name = ToolCatalog.spec(tool)?.name ?: tool
        return runCatching {
            val o = JSONObject(raw)
            if (o.has(name)) PermissionMode.from(o.optString(name)) else null
        }.getOrNull() ?: ToolCatalog.spec(tool)?.defaultMode ?: PermissionMode.ASK
    }

    fun setToolPermission(tool: String, mode: PermissionMode) {
        val raw = prefs.getString(KEY_PERMISSIONS, "{}") ?: "{}"
        val o = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
        val name = ToolCatalog.spec(tool)?.name ?: tool
        o.put(name, mode.name)
        prefs.edit().putString(KEY_PERMISSIONS, o.toString()).apply()
    }

    fun permissionMap(): Map<String, PermissionMode> {
        val raw = prefs.getString(KEY_PERMISSIONS, "{}") ?: "{}"
        val o = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
        return ToolCatalog.builtins.associate { it.name to (if (o.has(it.name)) PermissionMode.from(o.optString(it.name)) else it.defaultMode) }
    }

    // ---------- Server MCP ----------
    fun mcpServers(): List<McpServerConfig> {
        val raw = prefs.getString(KEY_MCPS, "[]") ?: "[]"
        val out = mutableListOf<McpServerConfig>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) out += McpServerConfig.fromJson(arr.getJSONObject(i))
        }
        return out
    }

    fun saveMcpServers(list: List<McpServerConfig>) {
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_MCPS, arr.toString()).apply()
    }

    fun upsertMcp(cfg: McpServerConfig): McpServerConfig {
        val withId = if (cfg.id.isBlank()) cfg.copy(id = UUID.randomUUID().toString().take(8)) else cfg
        val list = mcpServers().filterNot { it.id == withId.id } + withId
        saveMcpServers(list)
        return withId
    }

    /** Menyimpan daftar tool hasil discovery per server: (serverId diikuti daftar McpToolInfo). */
    fun saveMcpTools(serverId: String, tools: List<McpToolInfo>) {
        val all = JSONObject(prefs.getString(KEY_MCP_TOOLS, "{}") ?: "{}")
        val arr = JSONArray()
        tools.forEach {
            arr.put(
                JSONObject().put("serverId", it.serverId).put("serverName", it.serverName).put("name", it.name)
                    .put("title", it.title).put("description", it.description).put("schema", it.schema)
                    .put("readOnly", it.readOnly)
            )
        }
        all.put(serverId, arr)
        prefs.edit().putString(KEY_MCP_TOOLS, all.toString()).apply()
    }

    fun mcpTools(serverId: String): List<McpToolInfo> {
        val all = runCatching { JSONObject(prefs.getString(KEY_MCP_TOOLS, "{}") ?: "{}") }.getOrDefault(JSONObject())
        val arr = all.optJSONArray(serverId) ?: return emptyList()
        val out = mutableListOf<McpToolInfo>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out += McpToolInfo(
                serverId = serverId, serverName = o.optString("serverName"), name = o.optString("name"),
                title = o.optString("title"), description = o.optString("description"),
                schema = o.optString("schema", "{}"), readOnly = o.optBoolean("readOnly")
            )
        }
        return out
    }

    fun allMcpTools(): List<McpToolInfo> {
        val servers = mcpServers().filter { it.enabled }
        return servers.flatMap { mcpTools(it.id).map { t -> t.copy(serverName = it.name) } }
    }

    fun removeMcpTools(serverId: String) {
        val all = runCatching { JSONObject(prefs.getString(KEY_MCP_TOOLS, "{}") ?: "{}") }.getOrDefault(JSONObject())
        all.remove(serverId)
        prefs.edit().putString(KEY_MCP_TOOLS, all.toString()).apply()
    }

    // ---------- Skill & perintah kustom ----------
    fun skills(): List<Skill> {
        val raw = prefs.getString(KEY_SKILLS, "[]") ?: "[]"
        val out = mutableListOf<Skill>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) out += Skill.fromJson(arr.getJSONObject(i))
        }
        return out
    }

    fun saveSkills(list: List<Skill>) {
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_SKILLS, arr.toString()).apply()
    }

    fun commands(): List<CustomCommand> {
        val raw = prefs.getString(KEY_COMMANDS, null)
        if (raw == null) return DefaultCommands.list
        val out = mutableListOf<CustomCommand>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) out += CustomCommand.fromJson(arr.getJSONObject(i))
        }
        return out.ifEmpty { DefaultCommands.list }
    }

    fun saveCommands(list: List<CustomCommand>) {
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_COMMANDS, arr.toString()).apply()
    }

    fun nextId(): String = UUID.randomUUID().toString().replace("-", "").take(10)

    private companion object {
        const val KEY_SETTINGS = "settings_v1"
        const val KEY_PROVIDERS = "providers_v1"
        const val KEY_ACTIVE_PROVIDER = "active_provider_v1"
        const val KEY_PERMISSIONS = "permissions_v1"
        const val KEY_MCPS = "mcp_servers_v1"
        const val KEY_MCP_TOOLS = "mcp_tools_v1"
        const val KEY_SKILLS = "skills_v1"
        const val KEY_COMMANDS = "commands_v1"
    }
}

/** Perintah kustom bawaan supaya pengguna langsung punya pintasan berguna. */
object DefaultCommands {
    val list: List<CustomCommand> = listOf(
        CustomCommand(
            id = "cmd_audit_apk", trigger = "audit-apk", title = "Audit APK",
            description = "Audit keamanan APK: signature, izin, endpoint, hardcoded secret.",
            prompt = "Audit APK yang ada di workspace secara menyeluruh. Gunakan tool Rea aksi=overview lebih dulu untuk membaca manifest, izin, sertifikat, dan statistik DEX, lalu lakukan analisa keamanan: temukan izin berbahaya, endpoint/URL tersembunyi, hardcoded API key, dan konfigurasi berisiko. Sajikan laporan berbahasa Indonesia yang terstruktur dengan tingkat keparahan (Kritis/Tinggi/Sedang/Rendah) dan rekomendasi perbaikan.",
            builtin = true
        ),
        CustomCommand(
            id = "cmd_fix_bug", trigger = "fix-bug", title = "Perbaiki Bug",
            description = "Telusuri bug lalu perbaiki dengan diff yang jelas.",
            prompt = "Telusuri dan perbaiki bug berikut di proyek workspace: \$ARGUMEN\n\nLangkah: (1) cari file yang relevan dengan Grep/Glob, (2) baca kodenya, (3) temukan akar masalahnya, (4) perbaiki dengan Edit, (5) verifikasi. Jelaskan penyebab dan perubahan dalam bahasa Indonesia.",
            builtin = true
        ),
        CustomCommand(
            id = "cmd_ringkas", trigger = "ringkas", title = "Ringkas Proyek",
            description = "Buat ringkasan arsitektur dan struktur proyek.",
            prompt = "Buat ringkasan menyeluruh tentang proyek di workspace: struktur folder, teknologi yang dipakai, file-file penting, alur utama aplikasi, dan potensi masalah. Gunakan ListDir/Read/Audit bila perlu. Tulis dalam bahasa Indonesia yang rapi.",
            builtin = true
        ),
        CustomCommand(
            id = "cmd_review", trigger = "review", title = "Review Kode",
            description = "Review kualitas, keamanan, dan bug pada kode tertentu.",
            prompt = "Lakukan code review mendalam untuk: \$ARGUMEN\n\nPeriksa bug, celah keamanan, masalah performa, dan keterbacaan. Beri temuan dengan format: Lokasi, Masalah, Dampak, Saran perbaikan. Gunakan bahasa Indonesia.",
            builtin = true
        ),
        CustomCommand(
            id = "cmd_jelaskan", trigger = "jelaskan", title = "Jelaskan Kode",
            description = "Jelaskan cara kerja file atau kode tertentu.",
            prompt = "Baca dan jelaskan cara kerja kode berikut secara bertahap dan mudah dipahami: \$ARGUMEN\n\nSertakan alur eksekusi, fungsi utama, dan hal penting yang perlu diketahui. Gunakan bahasa Indonesia.",
            builtin = true
        )
    )
}
