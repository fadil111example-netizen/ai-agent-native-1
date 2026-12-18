package id.agent.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.agent.app.data.CustomCommand
import id.agent.app.data.Skill
import id.agent.app.ui.AppViewModel
import id.agent.app.ui.components.EmptyHint
import id.agent.app.ui.components.FieldLabel
import id.agent.app.ui.components.GlassCard
import id.agent.app.ui.components.Pill
import id.agent.app.ui.components.SectionTitle
import id.agent.app.ui.theme.LocalAgentPalette

/** Layar Skill (skill.md) dan Perintah Kustom (/perintah). */
@Composable
fun SkillCommandScreen(vm: AppViewModel, onBack: () -> Unit) {
    val st by vm.state.collectAsStateWithLifecycle()
    val p = LocalAgentPalette.current
    var tab by remember { mutableStateOf(0) } // 0 = Skill, 1 = Perintah
    var skillEditor by remember { mutableStateOf<Skill?>(null) }
    var commandEditor by remember { mutableStateOf<CustomCommand?>(null) }
    var confirmDeleteSkill by remember { mutableStateOf<Skill?>(null) }
    var confirmDeleteCommand by remember { mutableStateOf<CustomCommand?>(null) }

    val importSkill = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importSkillUri(uri)
    }

    skillEditor?.let { sk ->
        SkillEditor(vm = vm, initial = sk, isNew = st.skills.none { it.id == sk.id }, onClose = { skillEditor = null })
        return
    }
    commandEditor?.let { cmd ->
        CommandEditor(vm = vm, initial = cmd, isNew = st.commands.none { it.id == cmd.id }, onClose = { commandEditor = null })
        return
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(
            title = "Skill & Perintah",
            subtitle = "${st.skills.count { it.enabled }} skill aktif · ${st.commands.count { it.enabled }} perintah aktif",
            onBack = onBack,
            actions = {
                IconButton(onClick = {
                    if (tab == 0) skillEditor = Skill(id = "", name = "", description = "", content = "# Nama Skill\n\nTuliskan panduan/langkah kerja untuk agent di sini…", enabled = true)
                    else commandEditor = CustomCommand(id = "", trigger = "", title = "", description = "", prompt = "Lakukan tugas berikut: \$ARGUMEN", enabled = true)
                }) { Icon(Icons.Rounded.Add, "Tambah", tint = p.accent) }
            }
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 28.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Skill (skill.md)") })
                FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Perintah Kustom (/)") })
            }

            if (tab == 0) {
                GlassCard(padding = 12) {
                    Column {
                        Text("🎓 Apa itu Skill?", style = MaterialTheme.typography.labelMedium, color = p.accentSecond)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Skill adalah file panduan (seperti skill.md) yang disuntikkan ke system prompt saat aktif. Pakai untuk mengajarkan gaya kerja, checklist, atau pengetahuan khusus proyek Anda ke agent.",
                            style = MaterialTheme.typography.bodySmall, color = p.muted
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { runCatching { importSkill.launch(arrayOf("text/*", "text/markdown", "*/*")) } },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Impor dari file .md", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (st.skills.isEmpty()) {
                    EmptyHint("🎓", "Belum ada skill", "Tekan + untuk menulis skill baru, atau impor file skill.md dari penyimpanan.")
                }
                st.skills.forEach { sk ->
                    val shape = RoundedCornerShape(18.dp)
                    Column(
                        Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(shape).background(p.glass)
                            .border(1.dp, if (sk.enabled) p.accent.copy(alpha = 0.3f) else p.glassBorder, shape)
                            .padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(sk.name.ifBlank { "(tanpa nama)" }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                if (sk.description.isNotBlank()) {
                                    Text(sk.description, style = MaterialTheme.typography.labelSmall, color = p.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Switch(checked = sk.enabled, onCheckedChange = { vm.toggleSkill(sk.id, it) })
                            IconButton(onClick = { skillEditor = sk }) { Icon(Icons.Rounded.Edit, "Edit skill", tint = p.accent, modifier = Modifier.size(20.dp)) }
                            IconButton(onClick = { confirmDeleteSkill = sk }) { Icon(Icons.Rounded.DeleteOutline, "Hapus skill", tint = p.danger, modifier = Modifier.size(20.dp)) }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Pill("${sk.content.length} karakter", p.accent)
                            Pill(if (sk.enabled) "aktif" else "nonaktif", if (sk.enabled) p.success else p.muted)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            sk.content.lineSequence().filter { it.isNotBlank() }.take(4).joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall, color = p.muted,
                            maxLines = 4, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                GlassCard(padding = 12) {
                    Column {
                        Text("⌨️ Perintah Kustom", style = MaterialTheme.typography.labelMedium, color = p.accentSecond)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Ketik \"/\" di kolom chat untuk memilih perintah. Template prompt mendukung \$ARGUMEN (atau \$ARGUMENTS) yang diganti dengan teks setelah perintah.",
                            style = MaterialTheme.typography.bodySmall, color = p.muted
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (st.commands.isEmpty()) {
                    EmptyHint("⌨️", "Belum ada perintah", "Tekan + untuk membuat perintah kustom baru.")
                }
                st.commands.forEach { cmd ->
                    val shape = RoundedCornerShape(18.dp)
                    Column(
                        Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(shape).background(p.glass)
                            .border(1.dp, if (cmd.enabled) p.accent.copy(alpha = 0.3f) else p.glassBorder, shape)
                            .padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(cmd.slash, style = MaterialTheme.typography.titleMedium, color = p.accent, fontFamily = FontFamily.Monospace)
                                    if (cmd.builtin) {
                                        Spacer(Modifier.width(6.dp))
                                        Pill("bawaan", p.accentSecond)
                                    }
                                }
                                Text(cmd.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                                if (cmd.description.isNotBlank()) {
                                    Text(cmd.description, style = MaterialTheme.typography.labelSmall, color = p.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Switch(checked = cmd.enabled, onCheckedChange = { vm.toggleCommand(cmd.id, it) })
                            IconButton(onClick = { commandEditor = cmd }) { Icon(Icons.Rounded.Edit, "Edit perintah", tint = p.accent, modifier = Modifier.size(20.dp)) }
                            if (!cmd.builtin) {
                                IconButton(onClick = { confirmDeleteCommand = cmd }) {
                                    Icon(Icons.Rounded.DeleteOutline, "Hapus perintah", tint = p.danger, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val delSkill = confirmDeleteSkill
    if (delSkill != null) {
        AlertDialog(
            onDismissRequest = { confirmDeleteSkill = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Hapus skill?") },
            text = { Text("Skill \"${delSkill.name}\" akan dihapus permanen.") },
            confirmButton = { TextButton(onClick = { vm.deleteSkill(delSkill.id); confirmDeleteSkill = null }) { Text("Hapus", color = p.danger) } },
            dismissButton = { TextButton(onClick = { confirmDeleteSkill = null }) { Text("Batal") } }
        )
    }
    val delCmd = confirmDeleteCommand
    if (delCmd != null) {
        AlertDialog(
            onDismissRequest = { confirmDeleteCommand = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Hapus perintah?") },
            text = { Text("Perintah ${delCmd.slash} akan dihapus permanen.") },
            confirmButton = { TextButton(onClick = { vm.deleteCommand(delCmd.id); confirmDeleteCommand = null }) { Text("Hapus", color = p.danger) } },
            dismissButton = { TextButton(onClick = { confirmDeleteCommand = null }) { Text("Batal") } }
        )
    }
}

@Composable
private fun SkillEditor(vm: AppViewModel, initial: Skill, isNew: Boolean, onClose: () -> Unit) {
    val p = LocalAgentPalette.current
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var description by remember(initial.id) { mutableStateOf(initial.description) }
    var content by remember(initial.id) { mutableStateOf(initial.content) }
    var enabled by remember(initial.id) { mutableStateOf(initial.enabled) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(title = if (isNew) "Skill Baru" else "Edit Skill", subtitle = name.ifBlank { "skill.md" }, onBack = onClose)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassCard(padding = 14) {
                Column {
                    FieldLabel("Nama Skill")
                    OutlinedTextField(
                        value = name, onValueChange = { name = it }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("mis. Gaya Kode Tim, Checklist Rilis") }, singleLine = true, shape = RoundedCornerShape(12.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("Deskripsi Singkat")
                    OutlinedTextField(
                        value = description, onValueChange = { description = it }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Kapan skill ini sebaiknya dipakai?") }, shape = RoundedCornerShape(12.dp), maxLines = 3
                    )
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("Isi Skill (Markdown)")
                    OutlinedTextField(
                        value = content, onValueChange = { content = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp),
                        placeholder = { Text("# Judul\n\n- Langkah 1\n- Langkah 2") },
                        shape = RoundedCornerShape(12.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Aktifkan skill", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                            Text("Skill aktif ikut dikirim ke system prompt.", style = MaterialTheme.typography.labelSmall, color = p.muted)
                        }
                        Switch(checked = enabled, onCheckedChange = { enabled = it })
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        vm.saveSkill(initial.copy(name = name.trim(), description = description.trim(), content = content, enabled = enabled))
                        onClose()
                    },
                    modifier = Modifier.weight(1f),
                    enabled = name.isNotBlank() && content.isNotBlank(),
                    shape = RoundedCornerShape(14.dp)
                ) { Text("Simpan Skill") }
            }
            Text(
                "Tips: tulis skill seperti instruksi untuk rekan kerja — singkat, spesifik, dan berurutan. Hindari instruksi yang bertentangan dengan aturan keamanan.",
                style = MaterialTheme.typography.labelSmall, color = p.muted
            )
        }
    }
}

@Composable
private fun CommandEditor(vm: AppViewModel, initial: CustomCommand, isNew: Boolean, onClose: () -> Unit) {
    val p = LocalAgentPalette.current
    var trigger by remember(initial.id) { mutableStateOf(initial.trigger) }
    var title by remember(initial.id) { mutableStateOf(initial.title) }
    var description by remember(initial.id) { mutableStateOf(initial.description) }
    var prompt by remember(initial.id) { mutableStateOf(initial.prompt) }
    var enabled by remember(initial.id) { mutableStateOf(initial.enabled) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(title = if (isNew) "Perintah Baru" else "Edit Perintah", subtitle = "/" + trigger.ifBlank { "perintah" }, onBack = onClose)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassCard(padding = 14) {
                Column {
                    FieldLabel("Pemicu (tanpa garis miring, huruf kecil, tanda hubung)")
                    OutlinedTextField(
                        value = trigger, onValueChange = { trigger = it.lowercase().replace(Regex("\\s+"), "-").filter { ch -> ch.isLetterOrDigit() || ch == '-' || ch == '_' } },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("mis. audit-keamanan") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                        prefix = { Text("/", color = p.accent, fontFamily = FontFamily.Monospace) },
                        enabled = !initial.builtin
                    )
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("Judul")
                    OutlinedTextField(
                        value = title, onValueChange = { title = it }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("mis. Audit Keamanan") }, singleLine = true, shape = RoundedCornerShape(12.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("Deskripsi")
                    OutlinedTextField(
                        value = description, onValueChange = { description = it }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Kapan perintah ini dipakai?") }, shape = RoundedCornerShape(12.dp), maxLines = 2
                    )
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("Template Prompt (gunakan \$ARGUMEN untuk teks setelah perintah)")
                    OutlinedTextField(
                        value = prompt, onValueChange = { prompt = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                        placeholder = { Text("Lakukan … pada: \$ARGUMEN") },
                        shape = RoundedCornerShape(12.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Aktifkan perintah", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                            Text("Perintah aktif muncul di saran saat mengetik \"/\".", style = MaterialTheme.typography.labelSmall, color = p.muted)
                        }
                        Switch(checked = enabled, onCheckedChange = { enabled = it })
                    }
                }
            }
            Button(
                onClick = {
                    vm.saveCommand(initial.copy(trigger = trigger, title = title.trim(), description = description.trim(), prompt = prompt, enabled = enabled))
                    onClose()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = trigger.isNotBlank() && prompt.isNotBlank(),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Simpan Perintah") }
            Text(
                "Contoh: pemicu \"fix-bug\", template \"Telusuri dan perbaiki bug berikut: \$ARGUMEN\". Saat Anda mengetik \"/fix-bug tombol simpan\", agent menerima prompt lengkapnya.",
                style = MaterialTheme.typography.labelSmall, color = p.muted
            )
        }
    }
}
