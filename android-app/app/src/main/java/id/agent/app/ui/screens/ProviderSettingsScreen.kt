package id.agent.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.agent.app.data.Protocol
import id.agent.app.data.ProviderConfig
import id.agent.app.data.Providers
import id.agent.app.ui.AppViewModel
import id.agent.app.ui.components.EmptyHint
import id.agent.app.ui.components.FieldLabel
import id.agent.app.ui.components.GlassCard
import id.agent.app.ui.components.Pill
import id.agent.app.ui.components.SectionTitle
import id.agent.app.ui.theme.LocalAgentPalette

/**
 * Manajer Multi-Provider: daftar provider, tambah/edit, preset populer,
 * Test Koneksi, Fetch Models dengan pencarian, dan pemilihan Model Utama & Cepat.
 */
@Composable
fun ProviderSettingsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val st by vm.state.collectAsStateWithLifecycle()
    val p = LocalAgentPalette.current
    var editor by remember { mutableStateOf<ProviderConfig?>(null) }
    var confirmDelete by remember { mutableStateOf<ProviderConfig?>(null) }

    if (editor != null) {
        ProviderEditor(
            vm = vm,
            initial = editor!!,
            isNew = st.providers.none { it.id == editor!!.id },
            onClose = { editor = null; vm.clearProviderTest() }
        )
        return
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(
            title = "Provider & Model",
            subtitle = "Provider aktif: ${st.activeProvider.name}",
            onBack = onBack,
            actions = {
                IconButton(onClick = {
                    vm.clearProviderTest()
                    editor = ProviderConfig(id = vm.newProviderId(), name = "", baseUrl = "", apiKey = "", protocol = Protocol.OPENAI, mainModel = "", fastModel = "")
                }) { Icon(Icons.Rounded.Add, "Tambah provider", tint = p.accent) }
            }
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassCard(padding = 12) {
                Column {
                    Text("ℹ️ Semua data tersimpan lokal di HP ini", style = MaterialTheme.typography.labelMedium, color = p.accentSecond)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "API key tidak pernah dikirim ke server lain selain endpoint provider yang Anda isi sendiri. Aplikasi mendukung format OpenAI Chat Completions dan Anthropic Messages.",
                        style = MaterialTheme.typography.bodySmall, color = p.muted
                    )
                }
            }

            if (st.providers.isEmpty()) {
                EmptyHint("🔌", "Belum ada provider", "Tekan tombol + di kanan atas untuk menambahkan provider AI.")
            }

            st.providers.forEach { cfg ->
                val active = cfg.id == st.activeProvider.id
                val shape = RoundedCornerShape(18.dp)
                Column(
                    Modifier.fillMaxWidth().clip(shape)
                        .background(if (active) p.accent.copy(alpha = 0.10f) else p.glass)
                        .border(1.dp, if (active) p.accent.copy(alpha = 0.5f) else p.glassBorder, shape)
                        .clickable { vm.setActiveProvider(cfg.id) }
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (active) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                            contentDescription = if (active) "Aktif" else "Pilih",
                            tint = if (active) p.accent else p.muted,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(cfg.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                cfg.baseUrl.ifBlank { "(Base URL belum diisi)" },
                                style = MaterialTheme.typography.labelSmall, color = p.muted,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = {
                            vm.clearProviderTest()
                            editor = cfg
                        }) { Icon(Icons.Rounded.Edit, "Edit provider", tint = p.accent, modifier = Modifier.size(20.dp)) }
                        IconButton(onClick = { confirmDelete = cfg }) {
                            Icon(Icons.Rounded.DeleteOutline, "Hapus provider", tint = p.danger, modifier = Modifier.size(20.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Pill(cfg.protocol.label, p.accentSecond)
                        Pill("Utama: ${cfg.mainModel.ifBlank { "belum dipilih" }}", p.accent)
                        if (cfg.fastModel.isNotBlank()) Pill("Cepat: ${cfg.fastModel}", p.warning)
                        if (cfg.models.isNotEmpty()) Pill("${cfg.models.size} model", p.muted)
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            SectionTitle("Preset Cepat")
            Providers.presets.forEach { preset ->
                GlassCard(padding = 12, onClick = {
                    vm.clearProviderTest()
                    editor = ProviderConfig(
                        id = vm.newProviderId(), name = preset.name, baseUrl = preset.baseUrl,
                        protocol = preset.protocol, mainModel = preset.mainModel, fastModel = preset.fastModel
                    )
                }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(preset.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                            if (preset.hint.isNotBlank()) {
                                Text(preset.hint, style = MaterialTheme.typography.labelSmall, color = p.muted)
                            }
                            if (preset.baseUrl.isNotBlank()) {
                                Text(preset.baseUrl, style = MaterialTheme.typography.labelSmall, color = p.accent, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Icon(Icons.Rounded.Add, "Tambah dari preset", tint = p.accent)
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
            title = { Text("Hapus provider?") },
            text = { Text("Provider \"${target.name}\" beserta API key dan daftar model tersimpannya akan dihapus.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteProvider(target.id)
                    confirmDelete = null
                }) { Text("Hapus", color = p.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Batal") } }
        )
    }
}

@Composable
private fun ProviderEditor(vm: AppViewModel, initial: ProviderConfig, isNew: Boolean, onClose: () -> Unit) {
    val st by vm.state.collectAsStateWithLifecycle()
    val p = LocalAgentPalette.current
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var baseUrl by remember(initial.id) { mutableStateOf(initial.baseUrl) }
    var apiKey by remember(initial.id) { mutableStateOf(initial.apiKey) }
    var protocol by remember(initial.id) { mutableStateOf(initial.protocol) }
    var mainModel by remember(initial.id) { mutableStateOf(initial.mainModel) }
    var fastModel by remember(initial.id) { mutableStateOf(initial.fastModel) }
    var extraHeaders by remember(initial.id) { mutableStateOf(initial.extraHeaders) }
    var showKey by remember { mutableStateOf(false) }
    var pickerTarget by remember { mutableStateOf<String?>(null) } // "main" | "fast"

    fun current(): ProviderConfig = initial.copy(
        name = name, baseUrl = baseUrl, apiKey = apiKey, protocol = protocol,
        mainModel = mainModel, fastModel = fastModel, extraHeaders = extraHeaders
    )

    val existing = st.providers.firstOrNull { it.id == initial.id }
    val modelList: List<String> = when {
        st.fetchForProviderId == initial.id && st.fetchedModels.isNotEmpty() -> st.fetchedModels
        existing?.models?.isNotEmpty() == true -> existing!!.models
        else -> initial.models
    }.distinct().sorted()

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(
            title = if (isNew) "Tambah Provider" else "Edit Provider",
            subtitle = name.ifBlank { initial.name.ifBlank { "Provider baru" } },
            onBack = onClose
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Preset (khusus provider baru)
            if (isNew) {
                SectionTitle("Mulai dari preset")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Providers.presets.forEach { preset ->
                        val selected = name == preset.name && baseUrl == preset.baseUrl
                        Pill(
                            text = preset.name, color = p.accent, filled = selected,
                            modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                                name = preset.name; baseUrl = preset.baseUrl; protocol = preset.protocol
                                if (preset.mainModel.isNotBlank()) mainModel = preset.mainModel
                                if (preset.fastModel.isNotBlank()) fastModel = preset.fastModel
                            }
                        )
                    }
                }
            }

            GlassCard(padding = 14) {
                Column {
                    FieldLabel("Nama Provider")
                    OutlinedTextField(
                        value = name, onValueChange = { name = it }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("mis. OpenRouter, DeepSeek, Ollama") }, singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("Base URL")
                    OutlinedTextField(
                        value = baseUrl, onValueChange = { baseUrl = it.trim() }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("https://openrouter.ai/api/v1") }, singleLine = true,
                        shape = RoundedCornerShape(12.dp), textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when {
                            protocol == Protocol.ANTHROPIC -> "Endpoint chat: {Base URL}/v1/messages"
                            baseUrl.trimEnd('/').endsWith("/v1") -> "Endpoint chat: ${baseUrl.trimEnd('/')}/chat/completions"
                            else -> "Endpoint chat: {Base URL}/chat/completions"
                        },
                        style = MaterialTheme.typography.labelSmall, color = p.muted
                    )
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("Protokol API")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Protocol.entries.forEach { pr ->
                            val sel = protocol == pr
                            val shape = RoundedCornerShape(12.dp)
                            Row(
                                Modifier.weight(1f).clip(shape)
                                    .background(if (sel) p.accent.copy(alpha = 0.18f) else p.codeBg)
                                    .border(1.dp, if (sel) p.accent else p.codeBorder, shape)
                                    .clickable { protocol = pr }
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (sel) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                    null, tint = if (sel) p.accent else p.muted, modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (pr == Protocol.OPENAI) "OpenAI Chat" else "Anthropic Messages",
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("API Key")
                    OutlinedTextField(
                        value = apiKey, onValueChange = { apiKey = it.trim() }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("sk-… (boleh kosong untuk Ollama / LM Studio)") }, singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (showKey) "Sembunyikan" else "Tampilkan", tint = p.muted)
                            }
                        }
                    )
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("Header Tambahan (opsional, satu per baris: Nama: Nilai)")
                    OutlinedTextField(
                        value = extraHeaders, onValueChange = { extraHeaders = it }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("HTTP-Referer: https://aplikasi-saya.id\nX-Title: Agent AI") },
                        shape = RoundedCornerShape(12.dp), maxLines = 4,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                }
            }

            // Model
            GlassCard(padding = 14) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Model", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                if (modelList.isNotEmpty()) "${modelList.size} model tersedia" else "Ambil daftar model dari provider atau isi manual",
                                style = MaterialTheme.typography.labelSmall, color = p.muted
                            )
                        }
                        FilledTonalButton(
                            onClick = { vm.fetchModels(current()) },
                            enabled = !st.fetchModelsBusy && baseUrl.isNotBlank(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (st.fetchModelsBusy) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (st.fetchModelsBusy) "Mengambil…" else "Fetch Models", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    st.fetchMessage?.let { msg ->
                        Spacer(Modifier.height(8.dp))
                        val ok = msg.startsWith("Berhasil")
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
                    Spacer(Modifier.height(12.dp))
                    FieldLabel("Model Utama (untuk tugas agent & tool calling)")
                    OutlinedTextField(
                        value = mainModel, onValueChange = { mainModel = it.trim() }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("mis. anthropic/claude-sonnet-4.5") }, singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        trailingIcon = {
                            TextButton(onClick = { pickerTarget = "main" }, enabled = modelList.isNotEmpty()) { Text("Pilih") }
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    FieldLabel("Model Cepat (opsional, untuk tugas ringan)")
                    OutlinedTextField(
                        value = fastModel, onValueChange = { fastModel = it.trim() }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("mis. deepseek-chat / glm-4.5-flash") }, singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        trailingIcon = {
                            TextButton(onClick = { pickerTarget = "fast" }, enabled = modelList.isNotEmpty()) { Text("Pilih") }
                        }
                    )
                }
            }

            // Hasil tes koneksi
            val test = st.providerTest
            if (st.providerTesting) {
                GlassCard(padding = 12) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = p.accent)
                        Spacer(Modifier.width(10.dp))
                        Text("Menguji koneksi ke provider…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            } else if (test != null) {
                val ok = test.ok
                GlassCard(padding = 12) {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, tint = if (ok) p.success else p.danger, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (ok) "Koneksi berhasil" else "Koneksi gagal", style = MaterialTheme.typography.titleSmall, color = if (ok) p.success else p.danger)
                            Spacer(Modifier.height(2.dp))
                            Text(test.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                            if (ok && test.modelsFound > 0) {
                                Text("${test.modelsFound} model terdeteksi.", style = MaterialTheme.typography.labelSmall, color = p.muted)
                            }
                        }
                    }
                }
            }

            // Tombol aksi
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.testProvider(current()) },
                    modifier = Modifier.weight(1f),
                    enabled = !st.providerTesting && baseUrl.isNotBlank(),
                    shape = RoundedCornerShape(14.dp)
                ) { Text("Test Koneksi") }
                Button(
                    onClick = {
                        vm.saveProvider(current())
                        onClose()
                    },
                    modifier = Modifier.weight(1f),
                    enabled = name.isNotBlank() && baseUrl.isNotBlank(),
                    shape = RoundedCornerShape(14.dp)
                ) { Text(if (isNew) "Simpan Provider" else "Simpan Perubahan") }
            }
            if (!isNew) {
                TextButton(
                    onClick = { vm.setActiveProvider(initial.id); onClose() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Jadikan Provider Aktif") }
            }
            Text(
                "Tip: setelah menyimpan, tekan Fetch Models lalu pilih Model Utama. Jika provider mendukung, Anda bisa menekan Test Koneksi lebih dulu untuk memastikan API key dan Base URL benar.",
                style = MaterialTheme.typography.labelSmall, color = p.muted
            )
        }
    }

    val target = pickerTarget
    if (target != null) {
        ModelPickerDialog(
            title = if (target == "main") "Pilih Model Utama" else "Pilih Model Cepat",
            models = modelList,
            current = if (target == "main") mainModel else fastModel,
            onPick = {
                if (target == "main") mainModel = it else fastModel = it
                pickerTarget = null
            },
            onDismiss = { pickerTarget = null }
        )
    }
}

