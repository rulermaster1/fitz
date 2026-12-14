package io.github.rulermaster1.fitz.overlay

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import io.github.rulermaster1.fitz.data.SummonEffect
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import io.github.rulermaster1.fitz.ui.theme.SummonRainbow
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.roundToInt

/*
 * Bubble Ripple — the summon effect (DESIGN §12). A liquid ripple from the side-key origin: a soft Gaussian
 * wavefront tinted with thin-film iridescence (SummonRainbow, the app's only rainbow), a specular glint riding
 * the leading edge, 2–3 decaying echoes with spring-eased spacing, a slight wobble so it reads as liquid. As it
 * reaches the edges the film cools into the gold Halo. Geometry per frame lives in [RippleFrame] (computed once
 * on the CPU from [BurstSpec]); the Halo draws the film (half resolution), the Backdrop only reveals the blurred
 * snapshot behind the front (no displacement: mid-range GPUs could not hold 60 fps with it).
 */

/** Per-frame ripple geometry, mutated in place (no allocation per frame). */
internal class RippleFrame {
    var t = 0f          // seconds since first frame (drives wobble / hue drift)
    var front = 0f      // px, leading wavefront radius
    var space = 0f      // px, echo spacing (spring-eased)
    var width = 0f      // px, Gaussian band width
    var amp = 0f        // 0..1 overall strength
    var wobble = 0f     // px, radius wobble amplitude
    var echoes = 0f     // number of echo rings (0..3)
    var cool = 0f       // 0..1 film → gold
    val active get() = amp > 0.002f

    fun update(b: BurstSpec, ms: Float) {
        val p = (ms / b.durationMs).coerceIn(0f, 1f)
        t = ms / 1000f
        front = b.radius(ms)
        space = b.spacing(ms)
        width = b.dp * (if (b.effect == SummonEffect.SUBTLE) 16f + 14f * p else 13f + 17f * p)
        val fadeIn = smooth(0f, 0.05f, p)
        val fadeOut = 1f - smooth(if (b.effect == SummonEffect.SUBTLE) 0.45f else 0.55f, 1f, p)
        amp = if (ms < 0f) 0f else fadeIn * fadeOut
        wobble = b.dp * (1.5f + 5f * p)
        echoes = (b.rings - 1).toFloat()
        cool = b.handoff(ms)
    }
}

internal fun smooth(e0: Float, e1: Float, x: Float): Float {
    val k = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
    return k * k * (3f - 2f * k)
}

private fun f(v: Float) = String.format(Locale.US, "%.4f", v)
private fun h3(c: Color) = "half3(${f(c.red)}, ${f(c.green)}, ${f(c.blue)})"

/** Thin-film palette from [SummonRainbow], slightly desaturated and lifted (luminous). */
private val FILM_SRC: String by lazy {
    val cs = SummonRainbow.stops
    val n = cs.size - 1
    val sb = StringBuilder("half3 filmRaw(float h) {\n  float s = fract(h) * ${n}.0;\n")
    for (i in 0 until n) sb.append("  if (s < ${i + 1}.0) return mix(${h3(cs[i])}, ${h3(cs[i + 1])}, smoothstep(0.0, 1.0, s - ${i}.0));\n")
    sb.append("  return ${h3(cs[0])};\n}\n")
    sb.append(
        """
        half3 film(float h) {
          half3 c = filmRaw(h);
          float l = dot(c, half3(0.299, 0.587, 0.114));
          c = mix(c, half3(l), 0.14);
          return c * 0.82 + 0.18;
        }
        float wobble(float a, float t) {
          return sin(a * 5.0 + t * 4.1 + 0.7) * 0.5 + sin(a * 9.0 - t * 6.3 + 2.1) * 0.3 + sin(a * 15.0 + t * 9.7) * 0.2;
        }
        """.trimIndent(),
    )
    sb.toString()
}

