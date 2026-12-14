package io.github.rulermaster1.fitz.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Downloads release assets into `cacheDir/updates/`, resuming a partial `.part` file with an HTTP Range request. */
class UpdateDownloader(private val http: OkHttpClient, private val userAgent: String) {

    suspend fun fetchText(url: String): String = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).header("User-Agent", userAgent).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Checksum download failed (HTTP ${r.code})")
            r.body.string().take(64 * 1024)
        }
    }

    /** Downloads [url] to [dest] (atomically renamed from `dest.part`). [onProgress] gets (bytes, total) at most ~8×/s. */
    suspend fun download(url: String, dest: File, expectedSize: Long, onProgress: (Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        dest.parentFile?.mkdirs()
        val part = File(dest.path + ".part")
        var have = if (part.isFile) part.length() else 0L
        if (expectedSize > 0 && have > expectedSize) { part.delete(); have = 0 }
        if (expectedSize > 0 && have == expectedSize) { finish(part, dest); return@withContext }
        val req = Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/octet-stream")
            .apply { if (have > 0) header("Range", "bytes=$have-") }
            .build()
        http.newCall(req).execute().use { r ->
            if (r.code == 416) { part.delete(); throw IOException("Download restarted; try again") }
            if (!r.isSuccessful) throw IOException("Download failed (HTTP ${r.code})")
            val append = r.code == 206 && have > 0
            if (!append) have = 0
            val total = if (expectedSize > 0) expectedSize else r.body.contentLength().let { if (it > 0) it + have else -1 }
            var done = have
            var last = 0L
            r.body.byteStream().use { input ->
                FileOutputStream(part, append).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.nanoTime()
                        if (now - last > 120_000_000L) { last = now; onProgress(done, total) }
                    }
                    out.fd.sync()
                }
            }
            onProgress(done, total)
            if (expectedSize > 0 && done != expectedSize) throw IOException("Download incomplete ($done of $expectedSize bytes)")
        }
        finish(part, dest)
    }

    private fun finish(part: File, dest: File) {
        dest.delete()
        if (!part.renameTo(dest)) throw IOException("Couldn't save the download")
    }

    companion object {
        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { s ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * Refuses an APK that is not a genuine newer build of this app: package name must match, versionCode must be higher
 * and the signing certificate must equal the installed one (or be a rotation the APK proves via its lineage).
 */
object ApkVerifier {
    /** Null when the APK is acceptable, else a short human reason. */
    fun problem(ctx: Context, apk: File, currentVersionCode: Long): String? {
        val pm = ctx.packageManager
        val archive = archiveInfo(pm, apk.path) ?: return "The download isn't a valid APK"
        if (archive.packageName != ctx.packageName) return "The download is a different app (${archive.packageName})"
        if (archive.longVersionCode <= currentVersionCode) return "The download isn't newer than this version"
        val self = selfInfo(pm, ctx.packageName) ?: return "Couldn't read this app's signature"
        val mine = self.signingInfo?.apkContentsSigners?.map { certSha(it.toByteArray()) }?.toSet().orEmpty()
        val si = archive.signingInfo ?: return "The download isn't signed"
        val theirs = si.apkContentsSigners?.map { certSha(it.toByteArray()) }?.toSet().orEmpty()
        if (mine.isEmpty() || theirs.isEmpty()) return "Couldn't read the signing certificates"
        if (mine == theirs) return null
        // Key rotation (APK signature scheme v3): the new single signer's lineage must include our current certificate.
        if (!si.hasMultipleSigners() && mine.size == 1) {
            val lineage = si.signingCertificateHistory?.map { certSha(it.toByteArray()) }.orEmpty()
            if (mine.first() in lineage) return null
        }
        return "The download is signed with a different key"
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(pm: PackageManager, path: String): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= 33) pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        else pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun selfInfo(pm: PackageManager, pkg: String): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        else pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
    }.getOrNull()

    private fun certSha(der: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
}
