package io.github.rulermaster1.fitz.overlay

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Blur once (DESIGN §8.6): downscale to 1/6, blur off the main thread — platform RenderEffect rendered into a bitmap
 * once on API 31+, stack blur on API 30. Never live blur.
 */
internal object Blur {
    private const val SCALE = 6
    private const val RADIUS = 18 // at 1/6 scale ≈ 108 px at full size

    suspend fun blurSnapshot(src: Bitmap): Bitmap? = withContext(Dispatchers.Default) {
        runCatching {
            val soft = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) else src
            val w = max(1, soft.width / SCALE)
            val h = max(1, soft.height / SCALE)
            val small = Bitmap.createScaledBitmap(soft, w, h, true)
            val out = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) renderEffectBlur(small) ?: stackBlur(small, RADIUS)
            else stackBlur(small, RADIUS)
            if (out !== small) small.recycle()
            out
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun renderEffectBlur(src: Bitmap): Bitmap? {
        val w = src.width
        val h = src.height
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 1, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
        val renderer = HardwareRenderer()
        val node = RenderNode("fitz-blur")
        return try {
            node.setPosition(0, 0, w, h)
            node.setRenderEffect(RenderEffect.createBlurEffect(RADIUS.toFloat(), RADIUS.toFloat(), Shader.TileMode.CLAMP))
            val canvas = node.beginRecording()
            canvas.drawBitmap(src, 0f, 0f, null)
            node.endRecording()
            renderer.setSurface(reader.surface)
            renderer.setContentRoot(node)
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            val image = reader.acquireNextImage() ?: return null
            image.use { img ->
                val hb = img.hardwareBuffer ?: return null
                hb.use { buf ->
                    Bitmap.wrapHardwareBuffer(buf, ColorSpace.get(ColorSpace.Named.SRGB))?.copy(Bitmap.Config.ARGB_8888, false)
                }
            }
        } catch (_: Throwable) {
            null
        } finally {
            node.discardDisplayList()
            renderer.destroy()
            reader.close()
        }
    }

