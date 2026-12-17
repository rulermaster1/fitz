package io.github.rulermaster1.fitz.overlay

import android.graphics.Matrix
import android.graphics.RuntimeShader
import android.graphics.SweepGradient
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.agent.AgentPhase
import io.github.rulermaster1.fitz.agent.TouchKind
import io.github.rulermaster1.fitz.agent.UiMode
import io.github.rulermaster1.fitz.data.SummonEffect
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Visual state of the edge glow, derived from AgentUiState (DESIGN §6.3). */
internal enum class HaloState { SUMMON, THINKING, ACTING, WAITING, PAUSED, ERROR, DONE, OFF }

internal fun haloStateOf(m: OverlayModel): HaloState {
    val s = m.engine
    return when {
        s.paused || s.phase == AgentPhase.PAUSED -> HaloState.PAUSED
        s.phase == AgentPhase.WAITING_USER -> HaloState.WAITING
        s.phase == AgentPhase.ERROR -> HaloState.ERROR
        s.phase == AgentPhase.DONE -> HaloState.DONE
        s.phase == AgentPhase.ACTING && s.mode != UiMode.CHAT -> HaloState.ACTING
        s.phase == AgentPhase.ACTING || s.phase == AgentPhase.THINKING -> HaloState.THINKING
        m.burst != null -> HaloState.SUMMON
        else -> HaloState.OFF
    }
}

private fun e3(c: Color) = "half3(${String.format(java.util.Locale.US, "%.4f, %.4f, %.4f", c.red, c.green, c.blue)})"

/**
 * Edge glow (DESIGN §6.3 + §13): gold family only. Mode 0 = gold with a soft cream highlight travelling around
 * (acting / summon hand-off), mode 1 = gold breathing brass ↔ light gold (thinking), mode 2 = solid phase colour.
 * A cream comet bulges toward the edge nearest each agent touch. No rainbow here.
 */
