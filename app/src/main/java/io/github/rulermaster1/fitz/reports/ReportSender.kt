package io.github.rulermaster1.fitz.reports

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import io.github.rulermaster1.fitz.BuildConfig
import io.github.rulermaster1.fitz.R
import io.github.rulermaster1.fitz.ui.HubActivity
import java.io.File

/** Deep links into the Hub's report screens. */
object ReportLinks {
    const val EXTRA_REPORT = "report_id"
    /** HubActivity EXTRA_TAB value that opens "Your reports". */
    const val TAB = "reports"

    fun intent(ctx: Context, reportId: String? = null): Intent =
        Intent(ctx, HubActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(HubActivity.EXTRA_OPEN_HUB, true)
            .apply { if (reportId != null) putExtra(EXTRA_REPORT, reportId) else putExtra(HubActivity.EXTRA_TAB, TAB) }

    fun open(ctx: Context, reportId: String? = null) = ctx.startActivity(intent(ctx, reportId))

    fun pending(ctx: Context, reportId: String?, code: Int): PendingIntent =
        PendingIntent.getActivity(ctx, code, intent(ctx, reportId), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

/** Hands a reviewed report to the user's browser / share sheet / clipboard. No tokens, no direct network. */
object ReportSender {
    data class Prepared(val title: String, val markdown: String, val link: ReportMarkdown.IssueLink, val screenshot: File?)

    suspend fun prepare(ctx: Context, r: BugReport): Prepared {
        val d = Diagnostics.build(ctx, r)
        return Prepared(
            ReportMarkdown.title(r), ReportMarkdown.render(r, d),
            ReportMarkdown.issueUrl(BuildConfig.GITHUB_REPO, r, d),
            r.screenshotPath?.let { File(it) }?.takeIf { r.includeScreenshot && it.exists() },
        )
    }

    /** Opens the prefilled new-issue page. Returns true when the full report also had to go to the clipboard. */
    fun openIssue(ctx: Context, p: Prepared): Boolean {
        if (p.link.truncated) copy(ctx, p.markdown)
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.link.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return p.link.truncated
    }

    fun copy(ctx: Context, text: String) {
        val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Fitz report", text))
    }

    /** ACTION_SEND with the markdown, plus the screenshot as a FileProvider attachment when included. */
    fun share(ctx: Context, p: Prepared) {
        val send = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_SUBJECT, p.title)
            putExtra(Intent.EXTRA_TEXT, "# ${p.title}\n\n${p.markdown}")
            type = "text/plain"
        }
        p.screenshot?.let { shot ->
            runCatching {
                val dir = File(ctx.cacheDir, "attachments").apply { mkdirs() }
                val copy = File(dir, "fitz-report-${shot.nameWithoutExtension}.${shot.extension.ifEmpty { "jpg" }}")
                shot.copyTo(copy, overwrite = true)
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.attachments", copy)
                send.type = "image/*"
                send.putExtra(Intent.EXTRA_STREAM, uri)
                send.clipData = ClipData.newRawUri("screenshot", uri)
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        ctx.startActivity(Intent.createChooser(send, "Share report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** "Your reports" notifications: crash prompt and status changes (own channel, never used for anything else). */
object ReportNotifier {
    private const val CHANNEL = "your_reports"
    private const val CRASH_ID = 8801
    private const val STATUS_BASE = 8900

    private fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Your reports", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Crash reports to review and updates on issues you filed"
                },
            )
        }
    }

    private fun post(ctx: Context, id: Int, title: String, text: String, reportId: String) = runCatching {
        channel(ctx)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_fitz)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(ReportLinks.pending(ctx, reportId, id))
            .build()
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(ctx).notify(id, n)
    }

    fun crash(ctx: Context, r: BugReport) =
        post(ctx, CRASH_ID, "Fitz crashed last time", "Send a report? You review everything before it leaves the phone.", r.id)

    fun statusChanged(ctx: Context, r: BugReport, s: TrackStatus) =
        post(ctx, STATUS_BASE + (r.id.hashCode() and 0x3ff), "${r.title.ifBlank { "Your report" }.take(60)} · ${s.label}", s.explanation, r.id)
}
