package id.agent.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import id.agent.app.mcp.McpClientManager
import id.agent.app.mcp.McpServer
import id.agent.app.provider.*
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) { Surface(Modifier.fillMaxSize()) { UjiMesin() } }
        }
    }
}

/** Layar sementara untuk menguji mesin Bagian 2 dan 3. Layar final dibuat di Bagian 6. */
@Composable
fun UjiMesin() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { ProviderRepository(ctx) }
    val mcp = remember { McpClientManager(ctx) }
    var base by remember { mutableStateOf("https://openrouter.ai/api") }
    var key by remember { mutableStateOf("") }
    var anthropic by remember { mutableStateOf(true) }
    var model by remember { mutableStateOf("") }
    var models by remember { mutableStateOf(listOf<String>()) }
    var out by remember { mutableStateOf("") }
    var mName by remember { mutableStateOf("context7") }
    var mUrl by remember { mutableStateOf("https://mcp.context7.com/mcp") }
    var mHeader by remember { mutableStateOf("") }
    fun prov() = Provider("uji", "uji", base.trim(), if (anthropic) Protocol.ANTHROPIC else Protocol.OPENAI, listOf(key.trim()))

    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Uji Mesin", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(base, { base = it }, Modifier.fillMaxWidth(), label = { Text("Base URL (tanpa /v1 untuk Anthropic)") })
        OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("API key") })
        Row { FilterChip(anthropic, { anthropic = true }, { Text("Anthropic") }); Spacer(Modifier.width(8.dp))
            FilterChip(!anthropic, { anthropic = false }, { Text("OpenAI") }) }
        OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("Model (cari / pilih)") })
        models.filter { it.contains(model, true) }.take(12).forEach { TextButton({ model = it }) { Text(it) } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ scope.launch { out = repo.fetchModels(prov()).fold({ models = it; "${it.size} model ditemukan" }, { "Gagal: ${it.message}" }) } }) { Text("Ambil model") }
            Button({ scope.launch { val r = repo.test(prov(), model); out = (if (r.ok) "✓ " else "✗ ") + r.message } }) { Text("Tes koneksi") }
        }
        Button({
            scope.launch {
                out = ""
                val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", "Sebut 3 buah."))
                LlmStreamClient().stream(prov(), key.trim(), model, "Jawab singkat dalam bahasa Indonesia.", msgs, JSONArray())
                    .collect { e -> when (e) {
                        is LlmEvent.Text -> out += e.delta
                        is LlmEvent.Error -> out += "\n[error ${e.code}] ${e.message}"
                        else -> {}
                    } }
            }
        }) { Text("Tes chat streaming") }
        HorizontalDivider()
        OutlinedTextField(mName, { mName = it }, Modifier.fillMaxWidth(), label = { Text("Nama MCP") })
        OutlinedTextField(mUrl, { mUrl = it }, Modifier.fillMaxWidth(), label = { Text("URL MCP") })
        OutlinedTextField(mHeader, { mHeader = it }, Modifier.fillMaxWidth(), label = { Text("Header opsional (Nama: nilai)") })
        Button({
            scope.launch {
                val h = if (':' in mHeader) mapOf(mHeader.substringBefore(':').trim() to mHeader.substringAfter(':').trim()) else emptyMap()
                val r = mcp.discover(McpServer("uji", mName.trim(), mUrl.trim(), h))
                out = r.message + "\n" + r.tools.joinToString("\n") { "• ${it.name}: ${it.description.take(80)}" }
            }
        }) { Text("Tes & temukan tool") }
        Text(out)
    }
}
