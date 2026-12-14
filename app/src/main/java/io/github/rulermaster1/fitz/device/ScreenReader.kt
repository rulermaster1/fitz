package io.github.rulermaster1.fitz.device

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo

/** One numbered line of a compressed screen. [bounds] is the visible part, clipped to the display. */
class ScreenElement(
    val index: Int,
    val node: AccessibilityNodeInfo,
    val windowId: Int,
    val path: List<Int>,
    val className: String,
    /** What the model sees (truncated, quotes normalised); "" for unlabeled icons. Never password text. */
    val label: String,
    val viewId: String?,
    val bounds: Rect,
    val clickable: Boolean,
    val longClickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val enabled: Boolean,
    val focused: Boolean,
    val selected: Boolean,
    val password: Boolean,
    val moreBefore: Boolean,
    val moreAfter: Boolean,
    val horizontal: Boolean,
    /** Editable fields: true when [label] is the hint, not typed text. */
    val showingHint: Boolean,
    /** Raw node text (null for password fields) and content description, untruncated; for the Leash safety net. */
    val text: String? = null,
    val description: String? = null,
    /** [label] was derived from the view id (e.g. `digit_7` → "7") because the node had no text. */
    val derived: Boolean = false,
) {
    val centerX: Int get() = bounds.centerX()
    val centerY: Int get() = bounds.centerY()
    val simpleClass: String get() = className.substringAfterLast('.').ifEmpty { "View" }
}

/** A read of the screen: what the model is shown, plus the elements behind each index. */
class ScreenObservation(
    val packageName: String?,
    val appLabel: String?,
    val width: Int,
    val height: Int,
    val elements: List<ScreenElement>,
    val keyboardVisible: Boolean,
    val listContinues: Boolean,
    val truncated: Boolean,
    val omitted: Int,
    /** Our own app (Hub) is the front app window. */
    val ownAppInFront: Boolean,
    val at: Long = System.currentTimeMillis(),
    /** Last activity class (simple name) seen for [packageName]; for AppMap screen signatures. */
    val activity: String? = null,
) {
    fun element(index: Int): ScreenElement? = elements.getOrNull(index - 1)?.takeIf { it.index == index }

    /** Text of non-password editable fields (for CONFIRM previews). */
    val fieldTexts: List<String>
        get() = elements.filter { it.editable && !it.password && !it.showingHint && it.label.isNotBlank() }.map { it.label }

    /** Structural hash (labels and flags, no coordinates) for "did the screen change". */
    val hash: Int by lazy {
        var h = packageName.hashCode()
        for (e in elements) {
            h = 31 * h + e.label.hashCode()
            h = 31 * h + e.simpleClass.hashCode()
            h = 31 * h + (if (e.checked) 1 else 0) + (if (e.focused) 2 else 0) + (if (e.selected) 4 else 0)
        }
        h
    }

    val text: String by lazy { render() }

    private fun render(): String {
        val sb = StringBuilder()
        sb.append("App: ").append(appLabel ?: "?").append(" (").append(packageName ?: "unknown").append(')')
            .append(" · screen ").append(width).append('x').append(height)
        if (keyboardVisible) sb.append(" · keyboard open")
        if (listContinues) sb.append(" · list continues below (scroll to see more)")
        if (truncated) sb.append(" · partial read (app busy)")
        if (elements.isEmpty()) sb.append("\n(no readable elements; the screen may still be loading, or it is a game/canvas/video — use screenshot)")
        for (e in elements) sb.append('\n').append(line(e))
        if (omitted > 0) sb.append("\n… ($omitted more elements omitted; scroll or use screenshot)")
        return sb.toString()
    }

    private fun line(e: ScreenElement): String {
        val sb = StringBuilder()
        sb.append('[').append(e.index).append("] ").append(e.simpleClass)
        when {
            e.password -> sb.append(" (password field, redacted)")
            e.derived && e.viewId != null -> sb.append(" \"").append(e.label).append("\" id:").append(e.viewId.substringAfterLast('/'))
            e.label.isNotEmpty() -> sb.append(" \"").append(e.label).append('"')
            e.viewId != null -> sb.append(" id:").append(e.viewId.substringAfterLast('/'))
            else -> sb.append(" \"\"")
        }
        if (e.editable && e.showingHint) sb.append(" hint")
        if (e.editable && !e.showingHint && e.label.isEmpty() && !e.password) sb.append(" empty")
        if (e.clickable) sb.append(" clickable")
        if (e.longClickable && !e.clickable) sb.append(" long-clickable")
        if (e.editable) sb.append(" editable")
        if (e.scrollable) {
            sb.append(" scrollable")
            if (e.moreBefore) sb.append(if (e.horizontal) " more-left" else " more-above")
            if (e.moreAfter) sb.append(if (e.horizontal) " more-right" else " more-below")
        }
        if (e.checkable) sb.append(if (e.checked) " checked" else " unchecked")
        if (!e.enabled) sb.append(" disabled")
        if (e.focused) sb.append(" focused")
        if (e.selected) sb.append(" selected")
        sb.append(" (").append(e.centerX).append(',').append(e.centerY).append(')')
        return sb.toString()
    }

    /** One line for collapsed (older) observations. */
    fun oneLine(): String = "[earlier screen: ${appLabel ?: packageName ?: "?"}, ${elements.size} elements — superseded]"
}

