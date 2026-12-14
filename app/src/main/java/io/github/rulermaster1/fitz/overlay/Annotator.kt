package io.github.rulermaster1.fitz.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.WindowManager
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.AndroidUiDispatcher
import io.github.rulermaster1.fitz.R
import io.github.rulermaster1.fitz.device.FitzAccessibilityService
import io.github.rulermaster1.fitz.overlay.annotate.AnnFont
import io.github.rulermaster1.fitz.overlay.annotate.AnnFonts
import io.github.rulermaster1.fitz.overlay.annotate.AnnRenderer
import io.github.rulermaster1.fitz.overlay.annotate.AnnState
import io.github.rulermaster1.fitz.overlay.annotate.AnnotatorScreen
import io.github.rulermaster1.fitz.ui.Attachment
import io.github.rulermaster1.fitz.ui.PickerActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.max

/** Most attachments staged in the composer at once (mirrors OverlayController). */
private const val MAX_STAGED = 8
/** Long edge of the flattened annotation sent to the model. */
private const val EXPORT_LONG_EDGE = 1568

/**
 * Annotation mode: the chat steps aside (state kept), the screen under it is frozen into a full-screen focusable
 * window where the user draws, places shapes and text. Done flattens screenshot + annotations to a JPEG and stages it
 * in the composer like a photo; Cancel just returns to the chat.
 */
internal class Annotator(private val ctl: OverlayController, private val onClosed: () -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main)
    private val ctx get() = ctl.context
    private var win: OverlayWindow? = null
    private var state: AnnState? = null
    private var composite: Bitmap? = null
    private var closing = false
    /** Screen position of the Done button (the Return Dot starts there). */
    var doneAt: Offset? = null

    fun open() {
        scope.launch {
            ctl.setChatHidden(true)
            delay(90) // let the hidden chat windows post an empty frame before the capture
            val shot = withTimeoutOrNull(2000) { runCatching { FitzAccessibilityService.instance?.captureScreen() }.getOrNull() }
            if (shot == null || closing) { finish(restore = true); return@launch }
            val soft = if (shot.config == Bitmap.Config.HARDWARE) shot.copy(Bitmap.Config.ARGB_8888, false) else shot
            val m = ctl.model
            val k = soft.width / m.screenW.coerceAtLeast(1f)
            val dp = ctl.density * k
            val fonts = AnnFonts { f ->
                when (f) {
                    AnnFont.FIGTREE -> ctx.resources.getFont(R.font.figtree)
                    AnnFont.FRAUNCES -> ctx.resources.getFont(R.font.fraunces)
                    AnnFont.MARTIAN -> ctx.resources.getFont(R.font.martian_mono)
                    AnnFont.SERIF -> android.graphics.Typeface.SERIF
                    AnnFont.SANS -> android.graphics.Typeface.SANS_SERIF
                }
            }
            val st = AnnState(soft, dp, fonts)
            // One light tick when the eyedropper commits a colour (finger up); never per colour change.
            st.onDropperTick = { ctl.haptics.tick() }
            st.buildComposite = { buildComposite(st) }
            state = st
            val renderer = AnnRenderer(dp)
            val wm = ctx.getSystemService(WindowManager::class.java)
            val params = OverlayWindow.params(flags = WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            val w = OverlayWindow(ctx, wm, "annotate", params) {
                OverlayRoot(m, ctl.uri) {
                    AnnotatorScreen(
                        st = st, renderer = renderer, modelPerPx = k,
                        onDone = { at -> doneAt = at; done() },
                        onCancel = { this@Annotator.cancel() },
                    )
                }
            }
            w.frame.onBack = { if (!st.back()) this@Annotator.cancel(); true }
            win = w
            if (!w.attach()) { win = null; finish(restore = true) }
        }
    }

    private fun buildComposite(st: AnnState): Bitmap? = runCatching {
        val c = composite?.takeIf { it.width == st.shot.width && it.height == st.shot.height }
            ?: st.shot.copy(Bitmap.Config.ARGB_8888, true).also { composite = it }
        val canvas = Canvas(c)
        canvas.drawBitmap(st.shot, 0f, 0f, null)
        AnnRenderer(st.dp).drawItems(canvas, st.items, null, false, 0)
        c
    }.getOrNull()

    fun cancel() {
        if (closing) return
        closing = true
        scope.launch { finish(restore = true) }
    }

    fun done() {
        if (closing) return
        val st = state ?: return cancel()
        closing = true
        st.stopEditing()
        scope.launch {
            val att = flatten(st)
            finish(restore = true, staged = att)
        }
    }

    /** The chat was dismissed underneath (Home, Recents): drop the annotator without restoring anything. */
    fun abort() {
        if (win == null && closing) return
        closing = true
        win?.remove(); win = null
        release()
        onClosed()
        scope.cancel()
    }

    private suspend fun flatten(st: AnnState): Attachment? {
        val out = runCatching { st.shot.copy(Bitmap.Config.ARGB_8888, true) }.getOrNull() ?: return null
        AnnRenderer(st.dp).drawItems(Canvas(out), st.items, null, false, 0)
        return withContext(Dispatchers.IO) {
            runCatching {
                val long = max(out.width, out.height)
                val s = if (long > EXPORT_LONG_EDGE) EXPORT_LONG_EDGE.toFloat() / long else 1f
                val scaled = if (s < 1f) Bitmap.createScaledBitmap(out, (out.width * s).toInt(), (out.height * s).toInt(), true) else out
                val dir = PickerActivity.attachmentsCacheDir(ctx)
                val f = File(dir, "annotation_${System.currentTimeMillis()}.jpg")
                f.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                if (scaled !== out) scaled.recycle()
                out.recycle()
                Attachment(f.path, "Annotated screen", "image/jpeg", f.length(), isImage = true, thumbnailPath = f.path)
            }.getOrNull()
        }
    }

    private suspend fun finish(restore: Boolean, staged: Attachment? = null) {
        val m = ctl.model
        win?.remove(); win = null
        release()
        if (restore) {
            val reduce = m.reduceMotion
            if (staged != null && m.attachments.size < MAX_STAGED) m.attachments.add(staged)
            // Return: the Dot leaves the Done button and lands as the composer; the backdrop fades back in.
            m.slipTarget = doneAt ?: Offset(m.screenW / 2f, m.screenH)
            m.slip = if (staged != null && !reduce) 1f else 0f
            m.backdropAlpha = 0f
            ctl.setChatHidden(false)
            m.focusComposer = System.nanoTime()
            val fade = scope.launch { animate(0f, 1f, animationSpec = tween(if (reduce) 150 else 240)) { v, _ -> m.backdropAlpha = v } }
            if (m.slip > 0f) animate(1f, 0f, animationSpec = tween(460)) { v, _ -> m.slip = v }
            fade.join()
            m.focusComposer = System.nanoTime()
        }
        onClosed()
        scope.cancel()
    }

    private fun release() {
        state?.composite = null
        state = null
        composite?.recycle(); composite = null
    }
}
