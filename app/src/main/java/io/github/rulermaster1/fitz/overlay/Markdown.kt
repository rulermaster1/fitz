package io.github.rulermaster1.fitz.overlay

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzColors
import io.github.rulermaster1.fitz.ui.theme.FitzFonts
import io.github.rulermaster1.fitz.ui.theme.FitzType
import kotlinx.coroutines.delay

// ------------------------------------------------------------------------------------------------
// Minimal Markdown: headings, paragraphs, bold/italic/strike, inline code, links, lists, quotes,
// fenced code (Martian Mono), rules and pipe tables (as mono blocks).
// ------------------------------------------------------------------------------------------------

@Immutable
internal sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Para(val text: String) : MdBlock
    data class Item(val ordered: Boolean, val marker: String, val indent: Int, val text: String) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
    data class Quote(val text: String) : MdBlock
    data object Rule : MdBlock
}

internal fun parseMarkdown(src: String): List<MdBlock> {
    val out = ArrayList<MdBlock>()
    val lines = src.replace("\r\n", "\n").split('\n')
    var i = 0
    val para = StringBuilder()
    fun flush() { if (para.isNotBlank()) out += MdBlock.Para(para.toString().trim()); para.clear() }
    val ordered = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
    val bullet = Regex("^(\\s*)[-*+•]\\s+(.*)$")
    while (i < lines.size) {
        val line = lines[i]
        val t = line.trim()
        when {
            t.startsWith("```") || t.startsWith("~~~") -> {
                flush()
                val fence = t.take(3)
                val lang = t.drop(3).trim()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith(fence)) { code.append(lines[i]).append('\n'); i++ }
                out += MdBlock.Code(lang, code.toString().trimEnd('\n'))
            }
            t.startsWith("|") && t.endsWith("|") && t.length > 2 -> {
                flush()
                val rows = ArrayList<List<String>>()
                while (i < lines.size && lines[i].trim().let { it.startsWith("|") && it.endsWith("|") }) {
                    val cells = lines[i].trim().trim('|').split('|').map { it.trim() }
                    if (!cells.all { it.matches(Regex(":?-{2,}:?")) }) rows += cells
                    i++
                }
                i--
                val widths = IntArray(rows.maxOfOrNull { it.size } ?: 0)
                rows.forEach { r -> r.forEachIndexed { k, cell -> widths[k] = maxOf(widths[k], stripInline(cell).length) } }
                out += MdBlock.Code("table", rows.joinToString("\n") { r -> r.mapIndexed { k, cell -> stripInline(cell).padEnd(widths[k]) }.joinToString("  ") })
            }
            t.isEmpty() -> flush()
            t.startsWith("#") && t.trimStart('#').startsWith(" ") -> { flush(); out += MdBlock.Heading(t.takeWhile { it == '#' }.length.coerceAtMost(4), t.trimStart('#').trim()) }
            t.matches(Regex("^([-*_])\\s*\\1\\s*\\1[\\s\\-*_]*$")) -> { flush(); out += MdBlock.Rule }
            t.startsWith(">") -> {
                flush()
                val q = StringBuilder()
                while (i < lines.size && lines[i].trim().startsWith(">")) { q.append(lines[i].trim().removePrefix(">").trim()).append(' '); i++ }
                i--
                out += MdBlock.Quote(q.toString().trim())
            }
            ordered.matches(line) -> { flush(); val g = ordered.find(line)!!.groupValues; out += MdBlock.Item(true, g[2] + ".", g[1].length / 2, g[3]) }
            bullet.matches(line) -> { flush(); val g = bullet.find(line)!!.groupValues; out += MdBlock.Item(false, "•", g[1].length / 2, g[2]) }
            else -> { if (para.isNotEmpty()) para.append(' '); para.append(t) }
        }
        i++
    }
    flush()
    return out
}

private fun stripInline(s: String) = s.replace(Regex("\\*\\*|__|`|~~"), "").replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")

