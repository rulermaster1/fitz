package io.github.rulermaster1.fitz.agent

import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.data.AskQuestion
import io.github.rulermaster1.fitz.data.Checkpoint
import io.github.rulermaster1.fitz.data.QuestionType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The wire format of a checkpoint answer (UI / notification → engine → `ask` tool → model):
 * `{"action":"Continue","answers":{"color":"Red","qty":2},"note":"…"}`. A plain (non-JSON) string is a typed reply.
 */
object CheckpointAnswer {
    const val REPLY = "reply"

    data class Parsed(val action: String?, val answers: JsonObject, val note: String?)

    fun encode(action: String, answers: Map<String, JsonElement>, note: String? = null): String = buildJsonObject {
        put("action", action)
        put("answers", JsonObject(answers))
        if (!note.isNullOrBlank()) put("note", note.trim())
    }.toString()

    fun parse(raw: String?): Parsed? {
        if (raw == null) return null
        val t = raw.trim()
        if (t.startsWith("{")) runCatching {
            val o = AppJson.parseToJsonElement(t).jsonObject
            val action = (o["action"] as? JsonPrimitive)?.content
            val answers = o["answers"] as? JsonObject ?: JsonObject(emptyMap())
            val note = (o["note"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            return Parsed(action, answers, note)
        }
        return Parsed(REPLY, JsonObject(emptyMap()), t.ifBlank { null })
    }

    /** "Stop" / "Cancel" style actions end the run gracefully. */
    fun isStop(action: String?): Boolean = action?.trim()?.lowercase() in setOf("stop", "cancel", "stop here", "never mind", "nevermind", "quit")

    fun display(q: AskQuestion?, v: JsonElement): String = when {
        v is JsonNull -> "—"
        v is JsonArray -> v.joinToString(", ") { (it as? JsonPrimitive)?.content ?: it.toString() }.ifBlank { "none" }
        v is JsonPrimitive && q?.type == QuestionType.YES_NO -> if (v.content == "true") "Yes" else if (v.content == "false") "No" else v.content
        v is JsonPrimitive && q?.type == QuestionType.RATING -> "${v.content}/${(q.max ?: 5.0).toInt()}"
        v is JsonPrimitive && q?.type == QuestionType.DATE && q.options.isEmpty() ->
            runCatching { java.time.LocalDate.parse(v.content).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.getDefault())) }.getOrDefault(v.content)
        v is JsonPrimitive -> {
            // Show the option label for a value the model gave.
            val o = q?.options?.firstOrNull { it.answer == v.content }
            o?.label ?: v.content
        }
        else -> v.toString()
    }

    fun displayAnswers(cp: Checkpoint, answers: JsonObject): Map<String, String> =
        answers.entries.associate { (k, v) -> k to display(cp.questions.firstOrNull { it.id == k }, v) }
}

/**
 * Resolves `ask` option images (DESIGN §3.5, user feedback) into local thumbnail files:
 * - `element:<index>` → crop of that element (bounds from the last screen read) from ONE fresh screenshot,
 * - `screen` / `screen:<l>,<t>,<r>,<b>` → the whole screen / that screen-pixel rect from the same screenshot,
 * - `https://…` → fetched with the shared OkHttp client (size-capped, cached by URL hash).
 * Anything unresolvable just drops the image (the option still renders). Thumbnails are ≤ [EDGE] px JPEGs.
 */
internal class OptionImages(private val rc: RunCtx) {
    suspend fun resolve(questions: List<io.github.rulermaster1.fitz.data.AskQuestion>): List<io.github.rulermaster1.fitz.data.AskQuestion> {
        val specs = questions.flatMap { q -> q.options.mapNotNull { it.image } }
        if (specs.isEmpty()) return questions
        val needsScreen = specs.any { !it.startsWith("https://", true) && !it.startsWith("http://", true) }
        val phone = rc.run.ui.mode == UiMode.PHONE || rc.run.ui.mode == UiMode.TRAY
        val shot = if (needsScreen && phone && rc.screenAvailable && !rc.run.background) capture() else null
        try {
            val cache = HashMap<String, String?>()
            return questions.map { q ->
                if (q.options.none { it.image != null }) q
                else q.copy(options = q.options.map { o ->
                    val spec = o.image ?: return@map o
                    o.copy(image = cache.getOrPut(spec) { runCatching { one(spec, shot) }.getOrNull() })
                })
            }
        } finally { shot?.first?.recycle() }
    }

