package id.agent.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.agent.app.data.CustomCommand
import id.agent.app.data.MessageEntity
import id.agent.app.ui.AppViewModel
import id.agent.app.ui.components.CopyButton
import id.agent.app.ui.components.GlassCard
import id.agent.app.ui.components.MarkdownText
import id.agent.app.ui.components.Pill
import id.agent.app.ui.components.SectionTitle
import id.agent.app.ui.components.StatusRibbon
import id.agent.app.ui.components.ThinkingIndicator
import id.agent.app.ui.components.ToolCard
import id.agent.app.ui.components.ToolUiState
import id.agent.app.ui.theme.LocalAgentPalette
import org.json.JSONObject

/**
 * Layar utama chat agent: daftar pesan, kartu tool live, indikator berpikir,
 * dialog persetujuan tool, composer dengan lampiran dan saran perintah "/".
 */
@Composable
fun ChatAgentScreen(vm: AppViewModel) {
    val st by vm.state.collectAsStateWithLifecycle()
    val p = LocalAgentPalette.current
    val context = LocalContext.current
    val listState = rememberLazyListState()

    var input by rememberSaveable { mutableStateOf("") }
    var showSessions by remember { mutableStateOf(false) }
    var showCommands by remember { mutableStateOf(false) }
    var openPlus by remember { mutableStateOf(false) }
    var showPathDialog by remember { mutableStateOf(false) }
    var pathInput by remember { mutableStateOf("") }
    var pathError by remember { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current

    // Pemilih folder via SAF
    val safPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            vm.setWorkspaceSaf(uri)
        }
    }
    // Pemilih lampiran (gambar / berkas / ZIP / APK)
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.addAttachmentUri(uri)
    }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(Unit) {
        vm.refreshReaFiles()
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!granted) runCatching { notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    // Saran perintah saat mengetik "/"
    val cmdSuggestions = remember(input, st.commands) {
        if (input.startsWith("/") && !input.contains(' ') && !input.contains('\n'))
            st.commands.filter { it.enabled && it.slash.startsWith(input, ignoreCase = true) }
        else emptyList()
    }
    LaunchedEffect(cmdSuggestions.size, input) { showCommands = cmdSuggestions.isNotEmpty() && input.startsWith("/") }

    // Auto-scroll saat ada streaming / pesan baru
    val liveVisible = st.running || st.streamingText.isNotEmpty() || st.liveTools.isNotEmpty()
    val totalRows = st.messages.size + if (liveVisible) 1 else 0
    LaunchedEffect(totalRows, st.streamingText.length, st.liveTools.size) {
        if (totalRows > 0) runCatching { listState.animateScrollToItem((totalRows - 1).coerceAtLeast(0)) }
    }

    val subtitle = buildString {
        append(st.activeProvider.name)
        if (st.activeProvider.mainModel.isNotBlank()) append(" · ").append(st.activeProvider.mainModel)
        append(" · ").append(if (st.agentMode) "Mode Agent" else "Mode Chat")
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            Column {
                TopBar(
                    title = "Agent AI",
                    subtitle = subtitle,
                    onBack = if (st.currentSessionId != null) ({ showSessions = true }) else null,
                    actions = {
                        IconButton(onClick = { vm.newSession() }) {
                            Icon(Icons.Rounded.AddComment, "Sesi baru", tint = MaterialTheme.colorScheme.onSurface)
                        }
                        IconButton(onClick = { showSessions = true }) {
                            Box {
                                Icon(Icons.Rounded.History, "Riwayat sesi", tint = MaterialTheme.colorScheme.onSurface)
                                if (st.sessions.isNotEmpty()) {
                                    Box(Modifier.size(7.dp).clip(CircleShape).background(p.accentSecond).align(Alignment.TopEnd))
                                }
                            }
                        }
                        IconButton(onClick = { pathError = null; pathInput = ""; showPathDialog = true }) {
                            Icon(Icons.Rounded.Tune, "Folder proyek", tint = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.FolderOpen, null, tint = p.muted, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            vm.workspaceLabel(), style = MaterialTheme.typography.labelSmall, color = p.muted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(p.glass)
                            .border(1.dp, p.glassBorder, RoundedCornerShape(50))
                            .clickable { vm.setAgentMode(!st.agentMode) }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (st.agentMode) "🤖 Agent" else "💬 Chat",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (st.agentMode) p.accent else p.muted,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        },
        bottomBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                // Saran perintah "/"
                if (showCommands && cmdSuggestions.isNotEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(16.dp))
                            .background(p.glass).border(1.dp, p.glassBorder, RoundedCornerShape(16.dp))
                            .heightIn(max = 210.dp).verticalScroll(rememberScrollState()).padding(6.dp)
                    ) {
                        cmdSuggestions.take(8).forEach { c ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                    input = c.slash + " "
                                    showCommands = false
                                }.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(c.slash, style = MaterialTheme.typography.labelLarge, color = p.accent, fontFamily = FontFamily.Monospace)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(c.title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                                    Text(
                                        c.description, style = MaterialTheme.typography.labelSmall, color = p.muted,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
                // Strip status saat berjalan
                if (st.running) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusRibbon(st.status ?: "Sedang bekerja…")
                    }
                }
                // Lampiran
                if (st.attachments.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        st.attachments.forEach { a ->
                            Row(
                                Modifier.clip(RoundedCornerShape(50)).background(p.glass).border(1.dp, p.glassBorder, RoundedCornerShape(50))
                                    .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    (if (a.isImage) "🖼️ " else "📎 ") + a.name.take(26),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface
                                )
                                IconButton(onClick = { vm.removeAttachment(a.id) }, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Rounded.Close, "Hapus lampiran", tint = p.danger, modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
                // Composer
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp).imePadding(),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Box {
                        IconButton(onClick = { openPlus = true }, modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Rounded.AddCircleOutline, "Lampiran dan folder", tint = p.accent, modifier = Modifier.size(27.dp))
                        }
                        DropdownMenu(expanded = openPlus, onDismissRequest = { openPlus = false }) {
                            DropdownMenuItem(
                                text = { Text("Pilih Gambar") },
                                leadingIcon = { Icon(Icons.Rounded.Image, null) },
                                onClick = { openPlus = false; runCatching { filePicker.launch(arrayOf("image/*")) } }
                            )
                            DropdownMenuItem(
                                text = { Text("Pilih Berkas / ZIP / APK") },
                                leadingIcon = { Icon(Icons.Rounded.AttachFile, null) },
                                onClick = { openPlus = false; runCatching { filePicker.launch(arrayOf("*/*")) } }
                            )
                            DropdownMenuItem(
                                text = { Text("Pilih Folder Proyek (SAF)") },
                                leadingIcon = { Icon(Icons.Rounded.DriveFileMove, null) },
                                onClick = { openPlus = false; runCatching { safPicker.launch(null) } }
                            )
                            DropdownMenuItem(
                                text = { Text("Path Langsung / SD Card…") },
                                leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) },
                                onClick = { openPlus = false; pathError = null; pathInput = ""; showPathDialog = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Kosongkan Folder Proyek") },
                                leadingIcon = { Icon(Icons.Rounded.Close, null) },
                                onClick = { openPlus = false; vm.clearWorkspace() }
                            )
                        }
                    }
                    TextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(
                                if (st.agentMode) "Perintah, pertanyaan, atau / untuk pintasan…" else "Tulis pertanyaan…",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        shape = RoundedCornerShape(24.dp),
                        maxLines = 6,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = p.glass,
                            unfocusedContainerColor = p.glass,
                            disabledContainerColor = p.glass,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent
                        )
                    )
                    Spacer(Modifier.width(6.dp))
                    if (st.running) {
                        FilledIconButton(
                            onClick = { vm.stopAgent() },
                            modifier = Modifier.size(46.dp),
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = p.danger)
                        ) { Icon(Icons.Rounded.Stop, "Hentikan", tint = Color.White) }
                    } else {
                        FilledIconButton(
                            onClick = {
                                val text = input
                                if (text.isNotBlank() || st.attachments.isNotEmpty()) {
                                    input = ""
                                    showCommands = false
                                    focusManager.clearFocus()
                                    vm.sendMessage(text)
                                }
                            },
                            modifier = Modifier.size(46.dp),
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = p.accent)
                        ) { Icon(Icons.Rounded.ArrowUpward, "Kirim", tint = Color.White) }
                    }
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Banner Mode Otonom
            if (st.settings.autoApproveAll && st.agentMode) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp).clip(RoundedCornerShape(10.dp))
                        .background(p.warning.copy(alpha = 0.14f)).clickable { vm.setAutoApprove(false) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("⚡", fontSize = 12.sp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Mode Otonom aktif — semua tool diizinkan otomatis. Ketuk untuk mematikan.",
                        style = MaterialTheme.typography.labelSmall, color = p.warning, modifier = Modifier.weight(1f)
                    )
                }
            }
            if (st.messages.isEmpty() && !st.running && st.streamingText.isEmpty()) {
                ChatWelcome(
                    hasProvider = st.activeProvider.baseUrl.isNotBlank() && st.activeProvider.mainModel.isNotBlank(),
                    workspaceReady = st.settings.workspacePath.isNotBlank() || st.settings.workspaceUri.isNotBlank(),
                    onPickFolder = { runCatching { safPicker.launch(null) } },
                    onSendSuggestion = { text -> vm.sendMessage(text) },
                    commands = st.commands.filter { it.enabled }.take(5)
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(st.messages, key = { it.id }) { row ->
                        MessageRow(row = row, onDelete = { vm.deleteMessage(row.id) })
                    }
                    if (liveVisible) {
                        item(key = "live") {
                            LiveTurnArea(vm)
                        }
                    }
                }
            }
        }
    }

    if (showSessions) SessionSheet(vm = vm, onDismiss = { showSessions = false })

    val approval = st.approval
    if (approval != null) {
        ApprovalDialog(req = approval) { allow, remember -> vm.resolveApproval(allow, remember) }
    }

    if (showPathDialog) {
        AlertDialog(
            onDismissRequest = { showPathDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Folder Proyek (Path Langsung)") },
            text = {
                Column {
                    Text(
                        "Masukkan path folder di HP / SD Card. Untuk Android 11+ aktifkan dulu \"Akses semua berkas\" di Setelan → Penyimpanan, atau gunakan pemilih folder (SAF).",
                        style = MaterialTheme.typography.bodySmall, color = p.muted
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = pathInput, onValueChange = { pathInput = it; pathError = null },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("/storage/emulated/0/Documents/proyek") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        isError = pathError != null
                    )
                    if (pathError != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(pathError!!, style = MaterialTheme.typography.labelSmall, color = p.danger)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val err = vm.setWorkspacePath(pathInput.trim())
                    if (err == null) showPathDialog = false else pathError = err
                }, shape = RoundedCornerShape(12.dp)) { Text("Gunakan Folder") }
            },
            dismissButton = { TextButton(onClick = { showPathDialog = false }) { Text("Batal") } }
        )
    }
}

