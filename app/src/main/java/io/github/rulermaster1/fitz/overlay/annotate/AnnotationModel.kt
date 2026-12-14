package io.github.rulermaster1.fitz.overlay.annotate

import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// =============================================================================================================
// Annotation model. Coordinates are screenshot pixels ("model px"); every item has a rotation (degrees) about the
// centre of its unrotated bounds.
// =============================================================================================================

internal enum class Tool(val label: String) { SELECT("Select"), PEN("Pen"), SHAPE("Shapes"), TEXT("Text") }

internal enum class ShapeKind(val label: String) {
    RECT("Rectangle"), ROUND_RECT("Rounded rectangle"), ELLIPSE("Ellipse"), LINE("Line"), ARROW("Arrow"),
    TRIANGLE("Triangle"), STAR("Star");

    val isLine: Boolean get() = this == LINE || this == ARROW
}

internal enum class AnnFont(val label: String) { FIGTREE("Figtree"), FRAUNCES("Fraunces"), MARTIAN("Martian Mono"), SERIF("Serif"), SANS("Sans") }

internal enum class ColorAttr(val label: String) {
    PEN("Pen colour"), STROKE("Border colour"), FILL("Fill colour"), TEXT("Text colour"), TEXT_BG("Background colour")
}

/** Common colours (ARGB): black, white, gold, navy (brand), red, orange, green, blue. */
internal val CommonColors = intArrayOf(
    0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFC93C.toInt(), 0xFF16213E.toInt(),
    0xFFFF3B30.toInt(), 0xFFFF9500.toInt(), 0xFF34C759.toInt(), 0xFF0A84FF.toInt(),
)
internal val CommonColorNames = arrayOf("Black", "White", "Gold", "Navy", "Red", "Orange", "Green", "Blue")

/** Resolves [AnnFont] (+ bold) to platform typefaces; shared by the live canvas and the flattened export. */
internal class AnnFonts(private val load: (AnnFont) -> Typeface) {
    private val cache = arrayOfNulls<Typeface>(AnnFont.entries.size * 2)
    fun typeface(f: AnnFont, bold: Boolean): Typeface {
        val i = f.ordinal * 2 + if (bold) 1 else 0
        cache[i]?.let { return it }
        val base = runCatching { load(f) }.getOrDefault(Typeface.DEFAULT)
        val t = if (bold) Typeface.create(base, 700, false) else Typeface.create(base, 400, false)
        cache[i] = t
        return t
    }
}

internal sealed class AnnItem(val id: Long) {
    var rot = 0f

    /** Unrotated bounds (model px). */
    abstract fun bounds(out: RectF)
    abstract fun copyItem(): AnnItem
    abstract fun translate(dx: Float, dy: Float)
    /** Maps the item from its current bounds to [to]; [corner] = proportional (scale) resize. */
    abstract fun setBounds(to: RectF, corner: Boolean)
    protected fun <T : AnnItem> T.withRot(from: AnnItem): T { rot = from.rot; return this }
}

internal class StrokeItem(id: Long, var color: Int, var width: Float, var highlighter: Boolean) : AnnItem(id) {
    var pts = FloatArray(128)
    var n = 0 // floats used
    val path = Path()
    private var dirty = true

    fun add(x: Float, y: Float) {
        if (n + 2 > pts.size) pts = pts.copyOf(pts.size * 2)
        pts[n++] = x; pts[n++] = y
        dirty = true
    }

    /** Quadratic smoothing through the midpoints of successive samples. */
    fun smoothedPath(): Path {
        if (!dirty) return path
        dirty = false
        path.reset()
        val count = n / 2
        if (count == 0) return path
        path.moveTo(pts[0], pts[1])
        if (count == 1) { path.lineTo(pts[0] + 0.01f, pts[1]); return path }
        for (i in 1 until count - 1) {
            val x = pts[i * 2]; val y = pts[i * 2 + 1]
            path.quadTo(x, y, (x + pts[i * 2 + 2]) / 2f, (y + pts[i * 2 + 3]) / 2f)
        }
        path.lineTo(pts[n - 2], pts[n - 1])
        return path
    }

