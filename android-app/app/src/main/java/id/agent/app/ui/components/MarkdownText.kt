package id.agent.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.agent.app.ui.theme.LocalAgentPalette

// ---------------------------------------------------------------------------
// Model blok Markdown
// ---------------------------------------------------------------------------

private sealed class MdBlock {
    data class Paragraph(val text: String) : MdBlock()
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Code(val lang: String, val code: String) : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class ListBlock(val items: List<Pair<String, Int>>, val ordered: Boolean) : MdBlock()
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock()
    data object Rule : MdBlock()
}

/** Memecah teks Markdown menjadi blok-blok (aman untuk teks yang masih streaming). */
private fun parseMarkdown(source: String): List<MdBlock> {
    val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val blocks = mutableListOf<MdBlock>()
    val para = StringBuilder()
    var i = 0

    fun flushPara() {
        if (para.isNotBlank()) blocks += MdBlock.Paragraph(para.toString().trim())
        para.clear()
    }

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()

        // Fenced code block ``` atau ~~~
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            flushPara()
            val fence = trimmed.take(3)
            val lang = trimmed.removePrefix(fence).trim().substringBefore(' ')
            val code = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith(fence)) {
                if (code.isNotEmpty()) code.append('\n')
                code.append(lines[i])
                i++
            }
            // Lompati baris penutup bila ada
            if (i < lines.size) i++
            blocks += MdBlock.Code(lang, code.toString())
            continue
        }

        // Heading
        val headingMatch = Regex("^(#{1,6})\\s+(.*)$").find(trimmed)
        if (headingMatch != null) {
            flushPara()
            blocks += MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2].trim().trimEnd('#').trim())
            i++
            continue
        }

        // Garis pemisah
        if (Regex("^([-*_])\\s*(\\1\\s*){2,}$").matches(trimmed)) {
            flushPara()
            blocks += MdBlock.Rule
            i++
            continue
        }

        // Kutipan
        if (trimmed.startsWith(">")) {
            flushPara()
            val quote = mutableListOf<String>()
            while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                quote += lines[i].trimStart().removePrefix(">").trimStart()
                i++
            }
            blocks += MdBlock.Quote(quote.joinToString("\n"))
            continue
        }

        // Tabel (header | --- | baris)
        if (trimmed.contains('|') && i + 1 < lines.size && Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)+\\|?\\s*$").matches(lines[i + 1])) {
            flushPara()
            val header = splitTableRow(trimmed)
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank()) {
                rows += splitTableRow(lines[i].trim())
                i++
            }
            blocks += MdBlock.Table(header, rows)
            continue
        }

        // Daftar berurutan / tidak berurutan
        val bulletMatch = Regex("^(\\s*)[-*+]\\s+(.*)$").find(line)
        val orderedMatch = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$").find(line)
        if (bulletMatch != null || orderedMatch != null) {
            flushPara()
            val ordered = orderedMatch != null
            val items = mutableListOf<Pair<String, Int>>()
            while (i < lines.size) {
                val l = lines[i]
                val bm = Regex("^(\\s*)[-*+]\\s+(.*)$").find(l)
                val om = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$").find(l)
                if (!ordered && bm != null) {
                    items += (bm.groupValues[2] to (bm.groupValues[1].length / 2).coerceAtMost(4))
                    i++
                } else if (ordered && om != null) {
                    items += (om.groupValues[3] to (om.groupValues[1].length / 2).coerceAtMost(4))
                    i++
                } else if (l.isNotBlank() && l.startsWith("  ") && items.isNotEmpty()) {
                    // lanjutan baris item
                    val last = items.removeAt(items.size - 1)
                    items += ((last.first + "\n" + l.trim()) to last.second)
                    i++
                } else break
            }
            blocks += MdBlock.ListBlock(items, ordered)
            continue
        }

        // Baris kosong → akhir paragraf
        if (line.isBlank()) {
            flushPara()
            i++
            continue
        }

        // Paragraf biasa
        if (para.isNotEmpty()) para.append('\n')
        para.append(line)
        i++
    }
    flushPara()
    return blocks
}