private val RIPPLE_SRC: String by lazy {
    """
uniform float2 uOrigin;
uniform float uFront;
uniform float uSpace;
uniform float uWidth;
uniform float uAmp;
uniform float uWob;
uniform float uEchoes;
uniform float uT;
uniform float uMaxR;
uniform float uCool;
uniform float uI;
uniform float uDark;
uniform float uLight;

$FILM_SRC

half4 main(float2 fc) {
  float2 v = fc - uOrigin;
  float d = length(v);
  float ang = atan(v.y, v.x);
  float dd = d + wobble(ang, uT) * uWob;
  half3 iris = mix(${h3(Spectrum.Gold)}, ${h3(Spectrum.GoldLight)}, 0.5 + 0.5 * sin(ang * 3.0 + uT * 3.0));
  float glint = 0.3 + 0.7 * pow(0.5 + 0.5 * cos(ang - uLight), 3.0);
  half3 acc = half3(0.0);
  float al = 0.0;
  float trough = 0.0;
  for (int i = 0; i < 3; i++) {
    float fi = float(i);
    float r = uFront - fi * uSpace;
    float w = uWidth * (1.0 + 0.3 * fi);
    float amp = uAmp * step(fi, uEchoes) * pow(0.56, fi) * smoothstep(0.0, w * 1.5, r);
    float x = (dd - r) / w;
    float g = exp(-x * x * 1.5);
    float h = ang * 0.42 + sin(ang * 3.0 + uT * 2.2 + fi) * 0.09 + x * 0.17 + uT * 0.5 + fi * 0.23 + dd / uMaxR * 0.45;
    half3 col = mix(film(h), iris, uCool);
    float sx = (x - 0.55) / 0.2;
    float spec = exp(-sx * sx) * glint * (fi < 0.5 ? 1.0 : 0.35) * (1.0 - 0.7 * uCool);
    acc += (col * g + half3(spec)) * amp;
    al += (g * 0.55 + spec * 0.75) * amp;
    float tx = (x + 1.3) / 0.6;
    trough += exp(-tx * tx) * amp;
  }
  // faint film sheen inside the bubble
  float inside = (1.0 - smoothstep(uFront - uWidth * 4.0, uFront, dd)) * (0.35 + 0.65 * smoothstep(0.0, uFront, dd)) * uAmp;
  acc += mix(film(ang * 0.15 + uT * 0.3 + d / uMaxR), iris, uCool) * inside * 0.045;
  al += inside * 0.03;
  acc *= uI;
  al *= uI;
  half3 rgb = clamp(acc, 0.0, 1.0);
  float mx = max(rgb.r, max(rgb.g, rgb.b));
  float a = mix(max(al * 0.85, mx * 0.9), al * 0.45 + trough * 0.05 * uI, uDark);
  a = clamp(a, 0.0, 1.0);
  return half4(rgb * mix(0.94, 1.0, uDark), a);
}
"""
}

/** Shared perf verdict: once a summon misses its frame budget the lightweight ripple is used for this process. */
internal object RipplePerf {
    @Volatile var lite = false
    private var frames = 0
    private var slow = 0

    fun reset() { frames = 0; slow = 0 }

    /** Feeds one vsync delta (ms) from the Halo frame loop while the ripple runs; skips the window's first frames. */
    fun sample(deltaMs: Float) {
        if (lite) return
        frames++
        if (frames <= 2 || frames > 8) return
        if (deltaMs > 20f) slow++
        if (slow >= 2) lite = true
    }
}

/**
 * AGSL ripple rendered at [SCALE] resolution into a RenderNode with a compositing layer, then drawn scaled up:
 * the film is soft, so half-res is invisible and the shader touches a quarter of the pixels. Node, paint and shader
 * are reused; a frame only sets uniforms and re-records one rect.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class RippleShader {
    val shader = RuntimeShader(RIPPLE_SRC)
    private val paint = Paint().apply { shader = this@RippleShader.shader }
    private val node = RenderNode("fitzRipple").apply { setUseCompositingLayer(true, null) }
    private var nw = 0
    private var nh = 0

    fun set(b: BurstSpec, r: RippleFrame, intensity: Float, dark: Boolean, k: Float) {
        val s = shader
        s.setFloatUniform("uOrigin", b.origin.x * k, b.origin.y * k)
        s.setFloatUniform("uFront", r.front * k)
        s.setFloatUniform("uSpace", r.space * k)
        s.setFloatUniform("uWidth", r.width * k)
        s.setFloatUniform("uAmp", r.amp)
        s.setFloatUniform("uWob", r.wobble * k)
        s.setFloatUniform("uEchoes", r.echoes)
        s.setFloatUniform("uT", r.t)
        s.setFloatUniform("uMaxR", b.maxRadius * k)
        s.setFloatUniform("uCool", r.cool)
        s.setFloatUniform("uI", intensity)
        s.setFloatUniform("uDark", if (dark) 1f else 0f)
        s.setFloatUniform("uLight", -2.2f)
    }

    fun draw(canvas: android.graphics.Canvas, w: Float, h: Float) {
        val tw = ceil(w * SCALE).toInt().coerceAtLeast(1)
        val th = ceil(h * SCALE).toInt().coerceAtLeast(1)
        if (!canvas.isHardwareAccelerated) {
            canvas.save(); canvas.scale(1f / SCALE, 1f / SCALE); canvas.drawRect(0f, 0f, tw.toFloat(), th.toFloat(), paint); canvas.restore()
            return
        }
        if (tw != nw || th != nh) { node.setPosition(0, 0, tw, th); nw = tw; nh = th }
        val rc = node.beginRecording(tw, th)
        rc.drawRect(0f, 0f, tw.toFloat(), th.toFloat(), paint)
        node.endRecording()
        canvas.save()
        canvas.scale(1f / SCALE, 1f / SCALE)
        canvas.drawRenderNode(node)
        canvas.restore()
    }

    companion object { const val SCALE = 0.5f }
}

/** One full-screen draw of the ripple film: half-res AGSL on API 33+, layered soft radial gradients otherwise (or when slow). */
internal fun DrawScope.drawRipple(b: BurstSpec, r: RippleFrame, sh: RippleShader?, fb: RippleFallback, intensity: Float, dark: Boolean) {
    if (!r.active) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && sh != null && !RipplePerf.lite) {
        sh.set(b, r, intensity, dark, RippleShader.SCALE)
        drawIntoCanvas { sh.draw(it.nativeCanvas, size.width, size.height) }
    } else fb.draw(this, b, r, intensity)
}

