package io.github.rulermaster1.fitz.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.roundToInt

/** A file the user attached from the composer, already copied into app storage. */
data class Attachment(
    /** Absolute path of the stored copy. */
    val path: String,
    val name: String,
    val mime: String,
    val sizeBytes: Long,
    val isImage: Boolean,
    /** Image preview (the image itself for photos, page 1 for PDFs), or null. */
    val thumbnailPath: String? = null,
) {
    /** Path relative to the workspace keep/ area (what the `files` tool takes with area "keep"), or null. */
    val keepRelativePath: String?
        get() = path.replace('\\', '/').substringAfter("/workspace/keep/", "").ifEmpty { null }
}

/**
 * Transparent helper that hosts the system photo picker, document picker or camera for the overlay (which lives in
 * accessibility windows and cannot receive activity results). Picked items are copied into app storage before the
 * result is delivered through a static callback map keyed by request id (like [PermissionActivity]).
 */
class PickerActivity : ComponentActivity() {

    enum class Kind { PHOTOS, FILES, CAMERA }

    companion object {
        const val MAX_PHOTOS = 5
        const val MAX_EDGE = 1568
        const val MAX_FILE_BYTES = 20L * 1024 * 1024
        private const val EXTRA_ID = "req_id"
        private const val EXTRA_KIND = "kind"
        private val callbacks = ConcurrentHashMap<Int, (List<Attachment>) -> Unit>()
        private val seq = AtomicInteger(0)
        private val main = Handler(Looper.getMainLooper())

        /** Opens the picker for [kind]; [onResult] runs on the main thread (empty list when cancelled). */
        fun pick(context: Context, kind: Kind, onResult: (List<Attachment>) -> Unit) {
            val id = seq.incrementAndGet()
            callbacks[id] = onResult
            runCatching {
                context.startActivity(
                    Intent(context, PickerActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                        .putExtra(EXTRA_ID, id)
                        .putExtra(EXTRA_KIND, kind.name),
                )
            }.onFailure { callbacks.remove(id)?.let { cb -> main.post { cb(emptyList()) } } }
        }

        fun attachmentsCacheDir(context: Context) = File(context.cacheDir, "attachments").apply { mkdirs() }
        fun attachmentsKeepDir(context: Context) = File(context.filesDir, "workspace/keep/attachments").apply { mkdirs() }

        /** Text-like mimes whose content can be inlined into the message. */
        fun isTextLike(mime: String): Boolean = mime.startsWith("text/") || mime in setOf(
            "application/json", "application/xml", "application/javascript", "application/x-yaml", "application/yaml",
            "application/x-sh", "application/sql", "application/csv", "application/x-ndjson", "application/toml",
        )

        fun humanSize(bytes: Long): String = when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${(bytes / 1024.0).roundToInt()} KB"
            else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        }
    }

    private var id = -1
    private var delivered = false
    private var cameraFile: File? = null

