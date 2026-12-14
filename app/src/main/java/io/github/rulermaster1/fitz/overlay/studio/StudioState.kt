package io.github.rulermaster1.fitz.overlay.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.webkit.WebView
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import io.github.rulermaster1.fitz.applet.AppletEditor
import io.github.rulermaster1.fitz.applet.AppletHost
import io.github.rulermaster1.fitz.applet.AppletKit
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Applet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max

internal enum class StudioMode { VIEW, PICK, ANNOTATE }

/** One queued / running change request. */
internal data class StudioEdit(
    val instruction: String,
    val picks: List<PickInfo>,
    val imageJpeg: ByteArray?,
    val annotated: Boolean,
    val fixError: String? = null,
) {
    val title: String get() = instruction.ifBlank { if (fixError != null) "Fix the crash" else "Improve the picked elements" }
}

internal data class StudioToast(
    val text: String,
    val undoIndex: Int?,
    val committedAt: Long?,
    val id: Long = System.nanoTime(),
)

/** All Applet Studio UI state; edits run on [Graph.scope] so closing the Studio never loses one in flight. */
@Stable
internal class StudioState(val appletId: String) {
    var mode by mutableStateOf(StudioMode.PICK)
    val picks = mutableStateListOf<PickInfo>()
    /** Latest on-screen rect per picked selector (CSS px in the preview). */
    val rects = mutableStateMapOf<String, CssRect>()
    var hover by mutableStateOf<PickInfo?>(null)
    var input by mutableStateOf(TextFieldValue(""))
    var annotation by mutableStateOf<Bitmap?>(null)

    var running by mutableStateOf<StudioEdit?>(null)
    var status by mutableStateOf("")
    var progress by mutableFloatStateOf(0f)
    val queue = mutableStateListOf<StudioEdit>()
    var error by mutableStateOf<Pair<String, StudioEdit>?>(null)
    var toast by mutableStateOf<StudioToast?>(null)

    var timelineOpen by mutableStateOf(false)
    /** Version index being previewed (null = current). */
    var scrub by mutableStateOf<Int?>(null)
    var menu by mutableStateOf<String?>(null)
    var renameOpen by mutableStateOf(false)
    var sourceOpen by mutableStateOf(false)
    var reloadKey by mutableIntStateOf(0)

    /** The preview's live host (null while reloading). */
    var host: AppletHost? = null
    val web: WebView? get() = host?.webView
    private var job: Job? = null

    fun togglePick(p: PickInfo) {
        val i = picks.indexOfFirst { it.selector == p.selector }
        if (i >= 0) { picks.removeAt(i); rects.remove(p.selector) } else if (picks.size < 9) { picks += p; rects[p.selector] = p.rect }
    }

    fun removePick(p: PickInfo) { picks.removeAll { it.selector == p.selector }; rects.remove(p.selector) }

    fun replacePick(old: PickInfo, new: PickInfo) {
        val i = picks.indexOfFirst { it.selector == old.selector }
        if (i < 0 || picks.any { it.selector == new.selector }) return
        picks[i] = new; rects.remove(old.selector); rects[new.selector] = new.rect
    }

    /** Composer send / quick action. [quick] prefixes a canned instruction. */
    fun submit(quick: String? = null, fixError: String? = null) {
        val typed = input.text.trim()
        val instruction = when {
            quick != null && typed.isNotEmpty() -> "$quick — $typed"
            quick != null -> quick
            else -> typed
        }
        if (instruction.isBlank() && fixError == null && annotation == null && picks.isEmpty()) return
        val ann = annotation
        val pickList = picks.toList()
        val w = web
        input = TextFieldValue("")
        annotation = null
        error = null
        Graph.scope.launch(Dispatchers.Main) {
            val shot = ann?.let { jpeg(it) } ?: w?.let { v -> capturePreview(v)?.let { b -> jpeg(withBadges(b, v.resources.displayMetrics.density)).also { b.recycle() } } }
            val e = StudioEdit(instruction, pickList, shot, annotated = ann != null, fixError = fixError)
            if (running != null) queue += e else start(e)
        }
    }

