package id.agent.app.core

import id.agent.app.data.MessageEntity
import id.agent.app.data.PermissionMode
import id.agent.app.data.PrefsStore
import id.agent.app.data.ProviderConfig
import id.agent.app.data.SessionRepository
import id.agent.app.data.ToolCatalog
import id.agent.app.tools.AgentToolExecutor
import id.agent.app.tools.ToolOutcome
import id.agent.app.tools.WorkspaceRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Semua peristiwa yang dikirim AgentEngine ke UI selama satu giliran percakapan. */
sealed class AgentEvent {
    data class TextDelta(val text: String) : AgentEvent()
    data class ThinkingDelta(val text: String) : AgentEvent()
    data class Status(val text: String) : AgentEvent()
    data class ToolStart(val callId: String, val name: String, val input: JSONObject) : AgentEvent()
    data class ToolOutput(val callId: String, val name: String, val chunk: String) : AgentEvent()
    data class ToolEnd(
        val callId: String,
        val name: String,
        val ok: Boolean,
        val preview: String,
        val meta: JSONObject,
        val durationMs: Long
    ) : AgentEvent()
    data class ApprovalRequest(val id: String, val name: String, val input: JSONObject, val preview: JSONObject) : AgentEvent()
    /** Satu giliran model selesai dan jawabannya sudah tersimpan di database. */
    data class TurnEnd(val text: String, val thinking: String) : AgentEvent()
    data class Done(val stopReason: String, val inputTokens: Int, val outputTokens: Int, val model: String) : AgentEvent()
    data class Error(val message: String, val httpCode: Int = 0) : AgentEvent()
    data class Cancelled(val reason: String = "") : AgentEvent()
}

/**
 * Mesin agent gaya Claude Code: loop panggil model -> tool -> hasil tool -> model -> jawaban akhir.
 *
 * Engine tidak menyentuh UI. Peristiwa dikirim lewat `emit` (non-suspend, aman dipanggil dari
 * thread mana pun — ViewModel memperbarui StateFlow dengan update atomik). Persetujuan tool
 * diminta lewat `onApproval` (suspend). Semua riwayat disimpan ke Room.
 */
