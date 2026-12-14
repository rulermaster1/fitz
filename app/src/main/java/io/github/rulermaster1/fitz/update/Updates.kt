package io.github.rulermaster1.fitz.update

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.app.DownloadManager
import android.net.ConnectivityManager
import android.net.Uri
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.rulermaster1.fitz.BuildConfig
import io.github.rulermaster1.fitz.R
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.ui.hub.HubLinks
import io.github.rulermaster1.fitz.ui.hub.tryStart
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class UpdatePhase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, VERIFYING, READY, ERROR }

data class UpdateUi(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    /** The newer release on offer (AVAILABLE … READY, and ERROR when a download/verification failed). */
    val release: ReleaseInfo? = null,
    /** UP_TO_DATE because the repo has no published release yet. */
    val noReleases: Boolean = false,
    val downloaded: Long = 0,
    val total: Long = 0,
    /** Last error / note, shown under the status. */
    val message: String? = null,
    val lastCheckedAt: Long = 0,
)

data class WhatsNew(val version: String, val notes: String)

/**
 * The auto-updater (Hub › System › Updates): checks GitHub releases (see [Releases] for the naming convention), has
 * the system DownloadManager fetch the APK into the public Downloads folder, then verifies a private copy (SHA-256
 * asset, signing certificate, package, versionCode). A verified download is offered as "open it from Downloads to
 * install": Android's installer does the rest, so Fitz holds no install permission. A download that fails
 * verification is deleted. Daily WorkManager check plus a cheap check on app start at most every 12 h.
 */
object Updates {
    const val CHANNEL = "updates"
    const val READY_ID = 4201
    private const val WHATS_NEW_ID = 4202
    private const val WORK_CHECK = "fitz-update-check"
    private const val WORK_DOWNLOAD = "fitz-update-download"
    private const val START_CHECK_GAP_MS = 12 * 60 * 60_000L
    private const val POLL_MS = 500L

    private lateinit var app: Application
    val store: UpdateStore by lazy { UpdateStore(app) }
    private val userAgent get() = "Fitz-Android/${BuildConfig.VERSION_NAME} (+https://github.com/${BuildConfig.GITHUB_REPO})"
    private val checker by lazy { UpdateChecker(Graph.http, store, BuildConfig.GITHUB_REPO, userAgent) }
    private val fetcher by lazy { UpdateDownloader(Graph.http, userAgent) }
    private val downloads by lazy { SystemDownloads(app) }

    private val _state = MutableStateFlow(UpdateUi())
    val state: StateFlow<UpdateUi> = _state.asStateFlow()

    /** Pending "What's new" sheet for the Hub (null once shown). */
    val whatsNew = MutableStateFlow<WhatsNew?>(null)

    private val checkLock = Mutex()
    private val downloadLock = Mutex()
    @Volatile private var downloadJob: Job? = null

    /** Private scratch space for the verification copy (also where 0.9.0 kept its downloads). */
    private fun scratchDir() = File(app.cacheDir, "updates")

