package io.github.rulermaster1.fitz.agent.tools

import android.graphics.Rect
import io.github.rulermaster1.fitz.agent.Effects
import io.github.rulermaster1.fitz.agent.RiskLevel
import io.github.rulermaster1.fitz.agent.RiskWords
import io.github.rulermaster1.fitz.agent.RunCtx
import io.github.rulermaster1.fitz.agent.Tool
import io.github.rulermaster1.fitz.agent.ToolContext
import io.github.rulermaster1.fitz.agent.ToolOutput
import io.github.rulermaster1.fitz.agent.TouchKind
import io.github.rulermaster1.fitz.agent.TouchMark
import io.github.rulermaster1.fitz.agent.bool
import io.github.rulermaster1.fitz.agent.double
import io.github.rulermaster1.fitz.agent.int
import io.github.rulermaster1.fitz.agent.str
import io.github.rulermaster1.fitz.agent.toolSpec
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.device.GlobalKey
import io.github.rulermaster1.fitz.device.PhoneActions
import io.github.rulermaster1.fitz.device.ScreenElement
import io.github.rulermaster1.fitz.llm.ToolSpec
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject

/** What a CONFIRM card shows for a risky call (engine builds the prompt from it). */
data class ConfirmInfo(
    val verb: String?,
    /** One sentence naming the consequence ("Send in Messages?"). */
    val message: String,
    val preview: String?,
    val confirmLabel: String,
    /** The call can take "edit:<text>" (replaces the text it would send). */
    val editable: Boolean = false,
    val appPackage: String? = null,
)

/** Tools that know what a CONFIRM for them should say and can apply an edit. */
interface Confirmable {
    fun confirmInfo(args: JsonObject, risk: RiskLevel): ConfirmInfo
    /** Returns args to use after the user edited the text, or null when the edit was applied directly. */
    suspend fun applyEdit(args: JsonObject, newText: String): JsonObject? = null
}

/** Tools that change the screen (vs. observe). Used for Ask first's "first action in this app". */
interface Acting

internal fun shortLabel(label: String?, words: Int = 3): String {
    val l = label?.trim().orEmpty()
    if (l.isEmpty()) return ""
    val parts = l.split(' ').filter { it.isNotBlank() }
    return parts.take(words).joinToString(" ").take(28) + if (parts.size > words) "…" else ""
}

internal fun appName(pkg: String?): String =
    pkg?.let { io.github.rulermaster1.fitz.device.FitzAccessibilityService.instance?.appLabel(it) ?: it.substringAfterLast('.') } ?: "this app"

internal abstract class ScreenTool(protected val rc: RunCtx) : Tool {
    override val needsScreen: Boolean get() = true
    override val backgroundSafe: Boolean get() = false

    protected fun element(args: JsonObject): ScreenElement? = args.int("index")?.let { rc.lastScreen?.element(it) }

    /** Element at a point (deepest/smallest containing it) for coordinate taps. */
    protected fun elementAt(x: Int, y: Int): ScreenElement? =
        rc.lastScreen?.elements?.filter { it.bounds.contains(x, y) }?.minByOrNull { it.bounds.width() * it.bounds.height() }

    /** The element an index / x,y call targets. */
    protected fun target(args: JsonObject): ScreenElement? {
        element(args)?.let { return it }
        val x = args.int("x"); val y = args.int("y")
        return if (x != null && y != null) elementAt(x, y) else null
    }

    /** Keyword safety net over the target's text, description and view id, combined with the declared `effect`. */
    protected fun verdict(args: JsonObject, el: ScreenElement? = target(args)): RiskWords.Verdict {
        val net = el?.let { RiskWords.classifyElement(it.label, it.text, it.description, it.viewId, pkg()) } ?: RiskWords.Verdict(RiskLevel.SAFE, null)
        return RiskWords.combine(args.str("effect"), net)
    }