    override fun bounds(out: RectF) {
        if (n == 0) { out.setEmpty(); return }
        var l = pts[0]; var t = pts[1]; var r = l; var b = t
        var i = 2
        while (i < n) { val x = pts[i]; val y = pts[i + 1]; if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y; i += 2 }
        out.set(l, t, r, b)
    }

    override fun copyItem() = StrokeItem(id, color, width, highlighter).also { it.pts = pts.copyOf(); it.n = n }.withRot(this)

    override fun translate(dx: Float, dy: Float) {
        var i = 0
        while (i < n) { pts[i] += dx; pts[i + 1] += dy; i += 2 }
        dirty = true
    }

    override fun setBounds(to: RectF, corner: Boolean) {
        val b = RectF(); bounds(b)
        val sx = if (b.width() < 1f) 1f else to.width() / b.width()
        val sy = if (b.height() < 1f) 1f else to.height() / b.height()
        var i = 0
        while (i < n) {
            pts[i] = to.left + (pts[i] - b.left) * sx
            pts[i + 1] = to.top + (pts[i + 1] - b.top) * sy
            i += 2
        }
        if (corner) width = (width * sqrt(abs(sx * sy))).coerceIn(0.5f, 400f)
        dirty = true
    }
}

internal class ShapeItem(
    id: Long, var kind: ShapeKind,
    var x1: Float, var y1: Float, var x2: Float, var y2: Float,
    var strokeColor: Int, var strokeWidth: Float, var filled: Boolean, var fillColor: Int,
) : AnnItem(id) {
    override fun bounds(out: RectF) { out.set(min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2)) }
    override fun copyItem() = ShapeItem(id, kind, x1, y1, x2, y2, strokeColor, strokeWidth, filled, fillColor).withRot(this)
    override fun translate(dx: Float, dy: Float) { x1 += dx; x2 += dx; y1 += dy; y2 += dy }
    override fun setBounds(to: RectF, corner: Boolean) {
        val b = RectF(); bounds(b)
        fun mx(x: Float) = if (b.width() < 0.5f) to.centerX() else to.left + (x - b.left) / b.width() * to.width()
        fun my(y: Float) = if (b.height() < 0.5f) to.centerY() else to.top + (y - b.top) / b.height() * to.height()
        x1 = mx(x1); x2 = mx(x2); y1 = my(y1); y2 = my(y2)
    }
}

internal class TextItem(
    id: Long, private val fonts: AnnFonts,
    var cx: Float, var cy: Float, var text: String,
    var font: AnnFont, var size: Float, var color: Int, var bold: Boolean,
    var bg: Boolean, var bgColor: Int, var boxW: Float, var autoW: Boolean, val maxW: Float,
) : AnnItem(id) {
    val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private var layout: StaticLayout? = null
    private var fontKey = -1
    var placeholder = false

    val padH: Float get() = size * 0.45f
    val padV: Float get() = size * 0.22f

    /** Layout for the current text/box (cached). Empty text lays out a placeholder for sizing. */
    private var kText: String? = null
    private var kSize = -1f
    private var kBoxW = -1f
    private var kAuto = false

    fun layout(): StaticLayout {
        val fk = font.ordinal * 2 + if (bold) 1 else 0
        val l = layout
        // Cheap identity checks first: no allocation on the per-frame path.
        if (l != null && fk == fontKey && text === kText && size == kSize && boxW == kBoxW && autoW == kAuto) return l
        val shown = text.ifEmpty { "Type here" }
        placeholder = text.isEmpty()
        if (fk != fontKey) {
            fontKey = fk
            paint.typeface = fonts.typeface(font, bold)
            // Bundled fonts are variable: drive the weight axis directly (ignored by static fonts).
            paint.fontVariationSettings = if (bold) "'wght' 700" else "'wght' 400"
        }
        paint.textSize = size
        if (autoW) {
            var w = 0f
            for (line in shown.split('\n')) w = max(w, paint.measureText(line))
            boxW = min(maxW, w + 2 * padH + size * 0.3f).coerceAtLeast(size * 2f)
        }
        val inner = max(1, (boxW - 2 * padH).toInt())
        kText = text; kSize = size; kBoxW = boxW; kAuto = autoW
        return StaticLayout.Builder.obtain(shown, 0, shown.length, paint, inner).setIncludePad(false).build().also { layout = it }
    }

    override fun bounds(out: RectF) {
        val h = layout().height + 2 * padV
        out.set(cx - boxW / 2f, cy - h / 2f, cx + boxW / 2f, cy + h / 2f)
    }

    override fun copyItem() = TextItem(id, fonts, cx, cy, text, font, size, color, bold, bg, bgColor, boxW, autoW, maxW).withRot(this)
    override fun translate(dx: Float, dy: Float) { cx += dx; cy += dy }
    override fun setBounds(to: RectF, corner: Boolean) {
        if (corner) {
            val s = (to.width() / boxW).coerceIn(0.05f, 20f)
            size = (size * s).coerceIn(6f, 600f)
            if (!autoW) boxW *= s
        } else {
            boxW = to.width().coerceAtLeast(size * 1.5f)
            autoW = false
        }
        cx = to.centerX(); cy = to.centerY()
    }
}