private fun splitTableRow(line: String): List<String> {
    var s = line.trim()
    if (s.startsWith("|")) s = s.removePrefix("|")
    if (s.endsWith("|")) s = s.removeSuffix("|")
    return s.split('|').map { it.trim() }
}

// ---------------------------------------------------------------------------
// Inline Markdown
// ---------------------------------------------------------------------------

private fun inlineMarkdown(text: String, p: id.agent.app.ui.theme.AgentPalette, codeColor: Color): AnnotatedString =
    buildAnnotatedString {
        val n = text.length
        var i = 0
        while (i < n) {
            val c = text[i]
            // Kode inline `...`
            if (c == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = codeColor, background = p.codeBorder.copy(alpha = 0.45f))) {
                        append(" " + text.substring(i + 1, end) + " ")
                    }
                    i = end + 1
                    continue
                }
            }
            // Tautan [teks](url)
            if (c == '[') {
                val close = text.indexOf(']', i + 1)
                if (close > i && close + 1 < n && text[close + 1] == '(') {
                    val endUrl = text.indexOf(')', close + 2)
                    if (endUrl > close) {
                        val label = text.substring(i + 1, close)
                        val url = text.substring(close + 2, endUrl).trim()
                        if (url.startsWith("http://") || url.startsWith("https://")) {
                            withLink(
                                LinkAnnotation.Url(
                                    url = url,
                                    styles = TextLinkStyles(style = SpanStyle(color = p.accent, textDecoration = TextDecoration.Underline))
                                )
                            ) {
                                append(inlineSimple(label, p, codeColor))
                            }
                        } else {
                            append(text.substring(i, endUrl + 1))
                        }
                        i = endUrl + 1
                        continue
                    }
                }
            }
            // Tebal **...** atau __...__
            if ((c == '*' || c == '_') && i + 1 < n && text[i + 1] == c) {
                val marker = text.substring(i, i + 2)
                val end = text.indexOf(marker, i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(inlineSimple(text.substring(i + 2, end), p, codeColor))
                    }
                    i = end + 2
                    continue
                }
            }
            // Miring *...* atau _..._
            if ((c == '*' || c == '_') && i + 1 < n && text[i + 1] != c && text[i + 1] != ' ') {
                val end = text.indexOf(c, i + 1)
                if (end > i + 1 && (end + 1 >= n || text[end + 1] != c)) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(inlineSimple(text.substring(i + 1, end), p, codeColor))
                    }
                    i = end + 1
                    continue
                }
            }
            // Coret ~~...~~
            if (c == '~' && i + 1 < n && text[i + 1] == '~') {
                val end = text.indexOf("~~", i + 2)
                if (end > i) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                    continue
                }
            }
            withStyle(SpanStyle(color = p.codeBorder.copy(alpha = 0f))) { append(c) }
            i++
        }
    }

/** Versi ringan inline tanpa tautan (untuk isi tebal/miring). */
private fun inlineSimple(text: String, p: id.agent.app.ui.theme.AgentPalette, codeColor: Color): AnnotatedString =
    buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = codeColor, background = p.codeBorder.copy(alpha = 0.45f))) {
                        append(" " + text.substring(i + 1, end) + " ")
                    }
                    i = end + 1
                    continue
                }
            }
            append(c)
            i++
        }
    }

// ---------------------------------------------------------------------------
// Renderer
// ---------------------------------------------------------------------------

