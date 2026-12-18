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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.agent.app.ui.AppViewModel
import id.agent.app.ui.components.CodeBlockView
import id.agent.app.ui.components.EmptyHint
import id.agent.app.ui.components.FieldLabel
import id.agent.app.ui.components.GlassCard
import id.agent.app.ui.components.MarkdownText
import id.agent.app.ui.components.Pill
import id.agent.app.ui.components.SectionTitle
import id.agent.app.ui.theme.LocalAgentPalette

private val REA_ACTIONS = listOf(
    "overview" to "Ringkasan APK",
    "manifest" to "Manifest",
    "certs" to "Sertifikat",
    "dex_stats" to "Statistik DEX",
    "classes" to "Cari Kelas",
    "method" to "Method",
    "strings" to "String & URL",
    "security" to "Laporan Keamanan",
    "sqlite" to "SQLite",
    "har" to "Analisa HAR",
    "archive_extract" to "Ekstrak Arsip"
)

@Composable
fun ReaLabScreen(vm: AppViewModel, onBack: () -> Unit) {
    val st by vm.state.collectAsStateWithLifecycle()
    val p = LocalAgentPalette.current

    var tab by rememberSaveable { mutableStateOf(0) } // 0 = Native, 1 = Termux
    var selectedAction by rememberSaveable { mutableStateOf("overview") }
    var path by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var entry by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("") }
    var dest by rememberSaveable { mutableStateOf("") }
    var showGuide by rememberSaveable { mutableStateOf(false) }
    // Termux
    var baseUrl by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var allowAuto by remember { mutableStateOf(false) }
    var initialized by remember { mutableStateOf(false) }
    var termuxTool by remember { mutableStateOf("") }
    var termuxArgs by remember { mutableStateOf("{}") }
    var toolsQuery by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        vm.refreshReaFiles()
        if (!initialized) {
            val s = st.settings
            baseUrl = s.reaBaseUrl
            apiKey = s.reaApiKey
            allowAuto = s.reaAutoUse
            initialized = true
            if (st.reaFiles.isNotEmpty()) path = st.reaFiles.first()
        }
    }
    LaunchedEffect(st.reaFiles.isNotEmpty()) {
        if (path.isBlank() && st.reaFiles.isNotEmpty()) path = st.reaFiles.first()
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(
            title = "REA Lab",
            subtitle = "Reverse Engineering native · opsional jembatan Termux",
            onBack = onBack,
            actions = {
                IconButton(onClick = { vm.refreshReaFiles() }) { Icon(Icons.Rounded.Refresh, "Muat ulang daftar arsip", tint = p.accent) }
            }
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 32.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("REA Native (tanpa Termux)") })
                FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("REA Full (Termux)") })
            }

            if (tab == 0) {
                // ---------- REA Native ----------
                GlassCard(padding = 12) {
                    Column {
                        Text("🔬 Mesin REA Native", style = MaterialTheme.typography.labelMedium, color = p.accentSecond)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Membedah APK/ZIP/JAR 100% di dalam aplikasi: decode AndroidManifest.xml biner (AXML), struktur dan kelas classes.dex, verifikasi sertifikat penandatangan, ekstraksi string/URL/API key, inspeksi database SQLite, serta analisa file .har. Tidak membutuhkan Termux, Node.js, JADX, atau apktool.",
                            style = MaterialTheme.typography.bodySmall, color = p.muted
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))

                SectionTitle("1. Pilih Target")
                if (st.reaFiles.isEmpty()) {
                    GlassCard(padding = 12) {
                        Text(
                            "Belum ada file .apk/.zip/.jar yang ditemukan di folder proyek. Pilih folder proyek di layar Chat (tombol + → Pilih Folder Proyek), atau ketik path relatif/absolut di bawah ini.",
                            style = MaterialTheme.typography.bodySmall, color = p.muted
                        )
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        st.reaFiles.forEach { f ->
                            val sel = path == f
                            Pill(
                                text = f.substringAfterLast('/'), color = p.accent, filled = sel,
                                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { path = f }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = path, onValueChange = { path = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Path file target") },
                    placeholder = { Text("mis. app/build/outputs/apk/release/app-release.apk") },
                    singleLine = true, shape = RoundedCornerShape(12.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    leadingIcon = { IconButton(onClick = { vm.refreshReaFiles() }) { Icon(Icons.Rounded.Search, "Cari arsip", tint = p.muted) } }
                )
                if (st.reaFiles.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Ditemukan ${st.reaFiles.size} arsip di folder proyek: " + st.reaFiles.take(3).joinToString(", ") { it.substringAfterLast('/') } + if (st.reaFiles.size > 3) " …" else "",
                        style = MaterialTheme.typography.labelSmall, color = p.muted, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(12.dp))

                SectionTitle("2. Pilih Aksi")
                Column(Modifier.fillMaxWidth()) {
                    REA_ACTIONS.chunked(3).forEach { rowItems ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowItems.forEach { (value, label) ->
                                val sel = selectedAction == value
                                val shape = RoundedCornerShape(12.dp)
                                Box(
                                    Modifier.weight(1f).clip(shape)
                                        .background(if (sel) p.accent.copy(alpha = 0.18f) else p.glass)
                                        .border(1.dp, if (sel) p.accent.copy(alpha = 0.6f) else p.glassBorder, shape)
                                        .clickable { selectedAction = value }
                                        .padding(horizontal = 6.dp, vertical = 9.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        label, style = MaterialTheme.typography.labelSmall,
                                        color = if (sel) p.accent else MaterialTheme.colorScheme.onSurface,
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                            if (rowItems.size < 3) {
                                repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))

                // Input tambahan sesuai aksi
                GlassCard(padding = 12) {
                    Column {
                        val needQuery = selectedAction in listOf("classes", "method")
                        val needFilter = selectedAction in listOf("strings")
                        val needEntry = selectedAction in listOf("sqlite") || selectedAction == "archive_extract"
                        if (needQuery) {
                            FieldLabel(if (selectedAction == "method") "Nama Kelas / Paket" else "Kata Kunci Kelas")
                            OutlinedTextField(
                                value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("mis. MainActivity / okhttp3 / com.example") }, singleLine = true,
                                shape = RoundedCornerShape(12.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        if (needFilter) {
                            FieldLabel("Filter String (opsional)")
                            OutlinedTextField(
                                value = filter, onValueChange = { filter = it }, modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("mis. http, api_key, token, .com") }, singleLine = true,
                                shape = RoundedCornerShape(12.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        if (needEntry) {
                            FieldLabel("Nama Entri di dalam APK (opsional untuk sqlite; kosong = deteksi otomatis)")
                            OutlinedTextField(
                                value = entry, onValueChange = { entry = it }, modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("mis. assets/databases/app.db") }, singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        if (selectedAction == "archive_extract") {
                            FieldLabel("Folder Tujuan Ekstraksi (relatif terhadap folder proyek)")
                            OutlinedTextField(
                                value = dest, onValueChange = { dest = it }, modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("mis. extracted_app") }, singleLine = true,
                                shape = RoundedCornerShape(12.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        val needsPath = selectedAction != "archive_extract"
                        if (selectedAction == "archive_extract" && path.isBlank()) {
                            Text("Isi path arsip terlebih dahulu.", style = MaterialTheme.typography.labelSmall, color = p.warning)
                            Spacer(Modifier.height(6.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = {
                                    if (selectedAction == "archive_extract") {
                                        vm.runReaAction("archive_extract", path = path, dest = dest.ifBlank { path.substringAfterLast('/').substringBeforeLast('.') + "_extracted" })
                                    } else {
                                        vm.runReaAction(selectedAction, path = path, query = query, entry = entry, filter = filter)
                                    }
                                },
                                enabled = !st.reaBusy && path.isNotBlank(),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                if (st.reaBusy) {
                                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = androidx.compose.ui.graphics.Color.White)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(if (st.reaBusy) "Menganalisis…" else "Jalankan Analisis", style = MaterialTheme.typography.labelLarge)
                            }
                            if (st.reaOutput.isNotBlank() && !st.reaBusy) {
                                TextButton(onClick = { vm.rerunRea() }) { Text("Ulangi") }
                            }
                        }
                        if (st.reaBusy) {
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = p.accent)
                                Spacer(Modifier.width(8.dp))
                                Text(st.reaProgress.ifBlank { "Memproses…" }, style = MaterialTheme.typography.labelSmall, color = p.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                // Hasil
                if (st.reaOutput.isNotBlank()) {
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("3. Hasil Analisis", modifier = Modifier.weight(1f))
                        val clipboard = LocalClipboardManager.current
                        var copied by remember(st.reaOutput) { mutableStateOf(false) }
                        TextButton(onClick = { clipboard.setText(AnnotatedString(st.reaOutput)); copied = true }) {
                            Icon(if (copied) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (copied) "Tersalin" else "Salin hasil", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    GlassCard(padding = 12) {
                        MarkdownText(st.reaOutput, modifier = Modifier.fillMaxWidth())
                    }
                } else if (!st.reaBusy) {
                    Spacer(Modifier.height(12.dp))
                    EmptyHint("🔬", "Siap menganalisis", "Pilih file APK/ZIP lalu pilih aksi dan tekan Jalankan Analisis. Hasil muncul di sini.")
                }
            } else {
                // ---------- REA Full via Termux (opsional) ----------
                GlassCard(padding = 12) {
                    Column {
                        Text("🧰 REA Full (morluto/rea) via Termux — Opsional", style = MaterialTheme.typography.labelMedium, color = p.accentSecond)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "REA Full berjalan di Termux sebagai proses Node.js. Karena `rea mcp` bawaan memakai stdio, aplikasi Android terhubung lewat server bridge HTTP MCP lokal (default http://127.0.0.1:7860). Bila Anda tidak memakai Termux, abaikan bagian ini — REA Native sudah lengkap.",
                            style = MaterialTheme.typography.bodySmall, color = p.muted
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = { showGuide = !showGuide }, shape = RoundedCornerShape(12.dp)) {
                            Text(if (showGuide) "Sembunyikan Panduan" else "Tampilkan Panduan Setup", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                if (showGuide) {
                    Spacer(Modifier.height(10.dp))
                    GlassCard(padding = 12) {
                        MarkdownText(vm.reaSetupGuide(), modifier = Modifier.fillMaxWidth())
                    }
                }
                Spacer(Modifier.height(12.dp))

                SectionTitle("Pengaturan Bridge")
                GlassCard(padding = 14) {
                    Column {
                        FieldLabel("Base URL Bridge (Termux)")
                        OutlinedTextField(
                            value = baseUrl, onValueChange = { baseUrl = it }, modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("http://127.0.0.1:7860") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                        Spacer(Modifier.height(8.dp))
                        FieldLabel("API Key Bridge (opsional, dikirim sebagai Authorization: Bearer)")
                        OutlinedTextField(
                            value = apiKey, onValueChange = { apiKey = it }, modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("kosongkan bila bridge tanpa auth") }, singleLine = true, shape = RoundedCornerShape(12.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Izinkan AI memakai REA Termux", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                                Text("Bila aktif, agent boleh memanggil bridge lewat tool Rea (aksi termux_*).", style = MaterialTheme.typography.labelSmall, color = p.muted)
                            }
                            androidx.compose.material3.Switch(checked = allowAuto, onCheckedChange = { allowAuto = it })
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = { vm.saveReaSettings(baseUrl, apiKey, allowAuto) },
                                shape = RoundedCornerShape(12.dp)
                            ) { Text("Simpan") }
                            OutlinedButton(
                                onClick = {
                                    vm.saveReaSettings(baseUrl, apiKey, allowAuto)
                                    vm.testReaBridge()
                                },
                                enabled = !st.reaTermuxBusy,
                                shape = RoundedCornerShape(12.dp)
                            ) { Text("Tes Koneksi") }
                        }
                    }
                }

                // Status bridge
                val bridge = st.reaBridge
                if (bridge != null || st.reaTermuxBusy || st.reaTermuxOutput.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    GlassCard(padding = 12) {
                        Column {
                            if (st.reaTermuxBusy) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = p.accent)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Menghubungi bridge REA…", style = MaterialTheme.typography.bodySmall, color = p.accent)
                                }
                            }
                            if (bridge != null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        if (bridge.ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                        null, tint = if (bridge.ok) p.success else p.danger, modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (bridge.ok) "Terhubung — ${bridge.toolCount} tool (${bridge.latencyMs} ms)" else "Tidak terhubung",
                                        style = MaterialTheme.typography.titleSmall, color = if (bridge.ok) p.success else p.danger
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(bridge.message, style = MaterialTheme.typography.labelSmall, color = p.muted)
                                if (bridge.endpoint.isNotBlank()) {
                                    Text("Endpoint aktif: ${bridge.endpoint}", style = MaterialTheme.typography.labelSmall, color = p.accent, fontFamily = FontFamily.Monospace)
                                }
                            } else if (st.reaTermuxOutput.isNotBlank()) {
                                Text(st.reaTermuxOutput, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }

                // Tool REA Termux (on-demand)
                val bridgeTools = st.reaBridgeTools
                if (bridgeTools.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    SectionTitle("Tool REA Termux (${bridgeTools.size})")
                    Text(
                        "Daftar tool REA sangat besar. Gunakan pencarian untuk menemukan tool yang relevan, lalu panggil dengan argumen JSON.",
                        style = MaterialTheme.typography.labelSmall, color = p.muted
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = toolsQuery, onValueChange = { toolsQuery = it }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Cari tool, mis. apk, dex, manifest, secret") }, singleLine = true,
                        leadingIcon = { Icon(Icons.Rounded.Search, null, tint = p.muted) },
                        shape = RoundedCornerShape(12.dp)
                    )
                    Spacer(Modifier.height(6.dp))
                    val filteredTools = remember(toolsQuery, bridgeTools) {
                        if (toolsQuery.isBlank()) bridgeTools.take(30)
                        else bridgeTools.filter { it.name.contains(toolsQuery.trim(), true) || it.description.contains(toolsQuery.trim(), true) }.take(40)
                    }
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.glass).border(1.dp, p.glassBorder, RoundedCornerShape(14.dp))
                            .heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(8.dp)
                    ) {
                        filteredTools.forEach { t ->
                            val sel = termuxTool == t.name
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(10.dp))
                                    .background(if (sel) p.accent.copy(alpha = 0.16f) else p.codeBg.copy(alpha = 0.5f))
                                    .clickable { termuxTool = t.name }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(t.name, style = MaterialTheme.typography.labelMedium, color = p.accent, fontFamily = FontFamily.Monospace)
                                if (t.description.isNotBlank()) {
                                    Text(t.description, style = MaterialTheme.typography.labelSmall, color = p.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        if (filteredTools.isEmpty()) {
                            Text("Tidak ada tool yang cocok dengan \"$toolsQuery\".", style = MaterialTheme.typography.labelSmall, color = p.muted, modifier = Modifier.padding(8.dp))
                        }
                    }
                }
                if (st.reaBridge?.ok == true) {
                    Spacer(Modifier.height(10.dp))
                    GlassCard(padding = 12) {
                        Column {
                            FieldLabel("Tool Terpilih")
                            OutlinedTextField(
                                value = termuxTool, onValueChange = { termuxTool = it }, modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("mis. apk_analyze") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                            )
                            Spacer(Modifier.height(8.dp))
                            FieldLabel("Argumen (JSON)")
                            OutlinedTextField(
                                value = termuxArgs, onValueChange = { termuxArgs = it }, modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("{\"path\":\"/storage/emulated/0/app.apk\"}") }, shape = RoundedCornerShape(12.dp), maxLines = 4,
                                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (baseUrl.isNotBlank()) vm.saveReaSettings(baseUrl, apiKey, allowAuto)
                                        vm.callReaBridgeTool(termuxTool, termuxArgs)
                                    },
                                    enabled = termuxTool.isNotBlank() && !st.reaTermuxBusy,
                                    shape = RoundedCornerShape(12.dp)
                                ) { Text("Panggil Tool") }
                                OutlinedButton(
                                    onClick = { vm.loadReaBridgeTools() },
                                    enabled = !st.reaTermuxBusy,
                                    shape = RoundedCornerShape(12.dp)
                                ) { Text("Muat Ulang Daftar Tool") }
                            }
                        }
                    }
                }
                if (st.reaTermuxOutput.isNotBlank() && st.reaBridge != null) {
                    Spacer(Modifier.height(10.dp))
                    GlassCard(padding = 12) {
                        Text("Keluaran", style = MaterialTheme.typography.labelSmall, color = p.muted)
                        Spacer(Modifier.height(6.dp))
                        MarkdownText(st.reaTermuxOutput, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}