/** Dialog pemilih model dengan kotak pencarian/filter. */
@Composable
fun ModelPickerDialog(
    title: String,
    models: List<String>,
    current: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val p = LocalAgentPalette.current
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, models) {
        if (query.isBlank()) models else models.filter { it.contains(query.trim(), ignoreCase = true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Cari model…") }, singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Search, null, tint = p.muted) },
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.height(6.dp))
                Text("${filtered.size} dari ${models.size} model", style = MaterialTheme.typography.labelSmall, color = p.muted)
                Spacer(Modifier.height(6.dp))
                if (filtered.isEmpty()) {
                    Text("Tidak ada model yang cocok dengan \"$query\".", style = MaterialTheme.typography.bodySmall, color = p.muted, modifier = Modifier.padding(vertical = 16.dp))
                } else {
                    Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                        filtered.forEach { m ->
                            val selected = m == current
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) p.accent.copy(alpha = 0.16f) else Color.Transparent)
                                    .clickable { onPick(m) }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    m, style = MaterialTheme.typography.bodySmall,
                                    color = if (selected) p.accent else MaterialTheme.colorScheme.onSurface,
                                    fontFamily = FontFamily.Monospace, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f)
                                )
                                if (selected) Icon(Icons.Rounded.CheckCircle, "Dipilih", tint = p.accent, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } }
    )
}
