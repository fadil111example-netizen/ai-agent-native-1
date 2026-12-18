package id.agent.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.agent.app.core.AgentEvent
import id.agent.app.data.AgentSettings
import id.agent.app.data.SessionEntity
import id.agent.app.data.ToolCatalog
import id.agent.app.ui.AppViewModel
import id.agent.app.ui.components.DiffView
import id.agent.app.ui.components.EmptyHint
import id.agent.app.ui.components.GlassCard
import id.agent.app.ui.components.ToolCard
import id.agent.app.ui.components.formatDuration
import id.agent.app.ui.components.prettyJson
import id.agent.app.ui.components.toolIcon
import id.agent.app.ui.theme.LocalAgentPalette
import org.json.JSONObject

// ---------------------------------------------------------------------------
// Label workspace
// ---------------------------------------------------------------------------

fun workspaceLabel(settings: AgentSettings): String = when {
    settings.workspacePath.isNotBlank() -> "Folder: ${settings.workspacePath}"
    settings.workspaceUri.isNotBlank() -> "Folder SAF: ${settings.workspaceUri.takeLast(28)}"
    else -> "Sandbox aplikasi (folder proyek belum dipilih)"
}

// ---------------------------------------------------------------------------
// Komponen umum layar
// ---------------------------------------------------------------------------

@Composable
fun TopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val p = LocalAgentPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "Kembali", tint = MaterialTheme.colorScheme.onSurface)
            }
        } else {
            Spacer(Modifier.width(8.dp))
        }
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
                .background(brush = Brush.linearGradient(listOf(p.accent, p.accentSecond))),
            contentAlignment = Alignment.Center
        ) { Text("✦", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        actions()
    }
}

