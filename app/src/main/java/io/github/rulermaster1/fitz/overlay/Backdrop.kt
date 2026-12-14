package io.github.rulermaster1.fitz.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.github.rulermaster1.fitz.data.SummonEffect
import io.github.rulermaster1.fitz.ui.theme.Fitz

/**
 * Backdrop window content: the summon snapshot, blurred once, scaled 1.04, 30 % scrim and a 2 % noise tile. The
 * window starts below the status bar so the real status bar stays sharp (the porthole). Revealed behind the Bubble
 * Ripple front (a plain circular clip — no displacement shader, cheap on mid-range GPUs) when the snapshot lands in
 * time, otherwise cross-faded (180 ms; 240 ms on Return).
 */
@Composable
internal fun BackdropLayer(m: OverlayModel, onTap: () -> Unit) {
    val c = Fitz.colors
    val view = LocalView.current
    var top by remember { mutableFloatStateOf(m.statusBarH) }
    val fade = remember { Animatable(0f) }
    var reveal by remember { mutableStateOf(false) }
    val img = m.backdrop

    LaunchedEffect(img) {
        if (img == null) { fade.snapTo(0f); reveal = false; return@LaunchedEffect }
        val b = m.burst
        val canReveal = b != null && !b.reduce && b.effect != SummonEffect.OFF && b.radius(m.burstMs.coerceAtLeast(0f)) < b.maxRadius * 0.92f
        if (canReveal) { reveal = true; fade.snapTo(1f) }
        else { reveal = false; fade.animateTo(1f, tween(if (b == null) 240 else 180)) }
    }

    val noise = remember { ShaderBrush(ImageShader(Blur.noise.asImageBitmap(), TileMode.Repeated, TileMode.Repeated)) }

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { val loc = IntArray(2); view.getLocationOnScreen(loc); top = loc[1].toFloat() }
            .pointerInput(Unit) { detectTapGestures { onTap() } }
            .drawWithCache {
                val clip = Path()
                onDrawBehind {
                    val bmp = m.backdrop ?: return@onDrawBehind
                    val a = (m.backdropAlpha * fade.value).coerceIn(0f, 1f)
                    if (a <= 0.003f) return@onDrawBehind
                    val b = m.burst
                    val ms = m.burstMs
                    val r = if (reveal && b != null && ms >= 0f && ms < b.durationMs + 60f) b.radius(ms) else -1f
                    fun paint() {
                        val sw = m.screenW
                        val sh = m.screenH
                        scale(1.04f, pivot = Offset(sw / 2f, sh / 2f - top)) {
                            drawImage(
                                bmp, srcOffset = IntOffset.Zero, srcSize = IntSize(bmp.width, bmp.height),
                                dstOffset = IntOffset(0, -top.toInt()), dstSize = IntSize(sw.toInt(), sh.toInt()),
                                alpha = a, filterQuality = FilterQuality.Low,
                            )
                        }
                        drawRect(c.scrim, alpha = a)
                        drawRect(noise, alpha = 0.02f * a)
                    }
                    if (r in 0f..(b?.maxRadius ?: 0f) && b != null) {
                        clip.reset()
                        val o = Offset(b.origin.x, b.origin.y - top)
                        clip.addOval(Rect(o, r))
                        clipPath(clip) { paint() }
                    } else if (r < 0f && reveal && b != null && ms < 0f) {
                        // first frame not drawn yet: nothing revealed
                    } else translate(0f, 0f) { paint() }
                }
            },
    )
}