/** Handle ids: 0..7 resize (corners then sides), ROTATE, P1/P2 line endpoints. */
internal object Handle {
    const val NONE = -1
    const val ROTATE = 100
    const val P1 = 101
    const val P2 = 102
    /** (sx, sy) per resize handle: tl, tr, br, bl, t, r, b, l. */
    val SX = intArrayOf(-1, 1, 1, -1, 0, 1, 0, -1)
    val SY = intArrayOf(-1, -1, 1, 1, -1, 0, 1, 0)
}

private sealed interface Drag {
    data object None : Drag
    data object Dropper : Drag
    class NewStroke(val item: StrokeItem) : Drag
    class NewShape(val sx: Float, val sy: Float) : Drag { var item: ShapeItem? = null }
    class Move(val item: AnnItem, var lx: Float, var ly: Float, val wasSelected: Boolean) : Drag
    class Resize(val item: AnnItem, val h: Int, val r0: RectF, val cx: Float, val cy: Float) : Drag
    class Rotate(val item: AnnItem, val cx: Float, val cy: Float, val a0: Float, val rot0: Float) : Drag
    class Endpoint(val item: ShapeItem, val first: Boolean) : Drag
    data object Empty : Drag
}

/**
 * All annotator state. [version] is bumped on every visual change; the canvas reads it in the draw pass only.
 * [dp] = model px per dp.
 */
@Stable
internal class AnnState(val shot: android.graphics.Bitmap, val dp: Float, val fonts: AnnFonts) {
    val items = ArrayList<AnnItem>()
    var version by mutableIntStateOf(0)
    var tool by mutableStateOf(Tool.PEN)
    var selectedId by mutableStateOf<Long?>(null)
    var editingId by mutableStateOf<Long?>(null)
    var editValue by mutableStateOf(TextFieldValue(""))
    /** Bumped to ask the hidden text field to take focus + show the IME. */
    var imeRequest by mutableLongStateOf(0L)
    var panelOpen by mutableStateOf(true)

    // Pen
    var penColor by mutableIntStateOf(0xFFFF3B30.toInt())
    var penWidthDp by mutableFloatStateOf(6f)
    var highlighter by mutableStateOf(false)
    // Shapes
    var shapeKind by mutableStateOf(ShapeKind.RECT)
    var shapeStrokeColor by mutableIntStateOf(0xFFFF3B30.toInt())
    var shapeStrokeDp by mutableFloatStateOf(4f)
    var shapeFilled by mutableStateOf(false)
    var shapeFillColor by mutableIntStateOf(0x66FFCC00)
    // Text
    var textFont by mutableStateOf(AnnFont.FIGTREE)
    var textSizeSp by mutableFloatStateOf(24f)
    var textColor by mutableIntStateOf(0xFFFFFFFF.toInt())
    var textBold by mutableStateOf(true)
    var textBg by mutableStateOf(true)
    var textBgColor by mutableIntStateOf(0xD90B0C10.toInt())