/**
 * Reads the accessibility windows of the apps on screen (never our own windows or the keyboard) and compresses
 * them into numbered element lines, OpenPhoneUse style: `[12] Button "Send" clickable (540,1820)`.
 */
class ScreenReader(private val service: FitzAccessibilityService) {

    private class Budget(val deadline: Long, var nodes: Int = 0) {
        var truncated = false
        fun spent(): Boolean {
            if (truncated) return true
            if (nodes >= MAX_NODES || SystemClock.uptimeMillis() > deadline) truncated = true
            return truncated
        }
    }

    private class Raw(
        val node: AccessibilityNodeInfo,
        val windowId: Int,
        val path: List<Int>,
        val bounds: Rect,
        val visible: Boolean,
        val children: List<Raw>,
    ) {
        val actionable: Boolean
            get() = node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable || node.isCheckable
    }

    fun read(maxElements: Int = MAX_ELEMENTS, budgetMs: Long = 3500): ScreenObservation {
        val dm = service.resources.displayMetrics
        val wm = service.getSystemService(android.view.WindowManager::class.java)
        val display = wm.currentWindowMetrics.bounds
        val width = display.width().takeIf { it > 0 } ?: dm.widthPixels
        val height = display.height().takeIf { it > 0 } ?: dm.heightPixels
        val own = service.packageName
        val windows = runCatching { service.windows }.getOrDefault(emptyList()).sortedByDescending { it.layer }
        val budget = Budget(SystemClock.uptimeMillis() + budgetMs)

        var keyboard = false
        var activePkg: String? = null
        var firstAppPkg: String? = null
        var ownApp = false
        val appRoots = ArrayList<Raw>()
        val sysRoots = ArrayList<Raw>()
        // Rects of windows that take touches above the one being read (top-most first).
        val coverRects = ArrayList<Pair<Int, Rect>>()

        for (w in windows) {
            if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                keyboard = true
                coverRects += w.layer to Rect().also { w.getBoundsInScreen(it) }
                continue
            }
            if (w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue
            val root = w.root ?: continue
            val pkg = root.packageName?.toString()
            val isApp = w.type == AccessibilityWindowInfo.TYPE_APPLICATION
            if (pkg == own) {
                if (isApp) ownApp = true
                continue
            }
            if (w.isActive && activePkg == null) activePkg = pkg
            if (isApp && firstAppPkg == null) firstAppPkg = pkg
            val above = coverRects.filter { it.first > w.layer }.map { it.second }
            val raw = convert(root, w.id, emptyList(), width, height, above, budget, 0)
            if (isApp) appRoots += raw else sysRoots += raw
            if (isApp || w.type == AccessibilityWindowInfo.TYPE_SYSTEM) {
                coverRects += w.layer to Rect().also { w.getBoundsInScreen(it) }
            }
        }
        val pkg = firstAppPkg ?: activePkg

        val entries = ArrayList<Pair<Raw, String>>()
        val absorbed = HashSet<Raw>()
        // App windows first, then system windows (status bar, shade, dialogs).
        for (r in appRoots + sysRoots) collect(r, entries, absorbed)
        val shown = entries.take(maxElements)
        val elements = shown.mapIndexed { i, (raw, label) -> toElement(i + 1, raw, label, width, height) }
        val continues = elements.any { it.scrollable && it.moreAfter && !it.horizontal }
        return ScreenObservation(
            packageName = pkg,
            appLabel = pkg?.let { service.appLabel(it) },
            width = width,
            height = height,
            elements = elements,
            keyboardVisible = keyboard,
            listContinues = continues,
            truncated = budget.truncated,
            omitted = (entries.size - shown.size).coerceAtLeast(0),
            ownAppInFront = pkg == null && ownApp,
            activity = service.activityOf(pkg),
        )
    }

