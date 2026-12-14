package io.github.rulermaster1.fitz.agent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import io.github.rulermaster1.fitz.device.ScreenObservation

/** Set-of-Mark: thin boxes and numbered tags on actionable elements, matching the element list's indices. */
object SetOfMark {
    private const val MAX_TAGS = 120

    /** Returns a new bitmap (the caller recycles [src]). [origin] = the captured area's top-left in screen pixels. */
    fun draw(src: Bitmap, origin: Rect, obs: ScreenObservation): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val scale = out.width / 400f
        val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = (1.2f * scale).coerceAtLeast(2f); color = Color.argb(200, 255, 64, 160) }
        val tagBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 255, 64, 160) }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = (7.5f * scale).coerceAtLeast(18f); typeface = Typeface.DEFAULT_BOLD }
        val pad = text.textSize * 0.2f
        val targets = obs.elements.filter { it.clickable || it.longClickable || it.editable || it.checkable || (it.scrollable && it.label.isBlank()) }.take(MAX_TAGS)
        for (e in targets) {
            val r = Rect(e.bounds).apply { offset(-origin.left, -origin.top) }
            if (!r.intersect(0, 0, out.width, out.height) || r.width() < 4 || r.height() < 4) continue
            if (!e.scrollable) c.drawRect(r, box)
            val label = e.index.toString()
            val w = text.measureText(label) + pad * 2
            val h = text.textSize + pad
            val left = r.left.toFloat().coerceAtMost(out.width - w)
            val top = r.top.toFloat().coerceAtMost(out.height - h)
            c.drawRoundRect(RectF(left, top, left + w, top + h), pad, pad, tagBg)
            c.drawText(label, left + pad, top + text.textSize * 0.92f, text)
        }
        return out
    }
}
