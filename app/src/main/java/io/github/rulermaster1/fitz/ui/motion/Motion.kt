package io.github.rulermaster1.fitz.ui.motion

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.unit.dp

/**
 * The four spring tokens (DESIGN §6.1). Every animation uses one of these; no ad-hoc values.
 * When [LocalReduceMotion] is true (setting, animator scale 0, or battery saver) callers should use [Motion.reduced].
 */
object Motion {
    /** 0.42 / 380 – big wobble: bubble menus, Task list, dock icons, toggles, press release. */
    fun <T> jelly(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.42f, stiffness = 380f)
    /** 0.58 / 520 – one overshoot: trays, chips, Bead morphs, panel rise. */
    fun <T> bounce(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.58f, stiffness = 520f)
    /** 0.82 / 900 – fast, no wobble: text, lists, dismissals, press down. */
    fun <T> snap(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.82f, stiffness = 900f)
    /** Ambient 2400 ms sine in-out, reversing: Halo breathing, idle voice arc. */
    fun <T> drift(): AnimationSpec<T> = infiniteRepeatable(tween(2400, easing = SineInOut), RepeatMode.Reverse)
    /** Reduced-motion replacement for any spring. */
    fun <T> reduced(): FiniteAnimationSpec<T> = tween(150)

    val SineInOut = CubicBezierEasing(0.37f, 0f, 0.63f, 1f)

    val bounceOffset = spring(dampingRatio = 0.58f, stiffness = 520f, visibilityThreshold = IntOffset(1, 1))
    val snapOffset = spring(dampingRatio = 0.82f, stiffness = 900f, visibilityThreshold = IntOffset(1, 1))

    /** Bubble Pop – menus, editors, modals: scale from 0.6 at the origin, Jelly. Dismiss 140 ms. */
    fun bubblePopIn(origin: TransformOrigin = TransformOrigin.Center): EnterTransition =
        scaleIn(jelly(), initialScale = 0.6f, transformOrigin = origin) + fadeIn(tween(120))
    fun bubblePopOut(origin: TransformOrigin = TransformOrigin.Center): ExitTransition =
        scaleOut(tween(140), targetScale = 0.6f, transformOrigin = origin) + fadeOut(tween(140))

    /** Bubble Rise – chat panel enters from below, scale 0.92 → 1, Bounce. */
    val bubbleRise: EnterTransition =
        slideInVertically(bounceOffset) { it / 3 } + scaleIn(bounce(), initialScale = 0.92f, transformOrigin = TransformOrigin(0.5f, 1f)) + fadeIn(tween(120))

    /** Settle – tray rises with Bounce. */
    val settleIn: EnterTransition = slideInVertically(bounceOffset) { it } + fadeIn(tween(100))
    val settleOut: ExitTransition = slideOutVertically(tween(200)) { it } + fadeOut(tween(180))

    /** Snap dismissal. */
    val snapOut: ExitTransition = fadeOut(tween(140)) + scaleOut(snap(), targetScale = 0.96f)
}

/** Provided at the root of every Compose host (overlay + Hub). */
val LocalReduceMotion = compositionLocalOf { false }

/**
 * Squish (§6.4), liquid-glass edition: on down the surface squishes to 0.94 (Snap) while a specular glass highlight
 * blooms at the touch point and follows the finger; a soft light ripple spreads inside from where it was touched.
 * On release it blooms to 1.03 and settles elastically (Jelly) while the highlight drains away.
 * [shape] clips the highlight/ripple (defaults to a 20 dp rounded rect, which also rounds pills and small circles).
 * Reduce motion: no scale, no ripple, the highlight only fades in/out.
 */
