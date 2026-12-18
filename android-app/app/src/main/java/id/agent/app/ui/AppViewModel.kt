package id.agent.app.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import id.agent.app.AgentApp
import id.agent.app.core.AgentEvent
import id.agent.app.core.AgentService
import id.agent.app.core.FetchResult
import id.agent.app.core.LlmStreamClient
import id.agent.app.data.AgentSettings
import id.agent.app.data.CustomCommand
import id.agent.app.data.McpServerConfig
import id.agent.app.data.McpToolInfo
import id.agent.app.data.MessageEntity
import id.agent.app.data.PermissionMode
import id.agent.app.data.ProviderConfig
import id.agent.app.data.SessionEntity
import id.agent.app.data.Skill
import id.agent.app.data.ToolCatalog
import id.agent.app.rea.ReaBridgeStatus
import id.agent.app.ui.components.ToolUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Satu tool yang sedang berjalan / baru selesai di giliran aktif (belum tentu sudah ada di DB). */
data class LiveTool(
    val callId: String,
    val name: String,
    val input: JSONObject,
    val status: ToolUiState,
    val output: String = "",
    val meta: JSONObject = JSONObject(),
    val durationMs: Long = 0
)

/** Lampiran di composer: gambar (base64 untuk vision) atau berkas yang disalin ke folder kerja. */
data class AttachmentItem(
    val id: String,
    val name: String,
    val isImage: Boolean,
    val mediaType: String = "",
    val base64: String = "",
    val savedPath: String = ""
)