    /** “Send” · Send message · id send_button — what the user should see on a CONFIRM. */
    protected fun elementQuote(el: ScreenElement?): String? {
        el ?: return null
        val parts = LinkedHashSet<String>()
        listOfNotNull(el.text, el.label, el.description).map { it.trim().take(120) }.filter { it.isNotEmpty() }.forEach { parts += it }
        val bits = parts.mapIndexed { i, t -> if (i == 0) "“$t”" else t }.toMutableList()
        RiskWords.humanizeId(el.viewId)?.takeIf { bits.isEmpty() }?.let { bits += "id ${el.viewId!!.substringAfterLast('/')}" }
        return bits.joinToString(" · ").ifEmpty { null }
    }

    /** CONFIRM card for gesture tools (tap / long_press). */
    protected fun gestureConfirm(args: JsonObject, risk: RiskLevel, gesture: String): ConfirmInfo {
        val el = target(args)
        val label = targetLabel(args)
        val v = verdict(args, el)
        val app = appName(pkg())
        val fields = rc.lastScreen?.fieldTexts.orEmpty()
        val preview = buildString {
            args.str("why")?.let { append(it.replaceFirstChar { c -> c.uppercase() }) }
            elementQuote(el)?.let { if (isNotEmpty()) append('\n'); append("$gesture: ").append(it) }
            if (fields.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append(fields.take(3).joinToString("\n") { "“${it.take(300)}”" })
            }
            if (isEmpty() && !label.isNullOrBlank()) append("$gesture “$label”")
        }.ifEmpty { null }
        val verbWord = RiskWords.capitalVerb(v.verb ?: label?.let { shortLabel(it, 2) })
        // Name the real control the agent is about to press; only use the risk verb as the button text when the
        // control itself says it (otherwise "Use without an account" would read as "Sign in in Chrome?").
        val shown = label?.let { shortLabel(it, 5) }?.takeIf { it.isNotBlank() }
        val labelSaysVerb = shown != null && v.verb != null && shown.contains(v.verb, ignoreCase = true)
        val message = when {
            shown == null -> "$verbWord in $app?"
            labelSaysVerb -> "$shown in $app?"
            else -> "$gesture “$shown” in $app?"
        }
        val why = v.verb?.takeIf { !labelSaysVerb }?.let { "Fitz asks because this may $it." }
        return ConfirmInfo(
            verb = v.verb,
            message = message,
            preview = listOfNotNull(preview, why).joinToString("\n").ifEmpty { null },
            confirmLabel = if (shown == null || labelSaysVerb) verbWord else "Continue",
            editable = fields.size == 1 && risk != RiskLevel.PAYMENT,
            appPackage = pkg(),
        )
    }

    protected fun targetLabel(args: JsonObject): String? {
        element(args)?.let { return it.label.ifEmpty { it.viewId?.substringAfterLast('/') } }
        val x = args.int("x"); val y = args.int("y")
        if (x != null && y != null) return elementAt(x, y)?.label
        return null
    }

    protected fun pkg(): String? = rc.lastScreen?.packageName ?: rc.service?.foregroundPackage?.value

    /**
     * Coordinate gestures are allowed only after a recent look at the screen (a screenshot within 2 steps) or when the
     * point is an element's centre from the list — never guessed positions.
     */
    protected fun coordGate(args: JsonObject): ToolOutput? {
        if (args.int("index") != null) return null
        val x = args.int("x") ?: return null
        val y = args.int("y") ?: return null
        if (rc.run.modelVision && rc.recentlySawScreen) return null
        val fromList = rc.lastScreen?.elements?.any { kotlin.math.abs(it.centerX - x) <= 12 && kotlin.math.abs(it.centerY - y) <= 12 } == true
        if (fromList) return null
        return ToolOutput.error(
            if (rc.run.modelVision) "Not tapped: coordinates need a recent look at the screen. Call screenshot first (its numbered tags match element indices), then tap by index — or by coordinates you can see in it. Do not guess positions."
            else "Not tapped: ($x,$y) is not an element from the list and this model can't see screenshots. Tap by index from get_screen instead of guessing positions.",
        )
    }

    /** Tapping a control without a readable label: ask the next observation to include a screenshot to verify. */
    protected fun flagUnlabeled(el: ScreenElement?) {
        if (el != null && el.label.isBlank() && rc.run.modelVision && !rc.recentlySawScreen) {
            rc.run.pendingHitch = "That control had no label — here is a screenshot (numbered tags = element indices); check it did what you expected."
        }
    }