    fun retry() { val e = error?.second ?: return; error = null; if (running != null) queue += e else start(e) }

    private fun start(e: StudioEdit) {
        running = e
        status = if (e.fixError != null) "Looking for the crash" else "Reading the applet"
        progress = 0.04f
        toast = null
        scrub = null
        val req = AppletEditor.Request(
            appletId = appletId,
            instruction = e.instruction,
            picks = e.picks.mapIndexed { i, p -> p.toPicked(i + 1) },
            imageJpeg = e.imageJpeg,
            annotated = e.annotated,
            fixError = e.fixError,
        )
        job = Graph.scope.launch(Dispatchers.IO) {
            val r = runCatching {
                AppletEditor.run(req) { s, p -> Graph.scope.launch(Dispatchers.Main) { if (running === e) { status = s; progress = max(progress, p) } } }
            }
            withContext(Dispatchers.Main) {
                running = null
                r.onSuccess { res ->
                    toast = StudioToast(
                        if (res.changed && res.undoIndex != null) "v${res.version} · ${res.summary}" else res.summary,
                        res.undoIndex, res.committedAt,
                    )
                }.onFailure { t ->
                    if (t is kotlinx.coroutines.CancellationException) return@onFailure
                    error = (t.message?.take(200) ?: "Something went wrong") to e
                }
                if (queue.isNotEmpty()) start(queue.removeAt(0))
            }
        }
    }

    fun cancelRunning() {
        job?.cancel(); job = null
        running = null
        queue.clear()
    }

    fun undo(t: StudioToast) {
        val idx = t.undoIndex ?: return
        val a = Graph.applets.get(appletId) ?: return
        if (t.committedAt != null && a.updatedAt != t.committedAt) { toast = StudioToast("Newer changes since — use the timeline", null, null); return }
        runCatching { AppletKit.restoreVersion(appletId, idx) }
        toast = StudioToast("Undone", null, null)
    }

    fun restore(index: Int) {
        runCatching { AppletKit.restoreVersion(appletId, index) }
        scrub = null
        timelineOpen = false
        toast = StudioToast("Restored v${index + 1}", null, null)
    }

    // ---- images --------------------------------------------------------------------------------------------

