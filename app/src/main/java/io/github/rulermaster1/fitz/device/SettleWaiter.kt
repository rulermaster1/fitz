package io.github.rulermaster1.fitz.device

import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.delay

/** How a settle wait ended. */
enum class Settled { QUIET, NO_CHANGE, ANIMATED, CAP }

/**
 * Event-driven settle wait (DESIGN §8.4): after an action, wait for window-content-changed quiescence
 * ([quietMs] without a counted event) capped at [capMs]; never fixed sleeps.
 *
 * Ignored: our own package, noise windows (status/nav bar, keyboard, our overlays) and sources that keep firing
 * without a break (a map, a player clock): those are animating, not loading.
 */
class SettleWaiter(private val ownPackage: String) {
    @Volatile private var lastEvent = Long.MIN_VALUE
    @Volatile private var lastAnimated = Long.MIN_VALUE
    @Volatile var ignoredWindows: Set<Int> = emptySet()

    private class Streak(val start: Long, var last: Long)
    private val streaks = HashMap<String, Streak>()

    val lastEventAt: Long get() = lastEvent

    fun onEvent(e: AccessibilityEvent) {
        val type = e.eventType
        if (type and COUNTED == 0) return
        val pkg = e.packageName?.toString()
        if (pkg == ownPackage) return
        val wid = e.windowId
        if (wid != -1 && wid in ignoredWindows) return
        val now = SystemClock.uptimeMillis()
        if (type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            lastEvent = now
            return
        }
        val cls = e.className?.toString()
        if (isSurface(cls) || animating("$wid|$cls", now)) {
            lastAnimated = now
            return
        }
        lastEvent = now
    }

    private fun animating(key: String, now: Long): Boolean = synchronized(streaks) {
        val s = streaks[key]
        if (s == null || now - s.last > STREAK_GAP_MS) {
            if (streaks.size > 64) streaks.entries.removeAll { now - it.value.last > STREAK_GAP_MS }
            streaks[key] = Streak(now, now)
            return false
        }
        s.last = now
        now - s.start >= ANIMATION_STREAK_MS
    }

    /**
     * [waitForChange]: after an action, a wait that sees no event at all within [firstEventMs] ends as NO_CHANGE.
     * Without it (a plain read) the start counts as an event.
     */
    suspend fun settle(
        waitForChange: Boolean,
        quietMs: Long = 250,
        capMs: Long = 3000,
        firstEventMs: Long = 700,
    ): Settled {
        val start = SystemClock.uptimeMillis()
        while (true) {
            val now = SystemClock.uptimeMillis()
            val elapsed = now - start
            if (elapsed >= capMs) return Settled.CAP
            val ev = lastEvent.takeIf { it != Long.MIN_VALUE && it >= start }
            if (ev == null) {
                if (!waitForChange && elapsed >= quietMs) return Settled.QUIET
                if (waitForChange && elapsed >= firstEventMs) {
                    return if (lastAnimated >= start) Settled.ANIMATED else Settled.NO_CHANGE
                }
            } else if (now - ev >= quietMs) {
                return Settled.QUIET
            }
            delay(POLL_MS)
        }
    }

    companion object {
        private const val POLL_MS = 40L
        private const val ANIMATION_STREAK_MS = 900L
        private const val STREAK_GAP_MS = 250L
        private const val COUNTED = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED or
            AccessibilityEvent.TYPE_WINDOWS_CHANGED

        private val SURFACES = listOf("SurfaceView", "TextureView", "VideoView", "PlayerView")
        fun isSurface(cls: String?): Boolean {
            val c = cls ?: return false
            val simple = c.substringAfterLast('.')
            return SURFACES.any { simple.endsWith(it) } || simple.contains("MapView")
        }
    }
}
