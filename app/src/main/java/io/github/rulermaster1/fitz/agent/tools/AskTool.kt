package io.github.rulermaster1.fitz.agent.tools

import io.github.rulermaster1.fitz.agent.CheckpointAnswer
import io.github.rulermaster1.fitz.agent.OptionImages
import io.github.rulermaster1.fitz.agent.PromptKind
import io.github.rulermaster1.fitz.agent.RunCtx
import io.github.rulermaster1.fitz.agent.Tool
import io.github.rulermaster1.fitz.agent.ToolContext
import io.github.rulermaster1.fitz.agent.ToolOutput
import io.github.rulermaster1.fitz.agent.UserPrompt
import io.github.rulermaster1.fitz.agent.double
import io.github.rulermaster1.fitz.agent.bool
import io.github.rulermaster1.fitz.agent.obj
import io.github.rulermaster1.fitz.agent.objList
import io.github.rulermaster1.fitz.agent.str
import io.github.rulermaster1.fitz.agent.strList
import io.github.rulermaster1.fitz.agent.toolSpec
import io.github.rulermaster1.fitz.data.AskCard
import io.github.rulermaster1.fitz.data.AskFact
import io.github.rulermaster1.fitz.data.AskOption
import io.github.rulermaster1.fitz.data.AskQuestion
import io.github.rulermaster1.fitz.data.Checkpoint
import io.github.rulermaster1.fitz.data.CheckpointRecord
import io.github.rulermaster1.fitz.data.QuestionType
import io.github.rulermaster1.fitz.data.RunOutcome
import io.github.rulermaster1.fitz.data.newId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * `ask` — a checkpoint: the run pauses where it is (the phone stays on the page the agent reached) and the user sees
 * an optional item card, 1–5 typed questions and 1–3 action buttons. The answer comes back as compact JSON.
 */