    protected fun missingIndex(args: JsonObject): ToolOutput? {
        val i = args.int("index") ?: return null
        if (rc.lastScreen?.element(i) == null) {
            return ToolOutput.error("No element [$i] on the last screen read. Call get_screen and use a current index.")
        }
        return null
    }
}

private val SEARCHY = listOf(
    "search", "find", "url", "address", "query", "where to", "look up", "buscar", "busca", "rechercher", "recherche", "suchen", "suche",
    "pesquisar", "cerca", "zoeken", "поиск", "найти", "пошук", "szukaj", "wyszukaj", "بحث", "खोजें", "খুঁজুন", "cari ", "tìm",
    "ค้นหา", "検索", "검색", "搜索", "搜尋", "網址", "网址",
)
private val MESSAGEY = listOf(
    "message", "reply", "comment", "chat", "write", "post", "tweet", "text", "mensaje", "responder", "comentario", "escribe",
    "écrire", "répondre", "commentaire", "nachricht", "antworten", "kommentar", "schreiben", "mensagem", "comentário", "messaggio",
    "rispondi", "commento", "scrivi", "bericht", "reactie", "сообщение", "ответ", "комментарий", "написать", "повідомлення", "коментар",
    "wiadomość", "odpowiedz", "komentarz", "mesaj", "yorum", "yanıt", "رسالة", "تعليق", "اكتب", "संदेश", "टिप्पणी", "बार्ता",
    "বার্তা", "মন্তব্য", "pesan", "komentar", "balas", "tin nhắn", "bình luận", "ข้อความ", "ความคิดเห็น", "メッセージ", "コメント", "返信",
    "메시지", "댓글", "답장", "消息", "评论", "回复", "訊息", "留言", "回覆", "說點什麼", "说点什么",
)

/** Submitting a focused field: search boxes are CAUTION, message/comment composers IRREVERSIBLE (send). */
internal fun submitNet(f: ScreenElement?): RiskWords.Verdict {
    val hint = listOfNotNull(f?.label, f?.description, RiskWords.humanizeId(f?.viewId)).joinToString(" ").lowercase()
    if (SEARCHY.any { hint.contains(it) }) return RiskWords.Verdict(RiskLevel.CAUTION, "search")
    if (MESSAGEY.any { hint.contains(it) }) return RiskWords.Verdict(RiskLevel.IRREVERSIBLE, "send")
    return RiskWords.Verdict(RiskLevel.CAUTION, "type")
}

internal class GetScreenTool(rc: RunCtx) : ScreenTool(rc) {
    override val spec = toolSpec(
        "get_screen",
        "Read the current screen as a numbered list of elements: `[index] Class \"label\" flags (x,y)`. Flags: clickable, editable, scrollable more-below/more-above, checked, focused, disabled. Password fields are redacted. Fitz's own windows are never included. Use the index with tap/type_text/scroll.",
    )
    override fun describe(args: JsonObject) = "Reading the screen"
    override suspend fun run(args: JsonObject, ctx: ToolContext) = rc.observe()
}

internal class ScreenshotTool(rc: RunCtx) : ScreenTool(rc) {
    override val spec = toolSpec(
        "screenshot",
        "Take a screenshot of the app on screen (plus the element list). Actionable elements carry numbered tags matching their list indices, so you can act by index from the picture. Use when the element list is thin, ambiguous or wrong: games, canvases, keypads of unlabeled buttons, maps, images, charts — or to verify visually. Required before tapping raw coordinates.",
    )
    override fun describe(args: JsonObject) = "Looking at the screen"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        if (!rc.run.modelVision) return rc.observe("Screenshots are unavailable (this model has no vision); here is the element list.")
        return rc.observe(shot = true)
    }
}