    // Colour picking
    var picker by mutableStateOf<ColorAttr?>(null)
    var dropper by mutableStateOf<ColorAttr?>(null)
    /** Eyedropper sample point (model px) or null while the finger is up. Read in draw only. */
    var dropX by mutableFloatStateOf(-1f)
    var dropY by mutableFloatStateOf(-1f)
    var dropColor by mutableIntStateOf(0)
    val recent = mutableStateListOf<Int>()
    var onDropperTick: (() -> Unit)? = null
    /** Screenshot + annotations, rebuilt when the eyedropper starts. */
    var composite: android.graphics.Bitmap? = null
    var buildComposite: (() -> android.graphics.Bitmap?)? = null

    // Undo
    private val undo = ArrayList<List<AnnItem>>()
    private val redo = ArrayList<List<AnnItem>>()
    var canUndo by mutableStateOf(false)
    var canRedo by mutableStateOf(false)
    private var lastSnapKey: String? = null
    private var lastSnapAt = 0L

    private var nextId = 1L
    private var drag: Drag = Drag.None
    private var pendingSnap = false
    private val tmp = RectF()
    private val tmp2 = RectF()
    val maxTextW: Float get() = shot.width - 48f * dp

    fun bump() { version++ }

    val selected: AnnItem? get() = selectedId?.let { id -> items.firstOrNull { it.id == id } }
    val editing: TextItem? get() = editingId?.let { id -> items.firstOrNull { it.id == id } as? TextItem }

    // ---- undo ---------------------------------------------------------------------------------------------------

    fun snapshot(key: String? = null) {
        val now = System.currentTimeMillis()
        if (key != null && key == lastSnapKey && now - lastSnapAt < 900) { lastSnapAt = now; return }
        lastSnapKey = key; lastSnapAt = now
        undo.add(items.map { it.copyItem() })
        if (undo.size > 60) undo.removeAt(0)
        redo.clear()
        canUndo = true; canRedo = false
    }

    fun undo() {
        if (undo.isEmpty()) return
        stopEditing(commit = false)
        redo.add(items.map { it.copyItem() })
        items.clear(); items.addAll(undo.removeAt(undo.lastIndex))
        afterHistory()
    }

    fun redo() {
        if (redo.isEmpty()) return
        stopEditing(commit = false)
        undo.add(items.map { it.copyItem() })
        items.clear(); items.addAll(redo.removeAt(redo.lastIndex))
        afterHistory()
    }

    private fun afterHistory() {
        lastSnapKey = null
        if (selected == null) selectedId = null
        canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty()
        bump()
    }

    fun clearAll() {
        if (items.isEmpty()) return
        stopEditing(commit = false)
        snapshot()
        items.clear(); selectedId = null
        bump()
    }

    fun deleteSelected() {
        val s = selected ?: return
        if (editingId == s.id) editingId = null
        snapshot()
        items.remove(s); selectedId = null
        bump()
    }

    /** Back: close the picker / eyedropper / text edit / selection first. False = nothing left (cancel). */
    fun back(): Boolean {
        when {
            picker != null -> picker = null
            dropper != null -> { dropper = null; dropX = -1f }
            editingId != null -> stopEditing()
            selectedId != null -> select(null)
            else -> return false
        }
        bump()
        return true
    }

    // ---- tools / selection ----------------------------------------------------------------------------------------

