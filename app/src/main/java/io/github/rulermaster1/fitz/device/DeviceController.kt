package io.github.rulermaster1.fitz.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URISyntaxException
import kotlin.coroutines.resume

/** A launcher app. */
data class AppEntry(val packageName: String, val label: String)

/** Result of a fuzzy app lookup. */
data class AppMatch(val app: AppEntry?, val score: Double, val alternatives: List<AppEntry>)

enum class GlobalKey { BACK, HOME, RECENTS, NOTIFICATIONS, QUICK_SETTINGS }

/**
 * Everything that acts on the phone: gestures, node actions, text entry, global keys, app launching, intents,
 * clipboard. Gestures avoid the system gesture strips ([EdgeGuard]). Owned by [FitzAccessibilityService].
 */
class DeviceController(private val service: FitzAccessibilityService) {
    private val main = Handler(Looper.getMainLooper())
    val reader = ScreenReader(service)

    // ------------------------------------------------------------------ observation

    suspend fun read(): ScreenObservation = withContext(Dispatchers.IO) { reader.read() }

    /** Waits for the UI to settle after an action (250 ms quiet, 3 s cap). */
    suspend fun settle(afterAction: Boolean = true, appLaunch: Boolean = false): Settled =
        service.settleWaiter.settle(
            waitForChange = afterAction,
            quietMs = if (appLaunch) 350 else 250,
            capMs = 3000,
            firstEventMs = if (appLaunch) 1500 else 700,
        )

    // ------------------------------------------------------------------ gestures

    suspend fun tap(x: Int, y: Int): Boolean {
        val (cx, cy) = EdgeGuard.clampPoint(x, y, EdgeGuard.edges(service))
        return dispatch(point(cx, cy, 0, TAP_MS), TAP_MS)
    }

    suspend fun doubleTap(x: Int, y: Int): Boolean {
        val (cx, cy) = EdgeGuard.clampPoint(x, y, EdgeGuard.edges(service))
        val g = GestureDescription.Builder()
            .addStroke(stroke(cx, cy, 0, TAP_MS))
            .addStroke(stroke(cx, cy, TAP_MS + 90, TAP_MS))
            .build()
        return dispatch(g, TAP_MS * 2 + 90)
    }

    suspend fun longPress(x: Int, y: Int, ms: Long = LONG_PRESS_MS): Boolean {
        val (cx, cy) = EdgeGuard.clampPoint(x, y, EdgeGuard.edges(service))
        return dispatch(point(cx, cy, 0, ms), ms)
    }