internal class TapTool(rc: RunCtx) : ScreenTool(rc), Acting, Confirmable {
    override val spec = toolSpec(
        "tap",
        "Tap an element by index (preferred) or at x,y screen pixels. long=true for a long press is a separate tool (long_press). double=true double-taps. Returns the screen after the tap settles.",
    ) {
        integer("index", "Element index from the latest screen read.")
        integer("x", "X in screen pixels (only when no index fits).")
        integer("y", "Y in screen pixels.")
        boolean("double", "Double-tap instead of a single tap.")
        string("effect", Effects.DESCRIPTION, required = true, enum = Effects.ALL)
        string("why", "What this tap does, in a few words (e.g. 'send the message to Maya'). Shown to the user if confirmation is needed.")
    }

    override fun riskFor(args: JsonObject): RiskLevel = verdict(args).risk

    override fun describe(args: JsonObject): String {
        val l = shortLabel(targetLabel(args))
        val verb = if (args.bool("double") == true) "Double-tapping" else "Tapping"
        return if (l.isNotEmpty()) "$verb $l" else "$verb the screen"
    }

    override fun confirmInfo(args: JsonObject, risk: RiskLevel): ConfirmInfo = gestureConfirm(args, risk, "Tap")

    override suspend fun applyEdit(args: JsonObject, newText: String): JsonObject? {
        val field = rc.lastScreen?.elements?.firstOrNull { it.editable && !it.password && !it.showingHint && it.label.isNotBlank() }
        val d = rc.device
        if (field != null && d != null) d.typeText(field, newText, append = false, submit = false)
        return null
    }

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        missingIndex(args)?.let { return it }
        coordGate(args)?.let { return it }
        val d = rc.device ?: return ToolOutput.error("Accessibility service is off.")
        val el = element(args)
        flagUnlabeled(el)
        val double = args.bool("double") == true
        val x = el?.centerX ?: args.int("x") ?: return ToolOutput.error("Give an index or x and y.")
        val y = el?.centerY ?: args.int("y") ?: return ToolOutput.error("Give an index or x and y.")
        rc.beforeGesture(el?.bounds ?: Rect(x - 40, y - 40, x + 40, y + 40))
        val mark = TouchMark(x.toFloat(), y.toFloat(), TouchKind.TAP)
        rc.touch(mark)
        val ok = if (el != null) d.tapElement(el, double = double) else if (double) d.doubleTap(x, y) else d.tap(x, y)
        if (!ok) return ToolOutput.error("The tap was not delivered (blocked or cancelled). Try again or use another element.")
        val what = el?.let { "Tapped [${it.index}] “${it.label}”." } ?: "Tapped ($x,$y)."
        return rc.afterAction(what).copy(touch = mark)
    }
}

internal class LongPressTool(rc: RunCtx) : ScreenTool(rc), Acting, Confirmable {
    override val spec = toolSpec("long_press", "Long-press an element by index (or x,y) to open context menus or start selection.") {
        integer("index", "Element index."); integer("x", "X pixels."); integer("y", "Y pixels.")
        integer("duration_ms", "Hold time, default 650.")
        string("effect", Effects.DESCRIPTION, required = true, enum = Effects.ALL)
        string("why", "What this long press does, in a few words.")
    }
    // Usually opens a menu; the declared effect (hold-to-send, hold-to-pay) and the keyword net raise it.
    override fun riskFor(args: JsonObject) = verdict(args).risk
    override fun confirmInfo(args: JsonObject, risk: RiskLevel): ConfirmInfo =
        gestureConfirm(args, risk, "Long-press").let { ci -> ci.copy(verb = Effects.verb(args.str("effect")) ?: ci.verb, editable = false) }
    override fun describe(args: JsonObject) = shortLabel(targetLabel(args)).let { if (it.isEmpty()) "Long-pressing" else "Long-pressing $it" }
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        missingIndex(args)?.let { return it }
        coordGate(args)?.let { return it }
        val d = rc.device ?: return ToolOutput.error("Accessibility service is off.")
        val el = element(args)
        val x = el?.centerX ?: args.int("x") ?: return ToolOutput.error("Give an index or x and y.")
        val y = el?.centerY ?: args.int("y") ?: return ToolOutput.error("Give an index or x and y.")
        rc.beforeGesture(el?.bounds ?: Rect(x - 40, y - 40, x + 40, y + 40))
        val mark = TouchMark(x.toFloat(), y.toFloat(), TouchKind.LONG_PRESS)
        rc.touch(mark)
        val ok = if (el != null) d.tapElement(el, long = true) else d.longPress(x, y, (args.int("duration_ms") ?: 650).toLong())
        if (!ok) return ToolOutput.error("The long press was not delivered.")
        return rc.afterAction("Long-pressed ${el?.let { "[${it.index}]" } ?: "($x,$y)"}.").copy(touch = mark)
    }
}