@Composable
fun ActionChip(icon: ImageVector, label: String, active: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalAgentPalette.current
    val bg = if (active) p.accent.copy(alpha = 0.2f) else p.glass
    val fg = if (active) p.accent else p.muted
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, if (active) p.accent.copy(alpha = 0.5f) else p.glassBorder, RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = fg, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

// ---------------------------------------------------------------------------
// Daftar sesi (bottom sheet)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionSheet(vm: AppViewModel, onDismiss: () -> Unit) {
    val st by vm.state.collectAsStateWithLifecycle()
    val p = LocalAgentPalette.current
    var confirmDelete by remember { mutableStateOf<SessionEntity?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Riwayat Sesi", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text("${st.sessions.size} sesi tersimpan di perangkat", style = MaterialTheme.typography.labelSmall, color = p.muted)
                }
                FilledTonalButton(onClick = { vm.newSession(); onDismiss() }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Sesi Baru", style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(Modifier.height(12.dp))
            if (st.sessions.isEmpty()) {
                EmptyHint("🗂️", "Belum ada sesi", "Mulai percakapan baru dan riwayatnya akan muncul di sini.")
            } else {
                androidx.compose.foundation.lazy.LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 460.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(st.sessions.size, key = { st.sessions[it].id }) { index ->
                        val s = st.sessions[index]
                        val selected = s.id == st.currentSessionId
                        val shape = RoundedCornerShape(14.dp)
                        Row(
                            Modifier.fillMaxWidth().clip(shape)
                                .background(if (selected) p.accent.copy(alpha = 0.15f) else p.glass)
                                .border(1.dp, if (selected) p.accent.copy(alpha = 0.5f) else p.glassBorder, shape)
                                .clickable { vm.selectSession(s.id); onDismiss() }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    s.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${formatRelativeTime(s.updatedAt)} · ${s.totalTokens} token",
                                    style = MaterialTheme.typography.labelSmall, color = p.muted
                                )
                            }
                            IconButton(onClick = { confirmDelete = s }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.DeleteOutline, "Hapus sesi", tint = p.danger, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    val target = confirmDelete
    if (target != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Hapus sesi?") },
            text = { Text("Sesi \"${target.title}\" beserta seluruh pesannya akan dihapus permanen dari perangkat.") },
            confirmButton = {
                TextButton(onClick = { vm.deleteSession(target.id); confirmDelete = null }) {
                    Text("Hapus", color = LocalAgentPalette.current.danger)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Batal") } }
        )
    }
}

fun formatRelativeTime(ts: Long): String {
    val diff = System.currentTimeMillis() - ts
    return when {
        diff < 60_000 -> "baru saja"
        diff < 3_600_000 -> "${diff / 60_000} mnt lalu"
        diff < 86_400_000 -> "${diff / 3_600_000} jam lalu"
        diff < 7 * 86_400_000 -> "${diff / 86_400_000} hari lalu"
        else -> {
            val fmt = java.text.SimpleDateFormat("d MMM", java.util.Locale("id", "ID"))
            fmt.format(java.util.Date(ts))
        }
    }
}

// ---------------------------------------------------------------------------
// Bubble pesan
// ---------------------------------------------------------------------------

@Composable
fun UserBubble(text: String, data: JSONObject?) {
    val p = LocalAgentPalette.current
    val images = remember(data?.toString()) {
        val list = mutableListOf<String>()
        data?.optJSONArray("images")?.let { arr ->
            for (i in 0 until arr.length()) list += arr.optJSONObject(i)?.optString("data") ?: ""
        }
        list
    }
    val attachments = remember(data?.toString()) {
        val list = mutableListOf<String>()
        data?.optJSONArray("attachments")?.let { arr ->
            for (i in 0 until arr.length()) list += arr.optString(i)
        }
        list
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Column(
            Modifier
                .widthIn(max = 340.dp)
                .clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp))
                .background(p.userBubble)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            if (images.isNotEmpty()) {
                images.forEach { b64 ->
                    val bmp: ImageBitmap? = remember(b64) {
                        runCatching {
                            val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                        }.getOrNull()
                    }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp, contentDescription = "Lampiran gambar",
                            modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, color = p.userBubbleText)
            if (attachments.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("📎 " + attachments.joinToString(", "), style = MaterialTheme.typography.labelSmall, color = p.userBubbleText.copy(alpha = 0.8f))
            }
        }
    }
}

@Composable
fun ThinkingBlock(text: String, live: Boolean = false) {
    val p = LocalAgentPalette.current
    var expanded by remember(text) { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(p.glass.copy(alpha = 0.6f))
            .border(1.dp, p.accent.copy(alpha = 0.18f), shape)
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("🧠", fontSize = 14.sp)
            Spacer(Modifier.width(6.dp))
            Text(
                if (live) "Sedang berpikir…" else "Proses berpikir",
                style = MaterialTheme.typography.labelMedium, color = p.accent, modifier = Modifier.weight(1f)
            )
            if (!live) {
                Text(
                    if (expanded) "sembunyikan" else "tampilkan (${text.length} karakter)",
                    style = MaterialTheme.typography.labelSmall, color = p.muted
                )
            }
        }
        if (expanded && !live) {
            Text(
                text, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                style = MaterialTheme.typography.bodySmall, color = p.muted
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Dialog persetujuan tool
// ---------------------------------------------------------------------------

@Composable
fun ApprovalDialog(req: AgentEvent.ApprovalRequest, onResolve: (Boolean, Boolean) -> Unit) {
    val p = LocalAgentPalette.current
    val preview = req.preview
    val type = preview.optString("type")
    val base = if (req.name.startsWith("mcp__")) "Mcp" else ToolCatalog.spec(req.name)?.name ?: req.name
    val title = when (base) {
        "Mcp" -> "Tool MCP: ${req.name}"
        else -> ToolCatalog.spec(req.name)?.label ?: req.name
    }
    AlertDialog(
        onDismissRequest = { onResolve(false, false) },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        icon = { Text(toolIcon(req.name), fontSize = 28.sp) },
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text("Agent meminta izin memakai tool berikut:", style = MaterialTheme.typography.bodySmall, color = p.muted)
                Spacer(Modifier.height(10.dp))
                when (type) {
                    "diff" -> {
                        Text(
                            preview.optString("file"), fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                            color = p.accent, fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(8.dp))
                        DiffView(preview.optString("old"), preview.optString("new"), maxHeightLines = 16)
                    }
                    "write" -> {
                        Text(
                            preview.optString("file"), fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                            color = p.accent, fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "${if (preview.optBoolean("append")) "Tambahkan ke akhir" else "Timpa isi"} · ${preview.optInt("bytes")} byte",
                            style = MaterialTheme.typography.labelSmall, color = p.muted
                        )
                        Spacer(Modifier.height(8.dp))
                        Box(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.codeBg)
                                .border(1.dp, p.codeBorder, RoundedCornerShape(10.dp)).padding(10.dp)
                        ) {
                            Text(
                                preview.optString("preview").ifBlank { "(kosong)" },
                                fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    "shell" -> {
                        Box(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.codeBg)
                                .border(1.dp, p.codeBorder, RoundedCornerShape(10.dp)).padding(10.dp)
                        ) {
                            Text("$ ${preview.optString("command")}", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = p.diffAddText)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Folder kerja: ${preview.optString("cwd").ifBlank { "root proyek" }} · batas waktu ${preview.optInt("timeout_sec", 45)} dtk",
                            style = MaterialTheme.typography.labelSmall, color = p.muted
                        )
                    }
                    else -> {
                        val shown = if (preview.has("input") && preview.optJSONObject("input") != null) {
                            preview.optJSONObject("input")!!
                        } else preview
                        Box(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.codeBg)
                                .border(1.dp, p.codeBorder, RoundedCornerShape(10.dp)).padding(10.dp)
                        ) {
                            Text(
                                prettyJson(shown, 1400), fontFamily = FontFamily.Monospace, fontSize = 11.5.sp,
                                lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Atur izin permanen per tool di menu Setelan → Izin Tool, atau nyalakan Mode Otonom.",
                    style = MaterialTheme.typography.labelSmall, color = p.muted
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = { onResolve(false, false) }) { Text("Tolak", color = p.danger) }
                TextButton(onClick = { onResolve(true, false) }) { Text("Izinkan") }
                Button(onClick = { onResolve(true, true) }, shape = RoundedCornerShape(12.dp)) { Text("Selalu") }
            }
        },
        dismissButton = {
            TextButton(onClick = { onResolve(false, true) }) { Text("Selalu Tolak", color = p.muted) }
        }
    )
}

/** Ringkasan input tool untuk ditampilkan di tempat lain bila perlu. */
fun toolInputSummary(name: String, input: JSONObject): String {
    val raw = if (input.length() == 0) "" else prettyJson(input, 120).replace("\n", " ")
    return "$name $raw".trim()
}