internal class AskTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec(
        "ask",
        "Pause at a checkpoint and ask the user — interactive, several questions at once. Use it to show a candidate you found " +
            "(card with price/facts and a cropped image of it) before committing, to let the user pick variants (colour, size, qty), or to " +
            "gather several related answers in one go. Single-choice options render as big buttons; with ONE single-choice question a " +
            "tap answers immediately (action = first action). For visual choices give each option an image (element crop or https URL) " +
            "so the user picks by sight. Otherwise use it to " +
            "batch questions. The phone stays where you left it. Returns JSON " +
            "{action:\"Continue\", answers:{id:value,…}, note?} — action is the button they pressed, or \"reply\" with a typed note. " +
            "If they press a Stop-like action the run ends by itself. Never use it for credentials or payment entry (hand_to_user).",
    ) {
        string("title", "Short headline, ≤ 8 words, e.g. 'Found it in red — 500 Rs'.", required = true)
        string("message", "Optional markdown body (1–3 short lines).")
        obj("card", "Optional found item.") {
            string("title", "Item name.", required = true)
            string("subtitle", "Seller, variant, rating…")
            string("price", "Price as shown, e.g. 'Rs 500'.")
            objectArray("facts", "Key facts (≤ 6).") { string("key", "Label.", required = true); string("value", "Value.", required = true) }
            string("image", "\"screen\" for the current screen, or the index of an element from the last screen read (e.g. \"14\") to crop its picture.")
        }
        objectArray("questions", "0–5 questions shown together (a pager when more than 2).") {
            string("id", "Answer key, e.g. 'color'.", required = true)
            string("type", "Control type.", required = true, enum = listOf("single", "multi", "text", "number", "yes_no", "rating", "slider", "date", "time", "color"))
            string("label", "Question, ≤ 8 words.", required = true)
            objectArray("options", "Choices for single / multi / color (≤ 8).") {
                string("label", "Shown text.", required = true); string("sublabel", "Small second line (price, stock).")
                string("value", "Returned value (default = label)."); string("color_hex", "#RRGGBB swatch for colour options.")
                string("image", "Thumbnail for visual choices (colours, products, photos): \"element:<index>\" crops that element from a fresh " +
                    "screenshot of the current screen (e.g. a colour swatch or product tile), \"screen:<left>,<top>,<right>,<bottom>\" crops that " +
                    "screen-pixel rect, or an https:// image URL. Options with images render as a picture grid.")
            }
            string("placeholder", "Hint for text fields.")
            string("default", "Preselected value (multi: comma-separated; yes_no: true/false; date YYYY-MM-DD; time HH:mm).")
            number("min", "number / slider / rating minimum."); number("max", "number / slider maximum; rating stars (default 5).")
            number("step", "number / slider step.")
            boolean("required", "Must be answered before the primary action (default true).")
        }
        stringArray("actions", "1–3 bottom buttons, primary first, e.g. [\"Continue\",\"Keep looking\",\"Stop\"]. Default [\"Continue\",\"Stop\"].")
    }

    override fun describe(args: JsonObject) = "Asking you"

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val title = args.str("title") ?: return ToolOutput.error("title required")
        val questions = OptionImages(rc).resolve(args.objList("questions").take(5).mapIndexedNotNull { i, q -> parseQuestion(q, i) })
        val actions = args.strList("actions").map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(3).ifEmpty { listOf("Continue", "Stop") }
        val pkg = rc.service?.foregroundPackage?.value?.takeIf { it != rc.service?.packageName }
        val card = args.obj("card")?.let { c -> parseCard(c) }
        val cp = Checkpoint(title = title.take(120), message = args.str("message").orEmpty(), card = card, questions = questions, actions = actions, appPackage = pkg)
        val prompt = UserPrompt(
            id = newId(), kind = PromptKind.CHECKPOINT, message = cp.title,
            options = questions.firstOrNull { it.type == QuestionType.SINGLE }?.options?.map { it.label } ?: actions,
            preview = cp.card?.let { listOfNotNull(it.title, it.price).joinToString(" · ") },
            appPackage = pkg, timeoutSec = 900, checkpoint = cp, confirmLabel = actions.first(), declineLabel = actions.getOrElse(1) { "Not now" },
        )
        val raw = ctx.ask(prompt)
        val parsed = CheckpointAnswer.parse(raw)
        if (parsed == null) {
            rc.engine.recordCheckpoint(rc.run, CheckpointRecord(cp))
            return ToolOutput("The user closed the checkpoint without answering. Do not commit to anything; finish briefly, or ask again only if it is essential.")
        }
        val shown = CheckpointAnswer.displayAnswers(cp, parsed.answers)
        rc.engine.recordCheckpoint(rc.run, CheckpointRecord(cp, parsed.action, shown, parsed.note))
        if (CheckpointAnswer.isStop(parsed.action)) {
            rc.run.finalAnswer = "Stopped"
            rc.run.outcome = RunOutcome.QUIET
            return ToolOutput("The user chose “${parsed.action}”. The run ends here; leave the screen as it is.", endRun = true)
        }
        val json = CheckpointAnswer.encode(parsed.action ?: CheckpointAnswer.REPLY, parsed.answers, parsed.note)
        val lead = if (parsed.action == CheckpointAnswer.REPLY) "The user typed a reply instead of choosing an action — follow it." else "The user answered the checkpoint."
        return ToolOutput("$lead\n$json")
    }

    private fun parseQuestion(q: JsonObject, i: Int): AskQuestion? {
        val label = q.str("label") ?: return null
        val type = q.str("type")?.lowercase()?.replace('-', '_')?.let { t ->
            when (t) {
                "single", "choice", "select", "radio" -> QuestionType.SINGLE
                "multi", "multiple", "checkbox", "checkboxes" -> QuestionType.MULTI
                "text", "string", "free_text" -> QuestionType.TEXT
                "number", "int", "integer", "quantity", "stepper" -> QuestionType.NUMBER
                "yes_no", "yesno", "boolean", "bool", "toggle" -> QuestionType.YES_NO
                "rating", "stars" -> QuestionType.RATING
                "slider", "range" -> QuestionType.SLIDER
                "date" -> QuestionType.DATE
                "time" -> QuestionType.TIME
                "color", "colour" -> QuestionType.COLOR
                else -> null
            }
        } ?: if (q.objList("options").isNotEmpty() || q.strList("options").isNotEmpty()) QuestionType.SINGLE else QuestionType.TEXT
        val options = q.objList("options").mapNotNull { o ->
            val l = o.str("label") ?: o.str("value") ?: return@mapNotNull null
            AskOption(l.take(60), o.str("sublabel")?.take(60), o.str("value"), (o.str("color_hex") ?: o.str("colorHex") ?: o.str("color"))?.takeIf { it.startsWith("#") }, o.str("image")?.trim()?.takeIf { it.isNotEmpty() })
        }.ifEmpty { q.strList("options").map { AskOption(it.take(60)) } }.take(if (type == QuestionType.COLOR) 12 else 8)
        val default = when (val d = q["default"]) {
            is JsonArray -> d.joinToString(",") { (it as? JsonPrimitive)?.content ?: "" }
            is JsonPrimitive -> d.content.takeIf { it.isNotBlank() && it != "null" }
            else -> null
        }
        return AskQuestion(
            id = q.str("id")?.take(40) ?: "q${i + 1}", type = type, label = label.take(120), options = options,
            placeholder = q.str("placeholder"), default = default, min = q.double("min"), max = q.double("max"), step = q.double("step"),
            required = q.bool("required") ?: (type != QuestionType.TEXT && type != QuestionType.MULTI),
        )
    }

    private suspend fun parseCard(c: JsonObject): AskCard? {
        val t = c.str("title") ?: return null
        val facts = c.objList("facts").mapNotNull { f -> f.str("key")?.let { k -> AskFact(k.take(30), f.str("value")?.take(80) ?: "") } }
            .ifEmpty { (c["facts"] as? JsonObject)?.entries?.map { (k, v) -> AskFact(k.take(30), ((v as? JsonPrimitive)?.content ?: v.toString()).take(80)) }.orEmpty() }
            .take(6)
        val image = c.str("image")?.trim()
        var path: String? = null
        // Only while driving the phone: in chat mode the screen shows our own panel.
        val phone = rc.run.ui.mode == io.github.rulermaster1.fitz.agent.UiMode.PHONE || rc.run.ui.mode == io.github.rulermaster1.fitz.agent.UiMode.TRAY
        if (image != null && phone && rc.screenAvailable && !rc.run.background) {
            val idx = image.removePrefix("element:").removePrefix("#").removePrefix("[").removeSuffix("]").trim().toIntOrNull()
            val el = idx?.let { i -> rc.lastScreen?.element(i) ?: rc.lastScreen?.elements?.firstOrNull { it.index == i } }
            val bounds = el?.bounds
            // Unknown element index → the whole screen rather than no picture.
            path = runCatching { rc.cropToFile(bounds, "checkpoint_" + newId(), windowId = el?.windowId) }.getOrNull()
        }
        return AskCard(t.take(120), c.str("subtitle")?.take(120), c.str("price")?.take(40), facts, path)
    }
}