internal class TypeTextTool(rc: RunCtx) : ScreenTool(rc), Acting, Confirmable {
    override val spec = toolSpec(
        "type_text",
        "Type text into a field. Pass the field's index (it gets focused first); without index the focused field is used. Replaces the field's text unless append=true. submit=true presses the keyboard action (search / send / go) afterwards. Never use for passwords, card numbers or codes.",
    ) {
        string("text", "The text to enter.", required = true)
        integer("index", "Index of the editable field.")
        boolean("append", "Keep existing text and add to it.")
        boolean("submit", "Press the keyboard's action key afterwards (search/send/enter).")
        string("effect", "Required when submit=true (otherwise usually 'edit'). " + Effects.DESCRIPTION, enum = Effects.ALL)
    }

    private fun field(args: JsonObject): ScreenElement? = element(args) ?: rc.lastScreen?.elements?.firstOrNull { it.editable && it.focused }

    override fun riskFor(args: JsonObject): RiskLevel = verdictFor(args).risk

    private fun verdictFor(args: JsonObject): RiskWords.Verdict {
        val f = field(args)
        if (f?.password == true) return RiskWords.Verdict(RiskLevel.PAYMENT, "type")
        val text = args.str("text").orEmpty()
        if (CARD.containsMatchIn(text.replace(" ", ""))) return RiskWords.Verdict(RiskLevel.PAYMENT, "type")
        // Declared effect only counts when it describes the typing (+ submit), never below CAUTION.
        val declared = RiskWords.combine(args.str("effect"), RiskWords.Verdict(RiskLevel.CAUTION, "type"))
        val net = if (args.bool("submit") == true) submitNet(f) else RiskWords.Verdict(RiskLevel.CAUTION, "type")
        return if (net.risk > declared.risk) net else declared
    }

    override fun describe(args: JsonObject): String {
        val t = args.str("text").orEmpty()
        return if (t.length <= 18) "Typing “$t”" else "Typing “${t.take(16)}…”"
    }

    override fun confirmInfo(args: JsonObject, risk: RiskLevel): ConfirmInfo {
        val app = appName(pkg())
        val v = verdictFor(args)
        val verb = v.verb?.takeIf { risk >= RiskLevel.IRREVERSIBLE } ?: "type"
        val word = RiskWords.capitalVerb(verb)
        val f = field(args)
        val where = f?.let { (it.description ?: it.label.takeIf { _ -> it.showingHint })?.trim()?.takeIf { s -> s.isNotEmpty() } }
        return ConfirmInfo(
            verb = verb,
            message = "$word in $app?",
            preview = "“${args.str("text").orEmpty().take(500)}”" + (where?.let { "\nField: $it" } ?: ""),
            confirmLabel = word,
            editable = risk != RiskLevel.PAYMENT,
            appPackage = pkg(),
        )
    }

    override suspend fun applyEdit(args: JsonObject, newText: String): JsonObject =
        JsonObject(args + ("text" to kotlinx.serialization.json.JsonPrimitive(newText)))

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        missingIndex(args)?.let { return it }
        val d = rc.device ?: return ToolOutput.error("Accessibility service is off.")
        val text = args.str("text") ?: return ToolOutput.error("text is required.")
        val el = element(args)
        el?.let { rc.beforeGesture(it.bounds); rc.touch(TouchMark(it.centerX.toFloat(), it.centerY.toFloat(), TouchKind.TAP)) }
            ?: rc.guard()
        val err = d.typeText(el, text, append = args.bool("append") == true, submit = args.bool("submit") == true)
        if (err != null && !err.startsWith("Text entered")) return ToolOutput.error(err)
        val summary = (err ?: "Typed “${text.take(60)}”${if (args.bool("submit") == true) " and submitted" else ""}.")
        return rc.afterAction(summary)
    }

    companion object {
        private val CARD = Regex("\\b\\d{13,19}\\b")
    }
}

