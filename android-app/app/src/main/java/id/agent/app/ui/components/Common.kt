package id.agent.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.agent.app.ui.theme.LocalAgentPalette
import org.json.JSONObject

// ---------------------------------------------------------------------------
// Blok bangunan umum
// ---------------------------------------------------------------------------

/** Kartu kaca (glassmorphism) dengan sudut membulat, garis tepi halus, dan bayangan lembut. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    padding: Int = 14,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val p = LocalAgentPalette.current
    val shape = RoundedCornerShape(18.dp)
    val base = Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(Brush.verticalGradient(listOf(p.glass, p.glass.copy(alpha = if (p.isDark) 0.86f else 0.96f))))
        .border(1.dp, p.glassBorder, shape)
    Box(modifier = (if (onClick != null) base.clickable { onClick() } else base).then(modifier)) {
        Box(Modifier.padding(padding.dp)) { content() }
    }
}

/** Chip/pil kecil berwarna lembut. */
@Composable
fun Pill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    icon: (@Composable () -> Unit)? = null
) {
    val bg = if (filled) color else color.copy(alpha = 0.14f)
    val fg = if (filled) Color.White else color
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = bg
    ) {
        Row(
            Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                icon()
                Spacer(Modifier.width(4.dp))
            }
            Text(text, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Judul bagian dengan garis aksen kecil di kiri. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    val p = LocalAgentPalette.current
    Row(modifier.padding(top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 4.dp, height = 16.dp).clip(CircleShape).background(p.accentSecond))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Label kecil abu-abu di atas field. */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier = modifier.padding(bottom = 5.dp),
        style = MaterialTheme.typography.labelMedium, color = LocalAgentPalette.current.muted
    )
}

/** Tombol salin kecil dengan umpan balik "Tersalin". */
@Composable
fun CopyButton(text: String, label: String = "Copy", modifier: Modifier = Modifier, dark: Boolean = false) {
    val clipboard = LocalClipboardManager.current
    val p = LocalAgentPalette.current
    var copied by remember(text) { mutableStateOf(false) }
    Row(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable {
                clipboard.setText(AnnotatedString(text))
                copied = true
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
            contentDescription = "Salin",
            tint = if (dark) p.muted else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            if (copied) "Tersalin" else label,
            style = MaterialTheme.typography.labelSmall,
            color = if (copied) p.success else if (dark) p.muted else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Baris info kosong / ajakan. */
@Composable
fun EmptyHint(icon: String, title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(icon, fontSize = 34.sp)
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(4.dp))
        Text(
            subtitle, style = MaterialTheme.typography.bodySmall,
            color = LocalAgentPalette.current.muted,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

/** Menyorot kode JSON singkat untuk ringkasan input tool. */
fun prettyJson(input: JSONObject, maxChars: Int = 400): String {
    val raw = runCatching { input.toString(2) }.getOrDefault(input.toString())
    return if (raw.length <= maxChars) raw else raw.take(maxChars) + "\n…"
}

/** Kode monospace dengan highlight minimal + latar. */
@Composable
fun CodeBlockView(code: String, language: String = "", modifier: Modifier = Modifier) {
    val p = LocalAgentPalette.current
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(p.codeBg)
            .border(1.dp, p.codeBorder, RoundedCornerShape(12.dp))
    ) {
        Row(
            Modifier.fillMaxWidth().background(p.codeBorder.copy(alpha = 0.35f)).padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                language.ifBlank { "kode" },
                style = MaterialTheme.typography.labelSmall,
                color = p.muted,
                modifier = Modifier.weight(1f)
            )
            CopyButton(code)
        }
        Box(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp)) {
            Text(
                text = highlightCode(code, language, p.isDark),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )
        }
    }
}

/** Pewarnaan sintaks ringan (komentar, string, angka, kata kunci) tanpa dependensi eksternal. */
fun highlightCode(code: String, language: String, dark: Boolean): AnnotatedString {
    val base = if (dark) Color(0xFFD7E0F5) else Color(0xFF1E293B)
    val kw = if (dark) Color(0xFF7AA2FF) else Color(0xFF355CE0)
    val str = if (dark) Color(0xFF7CE0B4) else Color(0xFF0B7A4B)
    val num = if (dark) Color(0xFFF5B971) else Color(0xFFB45309)
    val com = if (dark) Color(0xFF6B7A99) else Color(0xFF6B7280)
    val keywords = setOf(
        "fun", "val", "var", "class", "object", "interface", "data", "sealed", "enum", "when", "if", "else",
        "for", "while", "return", "import", "package", "private", "public", "internal", "override", "suspend",
        "true", "false", "null", "try", "catch", "finally", "throw", "new", "const", "let", "function", "async",
        "await", "def", "self", "None", "True", "False", "from", "as", "with", "lambda", "in", "is", "not",
        "public", "static", "void", "int", "boolean", "String", "final", "struct", "fn", "pub", "use", "impl"
    )
    return buildAnnotatedString {
        val lineComment = when (language.lowercase()) {
            "py", "python", "sh", "bash", "yaml", "yml", "toml" -> "#"
            else -> "//"
        }
        var i = 0
        val n = code.length
        var atLineStart = true
        while (i < n) {
            val c = code[i]
            // komentar baris
            if ((lineComment == "//" && c == '/' && i + 1 < n && code[i + 1] == '/') ||
                (lineComment == "#" && c == '#')
            ) {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                withStyle(SpanStyle(color = com, fontStyle = FontStyle.Italic)) { append(code.substring(i, end)) }
                i = end
                continue
            }
            if (c == '/' && i + 1 < n && code[i + 1] == '*') {
                val end = code.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                withStyle(SpanStyle(color = com, fontStyle = FontStyle.Italic)) { append(code.substring(i, end)) }
                i = end
                continue
            }
            // string
            if (c == '"' || c == '\'' || c == '`') {
                var j = i + 1
                while (j < n && code[j] != c && code[j] != '\n') {
                    if (code[j] == '\\') j++
                    j++
                }
                val end = if (j < n && code[j] == c) j + 1 else j
                withStyle(SpanStyle(color = str)) { append(code.substring(i, end.coerceAtMost(n))) }
                i = end
                continue
            }
            // angka
            if (c.isDigit() && (i == 0 || !code[i - 1].isLetterOrDigit())) {
                var j = i
                while (j < n && (code[j].isLetterOrDigit() || code[j] == '.' || code[j] == '_')) j++
                withStyle(SpanStyle(color = num)) { append(code.substring(i, j)) }
                i = j
                continue
            }
            // identifier / kata kunci
            if (c.isLetter() || c == '_') {
                var j = i
                while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                val word = code.substring(i, j)
                if (word in keywords) withStyle(SpanStyle(color = kw, fontWeight = FontWeight.SemiBold)) { append(word) }
                else withStyle(SpanStyle(color = if (word.first().isUpperCase() && (j < n && code[j] == '(')) {
                    if (dark) Color(0xFFF0C674) else Color(0xFF7C3AED)
                } else base)) { append(word) }
                i = j
                continue
            }
            withStyle(SpanStyle(color = base)) { append(c) }
            i++
            atLineStart = c == '\n'
        }
    }
}