    /** Swipe kept off the gesture strips; returns the stroke actually used. */
    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 300): Pair<Boolean, EdgeGuard.Stroke> {
        val s = EdgeGuard.keepOff(EdgeGuard.Stroke(x1, y1, x2, y2), EdgeGuard.edges(service))
        val ms = durationMs.coerceIn(80, 5000)
        val path = Path().apply { moveTo(s.x1.toFloat(), s.y1.toFloat()); lineTo(s.x2.toFloat(), s.y2.toFloat()) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
        return dispatch(g, ms) to s
    }

    /** Tap on an element: gesture at its visible centre, ACTION_CLICK on it or a clickable ancestor as fallback. */
    suspend fun tapElement(e: ScreenElement, long: Boolean = false, double: Boolean = false): Boolean {
        val ok = when {
            double -> doubleTap(e.centerX, e.centerY)
            long -> longPress(e.centerX, e.centerY)
            else -> tap(e.centerX, e.centerY)
        }
        if (ok) return true
        if (double) return false
        val live = reader.resolve(e) ?: return false
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var cur: AccessibilityNodeInfo? = live
        repeat(4) {
            val n = cur ?: return false
            if (n.isEnabled && (if (long) n.isLongClickable else n.isClickable)) return n.performAction(action)
            cur = n.parent
        }
        return false
    }

    private fun stroke(x: Int, y: Int, start: Long, ms: Long) =
        GestureDescription.StrokeDescription(Path().apply { moveTo(x.toFloat(), y.toFloat()) }, start, ms.coerceAtLeast(1))

    private fun point(x: Int, y: Int, start: Long, ms: Long) = GestureDescription.Builder().addStroke(stroke(x, y, start, ms)).build()

    private suspend fun dispatch(g: GestureDescription, ms: Long): Boolean =
        withTimeoutOrNull(ms + GESTURE_SLACK_MS) {
            suspendCancellableCoroutine { cont ->
                val accepted = service.dispatchGesture(
                    g,
                    object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(true) }
                        override fun onCancelled(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(false) }
                    },
                    main,
                )
                if (!accepted && cont.isActive) cont.resume(false)
            }
        } ?: false

    // ------------------------------------------------------------------ text

    /** The focused input field of a non-Fitz window, if any. */
    fun focusedInput(): AccessibilityNodeInfo? =
        service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.packageName?.toString() != service.packageName }

    /**
     * Types [text] into [target] (or the focused field): ACTION_SET_TEXT first, clipboard paste as fallback.
     * [append] keeps the existing text. [submit] sends the IME action (search / send / enter) afterwards.
     * Returns null on success, else a reason.
     */
    suspend fun typeText(target: ScreenElement?, text: String, append: Boolean = false, submit: Boolean = false): String? {
        var node: AccessibilityNodeInfo? = target?.let { reader.resolve(it) }
        if (target != null && (node == null || !node.isFocused)) {
            // Focus it the way a user would; many fields only accept text once focused.
            tap(target.centerX, target.centerY)
            delay(250)
            node = focusedInput()?.takeIf { f ->
                val r = android.graphics.Rect().also { f.getBoundsInScreen(it) }
                android.graphics.Rect.intersects(r, target.bounds)
            } ?: node
        }
        if (node == null) node = focusedInput()
        val n = node ?: return "No text field is focused. Tap a field first or pass its index."
        if (n.isPassword) return "That is a password field. Fitz does not type credentials; use hand_to_user."
        if (!n.isEditable) return "Element is not editable."
        val existing = if (append && !n.isShowingHintText) n.text?.toString().orEmpty() else ""
        val full = existing + text
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, full) }
        var ok = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!ok) ok = pasteInto(n, text, replace = !append)
        if (!ok) return "Could not enter text into the field."
        if (submit) {
            delay(80)
            val done = runCatching { n.refresh(); n.performAction(AccessibilityAction.ACTION_IME_ENTER.id) }.getOrDefault(false)
            if (!done) return "Text entered, but the keyboard action could not be sent; tap the send/search button instead."
        }
        return null
    }

    private suspend fun pasteInto(n: AccessibilityNodeInfo, text: String, replace: Boolean): Boolean {
        val cm = service.getSystemService(ClipboardManager::class.java) ?: return false
        val previous = runCatching { cm.primaryClip }.getOrNull()
        cm.setPrimaryClip(ClipData.newPlainText("fitz", text))
        if (replace) {
            val len = n.text?.length ?: 0
            val sel = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
            }
            n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
        }
        val ok = n.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        delay(120)
        if (previous != null) runCatching { cm.setPrimaryClip(previous) }
        return ok
    }

    // ------------------------------------------------------------------ scroll

    /**
     * Scrolls [target] (or the largest scrollable on screen) in [direction] (up/down/left/right = direction the
     * content moves toward, i.e. "down" reveals what is below). Node actions first, gesture fallback.
     */
    suspend fun scroll(target: ScreenElement?, direction: String, screen: ScreenObservation?): Boolean {
        val dir = direction.lowercase()
        val el = target ?: screen?.elements?.filter { it.scrollable }?.let { list ->
            val horizontal = dir == "left" || dir == "right"
            list.filter { it.horizontal == horizontal }.ifEmpty { list }
        }?.maxByOrNull { it.bounds.width() * it.bounds.height() }
        if (el != null) {
            val live = reader.resolve(el)
            if (live != null) {
                val directional = when (dir) {
                    "up" -> AccessibilityAction.ACTION_SCROLL_UP
                    "down" -> AccessibilityAction.ACTION_SCROLL_DOWN
                    "left" -> AccessibilityAction.ACTION_SCROLL_LEFT
                    else -> AccessibilityAction.ACTION_SCROLL_RIGHT
                }
                val done = if (live.actionList.contains(directional)) live.performAction(directional.id) else {
                    live.performAction(
                        if (dir == "down" || dir == "right") AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
                    )
                }
                if (done) return true
            }
            val b = el.bounds
            return swipeInside(b.left, b.top, b.right, b.bottom, dir)
        }
        val e = EdgeGuard.edges(service)
        return swipeInside(0, 0, e.width, e.height, dir)
    }

    private suspend fun swipeInside(l: Int, t: Int, r: Int, b: Int, dir: String): Boolean {
        if (r <= l || b <= t) return false
        val cx = (l + r) / 2
        val cy = (t + b) / 2
        val dx = ((r - l) * 0.3f).toInt()
        val dy = ((b - t) * 0.3f).toInt()
        return when (dir) {
            "down" -> swipe(cx, cy + dy, cx, cy - dy).first
            "up" -> swipe(cx, cy - dy, cx, cy + dy).first
            "right" -> swipe(cx + dx, cy, cx - dx, cy).first
            "left" -> swipe(cx - dx, cy, cx + dx, cy).first
            else -> false
        }
    }

    // ------------------------------------------------------------------ keys

    fun global(key: GlobalKey): Boolean = service.performGlobalAction(
        when (key) {
            GlobalKey.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
            GlobalKey.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
            GlobalKey.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS
            GlobalKey.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            GlobalKey.QUICK_SETTINGS -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
        },
    )

    /** Enter on the focused field (IME action). */
    fun imeEnter(): Boolean = focusedInput()?.performAction(AccessibilityAction.ACTION_IME_ENTER.id) ?: false

    companion object {
        const val TAP_MS = 60L
        const val LONG_PRESS_MS = 650L
        const val GESTURE_SLACK_MS = 2000L
    }
}