internal class SwipeTool(rc: RunCtx) : ScreenTool(rc), Acting {
    override val spec = toolSpec(
        "swipe",
        "Swipe from (x1,y1) to (x2,y2) in screen pixels. For scrolling lists prefer `scroll`. Strokes are kept off the system gesture edges.",
    ) {
        integer("x1", "Start X", required = true); integer("y1", "Start Y", required = true)
        integer("x2", "End X", required = true); integer("y2", "End Y", required = true)
        integer("duration_ms", "Duration, default 300 (longer = slower drag).")
    }
    override fun describe(args: JsonObject) = "Swiping"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val d = rc.device ?: return ToolOutput.error("Accessibility service is off.")
        val x1 = args.int("x1") ?: return ToolOutput.error("x1 required"); val y1 = args.int("y1") ?: return ToolOutput.error("y1 required")
        val x2 = args.int("x2") ?: return ToolOutput.error("x2 required"); val y2 = args.int("y2") ?: return ToolOutput.error("y2 required")
        rc.beforeGesture(Rect(minOf(x1, x2) - 30, minOf(y1, y2) - 30, maxOf(x1, x2) + 30, maxOf(y1, y2) + 30))
        val (ok, s) = d.swipe(x1, y1, x2, y2, (args.int("duration_ms") ?: 300).toLong())
        val mark = TouchMark(s.x1.toFloat(), s.y1.toFloat(), TouchKind.SWIPE, endX = s.x2.toFloat(), endY = s.y2.toFloat())
        rc.touch(mark)
        if (!ok) return ToolOutput.error("The swipe was not delivered.")
        return rc.afterAction("Swiped (${s.x1},${s.y1})→(${s.x2},${s.y2}).").copy(touch = mark)
    }
}

internal class ScrollTool(rc: RunCtx) : ScreenTool(rc) {
    override val spec = toolSpec(
        "scroll",
        "Scroll a list to reveal more content. direction 'down' shows what is below, 'up' what is above, 'right'/'left' for carousels. Pass the scrollable element's index; without it the largest list scrolls.",
    ) {
        string("direction", "Which content to reveal.", required = true, enum = listOf("down", "up", "left", "right"))
        integer("index", "Index of the scrollable element.")
        integer("times", "Repeat 1–5 times (default 1).")
    }
    override fun describe(args: JsonObject) = "Scrolling ${args.str("direction") ?: "down"}"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        missingIndex(args)?.let { return it }
        val d = rc.device ?: return ToolOutput.error("Accessibility service is off.")
        val dir = args.str("direction") ?: "down"
        val el = element(args)
        val times = (args.int("times") ?: 1).coerceIn(1, 5)
        val area = el?.bounds ?: rc.lastScreen?.elements?.filter { it.scrollable }?.maxByOrNull { it.bounds.width() * it.bounds.height() }?.bounds
            ?: Rect(0, 0, 1, 1)
        var ok = false
        repeat(times) { i ->
            rc.beforeGesture(area)
            ok = d.scroll(el, dir, rc.lastScreen) || ok
            if (i < times - 1) d.settle(afterAction = true)
        }
        if (!ok) return ToolOutput.error("Nothing scrolled (end of list, or not scrollable).")
        return rc.afterAction("Scrolled $dir${if (times > 1) " ×$times" else ""}.")
    }
}

