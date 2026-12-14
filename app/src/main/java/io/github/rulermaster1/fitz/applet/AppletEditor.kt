package io.github.rulermaster1.fitz.applet

import android.util.Base64
import io.github.rulermaster1.fitz.agent.objList
import io.github.rulermaster1.fitz.agent.str
import io.github.rulermaster1.fitz.agent.toolSpec
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.llm.Block
import io.github.rulermaster1.fitz.llm.LlmMessage
import io.github.rulermaster1.fitz.llm.LlmRequest
import io.github.rulermaster1.fitz.llm.LlmRole
import io.github.rulermaster1.fitz.llm.StopReason

/**
 * Applet Studio's edit engine: a small, focused model loop that changes ONE applet without touching any chat.
 * Tools: `get_html`, `patch` (exact find → replace, applied to a working copy and validated), `set_theme`, `finish`.
 * All patches of one request are committed as a single [AppletKit.update] (one version, one Undo) with the summary
 * as the version note.
 */
object AppletEditor {

    /** One element the user picked in the Studio preview. [n] is its 1-based badge number. */
    data class Picked(
        val n: Int,
        val selector: String,
        val tag: String,
        val label: String,
        val attrs: Map<String, String>,
        val html: String,
        val text: String,
    )

    data class Request(
        val appletId: String,
        val instruction: String,
        val picks: List<Picked> = emptyList(),
        /** JPEG of the preview (annotated when the user drew on it); sent only to vision models. */
        val imageJpeg: ByteArray? = null,
        val annotated: Boolean = false,
        /** Runtime error to fix (Studio's "Applet crashed — Fix it"). */
        val fixError: String? = null,
    )

    data class Result(
        val summary: String,
        val changed: Boolean,
        /** Version number now live (versions.size + 1). */
        val version: Int,
        /** Index in [io.github.rulermaster1.fitz.data.Applet.versions] that Undo restores, when [changed]. */
        val undoIndex: Int?,
        /** applet.updatedAt right after the commit (Undo is only offered while it is still current). */
        val committedAt: Long?,
    )

    class EditException(message: String) : Exception(message)

    private const val MAX_TURNS = 10
    private const val MAX_PATCH_FAILURES = 2

    private val tools = listOf(
        toolSpec("get_html", "Returns the applet's current HTML (including every patch applied so far in this edit)."),
        toolSpec(
            "patch",
            "Applies exact find → replace edits to the applet HTML, in order. Each `find` must be copied verbatim from the " +
                "current HTML and occur exactly once (include surrounding text to make it unique). Nothing is saved until finish.",
        ) {
            objectArray("edits", "Edits, applied in order", required = true) {
                string("find", "Exact text to find (must occur exactly once)", required = true)
                string("replace", "Replacement text", required = true)
            }
            string("status", "What you are changing, present participle, max 6 words, shown to the user (e.g. \"Updating the chart colours\")")
        },
        toolSpec("set_theme", "Switches the applet's Film Kit theme (no HTML change).") {
            string("theme", "Theme", required = true, enum = AppletKit.themes)
        },
        toolSpec("finish", "Ends the edit. Saves all patches as one new version.") {
            string("summary", "What changed, past tense, max 8 words, sentence case, no full stop (e.g. \"Chart turns green when positive\")", required = true)
        },
    )

    private fun system(): String = """You edit ONE Film Kit applet inside Fitz's Applet Studio. The user is looking at a live preview and has asked for a change; there is no chat — do the change and finish.

How to work:
- Make the smallest correct change with `patch` (exact find → replace on the current HTML). Never rewrite the whole applet unless asked.
- The user may have picked elements in the preview. Each pick gives a CSS selector into the rendered page (`#f-root` holds your fragment), the tag, key attributes and an excerpt of the *rendered* outerHTML (components add their own inner markup at runtime; patch the source, not the rendered internals). Map them back to the source by tag, attributes and text.
- An image of the preview may be attached; when it has hand-drawn marks (arrows, boxes, text), they point at what to change.
- Keep the applet valid: manifest comment on line 1, one root `<f-stack>`, kit components, tokens instead of hard-coded colours where the kit offers them (`tone="ok|bad|…"`, `var(--f-ok)`, `var(--f-bad)`, `var(--f-accent)`).
- If a patch fails, call `get_html`, copy the exact text and try again.
- When done call `finish` with a short summary. If the request is a question ("Explain"), answer in the finish summary (≤ 2 sentences) without patching.

Component attribute reference (from the bundled film.js; attributes not listed here have no effect):
${kitReference()}
Chart colours: `f-chart colors="ok"` (comma list per series; token names c1…c6, ok, bad, warn, accent, dim, or #hex). A `source="stock:…"` chart colours itself by trend unless `colors` is set.

${AppletKit.AUTHORING_GUIDE}"""

