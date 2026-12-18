package id.agent.app.core

import android.content.Context
import id.agent.app.data.PrefsStore
import id.agent.app.data.SessionDatabase
import id.agent.app.data.SessionRepository
import id.agent.app.rea.NativeReaEngine
import id.agent.app.rea.TermuxReaBridge
import id.agent.app.tools.AgentToolExecutor
import id.agent.app.tools.WorkspaceRouter
import java.io.File

/**
 * Wadah dependensi tunggal (manual DI, tanpa framework berat).
 * Dibuat sekali di AgentApp dan dipakai bersama oleh ViewModel serta Service.
 */
class AppContainer private constructor(ctx: Context) {

    val app: Context = ctx.applicationContext
    val prefs: PrefsStore = PrefsStore(app)
    val db: SessionDatabase = SessionDatabase.get(app)
    val sessions: SessionRepository = SessionRepository(db)
    val llm: LlmStreamClient = LlmStreamClient()
    val providers: ProviderRepository = ProviderRepository(prefs, llm)
    val mcp: McpClientManager = McpClientManager()
    val ws: WorkspaceRouter = WorkspaceRouter(app, prefs)
    val rea: NativeReaEngine = NativeReaEngine(prefs, File(app.cacheDir, "rea").apply { mkdirs() })
    val bridge: TermuxReaBridge = TermuxReaBridge(prefs, mcp)
    val skills: SkillCommandManager = SkillCommandManager(prefs)
    val executor: AgentToolExecutor = AgentToolExecutor(prefs, ws, rea, mcp, bridge)
    val engine: AgentEngine = AgentEngine(sessions, prefs, llm, providers, executor, skills, ws)

    companion object {
        @Volatile private var instance: AppContainer? = null

        fun from(ctx: Context): AppContainer =
            instance ?: synchronized(this) {
                instance ?: AppContainer(ctx.applicationContext).also { instance = it }
            }
    }
}