internal class PressKeyTool(rc: RunCtx) : ScreenTool(rc), Acting, Confirmable {
    override val spec = toolSpec("press_key", "Press a system key: back, home, recents, enter (keyboard action on the focused field), notifications (pull down the shade), quick_settings.") {
        string("key", "The key.", required = true, enum = listOf("back", "home", "recents", "enter", "notifications", "quick_settings"))
        string("effect", "Required for key=enter. " + Effects.DESCRIPTION, enum = Effects.ALL)
    }
    private fun focused() = rc.lastScreen?.elements?.firstOrNull { it.editable && it.focused }
    private fun enterVerdict(args: JsonObject): RiskWords.Verdict {
        val declared = RiskWords.combine(args.str("effect"), RiskWords.Verdict(RiskLevel.CAUTION, null))
        val net = submitNet(focused())
        return if (net.risk > declared.risk) net else declared
    }
    override fun riskFor(args: JsonObject) = if (args.str("key") == "enter") enterVerdict(args).risk else RiskLevel.SAFE
    override fun confirmInfo(args: JsonObject, risk: RiskLevel): ConfirmInfo {
        val v = enterVerdict(args)
        val word = RiskWords.capitalVerb(v.verb ?: "submit")
        val f = focused()
        val preview = listOfNotNull(f?.takeIf { !it.showingHint && !it.password }?.label?.let { "“${it.take(500)}”" }, elementQuote(f)?.let { "Field: $it" })
            .distinct().joinToString("\n").ifEmpty { null }
        return ConfirmInfo(verb = v.verb, message = "$word in ${appName(pkg())}?", preview = preview, confirmLabel = word, appPackage = pkg())
    }
    override fun describe(args: JsonObject) = when (args.str("key")) {
        "back" -> "Going back"; "home" -> "Going home"; "recents" -> "Opening recent apps"
        "enter" -> "Pressing enter"; "notifications" -> "Opening notifications"; else -> "Opening quick settings"
    }
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val d = rc.device ?: return ToolOutput.error("Accessibility service is off.")
        val key = args.str("key") ?: return ToolOutput.error("key required")
        // Home leaves the current app: allowed even in a Hands-off app. The rest act inside it.
        if (key != "home") rc.guard()
        val ok = when (key) {
            "back" -> d.global(GlobalKey.BACK)
            "home" -> d.global(GlobalKey.HOME)
            "recents" -> d.global(GlobalKey.RECENTS)
            "notifications" -> d.global(GlobalKey.NOTIFICATIONS)
            "quick_settings" -> d.global(GlobalKey.QUICK_SETTINGS)
            "enter" -> d.imeEnter()
            else -> return ToolOutput.error("Unknown key $key")
        }
        if (!ok) return ToolOutput.error("Key $key was not delivered${if (key == "enter") " (no focused field accepts it; tap the send/search button)" else ""}.")
        return rc.afterAction("Pressed $key.")
    }
}

internal class OpenAppTool(rc: RunCtx) : ScreenTool(rc), Acting {
    override val spec = toolSpec("open_app", "Open an installed app by name (fuzzy match on the launcher label, e.g. 'gmail', 'whatsapp') or package name. Returns its first screen. fresh=true is not supported; navigate back to the start if needed.") {
        string("name", "App name or package.", required = true)
    }
    override fun describe(args: JsonObject) = "Opening ${shortLabel(args.str("name"), 3).ifEmpty { "an app" }}"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        if (!rc.screenAvailable) return ToolOutput.error(rc.engine.screenUnavailableReason(rc.run))
        val name = args.str("name") ?: return ToolOutput.error("name required")
        val app = Graph.app
        val m = PhoneActions.findApp(app, name)
        val target = m.app ?: return ToolOutput.error(
            "No installed app matches “$name”." + if (m.alternatives.isNotEmpty()) " Closest: ${m.alternatives.joinToString { "${it.label} (${it.packageName})" }}." else " Use list_apps to see installed apps.",
        )
        if (io.github.rulermaster1.fitz.agent.LeashPolicy.isHandsOff(target.packageName)) {
            return ToolOutput.error("${target.label} is hands-off: Fitz may not open or read it. Tell the user.")
        }
        rc.engine.waitWhilePaused(rc.run)
        if (!PhoneActions.launch(rc.service ?: app, target.packageName)) return ToolOutput.error("${target.label} could not be launched.")
        // Wait for the app's window before reading.
        var tries = 0
        while (tries++ < 10 && rc.service?.foregroundPackage?.value != target.packageName) delay(150)
        return rc.afterAction("Opened ${target.label}.", appLaunch = true)
    }
}

