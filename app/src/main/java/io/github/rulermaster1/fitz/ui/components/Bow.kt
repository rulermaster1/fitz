package io.github.rulermaster1.fitz.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.R
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/**
 * The Fitz bow tie, "gathered fabric" (DESIGN §13). The ONLY place in Kotlin that draws the bow. Geometry is not
 * defined here: it is parsed from res/values/fitz_bow.xml, the single source shared with the launcher icon and the
 * notification glyph (and mirrored by the Film Kit). All paths live in the 108 × 108 icon viewport, knot at (54, 54).
 */
@Immutable
class BowPaths(
    val wingL: Path, val wingR: Path,
    val shadeL: Path, val shadeR: Path,
    val creaseL: Path, val creaseR: Path,
    val knot: Path, val band: Path,
)

private val CENTRE = Offset(54f, 54f)
private const val CREASE_W = 2.2f
private const val BAND_W = 1.8f

@Composable
fun rememberBowPaths(): BowPaths {
    val ids = intArrayOf(
        R.string.bow_wing_l, R.string.bow_wing_r, R.string.bow_shade_l, R.string.bow_shade_r,
        R.string.bow_crease_l, R.string.bow_crease_r, R.string.bow_knot, R.string.bow_band,
    )
    val d = ids.map { stringResource(it) }
    return remember(d) {
        fun p(s: String) = PathParser().parsePathString(s).toPath()
        BowPaths(p(d[0]), p(d[1]), p(d[2]), p(d[3]), p(d[4]), p(d[5]), p(d[6]), p(d[7]))
    }
}

/** Bow colours (§13). [OnNavy] for dark surfaces, [OnCream] for light ones. */
@Immutable
data class BowColors(val main: Color, val shade: Color, val crease: Color, val knot: Color, val band: Color) {
    companion object {
        val OnNavy = BowColors(Color(0xFFFFC93C), Color(0xFFD4A933), Color(0xFFA87C12), Color(0xFFF5E6B8), Color(0xFFD4A933))
        val OnCream = BowColors(Color(0xFF16213E), Color(0xFF2C3A66), Color(0xFF3D4D80), Color(0xFFFFC93C), Color(0xFFB88A1E))
        /** Single-colour bow (e.g. inside a solid button): wings a touch lighter than the knot so it still reads. */
        fun mono(c: Color) = BowColors(c.copy(alpha = c.alpha * 0.78f), c.copy(alpha = c.alpha * 0.78f), Color.Transparent, c, Color.Transparent)
    }
}

@Composable
fun bowColors(): BowColors = if (Fitz.colors.dark) BowColors.OnNavy else BowColors.OnCream

/** The bow's box in the viewport (72 × 38 plus a little air): what gets fitted into a canvas. */
private const val BOX_W = 80f
private const val BOX_H = 46f

private fun DrawScope.bowScale(zoom: Float) = minOf(size.width / BOX_W, size.height / BOX_H) * zoom

/** Fits the bow (centred, uniform) into this DrawScope and runs [block] in 108-viewport units. */
private inline fun DrawScope.inViewport(zoom: Float = 1f, block: DrawScope.() -> Unit) {
    val s = bowScale(zoom)
    translate(size.width / 2f - CENTRE.x * s, size.height / 2f - CENTRE.y * s) {
        scale(s, s, pivot = Offset.Zero) { block() }
    }
}

private fun DrawScope.wing(wing: Path, shade: Path?, crease: Path?, c: BowColors, main: Color, alpha: Float, creaseStroke: Stroke) {
    drawPath(wing, main, alpha = alpha)
    if (shade != null) drawPath(shade, c.shade, alpha = alpha)
    if (crease != null && c.crease.alpha > 0f) drawPath(crease, c.crease, alpha = alpha, style = creaseStroke)
}

/**
 * Draws the full bow fitted into this DrawScope. [unfold] scales the wings out from the knot (0 = folded,
 * 1 = rest; overshoot allowed), [knotScale] pops the knot. [outline] draws a line version (empty states) up to
 * [trace] of each contour's length.
 */