    /** Mario Klingemann's stack blur (in place on a mutable copy). */
    fun stackBlur(src: Bitmap, radius: Int): Bitmap {
        val bmp = src.copy(Bitmap.Config.ARGB_8888, true)
        val w = bmp.width
        val h = bmp.height
        val pix = IntArray(w * h)
        bmp.getPixels(pix, 0, w, 0, 0, w, h)
        val wm = w - 1
        val hm = h - 1
        val wh = w * h
        val div = radius + radius + 1
        val r = IntArray(wh); val g = IntArray(wh); val b = IntArray(wh)
        val vmin = IntArray(max(w, h))
        var divsum = (div + 1) shr 1
        divsum *= divsum
        val dv = IntArray(256 * divsum) { it / divsum }
        val stack = Array(div) { IntArray(3) }
        val r1 = radius + 1
        var yi = 0
        var yw = 0
        for (y in 0 until h) {
            var rinsum = 0; var ginsum = 0; var binsum = 0
            var routsum = 0; var goutsum = 0; var boutsum = 0
            var rsum = 0; var gsum = 0; var bsum = 0
            for (i in -radius..radius) {
                val p = pix[yi + min(wm, max(i, 0))]
                val sir = stack[i + radius]
                sir[0] = (p and 0xff0000) shr 16; sir[1] = (p and 0x00ff00) shr 8; sir[2] = p and 0x0000ff
                val rbs = r1 - kotlin.math.abs(i)
                rsum += sir[0] * rbs; gsum += sir[1] * rbs; bsum += sir[2] * rbs
                if (i > 0) { rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2] } else { routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2] }
            }
            var stackpointer = radius
            for (x in 0 until w) {
                r[yi] = dv[rsum]; g[yi] = dv[gsum]; b[yi] = dv[bsum]
                rsum -= routsum; gsum -= goutsum; bsum -= boutsum
                val stackstart = stackpointer - radius + div
                var sir = stack[stackstart % div]
                routsum -= sir[0]; goutsum -= sir[1]; boutsum -= sir[2]
                if (y == 0) vmin[x] = min(x + radius + 1, wm)
                val p = pix[yw + vmin[x]]
                sir[0] = (p and 0xff0000) shr 16; sir[1] = (p and 0x00ff00) shr 8; sir[2] = p and 0x0000ff
                rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
                rsum += rinsum; gsum += ginsum; bsum += binsum
                stackpointer = (stackpointer + 1) % div
                sir = stack[stackpointer % div]
                routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
                rinsum -= sir[0]; ginsum -= sir[1]; binsum -= sir[2]
                yi++
            }
            yw += w
        }
        for (x in 0 until w) {
            var rinsum = 0; var ginsum = 0; var binsum = 0
            var routsum = 0; var goutsum = 0; var boutsum = 0
            var rsum = 0; var gsum = 0; var bsum = 0
            var yp = -radius * w
            for (i in -radius..radius) {
                yi = max(0, yp) + x
                val sir = stack[i + radius]
                sir[0] = r[yi]; sir[1] = g[yi]; sir[2] = b[yi]
                val rbs = r1 - kotlin.math.abs(i)
                rsum += r[yi] * rbs; gsum += g[yi] * rbs; bsum += b[yi] * rbs
                if (i > 0) { rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2] } else { routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2] }
                if (i < hm) yp += w
            }
            yi = x
            var stackpointer = radius
            for (y in 0 until h) {
                pix[yi] = (0xff000000.toInt() and pix[yi]) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]
                rsum -= routsum; gsum -= goutsum; bsum -= boutsum
                val stackstart = stackpointer - radius + div
                var sir = stack[stackstart % div]
                routsum -= sir[0]; goutsum -= sir[1]; boutsum -= sir[2]
                if (x == 0) vmin[y] = min(y + r1, hm) * w
                val p = x + vmin[y]
                sir[0] = r[p]; sir[1] = g[p]; sir[2] = b[p]
                rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
                rsum += rinsum; gsum += ginsum; bsum += binsum
                stackpointer = (stackpointer + 1) % div
                sir = stack[stackpointer]
                routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
                rinsum -= sir[0]; ginsum -= sir[1]; binsum -= sir[2]
                yi += w
            }
        }
        bmp.setPixels(pix, 0, w, 0, 0, w, h)
        return bmp
    }

    /** 64×64 static noise tile drawn at 2 % alpha over glass (prevents banding). Built once. */
    val noise: Bitmap by lazy {
        val n = 64
        val rnd = Random(7)
        val px = IntArray(n * n) { val v = rnd.nextInt(256); (0xff shl 24) or (v shl 16) or (v shl 8) or v }
        Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
    }

    /** Saves the summon snapshot for the Screen chip (long edge ≤ 768 px, JPEG). */
    suspend fun saveForAttach(src: Bitmap, dir: File): String? = withContext(Dispatchers.IO) {
        runCatching {
            dir.mkdirs()
            dir.listFiles()?.sortedBy { it.lastModified() }?.dropLast(4)?.forEach { it.delete() }
            val soft = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) else src
            val long = max(soft.width, soft.height)
            val s = if (long > 768) 768f / long else 1f
            val scaled = if (s < 1f) Bitmap.createScaledBitmap(soft, (soft.width * s).toInt(), (soft.height * s).toInt(), true) else soft
            val f = File(dir, "screen_${System.currentTimeMillis()}.jpg")
            FileOutputStream(f).use { scaled.compress(Bitmap.CompressFormat.JPEG, 78, it) }
            if (scaled !== soft) scaled.recycle()
            f.absolutePath
        }.getOrNull()
    }

    /** Small thumbnail for the Screen chip. */
    fun thumbnail(src: Bitmap, heightPx: Int = 96): Bitmap? = runCatching {
        val soft = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) else src
        val s = heightPx.toFloat() / soft.height
        Bitmap.createScaledBitmap(soft, max(1, (soft.width * s).toInt()), heightPx, true)
    }.getOrNull()
}