    /**
     * Runs one edit. [onStatus] receives a short status line and a 0..1 progress estimate (any thread).
     * Throws [EditException] (or the provider's exception) on failure; nothing is committed then.
     */
    suspend fun run(req: Request, onStatus: (String, Float) -> Unit): Result {
        val applet = Graph.applets.get(req.appletId) ?: throw EditException("This applet was deleted.")
        val original = applet.html
        var working = original
        var theme: String? = null
        val target = Graph.llm.mainTarget()
        val client = Graph.llm.client(target.provider)
        val vision = Graph.llm.supportsVision(target.provider, target.model)

        onStatus("Reading the applet", 0.08f)
        val conv = ArrayList<LlmMessage>()
        val first = ArrayList<Block>()
        first += Block.Text(userPrompt(req, applet, vision && req.imageJpeg != null))
        if (vision && req.imageJpeg != null) first += Block.Image(Base64.encodeToString(req.imageJpeg, Base64.NO_WRAP), "image/jpeg")
        conv += LlmMessage(LlmRole.USER, first)

        var failures = 0
        var summary: String? = null
        var turn = 0
        while (turn < MAX_TURNS && summary == null) {
            turn++
            val last = turn == MAX_TURNS
            val specs = if (last) tools.filter { it.name == "finish" } else tools
            val resp = client.complete(LlmRequest(target.model, system(), conv.toList(), specs, target.thinking, maxTokens = 16000))
            conv += LlmMessage(LlmRole.ASSISTANT, resp.blocks.ifEmpty { listOf(Block.Text("(no output)")) })
            val uses = resp.toolUses
            if (uses.isEmpty()) {
                if (resp.stopReason == StopReason.REFUSAL) throw EditException("The model declined this change.")
                summary = resp.text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.take(140) ?: "Done"
                break
            }
            val results = ArrayList<Block>()
            for (u in uses) {
                when (u.name) {
                    "get_html" -> {
                        onStatus("Reading the applet", progress(turn))
                        results += Block.ToolResult(u.id, u.name, listOf(Block.Text(working)))
                    }
                    "patch" -> {
                        val edits = u.input.objList("edits").map { (it.str("find") ?: "") to (it["replace"]?.let { r -> (r as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: "") }
                        onStatus(u.input.str("status")?.take(60) ?: "Applying changes", progress(turn))
                        val r = runCatching { applyEdits(working, edits) }
                        r.onSuccess {
                            working = it
                            failures = 0
                            results += Block.ToolResult(u.id, u.name, listOf(Block.Text("Applied ${edits.size} edit(s). HTML is now ${working.length} chars.")))
                        }.onFailure {
                            failures++
                            if (failures > MAX_PATCH_FAILURES) throw EditException("Couldn't apply the change: ${it.message}")
                            onStatus("Retrying the change", progress(turn))
                            results += Block.ToolResult(
                                u.id, u.name,
                                listOf(Block.Text("${it.message}. No edits from this call were applied. Call get_html and copy the exact text.")),
                                isError = true,
                            )
                        }
                    }
                    "set_theme" -> {
                        val t = u.input.str("theme")?.lowercase()
                        if (t != null && t in AppletKit.themes) {
                            theme = t
                            onStatus("Switching to the ${t.replaceFirstChar(Char::titlecase)} theme", progress(turn))
                            results += Block.ToolResult(u.id, u.name, listOf(Block.Text("Theme set to $t.")))
                        } else results += Block.ToolResult(u.id, u.name, listOf(Block.Text("Unknown theme. Use one of ${AppletKit.themes}.")), isError = true)
                    }
                    "finish" -> {
                        summary = u.input.str("summary")?.trim()?.trimEnd('.')?.take(140) ?: "Updated"
                        results += Block.ToolResult(u.id, u.name, listOf(Block.Text("ok")))
                    }
                    else -> results += Block.ToolResult(u.id, u.name, listOf(Block.Text("Unknown tool ${u.name}")), isError = true)
                }
            }
            conv += LlmMessage(LlmRole.USER, results)
        }
        val note = summary ?: "Updated"

        onStatus("Saving", 0.95f)
        theme?.let { t -> Graph.applets.update(req.appletId) { it.copy(theme = t) } }
        if (working == original) {
            val a = Graph.applets.get(req.appletId)
            return Result(note, changed = theme != null, version = (a?.versions?.size ?: 0) + 1, undoIndex = null, committedAt = null)
        }
        val updated = try {
            AppletKit.update(req.appletId, html = working, note = note)
        } catch (e: IllegalArgumentException) {
            throw EditException(e.message ?: "The edited applet is invalid.")
        }
        onStatus("Done", 1f)
        return Result(note, changed = true, version = updated.versions.size + 1, undoIndex = updated.versions.lastIndex, committedAt = updated.updatedAt)
    }

    @Volatile private var kitRef: String? = null

    /** `f-name: attr, attr…` for every kit component, parsed once from the bundled film.js. */
    private fun kitReference(): String = kitRef ?: run {
        val js = runCatching { Graph.app.assets.open("film/film.js").bufferedReader().use { it.readText() } }.getOrDefault("")
        val re = Regex("""define\('(f-[a-z-]+)',\s*class[^{]*\{\s*(?:static get observedAttributes\(\)\s*\{\s*return\s*\[([^\]]*)])?""")
        re.findAll(js).joinToString("\n") { m ->
            val attrs = m.groupValues[2].split(',').map { it.trim().trim('\'', '"') }.filter { it.isNotEmpty() }
            "- ${m.groupValues[1]}" + if (attrs.isEmpty()) "" else ": " + attrs.joinToString(", ")
        }.also { kitRef = it }
    }

    private fun progress(turn: Int) = (0.12f + turn * 0.14f).coerceAtMost(0.9f)

    /** Same rules as [AppletKit.update]: each find non-empty and present exactly once; applied in order. */
    internal fun applyEdits(html: String, edits: List<Pair<String, String>>): String {
        if (edits.isEmpty()) throw IllegalArgumentException("No edits given")
        var h = html
        edits.forEachIndexed { i, (find, replace) ->
            if (find.isEmpty()) throw IllegalArgumentException("Edit ${i + 1}: find text is empty")
            val idx = h.indexOf(find)
            if (idx < 0) throw IllegalArgumentException("Edit ${i + 1}: find text not found: \"${find.take(120)}\"")
            if (h.indexOf(find, idx + 1) >= 0) throw IllegalArgumentException("Edit ${i + 1}: find text occurs more than once; include more surrounding text")
            h = h.replaceRange(idx, idx + find.length, replace)
        }
        if (h.isBlank()) throw IllegalArgumentException("The applet HTML would be empty")
        if (h.length > AppletKit.MAX_HTML_CHARS) throw IllegalArgumentException("The applet HTML would be too large (${h.length} chars)")
        return h
    }

    private fun userPrompt(req: Request, a: io.github.rulermaster1.fitz.data.Applet, image: Boolean): String = buildString {
        append("Applet: ").append(a.emoji).append(' ').append(a.name).append('\n')
        append("Theme: ").append(a.theme.ifBlank { "default (inherits)" }).append('\n')
        if (a.lastError != null || req.fixError != null) {
            append("\nLast runtime error:\n").append((req.fixError ?: a.lastError).orEmpty().take(2000)).append('\n')
        }
        val logs = AppletKit.recentLogs(a.id).takeLast(20)
        if (logs.isNotEmpty()) append("\nRecent console / Fitz.log lines (newest last):\n").append(logs.joinToString("\n")).append('\n')
        append("\nCurrent HTML:\n```html\n").append(a.html).append("\n```\n")
        if (req.picks.isNotEmpty()) {
            append("\nElements the user picked in the preview (numbers match badges in the image):\n")
            req.picks.forEach { p ->
                append("[").append(p.n).append("] <").append(p.tag).append(">  selector: ").append(p.selector).append('\n')
                if (p.label.isNotBlank()) append("    label: ").append(p.label).append('\n')
                if (p.attrs.isNotEmpty()) append("    attributes: ").append(p.attrs.entries.joinToString(", ") { "${it.key}=\"${it.value}\"" }).append('\n')
                if (p.text.isNotBlank()) append("    visible text: ").append(p.text.replace('\n', ' ').take(200)).append('\n')
                append("    rendered excerpt: ").append(p.html.take(600)).append('\n')
            }
        }
        if (image) append(if (req.annotated) "\nAttached: the preview with the user's hand-drawn marks.\n" else "\nAttached: the current preview.\n")
        append("\nRequest: ")
        append(
            req.instruction.ifBlank {
                if (req.fixError != null) "The applet crashed. Find the cause and fix it." else "Improve the picked elements."
            }
        )
        if (req.picks.isNotEmpty() && req.instruction.isNotBlank()) append(" (applies to the picked elements)")
        append('\n')
    }
}