private val EDGE_SHADER = """
uniform float2 uSize;
uniform float uRadius;
uniform float uCore;
uniform float uBloom;
uniform float uAngle;
uniform float uAlpha;
uniform float uMode;
uniform half4 uSolid;
uniform float uPool;
uniform float uInset;
uniform float uComet;
uniform float2 uCometPos;
uniform float uSweep;
uniform float uMint;
uniform half4 uGood;
uniform float uBreath;
uniform float uHighlight;

float sdRound(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 fc) {
    half3 GOLD = ${e3(Spectrum.Gold)};
    half3 GOLD_L = ${e3(Spectrum.GoldLight)};
    half3 GOLD_D = ${e3(Spectrum.Brass)};
    half3 CREAM = ${e3(Spectrum.Cream)};
    float2 c = uSize * 0.5;
    float2 p = fc - c;
    float d = max(-sdRound(p, c - uInset, uRadius), 0.0);
    float core = 1.0 - smoothstep(0.0, uCore, d);
    float bloom = exp(-d / (uBloom * 0.42));
    float a = atan(p.y, p.x);
    half3 col;
    if (uMode < 0.5) {
        col = mix(GOLD, GOLD_L, 0.5 + 0.5 * sin(a * 2.0 + uAngle));
        float da = abs(mod(a - uAngle + 3.14159265, 6.2831853) - 3.14159265);
        col = mix(col, CREAM, exp(-da * da / 0.18) * uHighlight);
    } else if (uMode < 1.5) {
        col = mix(GOLD_D, GOLD_L, clamp(uBreath * 0.75 + 0.25 * (0.5 + 0.5 * sin(a * 2.0 + uAngle)), 0.0, 1.0));
    } else col = uSolid.rgb;
    float k = core * 0.8 + bloom * 0.5;
    float bottom = smoothstep(0.35, 1.0, fc.y / uSize.y);
    k *= mix(1.0, mix(0.2, 1.7, bottom), uPool);
    float cd = length(fc - uCometPos);
    float cm = uComet * exp(-cd / (uBloom * 3.0));
    col = mix(col, CREAM, clamp(cm * 1.4, 0.0, 0.9));
    k += cm * (bloom * 1.4 + core * 0.6);
    if (uSweep >= 0.0) {
        float sa = fract((a + 1.5707963) / 6.2831853);
        float band = exp(-pow(abs(sa - uSweep) / 0.09, 2.0));
        k += band * (bloom * 0.8 + core * 0.3);
    }
    col = mix(col, uGood.rgb, uMint);
    float alpha = clamp(k * uAlpha, 0.0, 1.0);
    return half4(col * alpha, alpha);
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class EdgeShader {
    val shader = RuntimeShader(EDGE_SHADER)
    val brush = ShaderBrush(shader)
}

/** Everything one Halo frame needs; computed in the draw pass from snapshot state (no recomposition). */
private class HaloFrame(
    var mode: Float = 0f, var solid: Color = Color.White, var alpha: Float = 0f, var pool: Float = 0f,
    var inset: Float = 0f, var comet: Float = 0f, var cometPos: Offset = Offset.Zero, var sweep: Float = -1f, var mint: Float = 0f,
    var breath: Float = 0.5f, var ember: Float = 0f, var good: Color = Color.Green,
)

/**
 * The Halo window content: Bubble Ripple (summon), edge glow, ghost touches. One Canvas; a frame loop at the phase's tier
 * (12 / 30 / 60 / 0 fps) writes one float (haloAngle/haloTime) and the draw lambda reads it.
 */
@Composable
internal fun HaloLayer(m: OverlayModel) {
    val c = Fitz.colors
    val reduce = m.reduceMotion
    val state by remember(m) { derivedStateOf { haloStateOf(m) } }

    // Transient one-shots (Animatable runs only while animating).
    val pulse = remember { Animatable(0f) }      // waiting: one 1.6 s pulse
    val shudder = remember { Animatable(0f) }    // error: inward px
    val errFade = remember { Animatable(1f) }
    val doneAnim = remember { Animatable(0f) }   // 0..1 sweep (~1 s, eased)
    val flash = remember { Animatable(0f) }
    val drain = remember { Animatable(0f) }
    val comet = remember { Animatable(0f) }
    // State cross-fade (e.g. WAITING → THINKING after a Your-turn answer): the old look fades out over the new one.
    val xfade = remember { Animatable(1f) }
    val prevState = remember { arrayOf(HaloState.OFF, HaloState.OFF) } // [0] = from, [1] = last seen

    LaunchedEffect(state) {
        if (prevState[1] != state) {
            prevState[0] = prevState[1]; prevState[1] = state
            if (!reduce && prevState[0] != HaloState.OFF && prevState[0] != HaloState.SUMMON) launch { xfade.snapTo(0f); xfade.animateTo(1f, tween(360, easing = Motion.SineInOut)) }
        }
        when (state) {
            HaloState.WAITING -> if (!reduce) { pulse.snapTo(0f); pulse.animateTo(1f, tween(1600, easing = LinearEasing)) } else pulse.snapTo(1f)
            HaloState.ERROR -> {
                errFade.snapTo(1f)
                if (!reduce) {
                    val px = 4f * m.densityPx()
                    shudder.animateTo(0f, keyframes { durationMillis = 360; 0f at 0; px at 45; 0f at 90; px at 225; 0f at 270; 0f at 360 })
                }
                errFade.animateTo(0.45f, tween(200))
                delay(2000)
                errFade.animateTo(0f, tween(600))
            }
            HaloState.DONE -> {
                doneAnim.snapTo(0f); drain.snapTo(0f)
                if (!reduce) {
                    doneAnim.animateTo(1f, tween(DONE_SWEEP_MS, easing = Motion.SineInOut))
                    launch { flash.snapTo(0.05f); flash.animateTo(0f, tween(360)) }
                } else doneAnim.snapTo(1f)
                drain.animateTo(1f, tween(if (reduce) 200 else 720, easing = Motion.SineInOut))
            }
            else -> { doneAnim.snapTo(0f); drain.snapTo(0f); errFade.snapTo(1f); shudder.snapTo(0f) }
        }
    }

    // Comet toward the edge nearest each touch.
    val lastTouchAt by remember(m) { derivedStateOf { m.engine.lastTouch?.at } }
    LaunchedEffect(lastTouchAt) {
        if (lastTouchAt != null && !reduce) { comet.snapTo(1f); comet.animateTo(0f, tween(700)) }
    }

    // ---- the single frame loop ----------------------------------------------------------------------------
    val fps by remember(reduce) {
        derivedStateOf {
            val b = m.burst
            val burstActive = b != null && m.burstMs < b.handoffEndMs + 50f
            when {
                !m.screenOn -> 0
                burstActive || m.touches.isNotEmpty() -> 60
                reduce -> 0
                state == HaloState.ACTING -> 30
                state == HaloState.THINKING || state == HaloState.SUMMON -> 12
                else -> 0
            }
        }
    }
    val speed by rememberUpdatedState(
        when (state) {
            HaloState.ACTING -> (PI / 2).toFloat()          // 90°/s
            HaloState.THINKING, HaloState.SUMMON -> (PI / 15).toFloat() // 12°/s
            else -> 0f
        },
    )
    LaunchedEffect(fps) {
        // Snapshot the tier: `fps` is a State delegate and can drop to 0 before this effect is cancelled and
        // relaunched, which used to divide by zero on the main thread (issues #2, #4).
        val tier = fps
        if (tier <= 0) return@LaunchedEffect
        var last = 0L
        while (isActive) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = (now - last) / 1e9f
                    if (m.burst != null && m.burstMs in 0f..700f) RipplePerf.sample(dt * 1000f)
                    var sp = speed
                    if (state == HaloState.ACTING && now - m.lastActionAt < 400_000_000L) sp *= 1.6f
                    m.haloAngle = (m.haloAngle + dt * sp) % (2 * PI).toFloat()
                }
                last = now
                m.haloTime = (now / 1_000_000L % 1_000_000L) / 1000f
                if (m.burst != null) {
                    if (m.burstStart == 0L) { m.burstStart = now; RipplePerf.reset() }
                    m.burstMs = (now - m.burstStart) / 1e6f
                }
                if (m.touches.isNotEmpty()) m.touches.removeAll { (now - it.startNanos) > 1_200_000_000L }
            }
            if (tier < 60) delay(((1000L / tier) - 12L).coerceAtLeast(0L))
        }
    }

    val edge = remember { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) EdgeShader() else null }
    val edgeFrom = remember { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) EdgeShader() else null }
    val frame = remember { HaloFrame() }
    val fromFrame = remember { HaloFrame() }
    val ripple = remember { RippleFrame() }
    val rippleShader = remember { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) runCatching { RippleShader() }.getOrNull() else null }
    val rippleFallback = remember { RippleFallback() }

    Spacer(
        Modifier.fillMaxSize().drawWithCache {
            // Subtle edge (≈60 % of the original 10 / 36 dp): thin core, soft wide-falloff bloom.
            val core = 6.dp.toPx()
            val bloom = 24.dp.toPx()
            val dotR = 7.dp.toPx()
            val ringMax = 22.dp.toPx()
            val sweepMatrix = Matrix()
            val fallbackShaderSpectrum = SweepGradient(size.width / 2, size.height / 2, Spectrum.loop.map { it.toArgb() }.toIntArray(), null)
            val fallbackShaderThinking = SweepGradient(size.width / 2, size.height / 2, listOf(Spectrum.Brass, Spectrum.GoldLight, Spectrum.Brass, Spectrum.GoldLight, Spectrum.Brass).map { it.toArgb() }.toIntArray(), null)
            val spectrumBrush = ShaderBrush(fallbackShaderSpectrum)
            val thinkingBrush = ShaderBrush(fallbackShaderThinking)
            onDrawBehind {
                val presence = m.haloPresence
                if (presence <= 0.001f && m.burst == null && m.touches.isEmpty()) return@onDrawBehind
                val st = state
                val intensity = m.settings.glowIntensity.coerceIn(0.1f, 1f)
                val angle = m.haloAngle
                @Suppress("UNUSED_VARIABLE") val tick = m.haloTime

                // ---- Bubble Ripple + hand-off into the gold Halo ----
                val b = m.burst
                var handoff = 1f
                if (b != null && !b.reduce && b.effect != SummonEffect.OFF) {
                    val ms = m.burstMs
                    if (ms >= 0f) {
                        handoff = b.handoff(ms)
                        ripple.update(b, ms)
                        drawRipple(b, ripple, rippleShader, rippleFallback, intensity, c.dark)
                    } else handoff = 0f
                } else if (b != null) {
                    handoff = (m.burstMs / b.durationMs).coerceIn(0f, 1f)
                }

                // ---- edge glow parameters for this frame (cross-fading from the previous state) ----
                val breath = if (reduce) 1f else 0.82f + 0.18f * sin(m.haloTime * (PI.toFloat() / 1.2f))
                fun fill(f: HaloFrame, st: HaloState) {
                    f.pool = 0f; f.inset = 0f; f.sweep = -1f; f.mint = 0f; f.comet = 0f; f.ember = 0f; f.breath = 0.5f; f.good = c.good
                    when (st) {
                        HaloState.SUMMON -> { f.mode = 0f; f.alpha = 0.8f; f.ember = 0.25f }
                        HaloState.THINKING -> { f.mode = 1f; f.alpha = 0.55f * breath; f.breath = (breath - 0.64f) / 0.36f }
                        HaloState.ACTING -> {
                            f.mode = 0f; f.alpha = 0.9f; f.ember = 0.45f
                            val t = m.engine.lastTouch
                            if (t != null) { f.comet = comet.value; f.cometPos = nearestEdge(Offset(t.x, t.y), size) }
                        }
                        HaloState.WAITING -> {
                            f.mode = 2f; f.solid = c.warn; f.pool = 1f
                            f.alpha = 0.7f + 0.3f * sin(pulse.value * PI.toFloat())
                        }
                        // Paused: calm static grey-gold glow (no breathing, no comet) so it reads as "waiting for you".
                        HaloState.PAUSED -> { f.mode = 2f; f.solid = PausedGlow; f.alpha = 0.42f }
                        HaloState.ERROR -> { f.mode = 2f; f.solid = c.bad; f.alpha = errFade.value; f.inset = shudder.value }
                        HaloState.DONE -> {
                            f.mode = 0f; f.mint = doneAnim.value; f.sweep = if (doneAnim.value < 1f) doneAnim.value else -1f
                            f.pool = drain.value; f.alpha = 1f - drain.value
                        }
                        HaloState.OFF -> { f.alpha = 0f }
                    }
                }
                val base = SUBTLE * intensity * presence * handoff * m.captureDim
                val x = xfade.value
                val from = prevState[0]
                fun paintEdge(f: HaloFrame, a: Float, sh: EdgeShader?) {
                    if (a <= 0.004f) return
                    if (reduce) drawStaticLine(f, c, a, core)
                    else if (sh != null) drawShaderEdge(sh, f, a, core, bloom, angle, m.cornerRadius)
                    else drawFallbackEdge(f, a, core, bloom, angle, m.cornerRadius, sweepMatrix, spectrumBrush, thinkingBrush, fallbackShaderSpectrum, fallbackShaderThinking)
                }
                if (x < 1f && from != st) { fill(fromFrame, from); paintEdge(fromFrame, fromFrame.alpha * base * (1f - x), edgeFrom) }
                val f = frame
                fill(f, st)
                paintEdge(f, f.alpha * base * (if (from != st) x else 1f), edge)
                if (flash.value > 0f) drawRect(Color.White, alpha = flash.value * presence)

                // ---- ghost touches ----
                if (m.touches.isNotEmpty() && m.captureDim > 0.5f) {
                    val nowN = System.nanoTime()
                    val phaseColor = if (st == HaloState.WAITING) c.warn else Spectrum.Gold
                    for (g in m.touches) drawGhost(g, nowN, phaseColor, dotR, ringMax, reduce)
                }
            }
        },
    )
}

/** Desaturated gold for the paused Halo (§3.4 pause on touch). */
internal val PausedGlow = Color(0xFFA89F86)

/** Global softening of every edge glow (user feedback: the original read too strong on OLED). */
private const val SUBTLE = 0.6f

/** Done sweep duration: slow and gentle. */
internal const val DONE_SWEEP_MS = 1000

private fun OverlayModel.densityPx(): Float = (screenW / 411f).coerceIn(1.5f, 4.5f)

private fun nearestEdge(p: Offset, s: Size): Offset {
    val dl = p.x; val dr = s.width - p.x; val dt = p.y; val db = s.height - p.y
    val mn = min(min(dl, dr), min(dt, db))
    return when (mn) {
        dl -> Offset(0f, p.y)
        dr -> Offset(s.width, p.y)
        dt -> Offset(p.x, 0f)
        else -> Offset(p.x, s.height)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun DrawScope.drawShaderEdge(e: EdgeShader, f: HaloFrame, alpha: Float, core: Float, bloom: Float, angle: Float, radius: Float) {
    val sh = e.shader
    sh.setFloatUniform("uSize", size.width, size.height)
    sh.setFloatUniform("uRadius", max(radius, 1f))
    sh.setFloatUniform("uCore", core)
    sh.setFloatUniform("uBloom", bloom)
    sh.setFloatUniform("uAngle", angle)
    sh.setFloatUniform("uAlpha", alpha)
    sh.setFloatUniform("uMode", f.mode)
    sh.setFloatUniform("uSolid", f.solid.red, f.solid.green, f.solid.blue, 1f)
    sh.setFloatUniform("uPool", f.pool)
    sh.setFloatUniform("uInset", f.inset)
    sh.setFloatUniform("uComet", f.comet)
    sh.setFloatUniform("uCometPos", f.cometPos.x, f.cometPos.y)
    sh.setFloatUniform("uSweep", f.sweep)
    sh.setFloatUniform("uMint", f.mint)
    sh.setFloatUniform("uGood", f.good.red, f.good.green, f.good.blue, 1f)
    sh.setFloatUniform("uBreath", f.breath.coerceIn(0f, 1f))
    sh.setFloatUniform("uHighlight", f.ember)
    // Shade only the edge band (interior pixels are never touched).
    val band = bloom * 2.6f + f.inset
    val bottomBand = if (f.pool > 0f) band * 2.2f else band
    drawRect(e.brush, Offset.Zero, Size(size.width, band))
    drawRect(e.brush, Offset(0f, size.height - bottomBand), Size(size.width, bottomBand))
    drawRect(e.brush, Offset(0f, band), Size(band, size.height - band - bottomBand))
    drawRect(e.brush, Offset(size.width - band, band), Size(band, size.height - band - bottomBand))
}

private fun DrawScope.drawFallbackEdge(
    f: HaloFrame, alpha: Float, core: Float, bloom: Float, angle: Float, radius: Float, matrix: Matrix,
    spectrum: ShaderBrush, thinking: ShaderBrush, specShader: SweepGradient, thinkShader: SweepGradient,
) {
    val brush: Brush = when {
        f.mint >= 0.99f -> androidx.compose.ui.graphics.SolidColor(f.good)
        f.mode < 0.5f -> { matrix.setRotate(angle * 57.2958f, size.width / 2, size.height / 2); specShader.setLocalMatrix(matrix); spectrum }
        f.mode < 1.5f -> { matrix.setRotate(angle * 57.2958f, size.width / 2, size.height / 2); thinkShader.setLocalMatrix(matrix); thinking }
        else -> androidx.compose.ui.graphics.SolidColor(f.solid)
    }
    val r = max(radius, 24f)
    fun ring(width: Float, a: Float, topA: Float = a) {
        val inset = width / 2f + f.inset
        val rect = Rect(inset, inset, size.width - inset, size.height - inset)
        if (f.pool > 0f) {
            // Pool: bright along the bottom, faint on top.
            drawRoundRect(brush, rect.topLeft, rect.size, CornerRadius(max(r - inset, 0f)), alpha = (topA * (1f - f.pool * 0.8f)).coerceIn(0f, 1f), style = Stroke(width))
            drawRect(brush, Offset(0f, size.height - width * 1.6f), Size(size.width, width * 1.6f), alpha = (a * f.pool).coerceIn(0f, 1f))
        } else drawRoundRect(brush, rect.topLeft, rect.size, CornerRadius(max(r - inset, 0f)), alpha = a.coerceIn(0f, 1f), style = Stroke(width))
    }
    ring(bloom, 0.10f * alpha)
    ring(bloom * 0.5f, 0.22f * alpha)
    ring(core, 0.9f * alpha)
}

private fun DrawScope.drawStaticLine(f: HaloFrame, c: io.github.rulermaster1.fitz.ui.theme.FitzColors, alpha: Float, core: Float) {
    val color = when {
        f.mode >= 1.5f -> f.solid
        f.mint > 0.5f -> c.good
        f.mode >= 0.5f -> Spectrum.GoldLight
        else -> Spectrum.Gold
    }
    drawRect(color, alpha = alpha, style = Stroke(core * 0.6f))
}

private fun DrawScope.drawGhost(g: GhostTouch, now: Long, color: Color, dotR: Float, ringMax: Float, reduce: Boolean) {
    val ms = (now - g.startNanos) / 1e6f
    val mk = g.mark
    val p = Offset(mk.x, mk.y)
    if (reduce) {
        val a = if (ms < 600f) 1f else (1f - (ms - 600f) / 200f).coerceIn(0f, 1f)
        drawCircle(Spectrum.Navy, dotR + 2.dp.toPx(), p, alpha = a * 0.85f)
        drawCircle(color, dotR, p, alpha = a)
        return
    }
    when (mk.kind) {
        TouchKind.SWIPE -> {
            val end = Offset(mk.endX, mk.endY)
            val head = (ms / 320f).coerceIn(0f, 1f)
            val fade = (1f - (ms - 420f) / 380f).coerceIn(0f, 1f)
            val n = 18
            for (i in 0..n) {
                val t = head - i * 0.035f
                if (t < 0f) break
                val q = Offset(p.x + (end.x - p.x) * t, p.y + (end.y - p.y) * t)
                val k = 1f - i / n.toFloat()
                drawCircle(Spectrum.Navy, dotR * (0.25f + 0.75f * k) + 1.5.dp.toPx(), q, alpha = fade * k * 0.6f)
                drawCircle(Brush.sweepGradient(Spectrum.loop, q), dotR * (0.25f + 0.75f * k), q, alpha = fade * k)
            }
        }
        else -> {
            val land = (ms / 140f).coerceIn(0f, 1f)
            val scale = 1.6f - 0.6f * Motion.SineInOut.transform(land)
            val holdEnd = if (mk.kind == TouchKind.LONG_PRESS) 760f else 260f
            val dotA = if (ms < holdEnd) 1f else (1f - (ms - holdEnd) / 260f).coerceIn(0f, 1f)
            // Gold dot with a navy ring so it reads on light screens too (§13), cream highlight at the centre.
            drawCircle(Spectrum.Navy, dotR * scale + 2.dp.toPx(), p, alpha = dotA * 0.85f)
            drawCircle(color, dotR * scale, p, alpha = dotA)
            drawCircle(Spectrum.Cream, dotR * scale * 0.38f, p, alpha = dotA * 0.9f)
            if (mk.kind == TouchKind.LONG_PRESS && ms < holdEnd) {
                val sweep = (ms / holdEnd) * 360f
                drawArc(Brush.sweepGradient(Spectrum.loop, p), -90f, sweep, false, Offset(p.x - dotR * 2f, p.y - dotR * 2f), Size(dotR * 4f, dotR * 4f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
            val rs = ms - 260f
            if (rs > 0f) {
                val t = (rs / 440f).coerceIn(0f, 1f)
                val r = dotR + (ringMax - dotR) * (1f - (1f - t) * (1f - t))
                drawCircle(Spectrum.Navy, r, p, alpha = (1f - t) * 0.5f, style = Stroke(3.5.dp.toPx()))
                drawCircle(Brush.sweepGradient(Spectrum.loop, p), r, p, alpha = (1f - t) * 0.9f, style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}

@Suppress("unused")
private fun lerpColor(a: Color, b: Color, t: Float) = lerp(a, b, t)

@Suppress("unused")
private fun absf(v: Float) = abs(v)