/** App launching, intents, clipboard: usable without the accessibility service (application context). */
object PhoneActions {
    @Volatile private var appCache: Pair<Long, List<AppEntry>>? = null

    fun launcherApps(ctx: Context, refresh: Boolean = false): List<AppEntry> {
        val cached = appCache
        if (!refresh && cached != null && System.currentTimeMillis() - cached.first < 5 * 60_000) return cached.second
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, 0)
            .distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName != ctx.packageName }
            .map { AppEntry(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .sortedBy { it.label.lowercase() }
        appCache = System.currentTimeMillis() to list
        return list
    }

    /** Fuzzy match by label (exact > prefix > word > contains > similarity), or by package name. */
    fun findApp(ctx: Context, query: String): AppMatch {
        val apps = launcherApps(ctx)
        val q = query.trim().lowercase()
        if (q.isEmpty()) return AppMatch(null, 0.0, emptyList())
        val scored = apps.map { it to score(q, it) }.sortedByDescending { it.second }
        val best = scored.firstOrNull()
        val alts = scored.drop(1).take(4).filter { it.second > 0.3 }.map { it.first }
        return if (best != null && best.second >= 0.55) AppMatch(best.first, best.second, alts)
        else AppMatch(null, best?.second ?: 0.0, scored.take(5).filter { it.second > 0.2 }.map { it.first })
    }

    private fun score(q: String, a: AppEntry): Double {
        val l = a.label.lowercase()
        val p = a.packageName.lowercase()
        return when {
            l == q || p == q -> 1.0
            l.startsWith(q) -> 0.9
            l.split(' ', '-', '_').any { it == q } -> 0.85
            l.contains(q) -> 0.75
            q.contains(l) && l.length >= 3 -> 0.7
            p.split('.').any { it == q } -> 0.7
            else -> similarity(q, l) * 0.8
        }
    }

    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]
            d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return 1.0 - d[b.length].toDouble() / maxOf(a.length, b.length)
    }

    fun launch(ctx: Context, pkg: String): Boolean {
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return start(ctx, intent)
    }

    /** ACTION_VIEW for URLs/deep links (tel:, geo:, mailto:, https:), `intent:` URIs sanitised; never our own app. */
    fun openUri(ctx: Context, uri: String): String? {
        val own = ctx.packageName
        val intent = try {
            when {
                uri.startsWith("intent:") -> Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).apply { selector = null; clipData = null }
                Regex("^android\\.settings\\.[A-Z_]+$").matches(uri) -> Intent(uri)
                !uri.contains(':') -> Intent(Intent.ACTION_VIEW, Uri.parse("https://$uri"))
                else -> Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            }
        } catch (_: URISyntaxException) {
            return "Malformed URI."
        }
        if (intent.component?.packageName == own || intent.`package` == own) return "Refused: that targets Fitz itself."
        if (intent.data?.scheme == "file" || intent.data?.scheme == "content") return "Refused: local file and content URIs are not allowed."
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        return if (start(ctx, intent)) null else "No app can open that link."
    }

    fun setTimer(ctx: Context, seconds: Int, label: String?, skipUi: Boolean = true): Boolean {
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceIn(1, 86_400))
            .putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!label.isNullOrBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        return start(ctx, i)
    }

    /** [days]: java.util.Calendar day constants (1 = Sunday … 7 = Saturday). */
    fun setAlarm(ctx: Context, hour: Int, minute: Int, label: String?, days: List<Int>, skipUi: Boolean = true): Boolean {
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            .putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            .putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!label.isNullOrBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        if (days.isNotEmpty()) i.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
        return start(ctx, i)
    }

    fun clipboardGet(ctx: Context): String? = runCatching {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
    }.getOrNull()

    fun clipboardSet(ctx: Context, text: String): Boolean = runCatching {
        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Fitz", text)); true
    }.getOrDefault(false)

    private fun start(ctx: Context, intent: Intent): Boolean = try {
        ctx.startActivity(intent); true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }
}