    private suspend fun one(spec: String, shot: Pair<android.graphics.Bitmap, android.graphics.Rect?>?): String? {
        val s = spec.trim()
        if (s.startsWith("https://", true)) return fetch(s)
        if (s.startsWith("http://", true)) return null
        val (bmp, origin) = shot ?: return null
        val rect: android.graphics.Rect? = when {
            s.equals("screen", true) -> null
            s.startsWith("screen:", true) -> s.substringAfter(':').split(',').mapNotNull { it.trim().toFloatOrNull()?.toInt() }
                .takeIf { it.size == 4 }?.let { (l, t, r, b) -> android.graphics.Rect(l, t, r, b) } ?: return null
            else -> {
                val idx = s.removePrefix("element:").removePrefix("#").removePrefix("[").removeSuffix("]").trim().toIntOrNull() ?: return null
                val scr = rc.lastScreen ?: return null
                (scr.element(idx) ?: scr.elements.firstOrNull { it.index == idx })?.bounds ?: return null
            }
        }
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val r = rect?.let { android.graphics.Rect(it).apply { if (origin != null) offset(-origin.left, -origin.top); intersect(0, 0, bmp.width, bmp.height) } }
            if (r != null && (r.width() < 8 || r.height() < 8)) return@withContext null
            val crop = if (r != null) android.graphics.Bitmap.createBitmap(bmp, r.left, r.top, r.width(), r.height()) else bmp
            save(crop, "opt_" + io.github.rulermaster1.fitz.data.newId()).also { if (crop !== bmp) crop.recycle() }
        }
    }

    /** One fresh capture of the current app window (overlays hidden where window capture is unavailable). */
    private suspend fun capture(): Pair<android.graphics.Bitmap, android.graphics.Rect?>? {
        val s = rc.service ?: return null
        val host = io.github.rulermaster1.fitz.core.Graph.overlay
        val hide = !s.windowCaptureSupported && host != null
        if (hide) host?.beginCapture()
        return try { s.captureAppWindowWithOrigin() } catch (_: Throwable) { null } finally { if (hide) host?.endCapture() }
    }

    private suspend fun fetch(url: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val dir = java.io.File(rc.workspaceDir.parentFile ?: rc.workspaceDir, "ask_image_cache").apply { mkdirs() }
        val key = java.security.MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        val cached = java.io.File(dir, "$key.jpg")
        if (cached.length() > 0) return@withContext cached.absolutePath
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Fitz/1.0 (Android)").build()
        val client = io.github.rulermaster1.fitz.core.Graph.http.newBuilder().readTimeout(15, java.util.concurrent.TimeUnit.SECONDS).callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body ?: return@withContext null
            if (!resp.isSuccessful || (body.contentLength() > MAX_BYTES)) return@withContext null
            val bytes = body.source().let { src -> src.request(MAX_BYTES + 1); if (src.buffer.size > MAX_BYTES) return@withContext null; src.buffer.readByteArray() }
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth <= 0) return@withContext null
            var sample = 1
            while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= EDGE) sample *= 2
            val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@withContext null
            val tmp = save(bmp, "dl_$key") ?: return@withContext null
            bmp.recycle()
            java.io.File(tmp).let { f -> if (f.renameTo(cached)) cached.absolutePath else f.absolutePath }
        }
    }

    private fun save(src: android.graphics.Bitmap, name: String): String? = runCatching {
        val longest = maxOf(src.width, src.height)
        val scaled = if (longest > EDGE) {
            val f = EDGE.toFloat() / longest
            android.graphics.Bitmap.createScaledBitmap(src, (src.width * f).toInt().coerceAtLeast(1), (src.height * f).toInt().coerceAtLeast(1), true)
        } else src
        val file = java.io.File(rc.workspaceDir, "$name.jpg")
        file.outputStream().use { scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
        if (scaled !== src) scaled.recycle()
        file.absolutePath
    }.getOrNull()

    private companion object {
        const val EDGE = 360
        const val MAX_BYTES = 3L * 1024 * 1024
    }
}