/** Inline markdown → AnnotatedString. */
internal fun inlineMarkdown(text: String, c: FitzColors, tolerant: Boolean = false): AnnotatedString = buildAnnotatedString {
    val linkStyle = TextLinkStyles(SpanStyle(color = c.accent, textDecoration = TextDecoration.Underline))
    var i = 0
    val n = text.length
    fun find(token: String, from: Int): Int = text.indexOf(token, from).let { if (it < 0) -1 else it }
    while (i < n) {
        val ch = text[i]
        when {
            ch == '\\' && i + 1 < n -> { append(text[i + 1]); i += 2 }
            ch == '`' -> {
                val end = find("`", i + 1)
                if (end > i) {
                    withStyle(SpanStyle(fontFamily = FitzFonts.Mono, fontSize = FitzType.code.fontSize, background = c.hairline)) { append(' '); append(text.substring(i + 1, end)); append(' ') }
                    i = end + 1
                } else if (tolerant) {
                    // Streaming: the span hasn't closed yet. Hide the marker, style what has arrived.
                    val rest = text.substring(i + 1).trimStart('`')
                    if (rest.isNotEmpty()) withStyle(SpanStyle(fontFamily = FitzFonts.Mono, fontSize = FitzType.code.fontSize, background = c.hairline)) { append(' '); append(rest); append(' ') }
                    i = n
                } else { append(ch); i++ }
            }
            text.startsWith("**", i) || text.startsWith("__", i) -> {
                val tok = text.substring(i, i + 2)
                val end = find(tok, i + 2)
                if (end > i + 2) { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(inlineMarkdown(text.substring(i + 2, end), c)) }; i = end + 2 }
                else if (tolerant) { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(inlineMarkdown(text.substring(i + 2), c, true)) }; i = n }
                else { append(tok); i += 2 }
            }
            text.startsWith("~~", i) -> {
                val end = find("~~", i + 2)
                if (end > i + 2) { withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(inlineMarkdown(text.substring(i + 2, end), c)) }; i = end + 2 }
                else if (tolerant) { withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(inlineMarkdown(text.substring(i + 2), c, true)) }; i = n }
                else { append("~~"); i += 2 }
            }
            // A lone trailing marker while streaming: hide it until its partner (or the next character) arrives.
            tolerant && (ch == '*' || ch == '_' || ch == '~') && i + 1 == n && (i == 0 || !text[i - 1].isLetterOrDigit()) -> i++
            (ch == '*' || ch == '_') && i + 1 < n && text[i + 1] != ' ' && (i == 0 || !text[i - 1].isLetterOrDigit()) -> {
                val end = find(ch.toString(), i + 1)
                if (end > i + 1 && text[end - 1] != ' ') { withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(inlineMarkdown(text.substring(i + 1, end), c)) }; i = end + 1 }
                else if (tolerant && end < 0) { withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(inlineMarkdown(text.substring(i + 1), c, true)) }; i = n }
                else { append(ch); i++ }
            }
            ch == '[' -> {
                val close = find("](", i + 1)
                val end = if (close > 0) find(")", close + 2) else -1
                if (close > i && end > close) {
                    val label = text.substring(i + 1, close)
                    val url = text.substring(close + 2, end).trim()
                    withLink(LinkAnnotation.Url(url, linkStyle)) { append(inlineMarkdown(label, c)) }
                    i = end + 1
                } else if (tolerant && close > i && end < 0) {
                    // Label done, URL still arriving: show the label as a link-to-be, hide the URL.
                    withStyle(linkStyle.style ?: SpanStyle()) { append(inlineMarkdown(text.substring(i + 1, close), c)) }
                    i = n
                } else { append(ch); i++ }
            }
            text.startsWith("http://", i) || text.startsWith("https://", i) -> {
                var end = i
                while (end < n && !text[end].isWhitespace() && text[end] != ')') end++
                val url = text.substring(i, end).trimEnd('.', ',', ';', ':')
                withLink(LinkAnnotation.Url(url, linkStyle)) { append(url) }
                i += url.length
            }
            else -> { append(ch); i++ }
        }
    }
}