    /** Draws the picks' outlines and numbered badges onto a preview capture (what the model sees). */
    fun withBadges(b: Bitmap, density: Float): Bitmap {
        if (picks.isEmpty()) return b
        val out = b.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * density; color = 0xFFFFC93C.toInt() }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFC93C.toInt() }
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF16213E.toInt(); textSize = 12f * density; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
        picks.forEachIndexed { i, p ->
            val r = rects[p.selector] ?: p.rect
            val rf = RectF(r.x * density, r.y * density, (r.x + r.w) * density, (r.y + r.h) * density)
            c.drawRoundRect(rf, 6 * density, 6 * density, stroke)
            val cx = rf.left + 2 * density; val cy = rf.top + 2 * density
            c.drawCircle(cx, cy, 10 * density, dot)
            c.drawText("${i + 1}", cx, cy + 4.2f * density, txt)
        }
        return out
    }

    companion object {
        fun captureWeb(web: WebView): Bitmap? {
            val w = web.width; val h = web.height
            if (w <= 0 || h <= 0) return null
            return runCatching {
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { web.draw(Canvas(it)) }
            }.getOrNull()
        }

        /**
         * Pixel-exact capture of the preview as composited on screen (a software draw misses GPU canvases such as
         * f-chart): PixelCopy of the window region on API 34+, else the accessibility screenshot cropped; software draw last.
         */
        suspend fun capturePreview(view: android.view.View): Bitmap? {
            val w = view.width; val h = view.height
            if (w <= 0 || h <= 0 || !view.isAttachedToWindow) return captureWeb(view as WebView)
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                val loc = IntArray(2).also { view.getLocationInWindow(it) }
                val got = kotlinx.coroutines.withTimeoutOrNull(1500) {
                    kotlinx.coroutines.suspendCancellableCoroutine<Bitmap?> { cont ->
                        runCatching {
                            val req = android.view.PixelCopy.Request.Builder.ofWindow(view)
                                .setSourceRect(android.graphics.Rect(loc[0], loc[1], loc[0] + w, loc[1] + h)).build()
                            android.view.PixelCopy.request(req, { it.run() }) { r ->
                                if (cont.isActive) cont.resumeWith(Result.success(if (r.status == android.view.PixelCopy.SUCCESS) r.bitmap else null))
                            }
                        }.onFailure { if (cont.isActive) cont.resumeWith(Result.success(null)) }
                    }
                }
                if (got != null) return if (got.config == Bitmap.Config.HARDWARE) got.copy(Bitmap.Config.ARGB_8888, false) else got
            }
            val shot = kotlinx.coroutines.withTimeoutOrNull(2000) { runCatching { io.github.rulermaster1.fitz.device.FitzAccessibilityService.instance?.captureScreen() }.getOrNull() }
            if (shot != null) {
                val loc = IntArray(2).also { view.getLocationOnScreen(it) }
                val soft = if (shot.config == Bitmap.Config.HARDWARE) shot.copy(Bitmap.Config.ARGB_8888, false) else shot
                val l = loc[0].coerceIn(0, soft.width - 1); val t = loc[1].coerceIn(0, soft.height - 1)
                val cw = w.coerceAtMost(soft.width - l); val ch = h.coerceAtMost(soft.height - t)
                if (cw > 0 && ch > 0) return runCatching { Bitmap.createBitmap(soft, l, t, cw, ch) }.getOrNull()
            }
            return captureWeb(view as WebView)
        }

        fun jpeg(b: Bitmap, longEdge: Int = 1280): ByteArray? = runCatching {
            val long = max(b.width, b.height)
            val s = if (long > longEdge) longEdge.toFloat() / long else 1f
            val scaled = if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true) else b
            val out = ByteArrayOutputStream()
            // JPEG has no alpha: flatten onto the stage colour.
            val flat = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
            Canvas(flat).apply { drawColor(0xFF0B0C10.toInt()); drawBitmap(scaled, 0f, 0f, null) }
            flat.compress(Bitmap.CompressFormat.JPEG, 85, out)
            flat.recycle()
            if (scaled !== b) scaled.recycle()
            out.toByteArray()
        }.getOrNull()

        /** Rewrites the manifest's `name:` (so later edits keep the new name); unchanged if there is none. */
        fun renameHtml(html: String, name: String): String {
            val m = Regex("""<!--([\s\S]*?)-->""").find(html) ?: return html
            if (m.range.first > 400) return html
            val parts = m.groupValues[1].split('|')
            var hit = false
            val clean = name.replace("|", "/").replace("-->", "").trim()
            val np = parts.map { p ->
                val i = p.indexOf(':')
                if (!hit && i > 0 && p.substring(0, i).trim().equals("name", true)) { hit = true; " name: $clean " } else p
            }
            if (!hit) return html
            return html.replaceRange(m.groups[1]!!.range, np.joinToString("|").let { if (it.startsWith(" ")) it else " $it" })
        }

        fun versionLabel(a: Applet, index: Int?): String {
            fun clean(n: String) = when (n) { "", "Before edit" -> "Edit"; "Before restore" -> "Restored"; else -> n }
            val v = a.versions
            return when {
                index == null -> if (v.isEmpty()) "Original" else clean(v.last().note)
                index == 0 -> "Original"
                else -> clean(v[index - 1].note)
            }
        }
    }
}
