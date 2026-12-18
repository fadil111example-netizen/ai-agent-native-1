package id.agent.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.agent.app.data.McpServerConfig
import id.agent.app.data.McpToolInfo
import id.agent.app.ui.AppViewModel
import id.agent.app.ui.components.EmptyHint
import id.agent.app.ui.components.FieldLabel
import id.agent.app.ui.components.GlassCard
import id.agent.app.ui.components.Pill
import id.agent.app.ui.components.SectionTitle
import id.agent.app.ui.theme.LocalAgentPalette

/**
 * Manajer MCP Server: tambah server HTTP/SSE + header (mis. Authorization Bearer / CONTEXT7_API_KEY),
 * Test & Discover Tools, lihat daftar tool, aktif/nonaktifkan.
 */
@Composable
fun McpManagerScreen(vm: AppViewModel, onBack: () -> Unit) {
    val st by vm.state.collectAsStateWithLifecycle()
    val p = LocalAgentPalette.current
    var editor by remember { mutableStateOf<McpServerConfig?>(null) }
    var confirmDelete by remember { mutableStateOf<McpServerConfig?>(null) }
    var expandedTools by remember { mutableStateOf<Set<String>>(emptySet()) }

    val current = editor
    if (current != null) {
        McpEditor(vm = vm, initial = current, isNew = st.mcpServers.none { it.id == current.id }, onClose = { editor = null })
        return
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(
            title = "MCP Server",
            subtitle = "${st.mcpServers.size} server · ${st.mcpTools.size} tool aktif",
            onBack = onBack,
            actions = {
                IconButton(onClick = {
                    editor = McpServerConfig(id = "", name = "", url = "", headers = emptyMap(), enabled = true, transport = "auto")
                }) { Icon(Icons.Rounded.Add, "Tambah MCP", tint = p.accent) }
            }
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassCard(padding = 12) {
                Column {
                    Text("🧩 Apa itu MCP?", style = MaterialTheme.typography.labelMedium, color = p.accentSecond)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Model Context Protocol memungkinkan agent memakai tool dari server eksternal (mis. Context7 untuk dokumentasi library, database, atau tool kustom Anda). Tool yang ditemukan otomatis bisa dipanggil AI saat chat.",
                        style = MaterialTheme.typography.bodySmall, color = p.muted
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Contoh Context7: URL https://mcp.context7.com/mcp dengan header CONTEXT7_API_KEY: <kunci> atau Authorization: Bearer <kunci>.",
                        style = MaterialTheme.typography.labelSmall, color = p.accent
                    )
                }
            }

            if (st.mcpServers.isEmpty()) {
                EmptyHint("🔌", "Belum ada server MCP", "Tekan tombol + di kanan atas untuk menambahkan server MCP pertama Anda.")
            }

            st.mcpServers.forEach { server ->
                val tools = st.mcpTools.filter { it.serverId == server.id }
                val busy = st.mcpBusyId == server.id
                val msg = st.mcpMessages[server.id]
                val open = expandedTools.contains(server.id)
                val shape = RoundedCornerShape(18.dp)
                Column(
                    Modifier.fillMaxWidth().clip(shape)
                        .background(p.glass)
                        .border(1.dp, if (server.enabled) p.accent.copy(alpha = 0.3f) else p.glassBorder, shape)
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(server.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                if (server.builtin) {
                                    Spacer(Modifier.width(6.dp))
                                    Pill("bawaan", p.accentSecond)
                                }
                            }
                            Text(
                                server.url, style = MaterialTheme.typography.labelSmall, color = p.muted,
                                fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = server.enabled,
                            onCheckedChange = { vm.toggleMcp(server.id, it) }
                        )
                        IconButton(onClick = { editor = server }) {
                            Icon(Icons.Rounded.Edit, "Edit server", tint = p.accent, modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = { confirmDelete = server }) {
                            Icon(Icons.Rounded.DeleteOutline, "Hapus server", tint = p.danger, modifier = Modifier.size(20.dp))
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Pill("${tools.size} tool", if (tools.isNotEmpty()) p.success else p.muted)
                        if (server.headers.isNotEmpty()) Pill("${server.headers.size} header", p.warning)
                        Pill("transport: ${server.transport}", p.accentSecond)
                    }
                    if (msg != null) {
                        Spacer(Modifier.height(8.dp))
                        val ok = !msg.startsWith("Gagal")
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background((if (ok) p.success else p.danger).copy(alpha = 0.12f))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, tint = if (ok) p.success else p.danger, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(msg, style = MaterialTheme.typography.labelSmall, color = if (ok) p.success else p.danger, modifier = Modifier.weight(1f))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(
                            onClick = { vm.discoverMcp(server) },
                            enabled = !busy,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (busy) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (busy) "Menghubungkan…" else "Tes & Ambil Tools", style = MaterialTheme.typography.labelMedium)
                        }
                        if (tools.isNotEmpty()) {
                            TextButton(onClick = {
                                expandedTools = if (open) expandedTools - server.id else expandedTools + server.id
                            }) { Text(if (open) "Sembunyikan tool" else "Lihat ${tools.size} tool") }
                        }
                    }
                    if (open && tools.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        ToolList(tools)
                    }
                }
            }
        }
    }

    val target = confirmDelete
    if (target != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Hapus server MCP?") },
            text = { Text("Server \"${target.name}\" beserta ${vm.mcpToolsFor(target.id).size} tool yang tersimpan akan dihapus.") },
            confirmButton = {
                TextButton(onClick = { vm.deleteMcp(target.id); confirmDelete = null }) { Text("Hapus", color = p.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Batal") } }
        )
    }
}

@Composable
private fun ToolList(tools: List<McpToolInfo>) {
    val p = LocalAgentPalette.current
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, tools) {
        if (query.isBlank()) tools else tools.filter {
            it.name.contains(query.trim(), ignoreCase = true) || it.description.contains(query.trim(), ignoreCase = true)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Cari tool MCP…") }, singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = p.muted) },
            shape = RoundedCornerShape(12.dp)
        )
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
            filtered.forEach { t ->
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(10.dp))
                        .background(p.codeBg.copy(alpha = 0.6f)).padding(horizontal = 10.dp, vertical = 7.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.name, style = MaterialTheme.typography.labelMedium, color = p.accent, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                        if (t.readOnly) Pill("read-only", p.success)
                    }
                    if (t.description.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(t.description.take(260), style = MaterialTheme.typography.labelSmall, color = p.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (filtered.isEmpty()) {
                Text("Tidak ada tool yang cocok.", style = MaterialTheme.typography.labelSmall, color = p.muted, modifier = Modifier.padding(8.dp))
            }
        }
    }
}

@Composable
private fun McpEditor(vm: AppViewModel, initial: McpServerConfig, isNew: Boolean, onClose: () -> Unit) {
    val p = LocalAgentPalette.current
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var url by remember(initial.id) { mutableStateOf(initial.url) }
    var headersText by remember(initial.id) {
        mutableStateOf(initial.headers.entries.joinToString("\n") { "${it.key}: ${it.value}" })
    }
    var transport by remember(initial.id) { mutableStateOf(initial.transport.ifBlank { "auto" }) }
    var enabled by remember(initial.id) { mutableStateOf(initial.enabled) }

    fun parseHeaders(): Map<String, String> {
        val map = linkedMapOf<String, String>()
        headersText.lineSequence().forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                val k = line.substring(0, idx).trim()
                val v = line.substring(idx + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
            }
        }
        return map
    }

    fun build(): McpServerConfig = initial.copy(
        name = name, url = url, headers = parseHeaders(), transport = transport, enabled = enabled
    )

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(title = if (isNew) "Tambah MCP Server" else "Edit MCP Server", subtitle = name.ifBlank { "Server MCP" }, onBack = onClose)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GlassCard(padding = 14) {
                Column {
                    FieldLabel("Nama Server")
                    OutlinedTextField(
                        value = name, onValueChange = { name = it }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("mis. Context7, Filesystem, database-saya") }, singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("URL Endpoint (HTTP / SSE)")
                    OutlinedTextField(
                        value = url, onValueChange = { url = it.trim() }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("https://mcp.context7.com/mcp") }, singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Aplikasi otomatis mencoba Streamable HTTP lalu SSE lama. Untuk server lokal di HP ini, http://127.0.0.1:PORT/mcp diizinkan.",
                        style = MaterialTheme.typography.labelSmall, color = p.muted
                    )
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("Header (opsional, satu per baris: Nama: Nilai)")
                    OutlinedTextField(
                        value = headersText, onValueChange = { headersText = it }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Authorization: Bearer sk-xxxx\nCONTEXT7_API_KEY: xxxx") },
                        shape = RoundedCornerShape(12.dp), maxLines = 5, minLines = 2,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Contoh header Authorization otomatis dikirim apa adanya. Header rahasia disimpan lokal di HP.",
                        style = MaterialTheme.typography.labelSmall, color = p.muted
                    )
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("Transport")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("auto" to "Otomatis", "http" to "HTTP", "sse" to "SSE").forEach { (value, label) ->
                            val sel = transport == value
                            Pill(
                                text = label, color = p.accent, filled = sel,
                                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { transport = value }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Aktifkan server", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                            Text("Tool dari server ini dikirim ke model saat Mode Agent.", style = MaterialTheme.typography.labelSmall, color = p.muted)
                        }
                        Switch(checked = enabled, onCheckedChange = { enabled = it })
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        vm.discoverMcp(build())
                        onClose()
                    },
                    modifier = Modifier.weight(1f),
                    enabled = url.isNotBlank(),
                    shape = RoundedCornerShape(14.dp)
                ) { Text("Simpan & Tes Koneksi") }
                Button(
                    onClick = { vm.saveMcp(build()); onClose() },
                    modifier = Modifier.weight(1f),
                    enabled = name.isNotBlank() && url.isNotBlank(),
                    shape = RoundedCornerShape(14.dp)
                ) { Text("Simpan Saja") }
            }
        }
    }
}
