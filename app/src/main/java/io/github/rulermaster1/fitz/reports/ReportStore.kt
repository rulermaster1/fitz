package io.github.rulermaster1.fitz.reports

import android.content.Context
import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.data.JsonFileState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/**
 * Bug reports (filesDir/reports/reports.json) and their screenshots (filesDir/reports/shots/). A crash report is
 * written synchronously by [CrashCapture] to a side file (the process is dying) and merged here on the next start.
 */
class ReportStore(ctx: Context, scope: CoroutineScope) {
    val dir: File = dir(ctx)
    val shotsDir: File = File(dir, "shots").apply { mkdirs() }
    private val s = JsonFileState(File(dir, "reports.json"), ListSerializer(BugReport.serializer()), emptyList(), scope, 200)
    val state: StateFlow<List<BugReport>> = s.state
    val all: List<BugReport> get() = s.value

    init {
        mergePendingCrash()
        prune()
    }

    fun get(id: String): BugReport? = s.value.firstOrNull { it.id == id }

    fun upsert(r: BugReport) = s.update { list ->
        if (list.any { it.id == r.id }) list.map { if (it.id == r.id) r.copy(updatedAt = System.currentTimeMillis()) else it } else listOf(r) + list
    }

    fun update(id: String, fn: (BugReport) -> BugReport) = s.update { list ->
        list.map { if (it.id == id) fn(it).copy(updatedAt = System.currentTimeMillis()) else it }
    }

    fun remove(id: String) {
        get(id)?.screenshotPath?.let { p -> runCatching { File(p).takeIf { it.parentFile == shotsDir }?.delete() } }
        s.update { list -> list.filterNot { it.id == id } }
    }

    fun setStatus(id: String, status: ReportStatus, url: String? = null) =
        update(id) { it.copy(status = status, submittedUrl = url?.trim()?.takeIf { u -> u.isNotEmpty() } ?: it.submittedUrl) }

    /** The oldest crash report the user has not been asked about yet. */
    fun unseenCrash(): BugReport? = s.value.lastOrNull { it.source == ReportSource.CRASH && !it.seen && it.status == ReportStatus.DRAFT }

    fun markSeen(id: String) = update(id) { it.copy(seen = true) }

    /** Copies [src] into the private shots dir and attaches it to [id] (replacing an older one). */
    fun attachScreenshot(id: String, src: File): Boolean {
        if (!src.exists()) return false
        val ext = src.extension.lowercase().takeIf { it in setOf("jpg", "jpeg", "png", "webp") } ?: "jpg"
        val dst = File(shotsDir, "$id-${System.currentTimeMillis()}.$ext")
        if (runCatching { src.copyTo(dst, overwrite = true) }.isFailure) return false
        val old = get(id)?.screenshotPath
        update(id) { it.copy(screenshotPath = dst.absolutePath, includeScreenshot = true) }
        old?.let { p -> runCatching { File(p).takeIf { it.parentFile == shotsDir }?.delete() } }
        return true
    }

    fun attachScreenshot(id: String, bytes: ByteArray, ext: String = "jpg"): Boolean {
        val dst = File(shotsDir, "$id-${System.currentTimeMillis()}.$ext")
        if (runCatching { dst.writeBytes(bytes) }.isFailure) return false
        val old = get(id)?.screenshotPath
        update(id) { it.copy(screenshotPath = dst.absolutePath, includeScreenshot = true) }
        old?.let { p -> runCatching { File(p).takeIf { it.parentFile == shotsDir }?.delete() } }
        return true
    }

    fun removeScreenshot(id: String) {
        val old = get(id)?.screenshotPath
        update(id) { it.copy(screenshotPath = null, includeScreenshot = false) }
        old?.let { p -> runCatching { File(p).takeIf { it.parentFile == shotsDir }?.delete() } }
    }

    private fun mergePendingCrash() {
        val f = File(dir, CRASH_FILE)
        if (!f.exists()) return
        val r = runCatching { AppJson.decodeFromString(BugReport.serializer(), f.readText()) }.getOrNull()
        f.delete()
        if (r != null && get(r.id) == null) s.update { listOf(r) + it }
    }

    /** Keeps the store small: dismissed reports older than 30 days and anything beyond 100 entries go. */
    private fun prune() {
        val cutoff = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        val list = s.value
        val keep = list.filterNot { it.status == ReportStatus.DISMISSED && it.updatedAt < cutoff }.take(100)
        if (keep.size != list.size) {
            (list - keep.toSet()).forEach { r -> r.screenshotPath?.let { runCatching { File(it).delete() } } }
            s.set(keep)
        }
    }

    companion object {
        const val CRASH_FILE = "crash_pending.json"
        fun dir(ctx: Context): File = File(ctx.filesDir, "reports").apply { mkdirs() }
    }
}

/** Factory for user-started drafts. */
object ReportDrafts {
    /** A new USER draft pre-filled from a conversation's last run (plan as steps, error as actual; never message text). */
    fun fromConversation(conversationId: String?, appPackage: String?, type: ReportType = ReportType.BUG): BugReport {
        val conv = conversationId?.let { io.github.rulermaster1.fitz.core.Graph.conversations.get(it) }
        val msg = conv?.messages?.lastOrNull { it.role == io.github.rulermaster1.fitz.data.Role.ASSISTANT }
        val steps = msg?.steps.orEmpty().mapIndexed { i, t -> "${i + 1}. ${Scrubber.scrub(Scrubber.redactQuoted(t.title))}" }.joinToString("\n")
        val r = BugReport(
            source = ReportSource.USER, type = type,
            conversationId = conv?.meta?.id, messageId = msg?.id, appPackage = appPackage,
            stepsToReproduce = if (type == ReportType.BUG) steps else "",
            actual = if (type == ReportType.BUG && msg?.error == true) Scrubber.scrub(Scrubber.redactQuoted(msg.text)).take(300) else "",
            includeRun = msg != null,
        )
        io.github.rulermaster1.fitz.core.Graph.reports.upsert(r)
        return r
    }
}