    fun chooseTool(t: Tool) {
        if (tool == t) { panelOpen = !panelOpen; return }
        stopEditing()
        tool = t
        panelOpen = true
        val s = selected
        val keep = when (t) {
            Tool.SELECT -> true
            Tool.PEN -> s is StrokeItem
            Tool.SHAPE -> s is ShapeItem
            Tool.TEXT -> s is TextItem
        }
        if (!keep) selectedId = null
        bump()
    }

    fun select(item: AnnItem?) {
        selectedId = item?.id
        when (item) {
            is StrokeItem -> { penColor = item.color; penWidthDp = item.width / dp; highlighter = item.highlighter }
            is ShapeItem -> { shapeKind = item.kind; shapeStrokeColor = item.strokeColor; shapeStrokeDp = item.strokeWidth / dp; shapeFilled = item.filled; shapeFillColor = item.fillColor }
            is TextItem -> { textFont = item.font; textSizeSp = item.size / dp; textColor = item.color; textBold = item.bold; textBg = item.bg; textBgColor = item.bgColor }
            null -> Unit
        }
        bump()
    }

    /** Applies an option change to the default and to the selected item of the matching kind. */
    fun edit(key: String, apply: (AnnItem) -> Boolean) {
        val s = selected ?: return
        snapshot("$key:${s.id}")
        if (apply(s)) bump()
    }

    fun colorOf(a: ColorAttr): Int = when (a) {
        ColorAttr.PEN -> penColor
        ColorAttr.STROKE -> shapeStrokeColor
        ColorAttr.FILL -> shapeFillColor
        ColorAttr.TEXT -> textColor
        ColorAttr.TEXT_BG -> textBgColor
    }

    fun setColor(a: ColorAttr, c: Int, remember: Boolean = true) {
        when (a) {
            ColorAttr.PEN -> { penColor = c; edit("pc") { (it as? StrokeItem)?.apply { color = c } != null } }
            ColorAttr.STROKE -> { shapeStrokeColor = c; edit("sc") { (it as? ShapeItem)?.apply { strokeColor = c } != null } }
            ColorAttr.FILL -> { shapeFillColor = c; shapeFilled = true; edit("fc") { (it as? ShapeItem)?.apply { fillColor = c; filled = true } != null } }
            ColorAttr.TEXT -> { textColor = c; edit("tc") { (it as? TextItem)?.apply { color = c } != null } }
            ColorAttr.TEXT_BG -> { textBgColor = c; textBg = true; edit("tb") { (it as? TextItem)?.apply { bgColor = c; bg = true } != null } }
        }
        if (remember) {
            recent.remove(c); recent.add(0, c)
            while (recent.size > 8) recent.removeAt(recent.lastIndex)
        }
        bump()
    }

    // ---- text editing ---------------------------------------------------------------------------------------------

    fun startEditing(t: TextItem, caret: Int = t.text.length) {
        if (editingId != t.id) snapshot()
        selectedId = t.id
        select(t)
        editingId = t.id
        editValue = TextFieldValue(t.text, TextRange(caret.coerceIn(0, t.text.length)))
        imeRequest = System.nanoTime()
        bump()
    }

    fun onEditValue(v: TextFieldValue) {
        val t = editing ?: return
        editValue = v
        t.text = v.text
        bump()
    }

    fun stopEditing(commit: Boolean = true) {
        val t = editing
        editingId = null
        if (t != null && t.text.isBlank() && commit) { items.remove(t); if (selectedId == t.id) selectedId = null }
        bump()
    }

    // ---- geometry helpers -----------------------------------------------------------------------------------------

    /** Rotates (x, y) by [deg] about (cx, cy) into [out] (x, y). */
    private fun rotate(x: Float, y: Float, cx: Float, cy: Float, deg: Float, out: FloatArray) {
        val r = Math.toRadians(deg.toDouble())
        val c = cos(r).toFloat(); val s = sin(r).toFloat()
        val dx = x - cx; val dy = y - cy
        out[0] = cx + dx * c - dy * s
        out[1] = cy + dx * s + dy * c
    }
    private val pt = FloatArray(2)

