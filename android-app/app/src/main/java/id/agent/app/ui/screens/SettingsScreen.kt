package id.agent.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.agent.app.data.PermissionMode
import id.agent.app.data.ToolCatalog
import id.agent.app.ui.AppViewModel
import id.agent.app.ui.components.FieldLabel
import id.agent.app.ui.components.GlassCard
import id.agent.app.ui.components.Pill
import id.agent.app.ui.components.SectionTitle
import id.agent.app.ui.theme.LocalAgentPalette

/**
 * Layar Setelan: tampilan (tema), folder proyek (SAF/path/akses penuh), mode otonom,
 * izin granular per tool, parameter agent, instruksi khusus, dan info aplikasi.
 */
@Composable
fun SettingsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val st by vm.state.collectAsStateWithLifecycle()
    val p = LocalAgentPalette.current
    val context = LocalContext.current
    val s = st.settings

    var showPathDialog by remember { mutableStateOf(false) }
    var pathInput by remember { mutableStateOf(s.workspacePath) }
    var pathError by remember { mutableStateOf<String?>(null) }
    var instructions by remember(s.customInstructions) { mutableStateOf(s.customInstructions) }
    var maxOutputText by remember(s.maxToolOutput) { mutableStateOf(s.maxToolOutput.toString()) }
    var showPermissionHelp by remember { mutableStateOf(false) }
    var expandedTool by remember { mutableStateOf<String?>(null) }
    var hasAllFiles by remember { mutableStateOf(false) }

    fun refreshAllFiles() {
        hasAllFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true
    }
    LaunchedEffect(Unit) { refreshAllFiles() }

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

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(title = "Setelan", subtitle = "Tampilan, folder proyek, izin tool, dan agent", onBack = onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // ---------------- Tampilan ----------------
            SectionTitle("Tampilan")
            GlassCard(padding = 14) {
                Column {
                    Text("Tema Aplikasi", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "Material 3 · Material You (Android 12+) · kartu kaca (glassmorphism) di mode gelap",
                        style = MaterialTheme.typography.labelSmall, color = p.muted
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("system" to "Ikuti Sistem", "dark" to "Gelap", "light" to "Terang").forEach { (value, label) ->
                            val sel = s.theme == value
                            val shape = RoundedCornerShape(12.dp)
                            Row(
                                Modifier.weight(1f).clip(shape)
                                    .background(if (sel) p.accent.copy(alpha = 0.18f) else p.codeBg)
                                    .border(1.dp, if (sel) p.accent else p.codeBorder, shape)
                                    .clickable { vm.updateSettings { it.copy(theme = value) } }
                                    .padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    label, style = MaterialTheme.typography.labelMedium,
                                    color = if (sel) p.accent else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
            }

            // ---------------- Folder proyek ----------------
            SectionTitle("Folder Proyek")
            GlassCard(padding = 14) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.FolderOpen, null, tint = p.accent, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Folder aktif", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                            Text(vm.workspaceLabel(), style = MaterialTheme.typography.labelSmall, color = p.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { runCatching { safPicker.launch(null) } },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.DriveFileMove, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Pilih via SAF", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = { pathInput = s.workspacePath; pathError = null; showPathDialog = true },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("Path Langsung", style = MaterialTheme.typography.labelMedium) }
                    }
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = { vm.clearWorkspace() }) { Text("Kosongkan folder proyek", color = p.danger) }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "SAF (Storage Access Framework) adalah cara paling aman & kompatibel: Anda memilih folder lewat dialog sistem dan aplikasi mendapat izin baca/tulis hanya pada folder itu, termasuk SD Card.",
                        style = MaterialTheme.typography.labelSmall, color = p.muted
                    )
                }
            }

            // Akses semua berkas (Android 11+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                GlassCard(padding = 14) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Akses Semua Berkas (Opsional)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                                Text(
                                    if (hasAllFiles) "Diizinkan — path langsung ke mana pun bisa dipakai." else "Belum diizinkan — hanya diperlukan untuk path langsung di luar folder milik aplikasi.",
                                    style = MaterialTheme.typography.labelSmall, color = if (hasAllFiles) p.success else p.muted
                                )
                            }
                            if (hasAllFiles) Icon(Icons.Rounded.CheckCircle, null, tint = p.success, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                                        context.startActivity(intent)
                                    }.onFailure {
                                        runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                enabled = !hasAllFiles
                            ) { Text(if (hasAllFiles) "Sudah Diizinkan" else "Buka Pengaturan Izin") }
                            OutlinedButton(onClick = { refreshAllFiles() }, shape = RoundedCornerShape(12.dp)) { Text("Muat Ulang Status") }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Aplikasi TIDAK mewajibkan izin ini. Gunakan hanya bila Anda perlu mengakses path langsung seperti /storage/emulated/0/Documents atau folder SD Card tertentu.",
                            style = MaterialTheme.typography.labelSmall, color = p.muted
                        )
                    }
                }
            }

            // ---------------- Mode Otonom ----------------
            SectionTitle("Mode Agent")
            val autoShape = RoundedCornerShape(18.dp)
            Column(
                Modifier.fillMaxWidth().clip(autoShape)
                    .background(if (s.autoApproveAll) p.warning.copy(alpha = 0.10f) else p.glass)
                    .border(1.dp, if (s.autoApproveAll) p.warning.copy(alpha = 0.5f) else p.glassBorder, autoShape)
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("⚡ Mode Otonom (Auto-Izinkan Semua)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "Semua tool dijalankan tanpa dialog persetujuan. Gunakan hanya bila Anda mempercayai model dan folder proyek.",
                            style = MaterialTheme.typography.labelSmall, color = p.muted
                        )
                    }
                    Switch(checked = s.autoApproveAll, onCheckedChange = { vm.setAutoApprove(it) })
                }
            }

            // Parameter agent
            GlassCard(padding = 14) {
                Column {
                    Text("Batas Langkah per Giliran: ${s.maxSteps}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    Text("Berapa kali model boleh memanggil tool berturut-turut sebelum berhenti.", style = MaterialTheme.typography.labelSmall, color = p.muted)
                    Slider(
                        value = s.maxSteps.toFloat(),
                        onValueChange = { v -> vm.updateSettings { it.copy(maxSteps = v.toInt().coerceIn(4, 80)) } },
                        valueRange = 4f..80f,
                        steps = 0
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Kreativitas (Temperature): %.2f".format(s.temperature),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface
                    )
                    Text("Rendah = fokus & konsisten untuk coding; tinggi = lebih kreatif.", style = MaterialTheme.typography.labelSmall, color = p.muted)
                    Slider(
                        value = s.temperature.toFloat(),
                        onValueChange = { v -> vm.updateSettings { it.copy(temperature = (Math.round(v * 20) / 20.0)) } },
                        valueRange = 0f..1f
                    )
                    Spacer(Modifier.height(6.dp))
                    FieldLabel("Batas Output Tool (karakter, 1500–40000)")
                    OutlinedTextField(
                        value = maxOutputText,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }.take(5)
                            maxOutputText = digits
                            digits.toIntOrNull()?.let { v -> vm.updateSettings { it.copy(maxToolOutput = v.coerceIn(1500, 40000)) } }
                        },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("Semakin besar, semakin banyak konteks yang dilihat model tetapi token lebih boros.", style = MaterialTheme.typography.labelSmall, color = p.muted)
                }
            }

            // Instruksi khusus
            GlassCard(padding = 14) {
                Column {
                    FieldLabel("Instruksi Khusus untuk Agent (opsional)")
                    OutlinedTextField(
                        value = instructions,
                        onValueChange = { instructions = it },
                        modifier = Modifier.fillMaxWidth().height(150.dp),
                        placeholder = { Text("mis. Selalu gunakan Bahasa Indonesia, sertakan komentar pada kode, hindari library baru tanpa persetujuan…") },
                        shape = RoundedCornerShape(12.dp),
                        textStyle = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { vm.updateSettings { it.copy(customInstructions = instructions.trim()) }; vm.toast("Instruksi khusus disimpan.") },
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("Simpan Instruksi") }
                        if (s.customInstructions.isNotBlank()) {
                            TextButton(onClick = { vm.updateSettings { it.copy(customInstructions = "") } }) { Text("Hapus") }
                        }
                    }
                    Text(
                        "Instruksi ini ditambahkan ke system prompt di setiap percakapan. Jangan menaruh kata sandi atau API key di sini.",
                        style = MaterialTheme.typography.labelSmall, color = p.muted
                    )
                }
            }

            // ---------------- Izin Tool ----------------
            SectionTitle("Izin Tool")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Atur kebijakan per tool saat Mode Otonom mati. Izin \"Izinkan\" berlaku untuk semua sesi.",
                    style = MaterialTheme.typography.labelSmall, color = p.muted, modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { showPermissionHelp = !showPermissionHelp }) {
                    Icon(Icons.Rounded.HelpOutline, null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Bantuan", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (showPermissionHelp) {
                GlassCard(padding = 12) {
                    Column {
                        Text("• Tanya — dialog persetujuan muncul setiap kali tool dipakai.", style = MaterialTheme.typography.labelSmall, color = p.muted)
                        Text("• Izinkan — tool langsung dijalankan tanpa bertanya.", style = MaterialTheme.typography.labelSmall, color = p.muted)
                        Text("• Tolak — tool tidak boleh dipakai sama sekali; model diminta memakai pendekatan lain.", style = MaterialTheme.typography.labelSmall, color = p.muted)
                        Text("Tool MCP memakai kebijakan tool \"Mcp Server\". Saat dialog persetujuan, tombol \"Selalu\" menyimpan pilihan ke daftar ini.", style = MaterialTheme.typography.labelSmall, color = p.muted)
                    }
                }
            }
            ToolCatalog.builtins.groupBy { it.group }.forEach { (group, tools) ->
                Text(group.uppercase(), style = MaterialTheme.typography.labelSmall, color = p.accentSecond, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp, start = 4.dp))
                tools.forEach { spec ->
                    val mode = st.permissions[spec.name] ?: spec.defaultMode
                    val shape = RoundedCornerShape(16.dp)
                    val color = when (mode) {
                        PermissionMode.ALLOW -> p.success
                        PermissionMode.ASK -> p.warning
                        PermissionMode.DENY -> p.danger
                    }
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(p.glass)
                            .border(1.dp, if (expandedTool == spec.name) color.copy(alpha = 0.5f) else p.glassBorder, shape)
                            .clickable { expandedTool = if (expandedTool == spec.name) null else spec.name }
                            .padding(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(toolEmoji(spec.name), fontSize = 17.sp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(spec.label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                                Text(spec.desc, style = MaterialTheme.typography.labelSmall, color = p.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(6.dp))
                            Pill(mode.short, color)
                        }
                        if (expandedTool == spec.name) {
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PermissionMode.entries.forEach { m ->
                                    val sel = mode == m
                                    val mColor = when (m) {
                                        PermissionMode.ALLOW -> p.success
                                        PermissionMode.ASK -> p.warning
                                        PermissionMode.DENY -> p.danger
                                    }
                                    val mShape = RoundedCornerShape(10.dp)
                                    Row(
                                        Modifier.weight(1f).clip(mShape)
                                            .background(if (sel) mColor.copy(alpha = 0.18f) else p.codeBg)
                                            .border(1.dp, if (sel) mColor else p.codeBorder, mShape)
                                            .clickable { vm.setPermission(spec.name, m) }
                                            .padding(vertical = 8.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            when (m) {
                                                PermissionMode.ALLOW -> Icons.Rounded.CheckCircle
                                                PermissionMode.ASK -> Icons.Rounded.RadioButtonUnchecked
                                                PermissionMode.DENY -> Icons.Rounded.Block
                                            },
                                            null, tint = if (sel) mColor else p.muted, modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            m.short, style = MaterialTheme.typography.labelSmall,
                                            color = if (sel) mColor else MaterialTheme.colorScheme.onSurface,
                                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ---------------- Info ----------------
            SectionTitle("Tentang Aplikasi")
            GlassCard(padding = 14) {
                Column {
                    InfoLine("Nama", "Agent AI (Standalone)")
                    InfoLine("Versi", "2.0.0")
                    InfoLine("Penyimpanan", "100% lokal di perangkat — tanpa server cloud")
                    InfoLine("Provider", "${st.providers.size} tersimpan · aktif: ${st.activeProvider.name}")
                    InfoLine("MCP", "${st.mcpServers.size} server · ${st.mcpTools.size} tool")
                    InfoLine("Skill", "${st.skills.size} skill · ${st.commands.size} perintah")
                    InfoLine("Sandbox", context.filesDir.absolutePath + "/workspace")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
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
                        "Masukkan path folder di HP / SD Card. Contoh: /storage/emulated/0/Documents/proyek atau /storage/XXXX-XXXX/Proyek. Untuk Android 11+ izinkan \"Akses semua berkas\" lebih dulu.",
                        style = MaterialTheme.typography.bodySmall, color = p.muted
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = pathInput, onValueChange = { pathInput = it; pathError = null },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("/storage/emulated/0/Documents/proyek") },
                        shape = RoundedCornerShape(12.dp), isError = pathError != null,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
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

@Composable
private fun InfoLine(label: String, value: String) {
    val p = LocalAgentPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = p.muted, modifier = Modifier.width(92.dp))
        Text(value, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
    }
}

private fun toolEmoji(name: String): String = when (name) {
    "Read" -> "📖"
    "Write" -> "📝"
    "Edit" -> "✏️"
    "Grep" -> "🔎"
    "Glob" -> "🗂️"
    "ListDir" -> "📁"
    "Audit" -> "🛡️"
    "Archive" -> "🗜️"
    "Shell" -> "💻"
    "WebSearch" -> "🌐"
    "WebFetch" -> "🔗"
    "Rea" -> "🔬"
    "Mcp" -> "🧩"
    else -> "⚙️"
}