/** Area giliran aktif: thinking live, kartu tool live, teks streaming, indikator berpikir. */
@Composable
private fun LiveTurnArea(vm: AppViewModel) {
    val st by vm.state.collectAsStateWithLifecycle()
    val p = LocalAgentPalette.current

    // ID tool yang SUDAH tersimpan di database (agar tidak tampil ganda)
    val persistedIds = remember(st.messages) {
        st.messages.filter { it.kind == "tool" }.mapNotNull {
            runCatching { JSONObject(it.data).optString("tool_use_id") }.getOrNull()
        }.toSet()
    }
    val freshDone = st.liveTools.filter { it.status != ToolUiState.RUNNING && it.callId !in persistedIds }
    val runningTools = st.liveTools.filter { it.status == ToolUiState.RUNNING }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (st.streamingThinking.isNotEmpty()) ThinkingBlock(st.streamingThinking, live = true)
        freshDone.forEach { t ->
            ToolCard(
                name = t.name, input = t.input, status = t.status, output = t.output, meta = t.meta,
                durationMs = t.durationMs, defaultExpanded = t.meta.optString("type") == "diff"
            )
        }
        if (st.streamingText.isNotEmpty()) {
            GlassCard(padding = 12) {
                MarkdownText(st.streamingText, modifier = Modifier.fillMaxWidth())
            }
        }
        runningTools.forEach { t ->
            ToolCard(
                name = t.name, input = t.input, status = t.status, output = t.output, meta = t.meta,
                durationMs = t.durationMs, defaultExpanded = t.output.isNotBlank()
            )
        }
        if (st.running) {
            ThinkingIndicator(status = st.status ?: "Sedang berpikir…")
        }
    }
}

