package io.github.rulermaster1.fitz.update

import android.app.DownloadManager
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** Fetches small release assets (the `.sha256` file) and hashes files. The APK itself goes through [SystemDownloads]. */
class UpdateDownloader(private val http: OkHttpClient, private val userAgent: String) {

    suspend fun fetchText(url: String): String = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).header("User-Agent", userAgent).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Checksum download failed (HTTP ${r.code})")
            r.body.string().take(64 * 1024)
        }
    }

    companion object {
        fun sha256(file: File): String = file.inputStream().use { sha256(it) }

        fun sha256(input: InputStream): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * The release APK is fetched by the system DownloadManager into the public Downloads folder (no permission needed on
 * API 29+). Fitz never installs it: the user opens the verified file from Downloads and Android's own installer takes
 * over, so Fitz needs no install permission.
 */
class SystemDownloads(private val ctx: Context) {
    private val dm: DownloadManager get() = ctx.getSystemService(DownloadManager::class.java)

    data class Status(val state: Int, val reason: Int, val downloaded: Long, val total: Long)

    fun enqueue(r: ReleaseInfo, userAgent: String, allowMetered: Boolean): Long {
        val req = DownloadManager.Request(Uri.parse(r.apkUrl))
            .setTitle(Releases.downloadTitle(r.version))
            .setDescription("Fitz checks it before telling you it's ready")
            .setMimeType(APK_MIME)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, Releases.apkName(r.version))
            .setAllowedOverMetered(allowMetered)
            .setAllowedOverRoaming(allowMetered)
            .addRequestHeader("User-Agent", userAgent)
        return dm.enqueue(req)
    }

    /** Null when the download no longer exists (removed by the user or the system). */
    fun status(id: Long): Status? = runCatching {
        dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (!c.moveToFirst()) null
            else Status(
                state = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
                downloaded = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
            )
        }
    }.getOrNull()

    /** Cancels the download and deletes its file from Downloads. */
    fun remove(id: Long) { if (id >= 0) runCatching { dm.remove(id) } }

    /** Copies the finished download (read through DownloadManager) to [dest] for verification. */
    fun copyTo(id: Long, dest: File) {
        dest.parentFile?.mkdirs()
        val pfd = dm.openDownloadedFile(id)
        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input -> dest.outputStream().use { input.copyTo(it, 64 * 1024) } }
    }

    companion object {
        const val APK_MIME = "application/vnd.android.package-archive"

        /** Human text for a failed download's COLUMN_REASON. */
        fun failureText(reason: Int): String = when (reason) {
            DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough storage for the download"
            DownloadManager.ERROR_DEVICE_NOT_FOUND -> "No storage available for the download"
            DownloadManager.ERROR_CANNOT_RESUME -> "The download couldn't resume; try again"
            DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "A file with that name is already in Downloads"
            DownloadManager.ERROR_HTTP_DATA_ERROR, DownloadManager.ERROR_TOO_MANY_REDIRECTS,
            DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "The download failed (network error)"
            in 400..599 -> "The download failed (HTTP $reason)"
            else -> "The download failed"
        }

        /** Human text for a paused download's COLUMN_REASON. */
        fun pausedText(reason: Int): String = when (reason) {
            DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "Waiting for Wi-Fi"
            DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "Waiting for a connection"
            DownloadManager.PAUSED_WAITING_TO_RETRY -> "Retrying shortly"
            else -> "Paused"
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