/**
 * Merender Markdown lengkap: heading, paragraf, daftar, kutipan, tabel, garis,
 * blok kode dengan tombol Copy + highlight, dan tautan yang bisa diklik.
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    baseStyle: TextStyle = MaterialTheme.typography.bodyMedium
) {
    val p = LocalAgentPalette.current
    val blocks = remember(markdown) { parseMarkdown(markdown) }
    val bodyColor = baseStyle.color.takeIf { it != Color.Unspecified } ?: MaterialTheme.colorScheme.onSurface
    val inlineCodeColor = if (p.isDark) Color(0xFF8FD3FF) else Color(0xFF0B5CAD)

    Column(modifier = modifier) {
        blocks.forEachIndexed { index, block ->
            if (index > 0) Spacer(Modifier.height(8.dp))
            when (block) {
                is MdBlock.Paragraph -> Text(
                    text = inlineMarkdown(block.text, p, inlineCodeColor),
                    style = baseStyle,
                    color = bodyColor
                )
                is MdBlock.Heading -> {
                    val size = when (block.level) {
                        1 -> 20.sp
                        2 -> 18.sp
                        3 -> 16.sp
                        else -> 15.sp
                    }
                    Spacer(Modifier.height(if (block.level <= 2) 4.dp else 0.dp))
                    Text(
                        text = inlineMarkdown(block.text, p, inlineCodeColor),
                        fontSize = size,
                        fontWeight = FontWeight.Bold,
                        lineHeight = (size.value * 1.3f).sp,
                        color = bodyColor
                    )
                }
                is MdBlock.Code -> CodeBlockView(block.code.trimEnd('\n'), block.lang)
                is MdBlock.Quote -> Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.accent.copy(alpha = 0.08f))
                        .border(1.dp, p.accent.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                ) {
                    Box(Modifier.width(3.dp).height(40.dp).background(p.accent))
                    Text(
                        inlineMarkdown(block.text, p, inlineCodeColor),
                        modifier = Modifier.padding(10.dp),
                        style = baseStyle,
                        color = p.muted
                    )
                }
                is MdBlock.ListBlock -> Column {
                    block.items.forEachIndexed { idx, (item, indent) ->
                        Row(Modifier.padding(top = if (idx == 0) 0.dp else 3.dp, start = (indent * 14).dp)) {
                            Text(
                                text = if (block.ordered) "${idx + 1}." else "•",
                                style = baseStyle.copy(fontWeight = FontWeight.Bold),
                                color = if (block.ordered) p.accentSecond else p.accent,
                                modifier = Modifier.width(22.dp)
                            )
                            Text(
                                text = inlineMarkdown(item, p, inlineCodeColor),
                                style = baseStyle,
                                color = bodyColor,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                is MdBlock.Table -> MarkdownTable(block.header, block.rows, p, baseStyle, bodyColor)
                MdBlock.Rule -> Box(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(p.codeBorder)
                )
            }
        }
    }
}

@Composable
private fun MarkdownTable(
    header: List<String>,
    rows: List<List<String>>,
    p: id.agent.app.ui.theme.AgentPalette,
    baseStyle: TextStyle,
    bodyColor: Color
) {
    val scroll = rememberScrollState()
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, p.codeBorder, shape)
            .horizontalScroll(scroll)
    ) {
        Column(Modifier.background(p.codeBg.copy(alpha = 0.6f))) {
            Row(Modifier.background(p.accent.copy(alpha = 0.14f))) {
                header.forEach { cell ->
                    Text(
                        inlineMarkdown(cell, p, p.accent),
                        modifier = Modifier.width(140.dp).padding(horizontal = 10.dp, vertical = 7.dp),
                        style = baseStyle.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp),
                        color = bodyColor,
                        maxLines = 3
                    )
                }
            }
            rows.forEach { row ->
                Box(Modifier.fillMaxWidth().height(1.dp).background(p.codeBorder.copy(alpha = 0.6f)))
                Row {
                    for (c in header.indices) {
                        Text(
                            inlineMarkdown(row.getOrElse(c) { "" }, p, p.accent),
                            modifier = Modifier.width(140.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                            style = baseStyle.copy(fontSize = 12.5.sp),
                            color = bodyColor
                        )
                    }
                }
            }
        }
    }
}
