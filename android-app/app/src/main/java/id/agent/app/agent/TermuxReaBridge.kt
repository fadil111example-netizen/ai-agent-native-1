package id.agent.app.agent

import id.agent.app.mcp.McpClientManager
import id.agent.app.mcp.McpResult
import id.agent.app.mcp.McpServer

/** REA penuh (morluto/rea) lewat rea-bridge.mjs di Termux/Debian: didaftarkan sebagai server MCP bernama "rea". */
class TermuxReaBridge(private val mcp: McpClientManager) {
    companion object {
        const val ID = "rea-termux"
        const val DEFAULT_URL = "http://127.0.0.1:7860/mcp"
    }

    fun isConfigured() = mcp.servers().any { it.id == ID }

    suspend fun connect(token: String, url: String = DEFAULT_URL): McpResult {
        val s = McpServer(ID, "rea", url.trim(), mapOf("Authorization" to "Bearer ${token.trim()}"), true)
        val r = mcp.discover(s)
        if (r.ok) mcp.save(s)
        return r.copy(message = if (r.ok) "REA terhubung: ${r.tools.size} tool" else "REA belum jalan di Termux: ${r.message}")
    }

    fun disconnect() = mcp.delete(ID)
}