@Composable
fun ChatWelcome(
    hasProvider: Boolean,
    workspaceReady: Boolean,
    onPickFolder: () -> Unit,
    onSendSuggestion: (String) -> Unit,
    commands: List<CustomCommand>
) {
    val p = LocalAgentPalette.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(72.dp).clip(RoundedCornerShape(24.dp))
                .background(Brush.linearGradient(listOf(p.accent, p.accentSecond, p.accent))),
            contentAlignment = Alignment.Center
        ) { Text("✦", fontSize = 34.sp, color = Color.White, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(14.dp))
        Text("Agent AI", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(4.dp))
        Text(
            "Agen coding native di perangkat Anda — baca, tulis, perbaiki kode, analisis APK, dan cari di web lewat tool.",
            style = MaterialTheme.typography.bodySmall, color = p.muted, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))

        if (!hasProvider) {
            GlassCard(padding = 14) {
                Column {
                    Text("⚙️ Provider belum lengkap", style = MaterialTheme.typography.titleSmall, color = p.warning)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Isi Base URL dan pilih Model Utama di tab Provider & Model agar agent bisa mulai bekerja.",
                        style = MaterialTheme.typography.bodySmall, color = p.muted
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (!workspaceReady) {
            GlassCard(padding = 14, onClick = onPickFolder) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.DriveFileMove, null, tint = p.accent, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Pilih folder proyek", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "Ketuk untuk memilih folder di HP lewat SAF. Tanpa folder, agent memakai sandbox aplikasi.",
                            style = MaterialTheme.typography.labelSmall, color = p.muted
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = p.muted)
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        SectionTitle("Contoh cepat")
        val suggestions = listOf(
            "Jelaskan struktur proyek ini lalu ringkas arsitekturnya" to "🧭",
            "Cari bug atau hardcoded secret di proyek ini dan laporkan" to "🛡️",
            "Analisis APK terbaru di folder proyek: manifest, izin, dan sertifikat" to "🔬",
            "Buatkan README yang lengkap untuk proyek ini" to "📝"
        )
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestions.forEach { (text, icon) ->
                GlassCard(padding = 12, onClick = { onSendSuggestion(text) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(icon, fontSize = 18.sp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.Rounded.ArrowUpward, null, tint = p.muted, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        if (commands.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            SectionTitle("Pintasan /")
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                commands.forEach { c ->
                    Pill(text = c.slash, color = p.accent, modifier = Modifier.clickable { onSendSuggestion(c.slash + " ") })
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
fun MessageRow(row: MessageEntity, onDelete: () -> Unit) {
    val p = LocalAgentPalette.current
    val data = remember(row.data) { runCatching { JSONObject(row.data) }.getOrNull() }
    when (row.kind) {
        "user" -> UserBubble(row.text, data)
        "assistant" -> GlassCard(padding = 12) {
            Column {
                MarkdownText(row.text, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                    CopyButton(row.text, label = "Salin jawaban")
                }
            }
        }
        "thinking" -> ThinkingBlock(row.text)
        "tool" -> {
            val input = data?.optJSONObject("input") ?: JSONObject()
            val meta = data?.optJSONObject("meta") ?: JSONObject()
            val ok = data?.optBoolean("ok", true) ?: true
            val name = data?.optString("name")?.ifBlank { "Tool" } ?: "Tool"
            val duration = data?.optLong("duration_ms", 0) ?: 0
            val denied = !ok && row.text.startsWith("Ditolak pengguna")
            ToolCard(
                name = name, input = input,
                status = if (ok) ToolUiState.DONE else if (denied) ToolUiState.DENIED else ToolUiState.FAILED,
                output = row.text, meta = meta, durationMs = duration,
                defaultExpanded = meta.optString("type") == "diff"
            )
        }
        "error" -> Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.danger.copy(alpha = 0.12f))
                .border(1.dp, p.danger.copy(alpha = 0.35f), RoundedCornerShape(14.dp)).padding(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Text("⚠️", fontSize = 15.sp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Terjadi kesalahan", style = MaterialTheme.typography.titleSmall, color = p.danger)
                Spacer(Modifier.height(2.dp))
                Text(row.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.Close, "Tutup", tint = p.muted, modifier = Modifier.size(15.dp))
            }
        }
        "info" -> Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.accent.copy(alpha = 0.08f))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("ℹ️", fontSize = 13.sp)
            Spacer(Modifier.width(8.dp))
            Text(row.text, style = MaterialTheme.typography.labelSmall, color = p.accent, modifier = Modifier.weight(1f))
        }
        else -> MarkdownText(row.text, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp))
    }
}