/**
 * API 30–32: concentric soft rings, each a RadialGradient whose stops sweep across the band (transparent → film
 * colours → glint → transparent). Shaders are cached by quantised width/radius ratio and repositioned through
 * their local matrix, so steady-state frames allocate nothing.
 */
internal class RippleFallback {
    private val cache = HashMap<Int, ShaderBrush>()
    private val shaders = HashMap<Int, RadialGradient>()
    private val mx = Matrix()

    private fun bucket(q: Float): Int = (ln(q.coerceIn(0.01f, 4f) / 0.01f) / ln(4f / 0.01f) * 23f).roundToInt()
    private fun bucketQ(k: Int): Float = 0.01f * Math.pow((4f / 0.01f).toDouble(), k / 23.0).toFloat()

    private fun gradient(key: Int, ring: Int, k: Int): RadialGradient {
        val g = shaders.getOrPut(key) {
            val q = bucketQ(k)
            val outer = 1f + 1.8f * q
            val c = 1f / outer
            val hw = q / outer
            val cs = SummonRainbow.stops
            fun film(i: Int, a: Float): Int { val col = cs[(i + ring * 2) % (cs.size - 1)]; return androidx.compose.ui.graphics.lerp(col, Color.White, 0.14f).copy(alpha = a).toArgb() }
            val pos = floatArrayOf(0f, c - 1.8f * hw, c - 1.0f * hw, c - 0.4f * hw, c + 0.1f * hw, c + 0.5f * hw, c + 0.9f * hw, 1f)
            for (i in pos.indices) pos[i] = pos[i].coerceIn(if (i == 0) 0f else pos[i - 1], 1f)
            val colors = intArrayOf(
                0, 0, film(4, 0.25f), film(3, 0.7f), film(1, 0.85f), Color.White.copy(alpha = 0.8f).toArgb(), film(0, 0.2f), 0,
            )
            RadialGradient(0f, 0f, 1f, colors, pos, Shader.TileMode.CLAMP)
        }
        return g
    }

    fun draw(s: DrawScope, b: BurstSpec, r: RippleFrame, intensity: Float) {
        for (i in 0..r.echoes.toInt()) {
            val rad = r.front - i * r.space
            val w = r.width * (1f + 0.3f * i)
            if (rad <= 0f) continue
            val a = r.amp * Math.pow(0.56, i.toDouble()).toFloat() * smooth(0f, w * 1.5f, rad) * intensity * (1f - r.cool)
            if (a < 0.01f) continue
            val k = bucket(w / rad)
            val key = i * 100 + k
            val g = gradient(key, i, k)
            val brush = cache.getOrPut(key) { ShaderBrush(g) }
            val outer = rad + 1.8f * w
            mx.setScale(outer, outer); mx.postTranslate(b.origin.x, b.origin.y)
            g.setLocalMatrix(mx)
            s.drawCircle(brush, outer, b.origin, alpha = a)
        }
    }
}