/**
 * Markdown, also while it streams in. During streaming the source is coalesced to one parse per 50 ms (§8.9),
 * a dangling structural tail (a lone `#`, `-`, `1.`, an opening fence, a half table row) is held back until its
 * line completes, and the last block is parsed tolerantly (unclosed `**`, `` ` ``, `_`… hide their marker and
 * style what has arrived). Complete text renders through the very same path, so nothing jumps when the stream
 * ends. New text fades in per word (Ink Stream) unless reduce motion is on.
 */
@Composable
internal fun Markdown(
    text: String, modifier: Modifier = Modifier, color: Color = Fitz.colors.textPrimary, style: TextStyle = FitzType.body,
    streaming: Boolean = false,
) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val latest by rememberUpdatedState(text)
    var coalesced by remember { mutableStateOf(text) }
    if (streaming) LaunchedEffect(Unit) {
        while (true) { val l = latest; if (l != coalesced) coalesced = l; delay(50) }
    }
    val src = if (streaming) coalesced else text
    val blocks = remember(src, streaming) { parseMarkdown(if (streaming) holdDanglingTail(src) else src) }
    val animate = streaming && !reduce
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEachIndexed { k, b -> MdBlockView(b, c, color, style, animate, tolerant = streaming && k == blocks.lastIndex) }
    }
}

private val danglingTail = Regex("^\\s*(#{1,6}|[-*+•]|\\d+[.)]?|`{1,3}\\w*|~{1,3}\\w*|>|\\|(.*[^|\\s])?)\\s*$")

/** While streaming, drops an unfinished last line that would render as stray syntax until it completes. */
private fun holdDanglingTail(src: String): String {
    val nl = src.lastIndexOf('\n')
    val last = src.substring(nl + 1)
    return if (last.isNotEmpty() && danglingTail.matches(last)) src.substring(0, maxOf(nl, 0)) else src
}

@Composable
private fun MdBlockView(b: MdBlock, c: FitzColors, color: Color, style: TextStyle, animate: Boolean, tolerant: Boolean) {
    when (b) {
        is MdBlock.Heading -> InkText(
            remember(b, tolerant) { inlineMarkdown(b.text, c, tolerant) },
            style = if (b.level == 1) FitzType.headline else FitzType.title.copy(fontSize = if (b.level == 2) FitzType.title.fontSize else FitzType.body.fontSize),
            color = color, animate = animate, modifier = Modifier.padding(top = 4.dp),
        )
        is MdBlock.Para -> InkText(remember(b, tolerant) { inlineMarkdown(b.text, c, tolerant) }, style = style, color = color, animate = animate)
        is MdBlock.Item -> Row(Modifier.padding(start = (b.indent * 16).dp)) {
            Text(b.marker, style = if (b.ordered) FitzType.mono.copy(fontSize = style.fontSize, lineHeight = style.lineHeight) else style, color = if (b.ordered) c.textSecondary else c.accent, modifier = Modifier.widthIn(min = 18.dp))
            Spacer(Modifier.width(6.dp))
            InkText(remember(b, tolerant) { inlineMarkdown(b.text, c, tolerant) }, style = style, color = color, animate = animate)
        }
        is MdBlock.Quote -> Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(c.accent.copy(alpha = 0.6f)))
            Spacer(Modifier.width(10.dp))
            InkText(remember(b, tolerant) { inlineMarkdown(b.text, c, tolerant) }, style = style, color = c.textSecondary, animate = animate)
        }
        is MdBlock.Code -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.glassRaised).border(1.dp, c.hairline, RoundedCornerShape(14.dp)).padding(12.dp),
        ) {
            if (b.lang.isNotBlank() && b.lang != "table") Text(b.lang, style = FitzType.monoSmall, color = c.textMuted, modifier = Modifier.padding(bottom = 6.dp))
            Box(Modifier.horizontalScroll(rememberScrollState())) {
                InkText(remember(b.code) { AnnotatedString(b.code) }, style = FitzType.code, color = c.textPrimary, animate = animate, softWrap = false)
            }
        }
        MdBlock.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(c.hairline))
    }
}