fun DrawScope.drawBow(
    paths: BowPaths,
    colors: BowColors,
    unfold: Float = 1f,
    knotScale: Float = 1f,
    alpha: Float = 1f,
    outline: Stroke? = null,
    trace: Float = 1f,
) = inViewport {
    if (outline != null) {
        val st = Stroke(outline.width / bowScale(1f).coerceAtLeast(0.01f), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val pm = android.graphics.PathMeasure()
        val seg = android.graphics.Path()
        val segC = seg.asComposePath()
        for (p in listOf(paths.wingL, paths.wingR, paths.creaseL, paths.creaseR, paths.knot)) {
            if (trace >= 1f) drawPath(p, colors.main, alpha = alpha, style = st)
            else {
                pm.setPath(p.asAndroidPath(), false); seg.reset()
                // Trace every contour of the path to the same fraction (creases are two strokes each).
                do { pm.getSegment(0f, pm.length * trace, seg, true) } while (pm.nextContour())
                drawPath(segC, colors.main, alpha = alpha, style = st)
            }
        }
        return@inViewport
    }
    val crease = Stroke(CREASE_W, cap = StrokeCap.Round)
    val u = unfold.coerceAtLeast(0f)
    if (u > 0.001f) scale(u, 0.55f + 0.45f * u, pivot = CENTRE) {
        wing(paths.wingL, paths.shadeL, paths.creaseL, colors, colors.main, alpha, crease)
        wing(paths.wingR, paths.shadeR, paths.creaseR, colors, colors.main, alpha, crease)
    }
    if (knotScale > 0.001f) scale(knotScale, knotScale, pivot = CENTRE) {
        drawPath(paths.knot, colors.knot, alpha = alpha)
        if (colors.band.alpha > 0f) drawPath(paths.band, colors.band, alpha = alpha, style = Stroke(BAND_W, cap = StrokeCap.Round))
    }
}

/**
 * The in-app animated mark (§13): the wings unfold from the knot with Bounce, then the knot pops. Static when
 * [animate] is false or reduce motion is on. For a looping loader use [FitzSpinner].
 */
@Composable
fun FitzMark(modifier: Modifier = Modifier, animate: Boolean = true, colors: BowColors = bowColors()) {
    val paths = rememberBowPaths()
    val reduce = LocalReduceMotion.current
    val go = animate && !reduce
    val unfold = remember { Animatable(if (go) 0f else 1f) }
    val knot = remember { Animatable(if (go) 0f else 1f) }
    LaunchedEffect(go) {
        if (go) {
            knot.animateTo(0.6f, tween(120))
            unfold.animateTo(1f, Motion.bounce())
            knot.animateTo(1f, Motion.jelly())
        }
    }
    Canvas(modifier) { drawBow(paths, colors, unfold = unfold.value, knotScale = knot.value) }
}

// ------------------------------------------------------------------------------------------------
// FitzSpinner — the app's one loading indicator (§13).
// ------------------------------------------------------------------------------------------------

private const val SPIN_CYCLE_MS = 1400
private const val SPIN_FLAP_DEG = 9f

/** Damped flutter 0..1 → 0..1..0 with a small springy overshoot on the way back (no allocation). */
private fun flutter(p: Float): Float {
    val x = p.coerceIn(0f, 1f)
    val lift = sin(PI.toFloat() * x).let { it * it }
    val ring = sin(3f * PI.toFloat() * x) * exp(-4f * x) * 0.18f
    return lift - ring * x
}

/**
 * Bow-tie spinner: a simplified bow (wings, creases, knot; no shading) whose wings flutter alternately about the
 * knot with a springy ease and a slight phase offset while the knot pulses softly; every other cycle the whole bow
 * does a quick card-flip (scaleX 1 → 0 → 1), showing its darker side edge-on. One Canvas; the animation clock is
 * read only in the draw pass, nothing is allocated per frame. Reduce motion → a static bow with a gentle opacity
 * pulse. Sensible sizes: 16–64 dp.
 */
@Composable
fun FitzSpinner(size: Dp = 28.dp, modifier: Modifier = Modifier, colors: BowColors = bowColors()) {
    val paths = rememberBowPaths()
    val reduce = LocalReduceMotion.current
    val clock = rememberInfiniteTransition(label = "spinner").animateFloat(
        0f, if (reduce) 1f else 2f,
        infiniteRepeatable(tween(if (reduce) 1600 else SPIN_CYCLE_MS * 2, easing = LinearEasing), if (reduce) RepeatMode.Reverse else RepeatMode.Restart),
        label = "clock",
    )
    val crease = remember { Stroke(CREASE_W * 1.15f, cap = StrokeCap.Round) }
    val detail = size >= 28.dp
    Canvas(modifier.size(size).semantics { contentDescription = "Loading" }) {
        val t = clock.value
        if (reduce) {
            val a = 0.55f + 0.45f * (0.5f + 0.5f * cos(PI.toFloat() * t))
            inViewport(0.92f) {
                wing(paths.wingL, null, if (detail) paths.creaseL else null, colors, colors.main, a, crease)
                wing(paths.wingR, null, if (detail) paths.creaseR else null, colors, colors.main, a, crease)
                drawPath(paths.knot, colors.knot, alpha = a)
            }
            return@Canvas
        }
        val cycle = floor(t)
        val p = t - cycle
        // Flip only on odd cycles, during the back half of the cycle.
        val flipping = cycle >= 1f && p in 0.5f..0.95f
        val q = if (flipping) Motion.SineInOut.transform((p - 0.5f) / 0.45f) else 0f
        val flipX = if (flipping) abs(cos(PI.toFloat() * q)) else 1f
        val backSide = flipping && q in 0.28f..0.72f
        val calm = if (flipping) 0.25f else 1f
        val fl = flutter((p * 1.25f).coerceAtMost(1f)) * calm
        val fr = flutter(((p - 0.14f) * 1.25f).coerceIn(0f, 1f)) * calm
        val pulse = 1f + 0.08f * (0.5f - 0.5f * cos(2f * PI.toFloat() * p))
        val main = if (backSide) colors.shade else colors.main
        inViewport(0.92f) {
            scale(flipX.coerceAtLeast(0.04f), 1f, pivot = CENTRE) {
                rotate(-SPIN_FLAP_DEG * fl, pivot = CENTRE) {
                    scale(1f - 0.06f * fl, 1f - 0.16f * fl, pivot = CENTRE) {
                        wing(paths.wingL, null, if (detail) paths.creaseL else null, colors, main, 1f, crease)
                    }
                }
                rotate(SPIN_FLAP_DEG * fr, pivot = CENTRE) {
                    scale(1f - 0.06f * fr, 1f - 0.16f * fr, pivot = CENTRE) {
                        wing(paths.wingR, null, if (detail) paths.creaseR else null, colors, main, 1f, crease)
                    }
                }
                scale(pulse, pulse, pivot = CENTRE) {
                    drawPath(paths.knot, if (backSide) colors.band.takeOrElse(colors.knot) else colors.knot)
                }
            }
        }
    }
}

private fun Color.takeOrElse(other: Color) = if (alpha > 0f) this else other

/** Empty state: a thin line-drawn bow that traces itself in, plus a short sentence (§13). */
@Composable
fun EmptyBow(text: String, modifier: Modifier = Modifier, sub: String? = null) {
    val c = Fitz.colors
    val paths = rememberBowPaths()
    val reduce = LocalReduceMotion.current
    Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val draw = remember { Animatable(if (reduce) 1f else 0f) }
        LaunchedEffect(Unit) { draw.animateTo(1f, tween(700, easing = LinearEasing)) }
        val line = if (c.dark) Spectrum.Gold.copy(alpha = 0.7f) else Spectrum.Navy.copy(alpha = 0.55f)
        Canvas(Modifier.size(width = 96.dp, height = 56.dp)) {
            drawBow(paths, BowColors.mono(line).copy(main = line), outline = Stroke(1.75.dp.toPx()), trace = draw.value)
        }
        Spacer(Modifier.height(12.dp))
        Text(text, style = FitzType.title, color = c.textPrimary)
        if (sub != null) Text(sub, style = FitzType.label, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
    }
}