data class AppUiState(
    val settings: AgentSettings = AgentSettings(),
    val providers: List<ProviderConfig> = emptyList(),
    val activeProvider: ProviderConfig = ProviderConfig(),
    val sessions: List<SessionEntity> = emptyList(),
    val currentSessionId: String? = null,
    val messages: List<MessageEntity> = emptyList(),
    val running: Boolean = false,
    val status: String? = null,
    val streamingText: String = "",
    val streamingThinking: String = "",
    val liveTools: List<LiveTool> = emptyList(),
    val approval: AgentEvent.ApprovalRequest? = null,
    val attachments: List<AttachmentItem> = emptyList(),
    val agentMode: Boolean = true,
    val permissions: Map<String, PermissionMode> = emptyMap(),
    val mcpServers: List<McpServerConfig> = emptyList(),
    val mcpTools: List<McpToolInfo> = emptyList(),
    val skills: List<Skill> = emptyList(),
    val commands: List<CustomCommand> = emptyList(),
    // Provider
    val providerTest: LlmStreamClient.TestResult? = null,
    val providerTesting: Boolean = false,
    val fetchModelsBusy: Boolean = false,
    val fetchedModels: List<String> = emptyList(),
    val fetchMessage: String? = null,
    val fetchForProviderId: String = "",
    // MCP
    val mcpBusyId: String? = null,
    val mcpMessages: Map<String, String> = emptyMap(),
    // REA Lab
    val reaBridge: ReaBridgeStatus? = null,
    val reaBusy: Boolean = false,
    val reaBridgeTools: List<McpToolInfo> = emptyList(),
    val reaOutput: String = "",
    val reaProgress: String = "",
    val reaFiles: List<String> = emptyList(),
    val reaTermuxOutput: String = "",
    val reaTermuxBusy: Boolean = false,
    // Umpan balik singkat
    val toast: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val container = (app as AgentApp).container
    private val _state = MutableStateFlow(AppUiState())
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private var approvalDeferred: CompletableDeferred<Boolean>? = null
    private var lastReaRequest: Pair<String, JSONObject>? = null

    init {
        reload()
        viewModelScope.launch {
            container.sessions.observeSessions().collect { list ->
                _state.update { it.copy(sessions = list) }
            }
        }
        viewModelScope.launch {
            _state.map { it.currentSessionId }.distinctUntilChanged().flatMapLatest { id ->
                if (id == null) flowOf(emptyList()) else container.sessions.observeMessages(id)
            }.collect { rows ->
                _state.update { it.copy(messages = rows) }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Muat ulang preferensi
    // -----------------------------------------------------------------------

    private fun reload() {
        _state.update {
            it.copy(
                settings = container.prefs.settings(),
                providers = container.providers.all(),
                activeProvider = container.providers.active(),
                permissions = container.prefs.permissionMap(),
                mcpServers = container.prefs.mcpServers(),
                mcpTools = container.prefs.allMcpTools(),
                skills = container.skills.skills(),
                commands = container.skills.commands()
            )
        }
    }

    fun toast(message: String) { _state.update { it.copy(toast = message) } }
    fun consumeToast() { _state.update { it.copy(toast = null) } }

    // -----------------------------------------------------------------------
    // Sesi & percakapan
    // -----------------------------------------------------------------------

    private fun makeTitle(text: String): String {
        val first = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() } ?: "Sesi baru"
        val clean = first.replace(Regex("^/\\S+\\s*"), "").trim().ifBlank { first }
        return clean.take(46).ifBlank { "Sesi baru" } + if (clean.length > 46) "…" else ""
    }

    fun newSession() {
        _state.update { it.copy(currentSessionId = null, messages = emptyList(), liveTools = emptyList(), streamingText = "", streamingThinking = "", status = null, attachments = emptyList()) }
        toast("Sesi baru siap. Mulai dengan mengetik pesan.")
    }

    fun selectSession(id: String) {
        if (_state.value.running) { toast("Hentikan agent terlebih dahulu sebelum berpindah sesi."); return }
        _state.update { it.copy(currentSessionId = id, messages = emptyList(), liveTools = emptyList(), streamingText = "", streamingThinking = "") }
    }

    fun deleteMessage(id: Long) {
        viewModelScope.launch { container.sessions.deleteMessage(id) }
    }

    fun deleteSession(id: String) {
        viewModelScope.launch {
            container.sessions.delete(id)
            if (_state.value.currentSessionId == id) {
                _state.update { it.copy(currentSessionId = null, messages = emptyList()) }
            }
            toast("Sesi dihapus.")
        }
    }

    fun renameSession(id: String, title: String) {
        if (title.isBlank()) return
        viewModelScope.launch { container.sessions.rename(id, title.trim()); toast("Judul sesi diperbarui.") }
    }

    fun workspaceLabel(): String = when {
        container.ws.hasPath() -> "Folder: ${container.prefs.settings().workspacePath}"
        container.ws.hasSaf() -> "Folder SAF: ${container.prefs.settings().workspaceUri.takeLast(30)}"
        else -> "Sandbox aplikasi (folder proyek belum dipilih)"
    }

    fun setAgentMode(enabled: Boolean) { _state.update { it.copy(agentMode = enabled) } }

    fun sendMessage(rawText: String) {
        val st = _state.value
        if (st.running) return
        val text = rawText.trim()
        if (text.isEmpty() && st.attachments.isEmpty()) return
        val provider = st.activeProvider
        val model = provider.mainModel.trim()
        if (provider.baseUrl.isBlank()) { toast("Base URL provider masih kosong. Buka Provider & Model."); return }
        if (model.isBlank()) { toast("Model utama belum dipilih. Buka Provider & Model lalu pilih model."); return }

        val isCommand = text.startsWith("/")
        val expanded = if (isCommand) container.skills.expand(text) else text
        val attachments = st.attachments
        val displayText = if (text.isNotBlank()) text else "Lampiran: " + attachments.joinToString(", ") { it.name }

        viewModelScope.launch {
            val sid = st.currentSessionId ?: container.sessions.createSession(makeTitle(displayText), provider.id, model).also { s ->
                _state.update { it.copy(currentSessionId = s.id, messages = emptyList()) }
            }.id
            // Simpan pesan pengguna
            val images = JSONArray()
            val names = JSONArray()
            val notes = StringBuilder()
            attachments.forEach { a ->
                names.put(a.name)
                if (a.isImage && a.base64.isNotBlank()) {
                    images.put(JSONObject().put("data", a.base64).put("media", a.mediaType))
                } else if (a.savedPath.isNotBlank()) {
                    notes.append("\n\n[Lampiran berkas: ${a.name} — tersimpan di ${a.savedPath}. Gunakan Read/Rea/Archive bila perlu.]")
                }
            }
            val llmText = (if (expanded.isBlank()) "Lihat lampiran berikut." else expanded) + notes
            val data = JSONObject()
                .put("llm_text", llmText)
                .put("images", images)
                .put("attachments", names)
                .put("command", if (isCommand) text.takeWhile { !it.isWhitespace() } else "")
            container.sessions.addMessage(sid, "user", displayText, data)
            val current = container.sessions.session(sid)
            if (current != null && (current.title == "Sesi baru" || current.title.isBlank())) {
                container.sessions.rename(sid, makeTitle(displayText))
            }
            _state.update {
                it.copy(
                    attachments = emptyList(), running = true, status = "Menyiapkan…",
                    streamingText = "", streamingThinking = "", liveTools = emptyList(), approval = null
                )
            }
            AgentService.start(container.app, "Menyiapkan…")

            container.engine.run(
                sessionId = sid,
                provider = provider,
                model = model,
                agentMode = st.agentMode,
                emit = { ev -> handleEvent(sid, ev) },
                onApproval = { req -> awaitApproval(req) }
            )

            approvalDeferred?.cancel()
            approvalDeferred = null
            _state.update {
                it.copy(
                    running = false, status = null, approval = null,
                    streamingText = "", streamingThinking = "", liveTools = emptyList()
                )
            }
            AgentService.stop(container.app)
        }
    }

    private fun handleEvent(sid: String, ev: AgentEvent) {
        when (ev) {
            is AgentEvent.TextDelta -> _state.update { s -> s.copy(streamingText = s.streamingText + ev.text) }
            is AgentEvent.ThinkingDelta -> _state.update { s -> s.copy(streamingThinking = s.streamingThinking + ev.text) }
            is AgentEvent.Status -> {
                _state.update { it.copy(status = ev.text) }
                AgentService.update(container.app, ev.text)
            }
            is AgentEvent.ToolStart -> _state.update { s ->
                val filtered = s.liveTools.filterNot { it.callId == ev.callId }
                s.copy(liveTools = filtered + LiveTool(ev.callId, ev.name, ev.input, ToolUiState.RUNNING))
            }
            is AgentEvent.ToolOutput -> _state.update { s ->
                s.copy(liveTools = s.liveTools.map { t ->
                    if (t.callId == ev.callId) t.copy(output = (t.output + ev.chunk).takeLast(24000)) else t
                })
            }
            is AgentEvent.ToolEnd -> _state.update { s ->
                s.copy(liveTools = s.liveTools.map { t ->
                    if (t.callId == ev.callId) t.copy(
                        status = if (ev.ok) ToolUiState.DONE else ToolUiState.FAILED,
                        output = ev.preview, meta = ev.meta, durationMs = ev.durationMs
                    ) else t
                })
            }
            is AgentEvent.TurnEnd -> _state.update { s ->
                s.copy(streamingText = "", streamingThinking = "", status = "Memproses hasil…")
            }
            is AgentEvent.Done -> {
                _state.update { it.copy(status = null) }
                if (ev.stopReason == "max_steps") {
                    viewModelScope.launch { container.sessions.addMessage(sid, "info", "Batas langkah maksimum tercapai. Ketik \"lanjutkan\" agar agent meneruskan pekerjaan.") }
                }
                viewModelScope.launch { reload() }
            }
            is AgentEvent.Error -> {
                _state.update { it.copy(status = null) }
                viewModelScope.launch { container.sessions.addMessage(sid, "error", ev.message) }
            }
            is AgentEvent.Cancelled -> {
                _state.update { it.copy(status = null) }
                viewModelScope.launch { container.sessions.addMessage(sid, "info", "Dihentikan oleh pengguna.") }
            }
            is AgentEvent.ApprovalRequest -> { /* ditangani lewat onApproval */ }
        }
    }

    private suspend fun awaitApproval(req: AgentEvent.ApprovalRequest): Boolean {
        val d = CompletableDeferred<Boolean>()
        approvalDeferred = d
        _state.update { it.copy(approval = req, status = "Menunggu persetujuan: ${req.name}") }
        AgentService.update(container.app, "Menunggu persetujuan: ${req.name}")
        val result = try { d.await() } catch (e: Exception) { false }
        approvalDeferred = null
        _state.update { it.copy(approval = null) }
        return result
    }

    /** Menjawab dialog persetujuan. `remember=true` menyimpan keputusan sebagai izin permanen tool tersebut. */
    fun resolveApproval(allow: Boolean, remember: Boolean = false) {
        val req = _state.value.approval
        if (remember && req != null) {
            val base = baseTool(req.name)
            container.prefs.setToolPermission(base, if (allow) PermissionMode.ALLOW else PermissionMode.DENY)
            reload()
        }
        val d = approvalDeferred
        approvalDeferred = null
        _state.update { it.copy(approval = null) }
        d?.complete(allow)
    }

    /** Nama tool dasar (MCP → "Mcp") untuk kebijakan izin. */
    fun baseTool(name: String): String = if (name.startsWith("mcp__")) "Mcp" else ToolCatalog.spec(name)?.name ?: name

    fun stopAgent() {
        if (!_state.value.running) return
        _state.update { it.copy(status = "Menghentikan…") }
        container.engine.cancel()
        approvalDeferred?.complete(false)
    }

    // -----------------------------------------------------------------------
    // Lampiran
    // -----------------------------------------------------------------------

    fun addAttachmentUri(uri: Uri) {
        viewModelScope.launch {
            val item = runCatching { withContext(Dispatchers.IO) { readAttachment(uri) } }.getOrNull()
            if (item == null) { toast("Gagal membaca lampiran."); return@launch }
            _state.update { it.copy(attachments = it.attachments + item) }
        }
    }

    private fun readAttachment(uri: Uri): AttachmentItem {
        val resolver = container.app.contentResolver
        var name = "lampiran"
        val mime = resolver.getType(uri) ?: ""
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { name = it }
            }
        }
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Tidak bisa membuka berkas")
        val id = "att_" + System.currentTimeMillis().toString(36) + "_" + (100..999).random()
        return if (mime.startsWith("image/") && bytes.size <= 4_500_000) {
            AttachmentItem(id, name, isImage = true, mediaType = mime, base64 = Base64.encodeToString(bytes, Base64.NO_WRAP))
        } else {
            val dir = File(container.ws.workDir, "uploads").apply { mkdirs() }
            val safe = name.replace(Regex("[^\\w.\\-]"), "_").ifBlank { "berkas" }
            val f = File(dir, "${System.currentTimeMillis().toString(36)}_$safe")
            f.writeBytes(bytes)
            AttachmentItem(id, name, isImage = false, mediaType = mime, savedPath = f.absolutePath)
        }
    }

    fun removeAttachment(id: String) { _state.update { s -> s.copy(attachments = s.attachments.filterNot { it.id == id }) } }

    // -----------------------------------------------------------------------
    // Provider
    // -----------------------------------------------------------------------

    fun newProviderId(): String = "prov_" + container.prefs.nextId()

    fun saveProvider(cfg: ProviderConfig) {
        val clean = cfg.copy(
            name = cfg.name.trim().ifBlank { "Provider" },
            baseUrl = cfg.baseUrl.trim(),
            apiKey = cfg.apiKey.trim(),
            mainModel = cfg.mainModel.trim(),
            fastModel = cfg.fastModel.trim()
        )
        container.providers.save(clean)
        reload()
        toast("Provider \"${clean.name}\" disimpan.")
    }

    fun setActiveProvider(id: String) {
        container.providers.setActive(id)
        reload()
        toast("Provider aktif: ${_state.value.activeProvider.name}")
    }

    fun deleteProvider(id: String) {
        container.providers.delete(id)
        reload()
        _state.update { it.copy(providerTest = null, fetchedModels = emptyList(), fetchMessage = null) }
        toast("Provider dihapus.")
    }

    fun setMainModel(model: String) {
        val active = _state.value.activeProvider
        if (active.id.isBlank()) return
        container.providers.save(active.copy(mainModel = model))
        reload()
        toast("Model utama: $model")
    }

    fun setFastModel(model: String) {
        val active = _state.value.activeProvider
        if (active.id.isBlank()) return
        container.providers.save(active.copy(fastModel = model))
        reload()
        toast("Model cepat: $model")
    }

    fun testProvider(cfg: ProviderConfig) {
        viewModelScope.launch {
            _state.update { it.copy(providerTesting = true, providerTest = null) }
            val result = container.providers.testConnection(cfg)
            _state.update { it.copy(providerTesting = false, providerTest = result) }
        }
    }

    fun fetchModels(cfg: ProviderConfig) {
        viewModelScope.launch {
            _state.update { it.copy(fetchModelsBusy = true, fetchedModels = emptyList(), fetchMessage = null, fetchForProviderId = cfg.id) }
            when (val r = container.providers.fetchModels(cfg)) {
                is FetchResult.Success -> {
                    if (container.prefs.providers().any { it.id == cfg.id }) container.providers.cacheModels(cfg, r.models)
                    reload()
                    _state.update {
                        it.copy(
                            fetchModelsBusy = false, fetchedModels = r.models,
                            fetchMessage = "Berhasil mengambil ${r.models.size} model dalam ${r.latencyMs} ms dari ${r.endpoint}"
                        )
                    }
                }
                is FetchResult.Error -> _state.update {
                    it.copy(fetchModelsBusy = false, fetchedModels = emptyList(), fetchMessage = "Gagal: ${r.message}")
                }
            }
        }
    }

    fun clearProviderTest() { _state.update { it.copy(providerTest = null, fetchMessage = null, fetchedModels = emptyList()) } }

    // -----------------------------------------------------------------------
    // Izin tool & pengaturan
    // -----------------------------------------------------------------------

    fun setPermission(tool: String, mode: PermissionMode) {
        container.prefs.setToolPermission(tool, mode)
        _state.update { it.copy(permissions = container.prefs.permissionMap()) }
    }

    fun setAutoApprove(enabled: Boolean) {
        container.prefs.saveSettings(container.prefs.settings().copy(autoApproveAll = enabled))
        reload()
        toast(if (enabled) "Mode Otonom aktif — semua tool diizinkan otomatis." else "Mode Otonom dimatikan.")
    }

    fun updateSettings(transform: (AgentSettings) -> AgentSettings) {
        val updated = transform(container.prefs.settings())
        container.prefs.saveSettings(updated)
        reload()
    }

    fun setWorkspaceSaf(uri: Uri) {
        container.ws.setSaf(uri)
        reload()
        refreshReaFiles()
        toast("Folder proyek diatur lewat SAF: ${container.ws.describe()}")
    }

    /** Mengatur folder lewat path langsung. Mengembalikan pesan galat, atau null bila berhasil. */
    fun setWorkspacePath(path: String): String? {
        return try {
            container.ws.setPath(path)
            reload()
            refreshReaFiles()
            toast("Folder proyek: ${container.ws.describe()}")
            null
        } catch (e: Exception) {
            e.message ?: "Folder tidak valid."
        }
    }

    fun clearWorkspace() {
        container.ws.clearRoot()
        reload()
        refreshReaFiles()
        toast("Folder proyek dikosongkan. Agent memakai sandbox aplikasi.")
    }

    // -----------------------------------------------------------------------
    // MCP
    // -----------------------------------------------------------------------

    fun saveMcp(server: McpServerConfig): McpServerConfig {
        val saved = container.prefs.upsertMcp(server.copy(name = server.name.trim().ifBlank { "MCP Server" }, url = server.url.trim()))
        reload()
        return saved
    }

    fun deleteMcp(id: String) {
        container.prefs.saveMcpServers(container.prefs.mcpServers().filterNot { it.id == id })
        container.prefs.removeMcpTools(id)
        container.mcp.clearSessions()
        reload()
        toast("Server MCP dihapus.")
    }

    fun toggleMcp(id: String, enabled: Boolean) {
        val srv = container.prefs.mcpServers().firstOrNull { it.id == id } ?: return
        container.prefs.upsertMcp(srv.copy(enabled = enabled))
        reload()
    }

    fun discoverMcp(server: McpServerConfig) {
        viewModelScope.launch {
            val saved = if (server.id.isBlank() || container.prefs.mcpServers().none { it.id == server.id }) saveMcp(server) else server
            _state.update { it.copy(mcpBusyId = saved.id) }
            val res = container.mcp.discover(saved)
            if (res.ok) container.prefs.saveMcpTools(saved.id, res.tools) else container.mcp.clearSessions()
            reload()
            val msg = if (res.ok) {
                "Terhubung (${res.latencyMs} ms, transport ${res.transport.ifBlank { "http" }}). ${res.tools.size} tool ditemukan."
            } else "Gagal: ${res.message}"
            _state.update { it.copy(mcpBusyId = null, mcpMessages = it.mcpMessages + (saved.id to msg)) }
        }
    }

    fun mcpToolsFor(serverId: String): List<McpToolInfo> = _state.value.mcpTools.filter { it.serverId == serverId }

    // -----------------------------------------------------------------------
    // Skill & perintah kustom
    // -----------------------------------------------------------------------

    fun saveSkill(skill: Skill) {
        container.skills.saveSkill(skill)
        reload()
        toast("Skill disimpan.")
    }

    fun deleteSkill(id: String) {
        container.skills.deleteSkill(id)
        reload()
        toast("Skill dihapus.")
    }

    fun toggleSkill(id: String, enabled: Boolean) {
        container.skills.toggleSkill(id, enabled)
        reload()
    }

    fun importSkillUri(uri: Uri) {
        viewModelScope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    val name = runCatching {
                        container.app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        }
                    }.getOrNull() ?: "skill.md"
                    val text = container.app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("Tidak bisa membaca berkas")
                    container.skills.importSkill(name, text)
                }
            }
            res.onSuccess { s ->
                reload()
                toast("Skill \"${s.name}\" diimpor dan diaktifkan.")
            }.onFailure { toast("Gagal mengimpor skill: ${it.message ?: "berkas tidak bisa dibaca"}") }
        }
    }

    fun saveCommand(cmd: CustomCommand) {
        container.skills.saveCommand(cmd)
        reload()
        toast("Perintah disimpan.")
    }

    fun deleteCommand(id: String) {
        container.skills.deleteCommand(id)
        reload()
        toast("Perintah dihapus.")
    }

    fun toggleCommand(id: String, enabled: Boolean) {
        container.skills.toggleCommand(id, enabled)
        reload()
    }

    // -----------------------------------------------------------------------
    // REA Lab
    // -----------------------------------------------------------------------

    fun refreshReaFiles() {
        viewModelScope.launch {
            val files = runCatching { withContext(Dispatchers.IO) { container.ws.findArchives(limit = 40) } }.getOrDefault(emptyList())
            _state.update { it.copy(reaFiles = files) }
        }
    }

    /** Menjalankan aksi REA native lewat AgentToolExecutor (hasil dimasukkan ke `reaOutput`). */
    fun runReaAction(action: String, path: String = "", query: String = "", entry: String = "", filter: String = "", dest: String = "") {
        if (_state.value.reaBusy) return
        val input = JSONObject().put("action", action)
        if (path.isNotBlank()) input.put("path", path)
        if (query.isNotBlank()) input.put("query", query)
        if (entry.isNotBlank()) input.put("entry", entry)
        if (filter.isNotBlank()) input.put("filter", filter)
        if (dest.isNotBlank()) input.put("dest", dest)
        runReaInput(action, input)
    }

    fun rerunRea() {
        val last = lastReaRequest ?: return
        runReaInput(last.first, last.second)
    }

    private fun runReaInput(action: String, input: JSONObject) {
        if (_state.value.reaBusy) return
        lastReaRequest = action to input
        viewModelScope.launch {
            _state.update { it.copy(reaBusy = true, reaOutput = "", reaProgress = "Memulai analisis…") }
            val out = container.executor.execute("Rea", input) { chunk ->
                val line = chunk.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }
                if (line != null) _state.update { it.copy(reaProgress = line.take(160)) }
            }
            _state.update { it.copy(reaBusy = false, reaOutput = out.content, reaProgress = "") }
            if (action == "archive_extract" && out.ok) refreshReaFiles()
        }
    }

    fun testReaBridge() {
        if (_state.value.reaTermuxBusy) return
        viewModelScope.launch {
            _state.update { it.copy(reaTermuxBusy = true, reaTermuxOutput = "Menguji koneksi ke bridge REA Termux…") }
            val st = container.bridge.test()
            _state.update {
                it.copy(
                    reaTermuxBusy = false, reaBridge = st,
                    reaBridgeTools = container.bridge.cached(), reaTermuxOutput = st.message
                )
            }
        }
    }

    fun loadReaBridgeTools() {
        if (_state.value.reaTermuxBusy) return
        viewModelScope.launch {
            _state.update { it.copy(reaTermuxBusy = true, reaTermuxOutput = "Menarik daftar tool REA Termux…") }
            val d = container.bridge.discoverTools()
            _state.update {
                it.copy(
                    reaTermuxBusy = false, reaBridgeTools = container.bridge.cached(),
                    reaBridge = ReaBridgeStatus(d.ok, d.message, d.latencyMs, d.tools.size, container.bridge.activeEndpoint()),
                    reaTermuxOutput = d.message
                )
            }
        }
    }

    fun callReaBridgeTool(tool: String, argsJson: String) {
        if (_state.value.reaTermuxBusy) return
        val args = runCatching { JSONObject(argsJson.ifBlank { "{}" }) }.getOrNull()
        if (args == null) { toast("Argumen harus berupa JSON yang valid, mis. {\"target\":\"...\"}"); return }
        viewModelScope.launch {
            _state.update { it.copy(reaTermuxBusy = true, reaTermuxOutput = "Memanggil tool $tool…") }
            val res = container.bridge.call(tool.trim(), args)
            _state.update { it.copy(reaTermuxBusy = false, reaTermuxOutput = res.text) }
        }
    }

    fun reaSetupGuide(): String = container.bridge.setupGuide()

    fun saveReaSettings(baseUrl: String, apiKey: String, allowAuto: Boolean) {
        updateSettings { it.copy(reaBaseUrl = baseUrl.trim(), reaApiKey = apiKey.trim(), reaAutoUse = allowAuto) }
        _state.update { it.copy(reaBridge = null, reaBridgeTools = emptyList()) }
        toast("Pengaturan REA Termux disimpan.")
    }
}
