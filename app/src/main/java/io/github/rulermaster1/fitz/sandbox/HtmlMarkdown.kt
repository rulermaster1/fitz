package io.github.rulermaster1.fitz.sandbox

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Converts an HTML document into compact, readable Markdown for the model: picks the main content region,
 * strips chrome (nav, footer, scripts, cookie banners …) and keeps headings, paragraphs, lists, links, code,
 * quotes and simple tables.
 */
internal object HtmlMarkdown {
    private val DROP = "script, style, noscript, template, svg, canvas, iframe, object, embed, form, button, select, input, " +
        "textarea, nav, footer, aside, dialog, [role=navigation], [role=banner], [role=contentinfo], [role=complementary], " +
        "[role=dialog], [aria-hidden=true], [hidden], .cookie, .cookies, #cookie-banner, .cookie-banner, .advert, .ads, .ad, " +
        ".sidebar, .share, .social, .newsletter, .related, .breadcrumb, .breadcrumbs, .skip-link"

    private val BLOCK_TAGS = setOf(
        "p", "div", "section", "article", "main", "header", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "table", "pre",
        "blockquote", "figure", "dl", "hr", "details",
    )

    fun convert(doc: Document): String {
        doc.select(DROP).remove()
        // Page-level headers are chrome; headers inside articles carry titles.
        doc.select("header").filter { h -> h.parents().none { it.tagName() == "article" || it.tagName() == "main" } }.forEach { it.remove() }
        val root = pickRoot(doc)
        val sb = StringBuilder()
        Writer(sb).block(root, 0)
        return tidy(sb.toString())
    }

    private fun pickRoot(doc: Document): Element {
        val body = doc.body() ?: return doc
        val bodyLen = body.text().length.coerceAtLeast(1)
        val candidates = doc.select("article, main, [role=main], #content, #main, .content, .post, .article, .entry-content")
        val best = candidates.maxByOrNull { it.text().length } ?: return body
        // Only narrow down when the candidate holds most of the page's text.
        return if (best.text().length >= bodyLen * 0.4) best else body
    }

    private fun tidy(s: String): String = s
        .replace(Regex("[ \\t\\u00A0]+\n"), "\n")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

    private class Writer(val out: StringBuilder) {
        private fun ensureBlankLine() {
            if (out.isEmpty()) return
            if (!out.endsWith("\n")) out.append('\n')
            if (!out.endsWith("\n\n")) out.append('\n')
        }

        private fun ensureNewline() {
            if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
        }

        fun block(el: Element, listDepth: Int) {
            for (child in el.childNodes()) node(child, listDepth)
        }

        private fun node(n: Node, depth: Int) {
            when (n) {
                is TextNode -> {
                    val t = n.text().replace(Regex("\\s+"), " ")
                    if (t.isBlank()) {
                        if (out.isNotEmpty() && !out.endsWith(" ") && !out.endsWith("\n")) out.append(' ')
                    } else out.append(if (out.endsWith("\n") || out.isEmpty()) t.trimStart() else t)
                }
                is Element -> element(n, depth)
            }
        }

        private fun element(e: Element, depth: Int) {
            when (val tag = e.tagName().lowercase()) {
                "h1", "h2", "h3", "h4", "h5", "h6" -> {
                    val text = inline(e)
                    if (text.isNotBlank()) {
                        ensureBlankLine()
                        out.append("#".repeat(tag[1].digitToInt())).append(' ').append(text).append("\n\n")
                    }
                }
                "p", "div", "section", "article", "main", "header", "figure", "details", "summary", "dl" -> {
                    ensureBlankLine(); block(e, depth); ensureBlankLine()
                }
                "dt" -> { ensureNewline(); out.append("**").append(inline(e)).append("**\n") }
                "dd" -> { ensureNewline(); out.append(": ").append(inline(e)).append('\n') }
                "br" -> out.append('\n')
                "hr" -> { ensureBlankLine(); out.append("---\n\n") }
                "ul", "ol" -> list(e, depth, tag == "ol")
                "pre" -> {
                    ensureBlankLine()
                    val lang = e.selectFirst("code")?.classNames()?.firstOrNull { it.startsWith("language-") }?.removePrefix("language-").orEmpty()
                    out.append("```").append(lang).append('\n').append(e.wholeText().trimEnd()).append("\n```\n\n")
                }
                "blockquote" -> {
                    ensureBlankLine()
                    val inner = StringBuilder().also { Writer(it).block(e, depth) }.toString().trim()
                    inner.lines().forEach { out.append("> ").append(it).append('\n') }
                    out.append('\n')
                }
                "table" -> table(e)
                "img" -> {
                    val alt = e.attr("alt").trim()
                    val src = e.absUrl("src").ifBlank { e.attr("src") }
                    if (alt.isNotEmpty() && src.startsWith("http")) out.append("![").append(alt).append("](").append(src).append(')')
                }
                "figcaption" -> { ensureNewline(); out.append('_').append(inline(e)).append("_\n") }
                else -> if (e.children().any { it.tagName().lowercase() in BLOCK_TAGS }) block(e, depth) else out.append(inlineOf(e, tag))
            }
        }

