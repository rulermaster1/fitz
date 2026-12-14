package io.github.rulermaster1.fitz.device

import android.content.Context
import android.view.WindowInsets
import android.view.WindowManager

/**
 * Keeps injected strokes out of the system gesture strips: a stroke starting near a side edge reads as Back,
 * near the bottom as Home, near the top as the notification shade.
 */
object EdgeGuard {
    data class Stroke(val x1: Int, val y1: Int, val x2: Int, val y2: Int)

    data class Edges(val width: Int, val height: Int, val side: Int, val top: Int, val bottom: Int)

    private const val SIDE_DP = 36
    private const val TOP_DP = 44
    private const val BOTTOM_DP = 52

    fun edges(ctx: Context): Edges {
        val wm = ctx.getSystemService(WindowManager::class.java)
        val metrics = wm.currentWindowMetrics
        val g = metrics.windowInsets.getInsets(WindowInsets.Type.systemGestures())
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        return Edges(
            metrics.bounds.width(), metrics.bounds.height(),
            side = maxOf(g.left, g.right, dp(SIDE_DP)),
            top = maxOf(g.top, dp(TOP_DP)),
            bottom = maxOf(g.bottom, dp(BOTTOM_DP)),
        )
    }

    /** Moves the start point off the strips and translates the end point by the same amount (clamped on screen). */
    fun keepOff(s: Stroke, e: Edges): Stroke {
        val x1 = s.x1.coerceIn(e.side, maxOf(e.side, e.width - 1 - e.side))
        val y1 = s.y1.coerceIn(e.top, maxOf(e.top, e.height - 1 - e.bottom))
        val dx = x1 - s.x1
        val dy = y1 - s.y1
        return Stroke(
            x1, y1,
            (s.x2 + dx).coerceIn(0, maxOf(0, e.width - 1)),
            (s.y2 + dy).coerceIn(0, maxOf(0, e.height - 1)),
        )
    }

    /** A point tap is clamped onto the display (taps in the strips are fine; they are not swipes). */
    fun clampPoint(x: Int, y: Int, e: Edges): Pair<Int, Int> =
        x.coerceIn(0, maxOf(0, e.width - 1)) to y.coerceIn(0, maxOf(0, e.height - 1))
}