class AgentEngine(
    private val repo: SessionRepository,
    private val prefs: PrefsStore,
    private val llm: LlmStreamClient,
    private val providerRepo: ProviderRepository,
    private val executor: AgentToolExecutor,
    private val skillMgr: SkillCommandManager,
    private val ws: WorkspaceRouter
) {

    @Volatile private var currentCall: okhttp3.Call? = null
    @Volatile private var cancelled = false

    /** Membatalkan panggilan model yang sedang berjalan (dipanggil dari tombol Stop). */
    fun cancel() {
        cancelled = true
        Net.cancelQuietly(currentCall)
        currentCall = null
    }

    /**
     * Menyusun ulang riwayat percakapan dari database menjadi format pesan LLM.
     * Baris "tool" digabung menjadi pasangan ToolUse + ToolResult.
     */
    fun rebuildHistory(rows: List<MessageEntity>): List<LlmMessage> {
        val out = mutableListOf<LlmMessage>()
        var pendingUses: MutableList<LlmBlock.ToolUse>? = null
        var pendingResults: MutableList<LlmBlock.ToolResult>? = null
        fun flushTools() {
            val u = pendingUses
            val r = pendingResults
            if (u != null && u.isNotEmpty()) out += LlmMessage("assistant", u.toList())
            if (r != null && r.isNotEmpty()) out += LlmMessage("user", r.toList())
            pendingUses = null
            pendingResults = null
        }
        for (row in rows) {
            when (row.kind) {
                "user" -> {
                    flushTools()
                    val data = runCatching { JSONObject(row.data) }.getOrDefault(JSONObject())
                    val blocks = mutableListOf<LlmBlock>()
                    val llmText = data.optString("llm_text").ifBlank { row.text }
                    if (llmText.isNotBlank()) blocks += LlmBlock.Text(llmText)
                    data.optJSONArray("images")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val b64 = o.optString("data")
                            if (b64.isNotBlank()) blocks += LlmBlock.Image(b64, o.optString("media", "image/png"))
                        }
                    }
                    if (blocks.isNotEmpty()) out += LlmMessage("user", blocks)
                }
                "assistant" -> {
                    flushTools()
                    if (row.text.isNotBlank()) out += LlmMessage("assistant", listOf(LlmBlock.Text(row.text)))
                }
                "tool" -> {
                    val data = runCatching { JSONObject(row.data) }.getOrDefault(JSONObject())
                    val id = data.optString("tool_use_id").ifBlank { "call_${row.id}" }
                    val name = data.optString("name").ifBlank { "Tool" }
                    val input = data.optJSONObject("input") ?: JSONObject()
                    val isErr = data.optBoolean("is_error", false) || !data.optBoolean("ok", true)
                    if (pendingUses == null) pendingUses = mutableListOf()
                    if (pendingResults == null) pendingResults = mutableListOf()
                    pendingUses!!.add(LlmBlock.ToolUse(id, name, input))
                    pendingResults!!.add(LlmBlock.ToolResult(id, row.text, isErr))
                }
                else -> { /* thinking, error, info, summary tidak dikirim ulang ke model */ }
            }
        }
        flushTools()
        return out
    }

    /**
     * Menjalankan satu giliran pengguna hingga selesai.
     * Pesan pengguna terakhir harus SUDAH tersimpan di database sebelum fungsi ini dipanggil.
     */
    suspend fun run(
        sessionId: String,
        provider: ProviderConfig,
        model: String,
        agentMode: Boolean,
        emit: (AgentEvent) -> Unit,
        onApproval: suspend (AgentEvent.ApprovalRequest) -> Boolean
    ) {
        cancelled = false
        val settings = prefs.settings()
        val mcpTools = if (agentMode) prefs.allMcpTools().take(80) else emptyList()
        val system = SystemPrompt.build(
            settings = settings,
            model = model,
            providerName = provider.name,
            protocolLabel = provider.protocol.label,
            workspaceDesc = ws.describe(),
            skillsPrompt = skillMgr.skillsPrompt(),
            mcpTools = mcpTools,
            agentMode = agentMode,
            reaTermuxReady = settings.reaAutoUse && agentMode
        )
        val tools = if (agentMode) executor.definitions(mcpTools) else emptyList()

        val convo = rebuildHistory(repo.messages(sessionId)).toMutableList()
        var totalIn = 0
        var totalOut = 0
        var lastModel = model
        val maxSteps = settings.maxSteps.coerceIn(4, 80)

        try {
            for (step in 1..maxSteps) {
                currentCoroutineContext().ensureActive()
                if (cancelled) { emit(AgentEvent.Cancelled()); return }
                emit(AgentEvent.Status(if (step == 1) "Menghubungi model…" else "Langkah $step: menghubungi model…"))

                val thinkingBuf = StringBuilder()
                val streamCb = object : LlmStreamCallback {
                    override fun onText(delta: String) { emit(AgentEvent.TextDelta(delta)) }
                    override fun onThinking(delta: String) { thinkingBuf.append(delta); emit(AgentEvent.ThinkingDelta(delta)) }
                    override fun onStatus(status: String) { if (status != "reasoning") emit(AgentEvent.Status(status)) }
                }
                val turn = withContext(Dispatchers.IO) {
                    llm.stream(
                        cfg = provider,
                        model = model,
                        system = system,
                        messages = convo.toList(),
                        tools = tools,
                        temperature = settings.temperature,
                        maxTokens = 8192,
                        callback = streamCb,
                        callRef = { currentCall = it }
                    )
                }
                currentCall = null

                totalIn += turn.inputTokens
                totalOut += turn.outputTokens
                if (turn.model.isNotBlank()) lastModel = turn.model

                val thinkingText = thinkingBuf.toString()
                if (thinkingText.isNotBlank()) repo.addMessage(sessionId, "thinking", thinkingText)
                if (turn.text.isNotBlank()) repo.addMessage(sessionId, "assistant", turn.text)
                emit(AgentEvent.TurnEnd(turn.text, thinkingText))

                // Tidak ada tool yang dipanggil -> selesai.
                if (turn.toolUses.isEmpty()) {
                    if (totalIn + totalOut > 0) repo.addTokens(sessionId, totalIn + totalOut)
                    emit(AgentEvent.Done(turn.stopReason.ifBlank { "stop" }, totalIn, totalOut, lastModel))
                    return
                }
                if (!agentMode) {
                    // Model mencoba memanggil tool padahal mode Chat — hentikan dengan aman.
                    if (totalIn + totalOut > 0) repo.addTokens(sessionId, totalIn + totalOut)
                    emit(AgentEvent.Done("tools_disabled", totalIn, totalOut, lastModel))
                    return
                }

                val uses = mutableListOf<LlmBlock.ToolUse>()
                val results = mutableListOf<LlmBlock.ToolResult>()

                for (tu in turn.toolUses) {
                    currentCoroutineContext().ensureActive()
                    if (cancelled) { emit(AgentEvent.Cancelled()); return }
                    val baseName = baseToolName(tu.name)
                    val mode = if (settings.autoApproveAll) PermissionMode.ALLOW else prefs.toolPermission(baseName)

                    var outcome: ToolOutcome? = null
                    when (mode) {
                        PermissionMode.DENY -> {
                            outcome = ToolOutcome(
                                content = "Ditolak pengguna (kebijakan tool: Tolak). Jangan ulangi tool ini; gunakan pendekatan lain atau jelaskan kepada pengguna.",
                                isError = true, ok = false
                            )
                            emit(AgentEvent.ToolStart(tu.id, tu.name, tu.input))
                        }
                        PermissionMode.ASK -> {
                            val approved = onApproval(AgentEvent.ApprovalRequest(tu.id, tu.name, tu.input, approvalPreview(tu.name, tu.input)))
                            if (!approved) {
                                outcome = ToolOutcome(
                                    content = "Ditolak pengguna. Jangan ulangi tool ini; gunakan pendekatan lain atau tanyakan kebutuhan pengguna.",
                                    isError = true, ok = false
                                )
                                emit(AgentEvent.ToolStart(tu.id, tu.name, tu.input))
                            }
                        }
                        PermissionMode.ALLOW -> { /* langsung jalankan */ }
                    }

                    if (outcome == null) {
                        emit(AgentEvent.ToolStart(tu.id, tu.name, tu.input))
                        outcome = executor.execute(tu.name, tu.input) { chunk ->
                            emit(AgentEvent.ToolOutput(tu.id, tu.name, chunk))
                        }
                    }

                    val isErr = outcome.isError || !outcome.ok
                    emit(
                        AgentEvent.ToolEnd(
                            callId = tu.id, name = tu.name, ok = !isErr,
                            preview = outcome.content.take(900), meta = outcome.uiMeta, durationMs = outcome.durationMs
                        )
                    )

                    // Simpan ke database sebagai satu baris "tool".
                    val data = JSONObject()
                        .put("tool_use_id", tu.id)
                        .put("name", tu.name)
                        .put("input", tu.input)
                        .put("ok", !isErr)
                        .put("is_error", isErr)
                        .put("meta", outcome.uiMeta)
                        .put("duration_ms", outcome.durationMs)
                    repo.addMessage(sessionId, "tool", outcome.content, data)

                    uses += LlmBlock.ToolUse(tu.id, tu.name, tu.input)
                    results += LlmBlock.ToolResult(tu.id, outcome.content, isErr)
                }

                convo += LlmMessage("assistant", uses)
                convo += LlmMessage("user", results)
            }

            // Batas langkah tercapai.
            if (totalIn + totalOut > 0) repo.addTokens(sessionId, totalIn + totalOut)
            emit(AgentEvent.Status("Batas langkah maksimum ($maxSteps) tercapai."))
            emit(AgentEvent.Done("max_steps", totalIn, totalOut, lastModel))
        } catch (e: CancellationException) {
            emit(AgentEvent.Cancelled())
        } catch (e: LlmHttpException) {
            val msg = e.message ?: Net.describeHttpError(e.code, "")
            val friendly = if (msg.startsWith("HTTP ")) msg else "HTTP ${e.code} — $msg"
            if (cancelled) emit(AgentEvent.Cancelled()) else emit(AgentEvent.Error(friendly, e.code))
        } catch (e: Exception) {
            if (cancelled) emit(AgentEvent.Cancelled())
            else emit(AgentEvent.Error(Net.friendlyError(e)))
        } finally {
            currentCall = null
        }
    }

    private fun baseToolName(name: String): String {
        if (name.startsWith("mcp__")) return "Mcp"
        return ToolCatalog.spec(name)?.name ?: name
    }

    /** Ringkasan input untuk dialog persetujuan (diff untuk Edit, perintah untuk Shell, dst.). */
    private fun approvalPreview(name: String, input: JSONObject): JSONObject {
        val base = baseToolName(name)
        return when (base) {
            "Edit" -> JSONObject()
                .put("type", "diff")
                .put("file", input.optString("file_path"))
                .put("old", input.optString("old_string"))
                .put("new", input.optString("new_string"))
                .put("replace_all", input.optBoolean("replace_all", false))
            "Write" -> JSONObject()
                .put("type", "write")
                .put("file", input.optString("file_path"))
                .put("append", input.optBoolean("append", false))
                .put("bytes", input.optString("content").toByteArray(Charsets.UTF_8).size)
                .put("preview", input.optString("content").take(4000))
            "Shell" -> JSONObject()
                .put("type", "shell")
                .put("command", input.optString("command"))
                .put("cwd", input.optString("cwd"))
                .put("timeout_sec", input.optInt("timeout_sec", 45))
            "Archive" -> JSONObject()
                .put("type", "archive")
                .put("action", input.optString("action"))
                .put("path", input.optString("path"))
                .put("dest", input.optString("dest"))
                .put("entry", input.optString("entry"))
            "Rea" -> JSONObject()
                .put("type", "rea")
                .put("action", input.optString("action"))
                .put("path", input.optString("path"))
                .put("tool", input.optString("tool"))
            else -> JSONObject().put("type", "generic").put("input", input)
        }
    }
}