    fun init(app: Application) {
        this.app = app
        createChannel(app)
        Graph.scope.launch(Dispatchers.IO) {
            runCatching { restoreState() }
            runCatching { afterUpdate() }
            runCatching { cleanup() }
            runCatching { resumeTracking() }
        }
        Graph.scope.launch {
            Graph.settings.state.map { it.autoCheckUpdates }.distinctUntilChanged().collect { on ->
                runCatching { schedule(on) }
                if (on && System.currentTimeMillis() - store.lastCheckedAt > START_CHECK_GAP_MS) {
                    delay(8_000) // let startup settle; this is a single conditional request
                    runCatching { check(manual = false) }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // State

    private fun isNewer(r: ReleaseInfo?) = r != null && Semver.isNewer(r.version, BuildConfig.VERSION_NAME)

    /** The newer release on offer, if any. */
    private fun offer(): ReleaseInfo? = store.release?.takeIf { isNewer(it) }

    /** DownloadManager id of [r]'s APK, when one was started. */
    private fun downloadIdFor(r: ReleaseInfo): Long? = store.downloadId.takeIf { it >= 0 && store.downloadVersion == r.version }

    /** True when [r] was verified and its file is still in Downloads (the user may have deleted it). */
    private fun readyOnDisk(r: ReleaseInfo): Boolean =
        store.readyVersion == r.version && downloadIdFor(r)?.let { downloads.status(it)?.state == DownloadManager.STATUS_SUCCESSFUL } == true

    private fun forgetDownload() {
        store.downloadId = -1
        store.downloadVersion = null
        store.readyVersion = null
    }

    private fun restoreState() {
        val r = offer()
        val ready = r != null && readyOnDisk(r)
        if (!ready && store.readyVersion != null) store.readyVersion = null
        _state.value = UpdateUi(
            phase = when { r == null -> if (store.lastCheckedAt > 0) UpdatePhase.UP_TO_DATE else UpdatePhase.IDLE; ready -> UpdatePhase.READY; else -> UpdatePhase.AVAILABLE },
            release = r, lastCheckedAt = store.lastCheckedAt,
        )
    }

    /** A DownloadManager download outlives Fitz's process: pick it up again after a restart. */
    private fun resumeTracking() {
        val r = offer() ?: return
        if (readyOnDisk(r)) return
        val id = downloadIdFor(r) ?: return
        val st = downloads.status(id)
        if (st == null || st.state == DownloadManager.STATUS_FAILED) { downloads.remove(id); forgetDownload(); return }
        startDownload(fromUser = false)
    }

    /** First start after an update: queue the "What's new" sheet. Fresh installs show nothing. */
    private suspend fun afterUpdate() {
        val code = BuildConfig.VERSION_CODE
        val last = store.lastRunVersionCode
        val updated = if (last == 0) runCatching {
            val pi = app.packageManager.getPackageInfo(app.packageName, 0)
            pi.lastUpdateTime > pi.firstInstallTime + 1000
        }.getOrDefault(false) else last < code
        store.lastRunVersionCode = code
        if (updated) {
            store.whatsNewPending = true
            store.whatsNewVersion = BuildConfig.VERSION_NAME
            store.whatsNewNotes = store.release?.takeIf { it.version == BuildConfig.VERSION_NAME }?.notes
            NotificationManagerCompat.from(app).cancel(READY_ID)
        }
        if (store.whatsNewPending && store.whatsNewVersion == BuildConfig.VERSION_NAME) {
            if (store.whatsNewNotes.isNullOrBlank()) store.whatsNewNotes = checker.notesFor(BuildConfig.VERSION_NAME)
            val notes = store.whatsNewNotes
            if (!notes.isNullOrBlank()) {
                whatsNew.value = WhatsNew(BuildConfig.VERSION_NAME, notes)
                if (updated) postWhatsNew(BuildConfig.VERSION_NAME)
            } else store.whatsNewPending = false
        }
    }

    /** Called by the Hub once the sheet is on screen. */
    fun whatsNewShown() {
        whatsNew.value = null
        store.whatsNewPending = false
        NotificationManagerCompat.from(app).cancel(WHATS_NEW_ID)
    }

    /** Notes of the installed version, if known (Hub › Updates › What's new). */
    fun currentNotes(): String? = store.whatsNewNotes?.takeIf { store.whatsNewVersion == BuildConfig.VERSION_NAME && it.isNotBlank() }

    /**
     * Drops Fitz's own download when it is no longer the release on offer (installed, or superseded), and clears
     * the private scratch dir. Only the DownloadManager entry Fitz created is ever removed from Downloads.
     */
    private fun cleanup() {
        val keep = offer()?.version
        if (store.downloadVersion != null && store.downloadVersion != keep) {
            downloads.remove(store.downloadId)
            forgetDownload()
        }
        if (downloadJob?.isActive != true) scratchDir().listFiles()?.forEach { it.deleteRecursively() }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Check

    /** Checks GitHub now. [manual] = the user tapped Check now (no notification; skipped versions still shown). */
    suspend fun check(manual: Boolean) = checkLock.withLock {
        val s = Graph.settings.value
        val prev = _state.value
        val busy = prev.phase == UpdatePhase.DOWNLOADING || prev.phase == UpdatePhase.VERIFYING
        if (!busy) _state.update { it.copy(phase = UpdatePhase.CHECKING, message = null) }
        try {
            val out = checker.check(s.includePrereleases)
            val now = System.currentTimeMillis()
            store.lastCheckedAt = now
            val best = out.best
            store.release = best
            if (best != null && isNewer(best)) {
                if (busy && prev.release?.version == best.version) {
                    _state.update { it.copy(lastCheckedAt = now) }
                } else {
                    withContext(Dispatchers.IO) { cleanup() }
                    val ready = withContext(Dispatchers.IO) { readyOnDisk(best) }
                    _state.value = UpdateUi(if (ready) UpdatePhase.READY else UpdatePhase.AVAILABLE, best, lastCheckedAt = now,
                        message = if (best.shaUrl == null) "This release has no checksum, so Fitz won't download it" else null)
                    val skipped = best.version == s.skippedVersion
                    if (ready) { if (!manual && !skipped) notifyReady(best) }
                    else if (s.autoDownloadUpdates && !skipped && best.shaUrl != null) {
                        if (unmetered()) startDownload(fromUser = false) else enqueueDownload()
                    }
                }
            } else {
                _state.value = UpdateUi(UpdatePhase.UP_TO_DATE, noReleases = out.noReleases, lastCheckedAt = now)
                NotificationManagerCompat.from(app).cancel(READY_ID)
                withContext(Dispatchers.IO) { cleanup() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message ?: "Couldn't reach GitHub"
            _state.update {
                if (busy) it.copy(message = msg)
                else if (prev.release != null) prev.copy(message = msg)
                else it.copy(phase = UpdatePhase.ERROR, message = if (e is java.net.UnknownHostException) "No connection" else msg)
            }
        }
    }

    fun checkNowAsync() { Graph.scope.launch { check(manual = true) } }

    private fun unmetered(): Boolean = runCatching { app.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false }.getOrDefault(false)

    // ---------------------------------------------------------------------------------------------------------
    // Download (system DownloadManager) + verification

    /** Starts (or re-attaches to) the download of the release on offer. Automatic downloads stay on unmetered networks. */
    fun startDownload(fromUser: Boolean) {
        if (downloadJob?.isActive == true) return
        downloadJob = Graph.scope.launch(Dispatchers.IO) { download(fromUser) }
    }

    /** Cancels the download and deletes the partial file. */
    fun cancelDownload() {
        Graph.scope.launch(Dispatchers.IO) {
            downloadJob?.cancelAndJoin()
            WorkManager.getInstance(app).cancelUniqueWork(WORK_DOWNLOAD)
            if (store.readyVersion == null) {
                downloads.remove(store.downloadId)
                forgetDownload()
            }
            _state.update { if (it.phase == UpdatePhase.READY) it else it.copy(phase = UpdatePhase.AVAILABLE, message = "Download cancelled") }
        }
    }

    /** Downloads + verifies the release on offer. Leaves the state READY or ERROR. */
    private suspend fun download(fromUser: Boolean) {
        if (!downloadLock.tryLock()) return // a download is already being tracked
        try { downloadLocked(fromUser) } finally { downloadLock.unlock() }
    }

    private suspend fun downloadLocked(fromUser: Boolean) {
        val r = offer() ?: return
        if (readyOnDisk(r)) {
            _state.update { it.copy(phase = UpdatePhase.READY, release = r, message = null) }
            return
        }
        fun fail(msg: String): Nothing = throw SecurityException(msg)
        _state.update { it.copy(phase = UpdatePhase.DOWNLOADING, release = r, downloaded = 0, total = r.apkSize, message = null) }
        var id = -1L
        try {
            val shaUrl = r.shaUrl ?: fail("This release has no checksum, so Fitz won't download it")
            val expected = Releases.parseSha256(fetcher.fetchText(shaUrl), r.apkName) ?: fail("The release checksum is unreadable")
            id = reuseOrEnqueue(r, fromUser)
            while (true) {
                val st = downloads.status(id) ?: throw IOException("The download was removed")
                when (st.state) {
                    DownloadManager.STATUS_SUCCESSFUL -> break
                    DownloadManager.STATUS_FAILED -> throw IOException(SystemDownloads.failureText(st.reason))
                    else -> _state.update {
                        it.copy(downloaded = st.downloaded, total = if (st.total > 0) st.total else r.apkSize,
                            message = if (st.state == DownloadManager.STATUS_PAUSED) SystemDownloads.pausedText(st.reason) else null)
                    }
                }
                delay(POLL_MS)
            }
            _state.update { it.copy(phase = UpdatePhase.VERIFYING, downloaded = it.total, message = null) }
            val copy = File(scratchDir(), "verify-${r.apkName}")
            val problem = try {
                downloads.copyTo(id, copy)
                if (UpdateDownloader.sha256(copy) != expected) "Checksum mismatch: the download was deleted"
                else ApkVerifier.problem(app, copy, BuildConfig.VERSION_CODE.toLong())
            } finally { copy.delete() }
            if (problem != null) fail(problem)
            store.readyVersion = r.version
            _state.update { it.copy(phase = UpdatePhase.READY, message = null) }
            if (!fromUser && r.version != Graph.settings.value.skippedVersion) notifyReady(r)
        } catch (e: CancellationException) {
            // The system download carries on by itself; it is picked up again on the next start or Download tap.
            _state.update { if (it.phase == UpdatePhase.DOWNLOADING || it.phase == UpdatePhase.VERIFYING) it.copy(phase = UpdatePhase.AVAILABLE) else it }
            throw e
        } catch (e: Exception) {
            // Failed or unverifiable downloads never stay in Downloads.
            if (id >= 0) { downloads.remove(id); forgetDownload() }
            _state.update { it.copy(phase = UpdatePhase.ERROR, message = e.message ?: "Download failed") }
        }
    }

    /** Re-attaches to this release's download when it is still usable, else (re)starts it. */
    private fun reuseOrEnqueue(r: ReleaseInfo, fromUser: Boolean): Long {
        downloadIdFor(r)?.let { old ->
            val st = downloads.status(old)?.state
            val usable = st == DownloadManager.STATUS_SUCCESSFUL || st == DownloadManager.STATUS_RUNNING ||
                (!fromUser && (st == DownloadManager.STATUS_PENDING || st == DownloadManager.STATUS_PAUSED))
            if (usable) return old
            downloads.remove(old) // failed, gone, or waiting for Wi-Fi when the user asked for it now
        }
        forgetDownload()
        val id = downloads.enqueue(r, userAgent, allowMetered = fromUser)
        store.downloadId = id
        store.downloadVersion = r.version
        return id
    }

    private fun enqueueDownload() {
        val req = OneTimeWorkRequestBuilder<UpdateWorker>()
            .setInputData(workDataOf(UpdateWorker.KEY_MODE to UpdateWorker.MODE_DOWNLOAD))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build())
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK_DOWNLOAD, ExistingWorkPolicy.KEEP, req)
    }

    private fun schedule(on: Boolean) {
        val wm = WorkManager.getInstance(app)
        if (on) {
            val req = PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
                .setInitialDelay(6, TimeUnit.HOURS)
                .build()
            wm.enqueueUniquePeriodicWork(WORK_CHECK, ExistingPeriodicWorkPolicy.KEEP, req)
        } else {
            wm.cancelUniqueWork(WORK_CHECK)
            wm.cancelUniqueWork(WORK_DOWNLOAD)
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Skip / hand-off

    fun skip(version: String) {
        Graph.settings.update { it.copy(skippedVersion = version) }
        NotificationManagerCompat.from(app).cancel(READY_ID)
    }

    fun unskip() = Graph.settings.update { it.copy(skippedVersion = null) }

    /** The system Downloads UI, where the user opens the verified APK and Android's installer takes over. */
    fun downloadsIntent(): Intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun releasePageIntent(r: ReleaseInfo): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(releasePage(r))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun releasePage(r: ReleaseInfo): String = r.pageUrl.ifBlank { "https://github.com/${BuildConfig.GITHUB_REPO}/releases/tag/${r.tag}" }

    fun openDownloads(ctx: Context) {
        NotificationManagerCompat.from(ctx).cancel(READY_ID)
        if (!ctx.tryStart(downloadsIntent())) _state.update { it.copy(message = "Open the Files app › Downloads to install it") }
    }

    fun openReleasePage(ctx: Context, r: ReleaseInfo) { ctx.tryStart(releasePageIntent(r)) }

    // ---------------------------------------------------------------------------------------------------------
    // Notifications (channel "Updates", DESIGN §3.9)

    private fun createChannel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "New versions of Fitz, downloaded and checked" },
        )
    }

    private fun hubIntent(ctx: Context, code: Int): PendingIntent =
        PendingIntent.getActivity(ctx, code, HubLinks.intent(ctx, tab = "system"), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun action(ctx: Context, action: String, version: String, code: Int): PendingIntent = PendingIntent.getBroadcast(
        ctx, code, Intent(ctx, UpdateReceiver::class.java).setAction(action).putExtra(UpdateReceiver.EXTRA_VERSION, version),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun activity(ctx: Context, intent: Intent, code: Int): PendingIntent =
        PendingIntent.getActivity(ctx, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** First non-heading lines of the changelog as plain text. */
    internal fun notesPreview(md: String, max: Int = 400): String = md.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
        val text = line.replace(Regex("^#{1,6}\\s*|^[-*+]\\s+"), "").replace(Regex("[*_`]"), "")
        if (Regex("^[-*+]\\s+").containsMatchIn(line)) "• $text" else text
    }.joinToString("\n").take(max)

    /** Text of the "ready" notification and Hub status. */
    fun readyText(version: String) = "Fitz $version is downloaded — open it from Downloads to install"

    private fun notifyReady(r: ReleaseInfo) {
        val ctx = app
        val preview = notesPreview(r.notes)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_fitz)
            .setColor(Spectrum.Gold.toArgb())
            .setContentTitle("Fitz ${r.version} is downloaded")
            .setContentText("Open it from Downloads to install")
            .setStyle(NotificationCompat.BigTextStyle().bigText(readyText(r.version) + if (preview.isNotBlank()) "\n\n$preview" else ""))
            .setContentIntent(hubIntent(ctx, 4201))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .addAction(0, "Open Downloads", activity(ctx, downloadsIntent(), 4205))
            .addAction(0, "Release page", activity(ctx, releasePageIntent(r), 4206))
            .addAction(0, "Skip this version", action(ctx, UpdateReceiver.ACTION_SKIP, r.version, 4204))
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(READY_ID, n) }
    }

    private fun postWhatsNew(version: String) {
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_fitz)
            .setColor(Spectrum.Gold.toArgb())
            .setContentTitle("Updated to Fitz $version")
            .setContentText("See what's new")
            .setContentIntent(hubIntent(app, 4202))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .build()
        runCatching { NotificationManagerCompat.from(app).notify(WHATS_NEW_ID, n) }
    }
}

/** Daily check (periodic) and deferred Wi-Fi download (one-time). */
class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    companion object {
        const val KEY_MODE = "mode"
        const val MODE_DOWNLOAD = "download"
    }

    override suspend fun doWork(): Result {
        val s = Graph.settings.value
        if (!s.autoCheckUpdates) return Result.success()
        if (inputData.getString(KEY_MODE) == MODE_DOWNLOAD) {
            val r = Updates.store.release
            // Hands off to DownloadManager (Wi-Fi only for automatic downloads); it continues without this worker.
            if (s.autoDownloadUpdates && r != null && r.version != s.skippedVersion) Updates.startDownload(fromUser = false)
        } else Updates.check(manual = false)
        return Result.success()
    }
}