    private val photos = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)) { uris -> process(uris, forceImage = true) }
    private val files = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> process(uris, forceImage = false) }
    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraFile
        if (ok && f != null && f.length() > 0) process(listOf(Uri.fromFile(f)), forceImage = true, cleanup = f)
        else { f?.delete(); deliver(emptyList()) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getIntExtra(EXTRA_ID, -1)
        cameraFile = savedInstanceState?.getString("camera")?.let(::File)
        val kind = runCatching { Kind.valueOf(intent.getStringExtra(EXTRA_KIND) ?: "") }.getOrNull()
        if (id < 0 || kind == null) { deliver(emptyList()); return }
        if (savedInstanceState != null) return
        runCatching {
            when (kind) {
                Kind.PHOTOS -> photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                Kind.FILES -> files.launch(arrayOf("*/*"))
                Kind.CAMERA -> {
                    val f = File(attachmentsCacheDir(this), "camera_${System.currentTimeMillis()}.jpg")
                    cameraFile = f
                    camera.launch(FileProvider.getUriForFile(this, "$packageName.attachments", f))
                }
            }
        }.onFailure { deliver(emptyList()) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        cameraFile?.let { outState.putString("camera", it.path) }
    }

    private fun process(uris: List<Uri>, forceImage: Boolean, cleanup: File? = null) {
        if (uris.isEmpty()) { deliver(emptyList()); return }
        lifecycleScope.launch {
            val out = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri -> runCatching { importOne(uri, forceImage) }.getOrNull() }
            }
            cleanup?.delete()
            deliver(out)
        }
    }

    private fun importOne(uri: Uri, forceImage: Boolean): Attachment? {
        val (displayName, declaredSize) = queryMeta(uri)
        val mime = (if (uri.scheme == "file") null else contentResolver.getType(uri))
            ?: displayName.substringAfterLast('.', "").lowercase().let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
            ?: if (forceImage) "image/jpeg" else "application/octet-stream"
        val isImage = forceImage || (mime.startsWith("image/") && mime != "image/svg+xml")
        if (isImage) {
            val bmp = decodeScaled(uri) ?: return null
            val base = safeName(displayName.substringBeforeLast('.').ifBlank { "photo" })
            val f = unique(attachmentsCacheDir(this), "${base}_${System.currentTimeMillis() % 100000}.jpg")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            bmp.recycle()
            return Attachment(f.path, displayName.ifBlank { f.name }, "image/jpeg", f.length(), isImage = true, thumbnailPath = f.path)
        }
        if (declaredSize > MAX_FILE_BYTES) return null
        val dest = unique(attachmentsKeepDir(this), safeName(displayName.ifBlank { "file" }))
        var total = 0L
        val ok = contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { output ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_FILE_BYTES) return@use false
                    output.write(buf, 0, n)
                }
                true
            }
        } ?: false
        if (!ok) { dest.delete(); return null }
        val thumb = if (mime == "application/pdf") renderPdfPage(dest) else null
        return Attachment(dest.path, dest.name, mime, dest.length(), isImage = false, thumbnailPath = thumb)
    }

    private fun queryMeta(uri: Uri): Pair<String, Long> {
        if (uri.scheme == "file") return File(uri.path ?: "").let { it.name to it.length() }
        var name = ""
        var size = -1L
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it).orEmpty() }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                }
            }
        }
        if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        return name to size
    }

    /** Decodes with EXIF orientation applied (ImageDecoder), long edge ≤ [MAX_EDGE], opaque software bitmap. */
    private fun decodeScaled(uri: Uri): Bitmap? {
        val src = if (uri.scheme == "file") ImageDecoder.createSource(File(uri.path!!)) else ImageDecoder.createSource(contentResolver, uri)
        val decoded = ImageDecoder.decodeBitmap(src) { dec, info, _ ->
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            dec.isMutableRequired = false
            val w = info.size.width
            val h = info.size.height
            val long = max(w, h)
            if (long > MAX_EDGE) {
                val s = MAX_EDGE.toFloat() / long
                dec.setTargetSize((w * s).roundToInt().coerceAtLeast(1), (h * s).roundToInt().coerceAtLeast(1))
            }
        }
        if (!decoded.hasAlpha()) return decoded
        // JPEG has no alpha: flatten onto white so transparent PNGs don't turn black.
        val flat = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(decoded, 0f, 0f, null) }
        decoded.recycle()
        return flat
    }

    /** Page 1 of a PDF as a JPEG preview (sent to the model as an image so it can see the document). */
    private fun renderPdfPage(pdf: File): String? = runCatching {
        android.os.ParcelFileDescriptor.open(pdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                if (r.pageCount == 0) return@runCatching null
                r.openPage(0).use { page ->
                    val s = MAX_EDGE.toFloat() / max(page.width, page.height)
                    val bmp = Bitmap.createBitmap((page.width * s).roundToInt().coerceAtLeast(1), (page.height * s).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val f = unique(attachmentsCacheDir(this), "${pdf.nameWithoutExtension}_p1.jpg")
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                    bmp.recycle()
                    f.path
                }
            }
        }
    }.getOrNull()

    private fun safeName(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._ -]"), "_").replace(Regex("\\s+"), "_").trim('.', '_').take(80).ifEmpty { "file" }

    private fun unique(dir: File, name: String): File {
        var f = File(dir, name)
        var i = 1
        val stem = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty() || it == name) "" else ".$it" }
        while (f.exists()) { f = File(dir, "$stem-$i$ext"); i++ }
        return f
    }

    private fun deliver(items: List<Attachment>) {
        if (!delivered) {
            delivered = true
            callbacks.remove(id)?.invoke(items)
        }
        if (!isFinishing) finish()
    }

    override fun onDestroy() {
        if (isFinishing && !delivered) { delivered = true; callbacks.remove(id)?.invoke(emptyList()) }
        super.onDestroy()
        overridePendingTransitionCompat()
    }

    override fun finish() {
        super.finish()
        overridePendingTransitionCompat()
    }

    @Suppress("DEPRECATION")
    private fun overridePendingTransitionCompat() {
        if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        else overridePendingTransition(0, 0)
    }
}
