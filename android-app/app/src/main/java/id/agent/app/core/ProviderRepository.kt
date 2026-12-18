package id.agent.app.core

import id.agent.app.data.McpServerConfig
import id.agent.app.data.McpToolInfo
import id.agent.app.data.PrefsStore
import id.agent.app.data.ProviderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Hasil uji koneksi + discovery model dari provider AI. */
sealed class FetchResult {
    data class Success(val models: List<String>, val latencyMs: Long, val endpoint: String) : FetchResult()
    data class Error(val message: String) : FetchResult()
}

/**
 * Repositori provider AI: menyimpan provider aktif, mengambil daftar model dari /models,
 * dan menguji koneksi. Semua panggilan jaringan berjalan di Dispatchers.IO.
 */
class ProviderRepository(
    private val prefs: PrefsStore,
    private val client: LlmStreamClient = LlmStreamClient()
) {
    fun all(): List<ProviderConfig> = prefs.providers()
    fun active(): ProviderConfig = prefs.activeProvider()
    fun setActive(id: String) = prefs.setActiveProvider(id)
    fun save(cfg: ProviderConfig) = prefs.upsertProvider(cfg)
    fun delete(id: String) = prefs.deleteProvider(id)

    /** Mengambil daftar model dari endpoint /v1/models provider. */
    suspend fun fetchModels(cfg: ProviderConfig): FetchResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        try {
            val models = client.fetchModels(cfg)
            FetchResult.Success(models.sorted(), System.currentTimeMillis() - start, client.modelsEndpoint(cfg))
        } catch (e: LlmHttpException) {
            FetchResult.Error(e.message ?: "Gagal mengambil model.")
        } catch (e: Exception) {
            FetchResult.Error(Net.friendlyError(e))
        }
    }

    /** Menguji latensi + validitas API key. */
    suspend fun testConnection(cfg: ProviderConfig): LlmStreamClient.TestResult = withContext(Dispatchers.IO) {
        client.testConnection(cfg)
    }

    /** Menyimpan daftar model yang berhasil diambil ke konfigurasi provider. */
    fun cacheModels(cfg: ProviderConfig, models: List<String>) {
        if (models.isNotEmpty()) prefs.upsertProvider(cfg.copy(models = models))
    }
}