internal class OpenUrlTool(rc: RunCtx) : ScreenTool(rc), Acting {
    override val spec = toolSpec(
        "open_url",
        "Open a URL or deep link with the app that handles it: https://… (browser or the app's own link), tel:, sms:, mailto:, geo:, market://, intent:… URIs, or a Settings action like android.settings.WIFI_SETTINGS. Returns the resulting screen. For reading web content without the screen use fetch_page instead.",
    ) { string("url", "The URL / URI.", required = true) }
    override fun riskFor(args: JsonObject): RiskLevel {
        val u = args.str("url").orEmpty().lowercase()
        return if (u.startsWith("tel:")) RiskLevel.CAUTION else RiskLevel.SAFE
    }
    override fun describe(args: JsonObject): String {
        val u = args.str("url").orEmpty()
        val host = runCatching { android.net.Uri.parse(u).host }.getOrNull()
        return "Opening ${host?.removePrefix("www.") ?: u.substringBefore(':').ifEmpty { "a link" }}".take(40)
    }
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        if (!rc.screenAvailable) return ToolOutput.error(rc.engine.screenUnavailableReason(rc.run))
        val url = args.str("url") ?: return ToolOutput.error("url required")
        val err = PhoneActions.openUri(rc.service ?: Graph.app, url)
        if (err != null) return ToolOutput.error(err)
        return rc.afterAction("Opened $url.", appLaunch = true)
    }
}

internal class ListAppsTool(@Suppress("unused") private val rc: RunCtx) : Tool {
    override val spec: ToolSpec = toolSpec("list_apps", "List installed launcher apps (label and package). Optional query filters by name.") {
        string("query", "Filter by name.")
    }
    override fun describe(args: JsonObject) = "Listing apps"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val q = args.str("query")?.lowercase()
        val apps = PhoneActions.launcherApps(Graph.app).filter { q == null || it.label.lowercase().contains(q) || it.packageName.contains(q) }
        if (apps.isEmpty()) return ToolOutput("No apps match.")
        return ToolOutput(apps.joinToString("\n") { "${it.label} — ${it.packageName}" })
    }
}

internal class WaitTool(private val rc: RunCtx) : Tool {
    override val spec: ToolSpec = toolSpec("wait", "Wait for something to finish loading (1–10 s). In phone mode the screen is returned afterwards.") {
        number("seconds", "How long, 1–10.", required = true)
    }
    override fun describe(args: JsonObject) = "Waiting"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val s = (args.double("seconds") ?: 2.0).coerceIn(0.5, 10.0)
        delay((s * 1000).toLong())
        return if (rc.run.screenUsed && rc.screenAvailable) rc.observe("Waited ${"%.1f".format(s)} s.") else ToolOutput("Waited ${"%.1f".format(s)} s.")
    }
}

/** Reads the passively learned AppMap of an app: screens, moves between them and paths that reached goals before. */
internal class AppMapTool(private val rc: RunCtx) : Tool {
    override val spec: ToolSpec = toolSpec(
        "app_map",
        "What Fitz has learned about navigating an app from earlier runs: its screens, which control leads where, and paths that reached goals. " +
            "Pass goal to get a route from the current screen and matching past paths. Learned passively; always verify on screen.",
    ) {
        string("app", "App name or package (default: the app on screen).")
        string("goal", "What you want to reach, e.g. 'send money', 'history', 'settings'.")
    }
    override fun describe(args: JsonObject) = "Checking known paths"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        if (!io.github.rulermaster1.fitz.agent.AppMap.enabled) return ToolOutput("App learning is off (Trails switch).")
        val appArg = args.str("app")
        val pkg = when {
            appArg == null -> rc.lastScreen?.packageName ?: rc.service?.foregroundPackage?.value
            appArg.contains('.') && !appArg.contains(' ') -> appArg
            else -> PhoneActions.findApp(Graph.app, appArg).app?.packageName
        } ?: return ToolOutput.error("Which app? Pass app.")
        return ToolOutput(io.github.rulermaster1.fitz.agent.AppMap.describe(pkg, args.str("goal"), rc.lastScreen))
    }
}