    /** Screen-space position of handle [h] for [item] into [out]. */
    fun handlePos(item: AnnItem, h: Int, out: FloatArray) {
        if (item is ShapeItem && item.kind.isLine) {
            if (h == Handle.P1) { out[0] = item.x1; out[1] = item.y1 } else { out[0] = item.x2; out[1] = item.y2 }
            return
        }
        item.bounds(tmp)
        inflateMin(tmp)
        val cx = tmp.centerX(); val cy = tmp.centerY()
        val lx: Float; val ly: Float
        if (h == Handle.ROTATE) { lx = cx; ly = tmp.top - 30f * dp }
        else {
            lx = when (Handle.SX[h]) { -1 -> tmp.left; 1 -> tmp.right; else -> cx }
            ly = when (Handle.SY[h]) { -1 -> tmp.top; 1 -> tmp.bottom; else -> cy }
        }
        rotate(lx, ly, cx, cy, item.rot, out)
    }

    /** Handles shown for [item]. */
    fun handles(item: AnnItem): IntArray = when {
        item is ShapeItem && item.kind.isLine -> intArrayOf(Handle.P1, Handle.P2)
        item is TextItem -> intArrayOf(0, 1, 2, 3, 5, 7, Handle.ROTATE)
        else -> intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, Handle.ROTATE)
    }

    /** Gives tiny bounds a minimum visual size (dots, straight strokes). */
    fun inflateMin(r: RectF) {
        val m = 12f * dp
        if (r.width() < m) { val c = r.centerX(); r.left = c - m / 2; r.right = c + m / 2 }
        if (r.height() < m) { val c = r.centerY(); r.top = c - m / 2; r.bottom = c + m / 2 }
    }

    private fun hitHandle(item: AnnItem, x: Float, y: Float): Int {
        val r = 24f * dp
        var best = Handle.NONE; var bd = Float.MAX_VALUE
        for (h in handles(item)) {
            handlePos(item, h, pt)
            val d = hypot(pt[0] - x, pt[1] - y)
            if (d < r && d < bd) { bd = d; best = h }
        }
        return best
    }

    fun hit(item: AnnItem, x: Float, y: Float): Boolean {
        val tol = 14f * dp
        item.bounds(tmp)
        rotate(x, y, tmp.centerX(), tmp.centerY(), -item.rot, pt)
        val px = pt[0]; val py = pt[1]
        return when (item) {
            is StrokeItem -> {
                tmp2.set(tmp); tmp2.inset(-(tol + item.width / 2), -(tol + item.width / 2))
                if (!tmp2.contains(px, py)) return false
                val lim = tol + item.width / 2
                val p = item.pts
                if (item.n == 2) return hypot(p[0] - px, p[1] - py) < lim
                var i = 0
                while (i + 3 < item.n) {
                    if (segDist(px, py, p[i], p[i + 1], p[i + 2], p[i + 3]) < lim) return true
                    i += 2
                }
                false
            }
            is ShapeItem -> if (item.kind.isLine) segDist(px, py, item.x1, item.y1, item.x2, item.y2) < tol + item.strokeWidth / 2
            else { tmp.inset(-tol, -tol); tmp.contains(px, py) }
            is TextItem -> { tmp.inset(-tol / 2, -tol / 2); tmp.contains(px, py) }
        }
    }

    private fun segDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        val t = if (l2 < 1e-3f) 0f else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    private fun topHit(x: Float, y: Float): AnnItem? {
        for (i in items.indices.reversed()) if (hit(items[i], x, y)) return items[i]
        return null
    }

    // ---- gestures (model px) --------------------------------------------------------------------------------------

    fun onDown(x: Float, y: Float) {
        pendingSnap = false
        if (dropper != null) {
            composite = buildComposite?.invoke()
            drag = Drag.Dropper
            sample(x, y)
            return
        }
        val sel = selected
        if (sel != null) {
            val h = hitHandle(sel, x, y)
            if (h != Handle.NONE) {
                if (editingId != null && editingId != sel.id) stopEditing()
                pendingSnap = true
                sel.bounds(tmp)
                drag = when (h) {
                    Handle.ROTATE -> Drag.Rotate(sel, tmp.centerX(), tmp.centerY(), angle(x - tmp.centerX(), y - tmp.centerY()), sel.rot)
                    Handle.P1, Handle.P2 -> Drag.Endpoint(sel as ShapeItem, h == Handle.P1)
                    else -> Drag.Resize(sel, h, RectF(tmp), tmp.centerX(), tmp.centerY())
                }
                return
            }
            if (hit(sel, x, y)) { pendingSnap = true; drag = Drag.Move(sel, x, y, wasSelected = true); return }
        }
        when (tool) {
            Tool.SELECT -> {
                stopEditing()
                val h = topHit(x, y)
                select(h)
                drag = if (h != null) { pendingSnap = true; Drag.Move(h, x, y, wasSelected = false) } else Drag.Empty
            }
            Tool.PEN -> {
                stopEditing()
                if (selectedId != null) select(null)
                snapshot()
                val s = StrokeItem(nextId++, penColor, penWidthDp * dp, highlighter)
                s.add(x, y)
                items.add(s)
                drag = Drag.NewStroke(s)
                bump()
            }
            Tool.SHAPE -> {
                drag = Drag.NewShape(x, y)
            }
            Tool.TEXT -> {
                val h = topHit(x, y) as? TextItem
                if (h != null) {
                    if (editingId != null && editingId != h.id) stopEditing()
                    select(h); pendingSnap = true
                    drag = Drag.Move(h, x, y, wasSelected = false)
                } else drag = Drag.Empty
            }
        }
    }

    fun onMove(x: Float, y: Float) {
        when (val d = drag) {
            Drag.Dropper -> sample(x, y)
            is Drag.NewStroke -> {
                val s = d.item
                val lx = s.pts[s.n - 2]; val ly = s.pts[s.n - 1]
                if (hypot(x - lx, y - ly) >= 1.5f * dp) { s.add(x, y); bump() }
            }
            is Drag.NewShape -> {
                var item = d.item
                if (item == null) {
                    stopEditing()
                    snapshot()
                    item = ShapeItem(nextId++, shapeKind, d.sx, d.sy, x, y, shapeStrokeColor, shapeStrokeDp * dp, shapeFilled, shapeFillColor)
                    items.add(item); d.item = item
                    selectedId = item.id
                }
                item.x2 = x; item.y2 = y
                bump()
            }
            is Drag.Move -> {
                snapIfPending()
                d.item.translate(x - d.lx, y - d.ly)
                d.lx = x; d.ly = y
                bump()
            }
            is Drag.Rotate -> {
                snapIfPending()
                var r = d.rot0 + (angle(x - d.cx, y - d.cy) - d.a0)
                r = ((r % 360f) + 360f) % 360f
                for (snap in floatArrayOf(0f, 90f, 180f, 270f, 360f)) if (abs(r - snap) < 4f) r = snap % 360f
                d.item.rot = r
                bump()
            }
            is Drag.Endpoint -> {
                snapIfPending()
                if (d.first) { d.item.x1 = x; d.item.y1 = y } else { d.item.x2 = x; d.item.y2 = y }
                bump()
            }
            is Drag.Resize -> { snapIfPending(); resize(d, x, y); bump() }
            else -> Unit
        }
    }

    /** [tap] = the finger never left touch slop. */
    fun onUp(x: Float, y: Float, tap: Boolean) {
        when (val d = drag) {
            Drag.Dropper -> {
                val a = dropper
                if (a != null && dropX >= 0f) { setColor(a, dropColor); onDropperTick?.invoke() }
                dropper = null
                dropX = -1f; dropY = -1f
                composite = null
            }
            is Drag.NewShape -> if (d.item == null && tap) {
                val h = topHit(x, y)
                select(h)
            }
            is Drag.Move -> if (tap) {
                val t = d.item
                if (t is TextItem && (tool == Tool.TEXT || (d.wasSelected && tool == Tool.SELECT))) {
                    if (editingId == t.id) startEditing(t, caretAt(t, x, y)) else startEditing(t)
                }
            }
            Drag.Empty -> if (tap) {
                if (tool == Tool.TEXT) {
                    if (editingId != null || selectedId != null) { stopEditing(); select(null) }
                    else createText(x, y)
                } else { stopEditing(); select(null) }
            }
            else -> Unit
        }
        drag = Drag.None
        bump()
    }

    private fun snapIfPending() { if (pendingSnap) { pendingSnap = false; snapshot() } }

    private fun createText(x: Float, y: Float) {
        snapshot()
        val t = TextItem(
            nextId++, fonts, x, y, "", textFont, textSizeSp * dp, textColor, textBold, textBg, textBgColor,
            boxW = 0f, autoW = true, maxW = maxTextW,
        )
        t.layout()
        // Keep the box on screen.
        t.cx = t.cx.coerceIn(t.boxW / 2f + 8f * dp, shot.width - t.boxW / 2f - 8f * dp)
        items.add(t)
        editingId = null
        startEditing(t)
    }

    /** Caret offset for a tap at (x, y) inside [t]. */
    private fun caretAt(t: TextItem, x: Float, y: Float): Int {
        t.bounds(tmp)
        rotate(x, y, tmp.centerX(), tmp.centerY(), -t.rot, pt)
        val l = t.layout()
        if (t.placeholder) return 0
        val line = l.getLineForVertical((pt[1] - tmp.top - t.padV).toInt())
        return l.getOffsetForHorizontal(line, pt[0] - tmp.left - t.padH).coerceIn(0, t.text.length)
    }

    private fun angle(dx: Float, dy: Float) = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()

    private fun resize(d: Drag.Resize, x: Float, y: Float) {
        val item = d.item
        rotate(x, y, d.cx, d.cy, -item.rot, pt)
        val qx = pt[0]; val qy = pt[1]
        val r0 = d.r0
        val sx = Handle.SX[d.h]; val sy = Handle.SY[d.h]
        val minS = 8f * dp
        val r = RectF(r0)
        val corner = sx != 0 && sy != 0
        val proportional = corner && item !is ShapeItem
        if (proportional) {
            val ax = if (sx < 0) r0.right else r0.left
            val ay = if (sy < 0) r0.bottom else r0.top
            val cx0 = if (sx < 0) r0.left else r0.right
            val cy0 = if (sy < 0) r0.top else r0.bottom
            val vx = cx0 - ax; val vy = cy0 - ay
            val l2 = max(1f, vx * vx + vy * vy)
            val s = (((qx - ax) * vx + (qy - ay) * vy) / l2).coerceAtLeast(minS / max(1f, hypot(vx, vy)))
            val nx = ax + vx * s; val ny = ay + vy * s
            r.set(min(ax, nx), min(ay, ny), max(ax, nx), max(ay, ny))
        } else {
            if (sx < 0) r.left = min(qx, r0.right - minS)
            if (sx > 0) r.right = max(qx, r0.left + minS)
            if (sy < 0) r.top = min(qy, r0.bottom - minS)
            if (sy > 0) r.bottom = max(qy, r0.top + minS)
        }
        // Keep the opposite edge fixed on screen: re-centre through the rotation about the original centre.
        rotate(r.centerX(), r.centerY(), d.cx, d.cy, item.rot, pt)
        r.offset(pt[0] - r.centerX(), pt[1] - r.centerY())
        item.setBounds(r, corner)
    }

    private fun sample(x: Float, y: Float) {
        val bmp = composite ?: shot
        val sx = x.coerceIn(0f, bmp.width - 1f)
        val sy = (y - 56f * dp).coerceIn(0f, bmp.height - 1f)
        dropX = sx; dropY = sy
        val c = bmp.getPixel(sx.toInt(), sy.toInt()) or (0xFF shl 24)
        dropColor = c
        bump()
    }
}
