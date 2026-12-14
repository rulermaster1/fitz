package io.github.rulermaster1.fitz.overlay.annotate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

private const val SELECTION = 0xFFFFC93C.toInt() // brand gold (§13)

/**
 * Draws annotation items onto an android [Canvas] in model px. One instance per thread: paints and paths are reused,
 * nothing is allocated per frame. Used by the live canvas and by the flattened export, so both look identical.
 */
internal class AnnRenderer(private val dp: Float) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * dp; color = SELECTION
        pathEffect = DashPathEffect(floatArrayOf(6f * dp, 4f * dp), 0f)
    }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val cell = Paint()
    private val path = Path()
    private val clip = Path()
    private val r = RectF()
    private val pt = FloatArray(2)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * dp; color = 0xFFFFFFFF.toInt(); typeface = android.graphics.Typeface.MONOSPACE }
    private val hexChars = CharArray(7)

    fun drawShot(c: Canvas, shot: Bitmap) { c.drawBitmap(shot, 0f, 0f, bmpPaint) }

    fun drawItems(c: Canvas, items: List<AnnItem>, editingId: Long?, caretOn: Boolean, caret: Int) {
        for (i in items.indices) {
            val it = items[i]
            drawItem(c, it, editingId == it.id, caretOn, caret)
        }
    }

    fun drawItem(c: Canvas, item: AnnItem, editing: Boolean = false, caretOn: Boolean = false, caret: Int = 0) {
        item.bounds(r)
        val save = c.save()
        if (item.rot != 0f) c.rotate(item.rot, r.centerX(), r.centerY())
        when (item) {
            is StrokeItem -> {
                stroke.color = if (item.highlighter) (item.color and 0x00FFFFFF) or (0x66 shl 24) else item.color
                stroke.strokeWidth = item.width
                stroke.strokeCap = if (item.highlighter) Paint.Cap.BUTT else Paint.Cap.ROUND
                stroke.strokeJoin = Paint.Join.ROUND
                c.drawPath(item.smoothedPath(), stroke)
                stroke.strokeCap = Paint.Cap.ROUND
            }
            is ShapeItem -> drawShape(c, item)
            is TextItem -> drawText(c, item, editing, caretOn, caret)
        }
        c.restoreToCount(save)
    }

    private fun drawShape(c: Canvas, s: ShapeItem) {
        s.bounds(r)
        stroke.color = s.strokeColor
        stroke.strokeWidth = s.strokeWidth
        stroke.strokeCap = Paint.Cap.ROUND
        fill.color = s.fillColor
        val hasStroke = s.strokeWidth >= 0.5f
        when (s.kind) {
            ShapeKind.RECT -> {
                stroke.strokeJoin = Paint.Join.MITER
                if (s.filled) c.drawRect(r, fill)
                if (hasStroke) c.drawRect(r, stroke)
                stroke.strokeJoin = Paint.Join.ROUND
            }
            ShapeKind.ROUND_RECT -> {
                val rad = min(min(r.width(), r.height()) * 0.22f, 28f * dp)
                if (s.filled) c.drawRoundRect(r, rad, rad, fill)
                if (hasStroke) c.drawRoundRect(r, rad, rad, stroke)
            }
            ShapeKind.ELLIPSE -> {
                if (s.filled) c.drawOval(r, fill)
                if (hasStroke) c.drawOval(r, stroke)
            }
            ShapeKind.TRIANGLE -> {
                path.reset()
                path.moveTo(r.centerX(), r.top); path.lineTo(r.right, r.bottom); path.lineTo(r.left, r.bottom); path.close()
                if (s.filled) c.drawPath(path, fill)
                if (hasStroke) c.drawPath(path, stroke)
            }
            ShapeKind.STAR -> {
                path.reset()
                val cx = r.centerX(); val cy = r.centerY()
                val rx = r.width() / 2f; val ry = r.height() / 2f
                for (i in 0 until 10) {
                    val a = -Math.PI / 2 + i * Math.PI / 5
                    val k = if (i % 2 == 0) 1f else 0.45f
                    val x = cx + (cos(a) * rx * k).toFloat(); val y = cy + (sin(a) * ry * k).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                if (s.filled) c.drawPath(path, fill)
                if (hasStroke) c.drawPath(path, stroke)
            }
            ShapeKind.LINE -> {
                stroke.strokeWidth = s.strokeWidth.coerceAtLeast(1f)
                c.drawLine(s.x1, s.y1, s.x2, s.y2, stroke)
            }
            ShapeKind.ARROW -> {
                val w = s.strokeWidth.coerceAtLeast(1f)
                stroke.strokeWidth = w
                val len = hypot(s.x2 - s.x1, s.y2 - s.y1)
                val head = min(maxOf(14f * dp, w * 3.6f), len * 0.45f)
                val a = atan2(s.y2 - s.y1, s.x2 - s.x1)
                val spread = 0.5f
                path.reset()
                path.moveTo(s.x1, s.y1); path.lineTo(s.x2, s.y2)
                path.moveTo(s.x2 - head * cos(a - spread), s.y2 - head * sin(a - spread))
                path.lineTo(s.x2, s.y2)
                path.lineTo(s.x2 - head * cos(a + spread), s.y2 - head * sin(a + spread))
                c.drawPath(path, stroke)
            }
        }
    }

    private fun drawText(c: Canvas, t: TextItem, editing: Boolean, caretOn: Boolean, caret: Int) {
        val l = t.layout()
        t.bounds(r)
        if (t.placeholder && !editing) return
        if (t.bg) {
            fill.color = t.bgColor
            val rad = min(r.height() / 2f, t.size * 0.7f)
            c.drawRoundRect(r, rad, rad, fill)
        } else if (editing) {
            dash.color = 0x80FFFFFF.toInt()
            c.drawRect(r, dash)
            dash.color = SELECTION
        }
        t.paint.color = if (t.placeholder) (t.color and 0x00FFFFFF) or (0x70 shl 24) else t.color
        val save = c.save()
        c.translate(r.left + t.padH, r.top + t.padV)
        l.draw(c)
        if (editing && caretOn) {
            val off = if (t.placeholder) 0 else caret.coerceIn(0, t.text.length)
            val line = l.getLineForOffset(off)
            val x = l.getPrimaryHorizontal(off)
            stroke.color = SELECTION
            stroke.strokeWidth = (t.size * 0.08f).coerceAtLeast(1.5f * dp)
            c.drawLine(x, l.getLineTop(line).toFloat(), x, l.getLineBottom(line).toFloat(), stroke)
        }
        c.restoreToCount(save)
    }

    /** Selection chrome: dashed bounds + handles (and the rotation stalk). */
    fun drawSelection(c: Canvas, st: AnnState, item: AnnItem) {
        val hs = st.handles(item)
        val isLine = item is ShapeItem && item.kind.isLine
        if (!isLine) {
            item.bounds(r); st.inflateMin(r)
            val save = c.save()
            c.rotate(item.rot, r.centerX(), r.centerY())
            c.drawRect(r, dash)
            c.restoreToCount(save)
            // stalk
            st.handlePos(item, Handle.ROTATE, pt)
            val rx = pt[0]; val ry = pt[1]
            st.handlePos(item, 4, pt)
            stroke.color = SELECTION; stroke.strokeWidth = 1.5f * dp
            c.drawLine(pt[0], pt[1], rx, ry, stroke)
        }
        for (h in hs) {
            st.handlePos(item, h, pt)
            val rad = if (h == Handle.ROTATE) 8f * dp else 6.5f * dp
            fill.color = 0xFFFFFFFF.toInt()
            c.drawCircle(pt[0], pt[1], rad, fill)
            stroke.color = SELECTION; stroke.strokeWidth = 2f * dp
            c.drawCircle(pt[0], pt[1], rad, stroke)
            if (h == Handle.ROTATE) {
                // small circular arrow glyph
                stroke.strokeWidth = 1.5f * dp
                r.set(pt[0] - 4f * dp, pt[1] - 4f * dp, pt[0] + 4f * dp, pt[1] + 4f * dp)
                c.drawArc(r, -60f, 270f, false, stroke)
            }
        }
    }

    /**
     * Eyedropper loupe centred on the sample point (sx, sy): an ~8× pixel grid around it, crosshair centre cell, ring
     * tinted with the sampled colour and a hex label.
     */
    fun drawLoupe(c: Canvas, src: Bitmap, sx: Float, sy: Float, color: Int) {
        val radius = 55f * dp
        // ≈8× zoom: one screen pixel becomes an 8 px cell (at least 3 dp so the grid stays legible).
        val cellPx = maxOf(8f, 3f * dp)
        val cx = sx; val cy = sy
        val px0 = sx.toInt(); val py0 = sy.toInt()
        clip.reset()
        clip.addCircle(cx, cy, radius, Path.Direction.CW)
        val save = c.save()
        c.clipPath(clip)
        fill.color = 0xFF000000.toInt()
        c.drawCircle(cx, cy, radius, fill)
        val span = (radius / cellPx).toInt() + 1
        for (dy in -span..span) for (dx in -span..span) {
            val x = px0 + dx; val y = py0 + dy
            cell.color = if (x in 0 until src.width && y in 0 until src.height) src.getPixel(x, y) or (0xFF shl 24) else 0xFF000000.toInt()
            val l = cx + (dx - 0.5f) * cellPx; val t = cy + (dy - 0.5f) * cellPx
            c.drawRect(l, t, l + cellPx, t + cellPx, cell)
        }
        // grid
        stroke.color = 0x22000000; stroke.strokeWidth = 1f
        for (k in -span..span + 1) {
            val o = (k - 0.5f) * cellPx
            c.drawLine(cx + o, cy - radius, cx + o, cy + radius, stroke)
            c.drawLine(cx - radius, cy + o, cx + radius, cy + o, stroke)
        }
        c.restoreToCount(save)
        // centre cell
        stroke.strokeWidth = 2f * dp; stroke.color = 0xFF000000.toInt()
        c.drawRect(cx - cellPx / 2 - 1f * dp, cy - cellPx / 2 - 1f * dp, cx + cellPx / 2 + 1f * dp, cy + cellPx / 2 + 1f * dp, stroke)
        stroke.strokeWidth = 1.5f * dp; stroke.color = 0xFFFFFFFF.toInt()
        c.drawRect(cx - cellPx / 2, cy - cellPx / 2, cx + cellPx / 2, cy + cellPx / 2, stroke)
        // ring tinted with the sample
        stroke.color = color; stroke.strokeWidth = 7f * dp
        c.drawCircle(cx, cy, radius + 3.5f * dp, stroke)
        stroke.color = 0x99FFFFFF.toInt(); stroke.strokeWidth = 1f * dp
        c.drawCircle(cx, cy, radius + 7.5f * dp, stroke)
        stroke.color = 0x66000000; c.drawCircle(cx, cy, radius, stroke)
        // hex label pill above the loupe (below it when there's no room)
        hex(color)
        val tw = labelPaint.measureText(hexChars, 0, 7)
        val ph = 22f * dp
        val above = cy - radius - 14f * dp - ph > 0f
        val top = if (above) cy - radius - 14f * dp - ph else cy + radius + 14f * dp
        r.set(cx - tw / 2 - 10f * dp - 8f * dp, top, cx + tw / 2 + 10f * dp, top + ph)
        fill.color = 0xE00B0C10.toInt()
        c.drawRoundRect(r, ph / 2, ph / 2, fill)
        fill.color = color
        c.drawCircle(r.left + 11f * dp, r.centerY(), 5f * dp, fill)
        stroke.color = 0x66FFFFFF; stroke.strokeWidth = 1f * dp
        c.drawCircle(r.left + 11f * dp, r.centerY(), 5f * dp, stroke)
        c.drawText(hexChars, 0, 7, r.left + 20f * dp, r.centerY() + labelPaint.textSize * 0.36f, labelPaint)
    }

    private fun hex(color: Int) {
        val digits = "0123456789ABCDEF"
        hexChars[0] = '#'
        for (i in 0 until 6) hexChars[1 + i] = digits[(color shr (20 - i * 4)) and 0xF]
    }
}