    private fun convert(
        n: AccessibilityNodeInfo, windowId: Int, path: List<Int>, w: Int, h: Int,
        above: List<Rect>, budget: Budget, depth: Int,
    ): Raw {
        budget.nodes++
        val r = Rect()
        n.getBoundsInScreen(r)
        val onScreen = !r.isEmpty && r.right > 0 && r.bottom > 0 && r.left < w && r.top < h
        val covered = onScreen && above.any { it.contains(r.centerX(), r.centerY()) && it.contains(r) }
        val visible = onScreen && n.isVisibleToUser && !covered
        val children = ArrayList<Raw>()
        if ((onScreen || n.isVisibleToUser) && depth < MAX_DEPTH && !budget.spent()) {
            for (i in 0 until n.childCount) {
                if (budget.spent()) break
                val c = n.getChild(i) ?: continue
                children += convert(c, windowId, path + i, w, h, above, budget, depth + 1)
            }
        }
        return Raw(n, windowId, path, r, visible, children)
    }

    private fun ownText(n: AccessibilityNodeInfo): String? {
        if (n.isPassword) return null
        return n.text?.toString()?.takeIf { it.isNotBlank() }
            ?: n.contentDescription?.toString()?.takeIf { it.isNotBlank() }
    }

    private fun collect(r: Raw, out: MutableList<Pair<Raw, String>>, absorbed: MutableSet<Raw>) {
        if (r.visible && r !in absorbed) {
            val n = r.node
            val own = ownText(n)
            if (r.actionable) {
                var label = when {
                    n.isPassword -> ""
                    n.isEditable -> n.text?.toString()?.takeIf { it.isNotBlank() && !n.isShowingHintText }
                        ?: n.hintText?.toString() ?: n.contentDescription?.toString() ?: ""
                    else -> own ?: n.hintText?.toString()
                } ?: ""
                if (label.isBlank() && !n.isEditable && !n.isPassword) {
                    val parts = ArrayList<String>()
                    for (c in r.children) gather(c, parts, absorbed)
                    label = parts.joinToString(" ")
                }
                // Unlabeled buttons (calculator keypads, icon bars) often carry a telling view id: digit_7, op_add, btn_send.
                val fromId = if (label.isBlank() && !n.isPassword && !n.isEditable) idLabel(n.viewIdResourceName) else null
                out += r to (if (fromId != null) DERIVED + fromId else normalize(label))
            } else if (own != null) {
                out += r to normalize(own)
            }
        }
        for (c in r.children) collect(c, out, absorbed)
    }

    private fun gather(r: Raw, parts: MutableList<String>, absorbed: MutableSet<Raw>) {
        if (r.actionable) return
        if (r.visible) ownText(r.node)?.let { parts += it; absorbed += r }
        for (c in r.children) gather(c, parts, absorbed)
    }

    @Suppress("DEPRECATION")
    private fun toElement(index: Int, r: Raw, rawLabel: String, w: Int, h: Int): ScreenElement {
        val n = r.node
        val derived = rawLabel.startsWith(DERIVED)
        val label = rawLabel.removePrefix(DERIVED)
        val acts = if (n.isScrollable) n.actionList else emptyList()
        val down = AccessibilityAction.ACTION_SCROLL_DOWN in acts
        val up = AccessibilityAction.ACTION_SCROLL_UP in acts
        val right = AccessibilityAction.ACTION_SCROLL_RIGHT in acts
        val left = AccessibilityAction.ACTION_SCROLL_LEFT in acts
        val clipped = Rect(r.bounds).apply { intersect(0, 0, w, h) }
        val hintShown = n.isEditable && (n.isShowingHintText || n.text.isNullOrBlank())
        return ScreenElement(
            index = index,
            node = n,
            windowId = r.windowId,
            path = r.path,
            className = n.className?.toString() ?: "View",
            label = truncate(label),
            viewId = n.viewIdResourceName,
            bounds = clipped,
            clickable = n.isClickable,
            longClickable = n.isLongClickable,
            editable = n.isEditable,
            scrollable = n.isScrollable,
            checkable = n.isCheckable,
            checked = n.isChecked,
            enabled = n.isEnabled,
            focused = n.isFocused,
            selected = n.isSelected,
            password = n.isPassword,
            moreBefore = up || left || AccessibilityAction.ACTION_SCROLL_BACKWARD in acts,
            moreAfter = down || right || AccessibilityAction.ACTION_SCROLL_FORWARD in acts,
            horizontal = (left || right) && !(up || down),
            showingHint = hintShown && label.isNotEmpty(),
            text = if (n.isPassword) null else n.text?.toString()?.take(200),
            description = n.contentDescription?.toString()?.take(200),
            derived = derived,
        )
    }