fun Modifier.squish(
    onLongPress: (() -> Unit)? = null,
    shape: androidx.compose.ui.graphics.Shape? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val reduce = LocalReduceMotion.current
    val s = remember { Animatable(1f) }
    val glow = remember { Animatable(0f) }
    val ripple = remember { Animatable(1f) }
    val touch = remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Unspecified) }
    val rippleAt = remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Unspecified) }
    val scope = rememberCoroutineScope()
    // Keep the gesture detector alive across recompositions (callers pass fresh lambdas each time; keying
    // pointerInput on them restarted detection and dropped taps on surfaces that recompose often).
    val click by androidx.compose.runtime.rememberUpdatedState(onClick)
    val long by androidx.compose.runtime.rememberUpdatedState(onLongPress)
    val reduceNow by androidx.compose.runtime.rememberUpdatedState(reduce)
    val hasLong = onLongPress != null
    val clipShape = shape ?: androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    if (!enabled) return@composed this
    this
        .graphicsLayer {
            scaleX = s.value; scaleY = s.value
            // Squish toward the finger: the scale pivots slightly off-centre so the glass "gives" under the touch.
            val t = touch.value
            transformOrigin = if (t.isSpecified && size.width > 0f && size.height > 0f)
                TransformOrigin(0.5f + 0.25f * ((t.x / size.width) - 0.5f), 0.5f + 0.25f * ((t.y / size.height) - 0.5f))
            else TransformOrigin.Center
        }
        .drawWithContent {
            drawContent()
            val g = glow.value
            val r = ripple.value
            if (g <= 0.001f && r >= 0.999f) return@drawWithContent
            val outline = clipShape.createOutline(size, layoutDirection, this)
            val path = androidx.compose.ui.graphics.Path().apply { addOutline(outline) }
            clipPath(path) {
                val t = touch.value.takeIf { it.isSpecified } ?: center
                val big = size.maxDimension
                if (g > 0.001f) {
                    // Specular blob following the finger + a faint top sheen (the glass catching light).
                    drawCircle(
                        Brush.radialGradient(
                            listOf(Color.White.copy(alpha = 0.30f * g), Color.White.copy(alpha = 0.10f * g), Color.Transparent),
                            center = t, radius = (big * 0.55f).coerceAtLeast(24.dp.toPx()),
                        ),
                        radius = (big * 0.55f).coerceAtLeast(24.dp.toPx()), center = t,
                    )
                    drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f * g), Color.Transparent), endY = size.height * 0.5f))
                }
                if (r < 0.999f) {
                    val o = rippleAt.value.takeIf { it.isSpecified } ?: center
                    val rr = big * (0.15f + 1.0f * r)
                    val a = 0.22f * (1f - r)
                    drawCircle(
                        Brush.radialGradient(listOf(Color.Transparent, Color.White.copy(alpha = a), Color.Transparent), center = o, radius = rr),
                        radius = rr, center = o,
                    )
                }
            }
        }
        .pointerInput(Unit) {
            // Observer only (never consumes): tracks the finger so the highlight follows it.
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touch.value = down.position
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!reduceNow) touch.value = Offset(ch.position.x.coerceIn(0f, size.width.toFloat()), ch.position.y.coerceIn(0f, size.height.toFloat()))
                    if (!ch.pressed) break
                }
            }
        }
        .pointerInput(hasLong) {
            detectTapGestures(
                onPress = { pos ->
                    val rm = reduceNow
                    touch.value = if (rm) Offset(size.width / 2f, size.height / 2f) else pos
                    scope.launch { glow.animateTo(1f, if (rm) Motion.reduced() else Motion.snap()) }
                    if (!rm) {
                        scope.launch { s.animateTo(0.94f, Motion.snap()) }
                        rippleAt.value = pos
                        scope.launch { ripple.snapTo(0f); ripple.animateTo(1f, tween(520, easing = Motion.SineInOut)) }
                    }
                    tryAwaitRelease()
                    scope.launch { glow.animateTo(0f, tween(if (rm) 150 else 360)) }
                    if (!rm) scope.launch { s.animateTo(1.03f, Motion.snap()); s.animateTo(1f, Motion.jelly()) }
                },
                onTap = { click() },
                onLongPress = if (hasLong) { _ -> long?.invoke() } else null,
            )
        }
}
