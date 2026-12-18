package id.agent.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import id.agent.app.ui.theme.LocalAgentPalette
import org.json.JSONObject

/** Status tampilan satu tool di kartu tool. */
enum class ToolUiState { RUNNING, DONE, FAILED, DENIED }

/** Diff sebelum (merah) / sesudah (hijau). */
@Composable
fun DiffView(old: String, new: String, modifier: Modifier = Modifier, maxHeightLines: Int = 26) {
    val p = LocalAgentPalette.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, p.codeBorder, shape)
            .background(p.codeBg)
    ) {
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Column(Modifier.padding(vertical = 6.dp)) {
                old.lines().take(maxHeightLines).forEach { line ->
                    Row(Modifier.fillMaxWidth().background(p.diffDelBg).padding(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("-", color = p.diffDelText, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(14.dp))
                        Text(line, color = p.diffDelText, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp, softWrap = false)
                    }
                }
                if (old.lines().size > maxHeightLines) {
                    Text("  … ${old.lines().size - maxHeightLines} baris lama lainnya", color = p.muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                }
                new.lines().take(maxHeightLines).forEach { line ->
                    Row(Modifier.fillMaxWidth().background(p.diffAddBg).padding(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("+", color = p.diffAddText, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(14.dp))
                        Text(line, color = p.diffAddText, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp, softWrap = false)
                    }
                }
                if (new.lines().size > maxHeightLines) {
                    Text("  … ${new.lines().size - maxHeightLines} baris baru lainnya (buka detail untuk melihat)", color = p.muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                }
            }
        }
    }
}

/**
 * Kartu tool yang bisa dibuka-tutup: judul tool, ringkasan input, chip status, durasi,
 * dan isi keluaran (diff hijau/merah untuk Edit, teks monospace untuk tool lain).
 */
@Composable
fun ToolCard(
    name: String,
    input: JSONObject,
    status: ToolUiState,
    output: String,
    meta: JSONObject = JSONObject(),
    durationMs: Long = 0,
    defaultExpanded: Boolean = false,
    modifier: Modifier = Modifier
) {
    val p = LocalAgentPalette.current
    var expanded by remember(name, input.toString()) { mutableStateOf(defaultExpanded) }

    val accent = when (status) {
        ToolUiState.RUNNING -> p.accent
        ToolUiState.DONE -> p.success
        ToolUiState.FAILED -> p.danger
        ToolUiState.DENIED -> p.warning
    }
    val statusLabel = when (status) {
        ToolUiState.RUNNING -> "Berjalan"
        ToolUiState.DONE -> "Selesai"
        ToolUiState.FAILED -> "Gagal"
        ToolUiState.DENIED -> "Ditolak"
    }
    val icon = toolIcon(name)
    val summary = toolSummary(name, input)
    val diffOld = meta.optString("old")
    val diffNew = meta.optString("new")
    val isDiff = meta.optString("type") == "diff" || (diffOld.isNotEmpty() || diffNew.isNotEmpty())

    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(p.glass)
            .border(1.dp, accent.copy(alpha = 0.35f), shape)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) { Text(icon, fontSize = 16.sp) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
                    if (durationMs > 0) {
                        Spacer(Modifier.width(6.dp))
                        Text(formatDuration(durationMs), style = MaterialTheme.typography.labelSmall, color = p.muted)
                    }
                }
                if (summary.isNotBlank()) {
                    Text(
                        summary, style = MaterialTheme.typography.bodySmall, color = p.muted,
                        maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (status) {
                    ToolUiState.RUNNING -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = accent)
                    ToolUiState.DONE -> Icon(Icons.Rounded.CheckCircle, null, tint = accent, modifier = Modifier.size(16.dp))
                    ToolUiState.FAILED -> Icon(Icons.Rounded.ErrorOutline, null, tint = accent, modifier = Modifier.size(16.dp))
                    ToolUiState.DENIED -> Icon(Icons.Rounded.Block, null, tint = accent, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(4.dp))
                Text(statusLabel, style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.SemiBold)
            }
        }

        // Pratinjau diff / output singkat selalu terlihat untuk tool yang punya diff
        if (expanded) {
            ToolDetail(name, input, output, meta)
        } else if (isDiff) {
            Box(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
                DiffView(diffOld, diffNew, maxHeightLines = 8)
            }
        } else if (output.isNotBlank()) {
            Text(
                output.lineSequence().firstOrNull()?.take(140) ?: "",
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                style = MaterialTheme.typography.bodySmall, color = p.muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (expanded) "Sembunyikan detail" else "Lihat detail",
                style = MaterialTheme.typography.labelSmall, color = accent,
                modifier = Modifier.weight(1f).padding(start = 6.dp)
            )
            if (output.isNotBlank()) CopyButton(output)
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Tutup" else "Buka",
                tint = p.muted,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** Bagian body kartu yang dibuka (dipisah agar bisa dipakai di dialog persetujuan juga). */
@Composable
fun ToolDetail(name: String, input: JSONObject, output: String, meta: JSONObject) {
    val p = LocalAgentPalette.current
    Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
        val diffOld = meta.optString("old")
        val diffNew = meta.optString("new")
        if (meta.optString("type") == "diff" || diffOld.isNotEmpty() || diffNew.isNotEmpty()) {
            DiffView(diffOld, diffNew)
            Spacer(Modifier.height(8.dp))
        }
        if (diffOld.isBlank() && diffNew.isBlank()) {
            val inputPreview = prettyJson(input, 900)
            if (inputPreview.isNotBlank() && inputPreview != "{}") {
                Text("Input", style = MaterialTheme.typography.labelSmall, color = p.muted)
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.codeBg)
                        .border(1.dp, p.codeBorder, RoundedCornerShape(10.dp))
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    Text(inputPreview, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        if (output.isNotBlank()) {
            Text("Keluaran", style = MaterialTheme.typography.labelSmall, color = p.muted)
            Spacer(Modifier.height(4.dp))
            MarkdownText(output, modifier = Modifier.fillMaxWidth())
        }
    }
}

fun formatDuration(ms: Long): String = when {
    ms < 1000 -> "${ms} ms"
    ms < 60_000 -> "%.1f dtk".format(ms / 1000.0)
    else -> "${ms / 60000}m ${(ms % 60000) / 1000}d"
}

/** Ikon emoji sederhana per tool. */
fun toolIcon(name: String): String = when {
    name.startsWith("mcp__") -> "🧩"
    else -> when (name.lowercase()) {
        "read" -> "📖"
        "write" -> "📝"
        "edit" -> "✏️"
        "grep" -> "🔎"
        "glob" -> "🗂️"
        "listdir" -> "📁"
        "audit" -> "🛡️"
        "archive" -> "🗜️"
        "shell" -> "💻"
        "websearch" -> "🌐"
        "webfetch" -> "🔗"
        "rea" -> "🔬"
        "mcp" -> "🧩"
        else -> "⚙️"
    }
}

/** Ringkasan satu baris input tool untuk header kartu. */
fun toolSummary(name: String, input: JSONObject): String {
    val n = if (name.startsWith("mcp__")) "mcp" else name.lowercase()
    return when (n) {
        "read" -> "${input.optString("file_path")}  (baris ${input.optInt("offset", 1)}…)"
        "write" -> "${input.optString("file_path")}  (${input.optString("content").length} karakter)"
        "edit" -> input.optString("file_path")
        "grep" -> "\"${input.optString("pattern")}\"  ${input.optString("path")}"
        "glob" -> "${input.optString("pattern")}  ${input.optString("path")}"
        "listdir" -> input.optString("path").ifBlank { "root proyek" }
        "audit" -> input.optString("path").ifBlank { "seluruh proyek" }
        "archive" -> "${input.optString("action")}  ${input.optString("path")}"
        "shell" -> "$ ${input.optString("command")}"
        "websearch" -> input.optString("query")
        "webfetch" -> input.optString("url")
        "rea" -> "${input.optString("action")}  ${input.optString("path").ifBlank { input.optString("query") }}"
        "mcp" -> "${input.optString("action")}  ${input.optString("server")} ${input.optString("tool")}"
        else -> {
            val raw = input.toString()
            if (raw == "{}") "" else raw.take(160)
        }
    }
}