    /** Re-finds the live node for [e]: refresh in place, else window + child path, else deepest node at its centre. */
    fun resolve(e: ScreenElement): AccessibilityNodeInfo? {
        if (runCatching { e.node.refresh() }.getOrDefault(false)) return e.node
        val window = runCatching { service.windows }.getOrNull()?.firstOrNull { it.id == e.windowId } ?: return null
        val root = window.root ?: return null
        var cur: AccessibilityNodeInfo? = root
        for (i in e.path) {
            cur = cur?.takeIf { i < it.childCount }?.getChild(i)
            if (cur == null) break
        }
        if (cur != null && cur.className?.toString() == e.className) return cur
        return deepestAt(root, e.centerX, e.centerY, e.className, 0)
    }

    private fun deepestAt(n: AccessibilityNodeInfo, x: Int, y: Int, cls: String, depth: Int): AccessibilityNodeInfo? {
        val r = Rect()
        n.getBoundsInScreen(r)
        if (!r.contains(x, y) || depth > MAX_DEPTH) return null
        for (i in n.childCount - 1 downTo 0) {
            val c = n.getChild(i) ?: continue
            deepestAt(c, x, y, cls, depth + 1)?.let { return it }
        }
        return if (n.className?.toString() == cls) n else null
    }

    companion object {
        const val MAX_NODES = 2500
        const val MAX_ELEMENTS = 250
        const val MAX_DEPTH = 60
        private const val MAX_LABEL = 80
        private val WS = Regex("\\s+")
        /** Marks a label derived from the view id inside [collect] (stripped in [toElement]). */
        private const val DERIVED = "\u0000id:"

        private val DIGIT_ID = Regex("(?:^|_)(?:digit|num|number|btn|key|button|n)_?(\\d)$")
        private val OPS = mapOf(
            "add" to "+", "plus" to "+", "sub" to "−", "minus" to "−", "subtract" to "−", "mul" to "×", "mult" to "×",
            "multiply" to "×", "times" to "×", "div" to "÷", "divide" to "÷", "eq" to "=", "equal" to "=", "equals" to "=",
            "dec" to ".", "decimal" to ".", "dot" to ".", "point" to ".", "pct" to "%", "percent" to "%", "del" to "⌫ delete",
            "delete" to "⌫ delete", "backspace" to "⌫ delete", "clr" to "clear", "clear" to "clear", "ac" to "clear",
            "lparen" to "(", "rparen" to ")", "parens" to "( )", "sqrt" to "√", "pow" to "^", "power" to "^",
            "neg" to "±", "plusminus" to "±", "sign" to "±", "fact" to "!", "pi" to "π",
        )
        private val PREFIXES = setOf("op", "btn", "button", "key", "ic", "iv", "img", "image", "action", "menu", "fab", "bt", "tv", "ib", "imagebutton", "id")
        private val GENERIC = setOf("container", "layout", "root", "view", "item", "content", "frame", "wrapper", "holder", "panel", "main", "parent", "card", "row", "cell", "list")

        /** "digit_7" → "7", "op_add" → "+", "btn_send" → "send"; null when the id says nothing useful. */
        fun idLabel(viewId: String?): String? {
            val id = viewId?.substringAfterLast('/')?.takeIf { it.isNotBlank() && it.length <= 40 } ?: return null
            val low = id.replace(Regex("([a-z])([A-Z])"), "$1_$2").lowercase()
            DIGIT_ID.find(low)?.let { return it.groupValues[1] }
            val tokens = low.split('_', '.', '-').filter { it.isNotBlank() }
            if (tokens.isEmpty()) return null
            if (tokens.size == 1 && tokens[0].length == 1 && tokens[0][0].isDigit()) return tokens[0]
            val core = tokens.filterNot { it in PREFIXES }
            if (tokens.first() == "op" || core.size <= 2) core.firstNotNullOfOrNull { OPS[it] }?.let { if (core.size == 1 || tokens.first() == "op") return it }
            if (low == "dec_point" || low == "decimal_point") return "."
            val words = core.filterNot { it in GENERIC || it.all(Char::isDigit) }
            if (words.isEmpty()) return null
            return words.joinToString(" ").take(30)
        }

        fun normalize(raw: String): String = raw.replace(WS, " ").trim().replace('"', '\'')

        fun truncate(t: String): String {
            if (t.length <= MAX_LABEL) return t
            var cut = MAX_LABEL - 1
            if (t[cut - 1].isHighSurrogate()) cut--
            return t.take(cut) + "…"
        }
    }
}