        private fun list(e: Element, depth: Int, ordered: Boolean) {
            if (depth == 0) ensureBlankLine() else ensureNewline()
            var n = e.attr("start").toIntOrNull() ?: 1
            for (li in e.children().filter { it.tagName() == "li" }) {
                val indent = "  ".repeat(depth)
                out.append(indent).append(if (ordered) "${n++}. " else "- ")
                // Inline content of the item, then nested lists.
                val nested = li.children().filter { it.tagName() == "ul" || it.tagName() == "ol" }
                val clone = li.clone().also { c -> c.children().filter { it.tagName() == "ul" || it.tagName() == "ol" }.forEach { it.remove() } }
                out.append(inline(clone).ifBlank { " " }).append('\n')
                nested.forEach { list(it, depth + 1, it.tagName() == "ol") }
            }
            if (depth == 0) out.append('\n')
        }

        private fun table(t: Element) {
            val rows = t.select("tr").filter { r -> r.parents().firstOrNull { it.tagName() == "table" } == t }
            if (rows.isEmpty()) return
            val cells = rows.map { r -> r.children().filter { it.tagName() == "td" || it.tagName() == "th" }.map { inline(it).replace("|", "\\|") } }
            val width = cells.maxOf { it.size }
            if (width == 0) return
            ensureBlankLine()
            cells.take(60).forEachIndexed { i, row ->
                val padded = row + List(width - row.size) { "" }
                out.append("| ").append(padded.joinToString(" | ")).append(" |\n")
                if (i == 0) out.append("|").append(" --- |".repeat(width)).append('\n')
            }
            if (cells.size > 60) out.append("… (${cells.size - 60} more rows)\n")
            out.append('\n')
        }

        /** Inline rendering of an element's children (links, emphasis, code) on one line. */
        private fun inline(e: Element): String {
            val sb = StringBuilder()
            for (c in e.childNodes()) when (c) {
                is TextNode -> sb.append(c.text().replace(Regex("\\s+"), " "))
                is Element -> sb.append(
                    when (val tag = c.tagName().lowercase()) {
                        "br" -> " "
                        "ul", "ol", "table", "pre" -> " " + c.text() + " "
                        "img" -> c.attr("alt").takeIf { it.isNotBlank() }?.let { "[$it]" } ?: ""
                        else -> inlineOf(c, tag)
                    }
                )
            }
            return sb.toString().replace(Regex("\\s+"), " ").trim()
        }

        private fun inlineOf(e: Element, tag: String): String {
            val text = inline(e)
            if (text.isBlank()) return if (e.childNodeSize() > 0 && e.text().isNotEmpty()) " " else ""
            return when (tag) {
                "a" -> {
                    val href = e.absUrl("href").ifBlank { e.attr("href") }
                    if (href.isBlank() || href.startsWith("javascript:") || href.startsWith("#")) text else "[$text]($href)"
                }
                "strong", "b" -> "**$text**"
                "em", "i" -> "_${text}_"
                "code", "kbd", "samp" -> "`$text`"
                "del", "s" -> "~~$text~~"
                "sup" -> "^$text"
                else -> text
            }
        }
    }
}
