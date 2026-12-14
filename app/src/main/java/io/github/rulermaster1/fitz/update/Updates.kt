package io.github.rulermaster1.fitz.update

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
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
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import java.util.concurrent.TimeUnit

enum class UpdatePhase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, READY, INSTALLING, ERROR }

data class UpdateUi(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    /** The newer release on offer (AVAILABLE … INSTALLING, and ERROR when a download/install failed). */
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
 * The auto-updater (Hub › System › Updates): checks GitHub releases (see [Releases] for the naming convention),
 * downloads + verifies the APK (SHA-256 asset, signing certificate, package, versionCode) and hands it to
 * PackageInstaller. Daily WorkManager check plus a cheap check on app start at most every 12 h.
 */
object Updates {
    const val CHANNEL = "updates"
    const val READY_ID = 4201
    private const val WHATS_NEW_ID = 4202
    private const val WORK_CHECK = "fitz-update-check"
    private const val WORK_DOWNLOAD = "fitz-update-download"
    private const val START_CHECK_GAP_MS = 12 * 60 * 60_000L
    private const val INSTALL_UI_TIMEOUT_MS = 3 * 60_000L

    private lateinit var app: Application
    val store: UpdateStore by lazy { UpdateStore(app) }
    private val userAgent get() = "Fitz-Android/${BuildConfig.VERSION_NAME} (+https://github.com/${BuildConfig.GITHUB_REPO})"
    private val checker by lazy { UpdateChecker(Graph.http, store, BuildConfig.GITHUB_REPO, userAgent) }
    private val downloader by lazy { UpdateDownloader(Graph.http, userAgent) }

    private val _state = MutableStateFlow(UpdateUi())
    val state: StateFlow<UpdateUi> = _state.asStateFlow()

    /** Pending "What's new" sheet for the Hub (null once shown). */
    val whatsNew = MutableStateFlow<WhatsNew?>(null)

    /** Bumped when the transparent install activity may finish (system install UI is up, or it failed). */
    internal val installUiDone = MutableStateFlow(0)

    private val checkLock = Mutex()
    private val downloadLock = Mutex()
    @Volatile private var downloadJob: Job? = null
    @Volatile private var restoreOverlay: (() -> Unit)? = null
    private var installTimeout: Job? = null

    fun updatesDir(ctx: Context = app) = File(ctx.cacheDir, "updates")
    private fun apkFile(r: ReleaseInfo) = File(updatesDir(), r.apkName)

    fun init(app: Application) {
        this.app = app
        createChannel(app)
        Graph.scope.launch(Dispatchers.IO) {
            runCatching { restoreState() }
            runCatching { afterUpdate() }
            runCatching { cleanup() }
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

    private fun restoreState() {
        val r = store.release?.takeIf { isNewer(it) }
        val ready = r != null && store.readyVersion == r.version && apkFile(r).isFile
        _state.value = UpdateUi(
            phase = when { r == null -> if (store.lastCheckedAt > 0) UpdatePhase.UP_TO_DATE else UpdatePhase.IDLE; ready -> UpdatePhase.READY; else -> UpdatePhase.AVAILABLE },
            release = r, lastCheckedAt = store.lastCheckedAt,
        )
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
            store.readyVersion = null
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

    /** Removes downloads that are not the release on offer. */
    private fun cleanup() {
        val keep = store.release?.takeIf { isNewer(it) }?.apkName
        updatesDir().listFiles()?.forEach { f -> if (keep == null || !f.name.startsWith(keep)) f.delete() }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Check

    /** Checks GitHub now. [manual] = the user tapped Check now (no notification; skipped versions still shown). */
    suspend fun check(manual: Boolean) = checkLock.withLock {
        val s = Graph.settings.value
        val prev = _state.value
        val busy = prev.phase == UpdatePhase.DOWNLOADING || prev.phase == UpdatePhase.INSTALLING
        if (!busy) _state.update { it.copy(phase = UpdatePhase.CHECKING, message = null) }
        try {
            val out = checker.check(s.includePrereleases)
            val now = System.currentTimeMillis()
            store.lastCheckedAt = now
            val best = out.best
            store.release = best
            if (best != null && isNewer(best)) {
                val ready = store.readyVersion == best.version && apkFile(best).isFile
                if (busy && prev.release?.version == best.version) {
                    _state.update { it.copy(lastCheckedAt = now) }
                } else {
                    _state.value = UpdateUi(if (ready) UpdatePhase.READY else UpdatePhase.AVAILABLE, best, lastCheckedAt = now,
                        message = if (best.shaUrl == null) "This release has no checksum, so Fitz won't install it" else null)
                    val skipped = best.version == s.skippedVersion
                    if (ready) { if (!manual && !skipped) notifyReady(best) }
                    else if (s.autoDownloadUpdates && !skipped && best.shaUrl != null) {
                        if (unmetered()) startDownload(fromUser = false) else enqueueDownload()
                    }
                }
            } else {
                _state.value = UpdateUi(UpdatePhase.UP_TO_DATE, noReleases = out.noReleases, lastCheckedAt = now)
                NotificationManagerCompat.from(app).cancel(READY_ID)
                cleanup()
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
    // Download

    fun startDownload(fromUser: Boolean) {
        if (downloadJob?.isActive == true) return
        downloadJob = Graph.scope.launch { download(fromUser) }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        WorkManager.getInstance(app).cancelUniqueWork(WORK_DOWNLOAD)
    }

    /** Downloads + verifies the release on offer. Leaves the state READY or ERROR. */
    suspend fun download(fromUser: Boolean) {
        if (!downloadLock.tryLock()) return // a download (UI or worker) is already running
        try { downloadLocked(fromUser) } finally { downloadLock.unlock() }
    }

    private suspend fun downloadLocked(fromUser: Boolean) {
        val r = store.release?.takeIf { isNewer(it) } ?: return
        if (store.readyVersion == r.version && apkFile(r).isFile) {
            _state.update { it.copy(phase = UpdatePhase.READY, release = r, message = null) }
            return
        }
        fun fail(msg: String): Nothing = throw SecurityException(msg)
        _state.update { it.copy(phase = UpdatePhase.DOWNLOADING, release = r, downloaded = 0, total = r.apkSize, message = null) }
        val f = apkFile(r)
        try {
            val shaUrl = r.shaUrl ?: fail("This release has no checksum, so Fitz won't install it")
            val expected = Releases.parseSha256(downloader.fetchText(shaUrl), r.apkName) ?: fail("The release checksum is unreadable")
            downloader.download(r.apkUrl, f, r.apkSize) { d, t -> _state.update { it.copy(downloaded = d, total = t) } }
            val problem = withContext(Dispatchers.IO) {
                if (UpdateDownloader.sha256(f) != expected) "Checksum mismatch: the download was discarded"
                else ApkVerifier.problem(app, f, BuildConfig.VERSION_CODE.toLong())
            }
            if (problem != null) { f.delete(); fail(problem) }
            store.readyVersion = r.version
            _state.update { it.copy(phase = UpdatePhase.READY, message = null) }
            if (!fromUser && r.version != Graph.settings.value.skippedVersion) notifyReady(r)
        } catch (e: CancellationException) {
            _state.update { it.copy(phase = UpdatePhase.AVAILABLE, message = "Download paused; it resumes where it stopped") }
            throw e
        } catch (e: Exception) {
            if (e is SecurityException) File(f.path + ".part").delete()
            _state.update { it.copy(phase = UpdatePhase.ERROR, message = e.message ?: "Download failed") }
        }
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
    // Skip / later

    fun skip(version: String) {
        Graph.settings.update { it.copy(skippedVersion = version) }
        NotificationManagerCompat.from(app).cancel(READY_ID)
    }

    fun unskip() = Graph.settings.update { it.copy(skippedVersion = null) }

    // ---------------------------------------------------------------------------------------------------------
    // Install

    /** Starts the install flow (permission → verify → system confirm). Works from the Hub and notifications. */
    fun install(ctx: Context) {
        ctx.startActivity(Intent(ctx, UpdateInstallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun installIntent(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 42, Intent(ctx, UpdateInstallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Hides the overlay while system install UI is up (main thread); restored on a result or after a timeout. */
    internal fun stepAsideForInstall() {
        if (restoreOverlay == null) restoreOverlay = Graph.overlay?.stepAside()
        installTimeout?.cancel()
        installTimeout = Graph.scope.launch(Dispatchers.Main) { delay(INSTALL_UI_TIMEOUT_MS); endInstallUi() }
    }

    internal fun endInstallUi() {
        Graph.scope.launch(Dispatchers.Main) {
            installTimeout?.cancel()
            restoreOverlay?.invoke()
            restoreOverlay = null
        }
    }

    internal fun installFailed(msg: String) {
        _state.update { it.copy(phase = if (it.release != null && store.readyVersion == it.release.version) UpdatePhase.READY else UpdatePhase.ERROR, message = msg) }
        endInstallUi()
        installUiDone.update { it + 1 }
    }

    /**
     * Re-verifies the ready APK and commits a PackageInstaller session; the result arrives at [UpdateReceiver].
     * Returns false (with the state's message set) when nothing was started.
     */
    internal suspend fun commitInstall(ctx: Context): Boolean {
        val r = store.release?.takeIf { isNewer(it) && store.readyVersion == it.version }
        val f = r?.let { apkFile(it) }
        if (r == null || f == null || !f.isFile) { installFailed("Nothing ready to install"); return false }
        val problem = withContext(Dispatchers.IO) { ApkVerifier.problem(ctx, f, BuildConfig.VERSION_CODE.toLong()) }
        if (problem != null) {
            f.delete(); store.readyVersion = null
            installFailed(problem); return false
        }
        _state.update { it.copy(phase = UpdatePhase.INSTALLING, message = null) }
        NotificationManagerCompat.from(ctx).cancel(READY_ID)
        return try {
            withContext(Dispatchers.IO) { commitSession(ctx, f) }
            true
        } catch (e: Exception) {
            // Fallback: hand the APK to the system installer via ACTION_VIEW.
            runCatching {
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.attachments", f)
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                _state.update { it.copy(phase = UpdatePhase.READY) }
                installUiDone.update { it + 1 }
                true
            }.getOrElse { installFailed("Couldn't start the installer: ${e.message}"); false }
        }
    }

    private fun commitSession(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            try {
                apk.inputStream().use { input ->
                    session.openWrite("base.apk", 0, apk.length()).use { out ->
                        input.copyTo(out, 64 * 1024)
                        session.fsync(out)
                    }
                }
                val status = PendingIntent.getBroadcast(
                    ctx, id, Intent(ctx, UpdateReceiver::class.java).setAction(UpdateReceiver.ACTION_INSTALL_STATUS),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(status.intentSender)
            } catch (e: Exception) {
                runCatching { session.abandon() }
                throw e
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Notifications (channel "Updates", DESIGN §3.9)

    private fun createChannel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "New versions of Fitz ready to install" },
        )
    }

    private fun hubIntent(ctx: Context, code: Int): PendingIntent =
        PendingIntent.getActivity(ctx, code, HubLinks.intent(ctx, tab = "system"), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun action(ctx: Context, action: String, version: String, code: Int): PendingIntent = PendingIntent.getBroadcast(
        ctx, code, Intent(ctx, UpdateReceiver::class.java).setAction(action).putExtra(UpdateReceiver.EXTRA_VERSION, version),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** First non-heading lines of the changelog as plain text. */
    internal fun notesPreview(md: String, max: Int = 400): String = md.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
        val text = line.replace(Regex("^#{1,6}\\s*|^[-*+]\\s+"), "").replace(Regex("[*_`]"), "")
        if (Regex("^[-*+]\\s+").containsMatchIn(line)) "• $text" else text
    }.joinToString("\n").take(max)

    private fun notifyReady(r: ReleaseInfo) {
        val ctx = app
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_fitz)
            .setColor(Spectrum.Gold.toArgb())
            .setContentTitle("Fitz ${r.version} is ready to install")
            .setContentText(notesPreview(r.notes, 120).lineSequence().firstOrNull() ?: "Tap Install to update")
            .setStyle(NotificationCompat.BigTextStyle().bigText(notesPreview(r.notes).ifBlank { "Tap Install to update" }))
            .setContentIntent(hubIntent(ctx, 4201))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .addAction(0, "Install", installIntent(ctx))
            .addAction(0, "Later", action(ctx, UpdateReceiver.ACTION_LATER, r.version, 4203))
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
            if (s.autoDownloadUpdates && r != null && r.version != s.skippedVersion) Updates.download(fromUser = false)
        } else Updates.check(manual = false)
        return Result.success()
    }
}