// ------------------------------------------------------------------------------------------------
// Ink Stream (§6.4): text appended to a block fades 0 → 1 with a ~3 dp rise over 180 ms, word by word.
// Only the newly appended ranges carry an animated span; settled text is the plain styled string. The
// rise is a baseline shift inside a fixed line height, so line metrics never change (no layout jitter).
// ------------------------------------------------------------------------------------------------

private const val INK_MS = 180L
private const val INK_RISE = 0.22f // of the font size: 15 sp body → ~3.3 dp

private class InkChunk(val start: Int, var end: Int, val t0: Long)
private class InkTrack(var last: String)

@Composable
internal fun InkText(
    text: AnnotatedString, style: TextStyle, color: Color, animate: Boolean,
    modifier: Modifier = Modifier, softWrap: Boolean = true,
) {
    val plain = text.text
    // Bookkeeping lives outside snapshot state: it is derived from the text each composition.
    val track = remember { InkTrack(if (animate) "" else plain) }
    val chunks = remember { ArrayList<InkChunk>() }
    var frame by remember { mutableLongStateOf(0L) }
    var gen by remember { mutableIntStateOf(0) }
    if (plain != track.last) {
        if (animate) {
            var common = 0
            val prev = track.last
            val max = minOf(prev.length, plain.length)
            while (common < max && prev[common] == plain[common]) common++
            chunks.removeAll { it.start >= common }
            chunks.forEach { if (it.end > common) it.end = common }
            // Split the new range into words; stagger them across one coalescing window.
            val bounds = ArrayList<Int>()
            var k = common
            while (k < plain.length) {
                while (k < plain.length && plain[k].isWhitespace()) k++
                while (k < plain.length && !plain[k].isWhitespace()) k++
                bounds += k
            }
            val now = System.nanoTime()
            val step = if (bounds.isEmpty()) 0L else (45_000_000L / bounds.size).coerceAtMost(30_000_000L)
            var s = common
            bounds.forEachIndexed { idx, e -> if (e > s) chunks += InkChunk(s, e, now + idx * step); s = e }
            gen++
        } else chunks.clear()
        track.last = plain
    }
    if (chunks.isNotEmpty()) LaunchedEffect(gen) {
        while (chunks.isNotEmpty()) {
            withFrameNanos { frame = System.nanoTime() }
            val t = frame
            chunks.removeAll { t - it.t0 >= INK_MS * 1_000_000L }
        }
        frame = System.nanoTime()
    }
    val shown = if (chunks.isEmpty()) text else {
        val t = frame
        val len = plain.length
        buildAnnotatedString {
            append(text)
            chunks.forEach { ch ->
                val p = ((t - ch.t0).toFloat() / (INK_MS * 1_000_000f)).coerceIn(0f, 1f)
                if (p >= 1f) return@forEach
                val e = FastOutSlowInEasing.transform(p)
                val a = ch.start.coerceAtMost(len); val b = ch.end.coerceAtMost(len)
                if (b > a) addStyle(SpanStyle(color = color.copy(alpha = color.alpha * e), baselineShift = BaselineShift(-INK_RISE * (1f - e))), a, b)
            }
        }
    }
    Text(shown, style = style, color = color, modifier = modifier, softWrap = softWrap)
}

/** Strips markdown for speech / titles. */
internal fun plainText(md: String): String = md
    .replace(Regex("```[\\s\\S]*?```"), " ")
    .replace(Regex("[#>*_`~|]"), "")
    .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
    .replace(Regex("\\s+"), " ")
    .trim()

@Suppress("unused")
private val alignTop = Alignment.Top
