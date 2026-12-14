package io.github.rulermaster1.fitz.reports

import android.content.Context
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.rulermaster1.fitz.BuildConfig
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.update.UpdateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Links filed reports to their GitHub issues and tracks their status, unauthenticated and token-free:
 * issue search for the hidden `fitz-report:<id>` marker (search API: 10 req/min → spaced and capped), then
 * `GET /repos/{repo}/issues/{n}` with ETags (304s don't count against the 60/h core limit). Backs off when limited.
 */
object ReportTracker {
    private const val API = "https://api.github.com"
    private const val MIN_INTERVAL_MS = 10 * 60 * 1000L
    private const val SEARCH_SPACING_MS = 6_500L
    private const val MAX_SEARCHES = 3
    private const val LINK_WINDOW_MS = 30L * 24 * 60 * 60 * 1000
    private const val WORK = "report-status"

    private val mutex = Mutex()
    val refreshing = MutableStateFlow(false)
    val lastError = MutableStateFlow<String?>(null)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("report_tracker", Context.MODE_PRIVATE)

    val installed: String get() = BuildConfig.VERSION_NAME

    /** Newest published release: the updater's cache when present (read-only), else our own cached lookup. */
    fun latestRelease(ctx: Context): String? =
        runCatching { UpdateStore(ctx).release?.version }.getOrNull() ?: prefs(ctx).getString("latestVersion", null)

    fun status(ctx: Context, r: BugReport): TrackStatus = ReportTracking.derive(r, installed, latestRelease(ctx))

    fun tracked(r: BugReport) = r.status == ReportStatus.SUBMITTED || r.issueNumber != null

    /** Daily, network-connected background check while any report is being tracked. */
    fun schedule(ctx: Context) {
        val wm = runCatching { WorkManager.getInstance(ctx) }.getOrNull() ?: return
        if (Graph.reports.all.none { tracked(it) && it.status != ReportStatus.DISMISSED }) {
            wm.cancelUniqueWork(WORK)
            return
        }
        val req = PeriodicWorkRequestBuilder<ReportStatusWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** Link a pasted issue URL / number. Returns false when it isn't an issue of this repo. */
    fun linkManually(id: String, text: String): Boolean {
        val n = ReportTracking.parseIssueRef(text, BuildConfig.GITHUB_REPO) ?: return false
        Graph.reports.update(id) {
            it.copy(
                issueNumber = n, submittedUrl = "https://github.com/${BuildConfig.GITHUB_REPO}/issues/$n",
                status = ReportStatus.SUBMITTED, filedAt = it.filedAt ?: System.currentTimeMillis(),
                issue = if (it.issueNumber == n) it.issue else null,
            )
        }
        return true
    }

    /**
     * Links pending reports and refreshes linked ones. [force] ignores the 10-minute per-report interval (still
     * respects rate-limit backoff). Notifies when a report becomes fixed.
     */
    suspend fun refresh(ctx: Context, force: Boolean = false, onlyId: String? = null) = mutex.withLock {
        refreshing.value = true
        try {
            withContext(Dispatchers.IO) { refreshLocked(ctx.applicationContext, force, onlyId) }
            lastError.value = null
        } catch (e: RateLimited) {
            lastError.value = "GitHub rate limit reached — try again later"
        } catch (e: Exception) {
            lastError.value = "Couldn't reach GitHub"
        } finally {
            refreshing.value = false
        }
    }

    private class RateLimited : Exception()
    private class Resp(val code: Int, val body: String?, val etag: String?)

    private suspend fun refreshLocked(ctx: Context, force: Boolean, onlyId: String?) {
        val p = prefs(ctx)
        if (System.currentTimeMillis() < p.getLong("limitedUntil", 0)) throw RateLimited()
        val now = System.currentTimeMillis()
        val reports = Graph.reports.all.filter { onlyId == null || it.id == onlyId }

        // 1) Link filed reports by marker search.
        var searches = 0
        for (r in reports) {
            if (r.status != ReportStatus.SUBMITTED || r.issueNumber != null) continue
            if (now - (r.filedAt ?: r.updatedAt) > LINK_WINDOW_MS || searches >= MAX_SEARCHES) continue
            if (searches > 0) delay(SEARCH_SPACING_MS)
            searches++
            val q = "repo:${BuildConfig.GITHUB_REPO} in:body \"${ReportMarkdown.marker(r)}\""
            val res = get(ctx, "$API/search/issues?q=" + ReportMarkdown.encode(q) + "&per_page=1", null) ?: continue
            if (res.code != 200) continue
            val item = (json(res.body)?.get("items") as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
            val n = item.int("number") ?: continue
            Graph.reports.update(r.id) { it.copy(issueNumber = n, submittedUrl = item.str("html_url") ?: it.submittedUrl) }
        }

        // 2) Latest release (only when the updater has none cached), at most every 6 h.
        if (runCatching { UpdateStore(ctx).release }.getOrNull() == null && now - p.getLong("latestAt", 0) > 6 * 3600_000L) {
            val url = "$API/repos/${BuildConfig.GITHUB_REPO}/releases/latest"
            val res = get(ctx, url, p.getString("latestEtag", null))
            if (res != null) {
                if (res.code == 200) {
                    val tag = json(res.body)?.str("tag_name")
                    p.edit { putString("latestVersion", tag?.removePrefix("v")?.removePrefix("V")); putString("latestEtag", res.etag); putLong("latestAt", now) }
                } else if (res.code == 304 || res.code == 404) p.edit { putLong("latestAt", now) }
            }
        }

        // 3) Issue status for linked reports.
        for (r0 in Graph.reports.all.filter { onlyId == null || it.id == onlyId }) {
            val n = r0.issueNumber ?: continue
            if (r0.status == ReportStatus.DISMISSED) continue
            if (!force && r0.checkedAt != null && now - r0.checkedAt < MIN_INTERVAL_MS) continue
            val base = "$API/repos/${BuildConfig.GITHUB_REPO}/issues/$n"
            val res = get(ctx, base, r0.issue?.etag) ?: continue
            var snap = r0.issue
            if (res.code == 200) {
                val o = json(res.body) ?: continue
                val labels = (o["labels"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.str("name") ?: (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                val comments = o.int("comments") ?: 0
                var last = r0.issue?.lastComment
                var by = r0.issue?.lastCommentBy
                if (comments > 0 && comments != r0.issue?.comments) {
                    get(ctx, "$base/comments?per_page=1&page=$comments", null)?.takeIf { it.code == 200 }?.let { cr ->
                        val c = (runCatching { AppJson.parseToJsonElement(cr.body ?: "") }.getOrNull() as? JsonArray)?.firstOrNull() as? JsonObject
                        if (c != null) {
                            last = c.str("body")?.let(::preview)
                            by = (c["user"] as? JsonObject)?.str("login")
                        }
                    }
                }
                snap = IssueSnapshot(
                    state = o.str("state") ?: "open", stateReason = o.str("state_reason"), labels = labels,
                    milestone = (o["milestone"] as? JsonObject)?.str("title"), closedAt = o.str("closed_at"),
                    comments = comments, etag = res.etag, lastComment = if (comments == 0) null else last, lastCommentBy = if (comments == 0) null else by,
                )
                o.str("html_url")?.let { u -> Graph.reports.update(r0.id) { it.copy(submittedUrl = u) } }
            } else if (res.code != 304) continue
            val updated = r0.copy(issue = snap, checkedAt = now)
            val st = ReportTracking.derive(updated, installed, latestRelease(ctx))
            val prev = r0.lastStatus?.let { s -> TrackKind.entries.firstOrNull { it.name == s } }
            Graph.reports.update(r0.id) { it.copy(issue = snap, checkedAt = now, lastStatus = st.kind.name) }
            if (st.kind.isFixed && prev != st.kind && !(prev?.isFixed == true && st.kind == TrackKind.FIXED_INCLUDED)) {
                ReportNotifier.statusChanged(ctx, updated, st)
            }
        }
    }

    private fun preview(md: String): String =
        md.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("[`*_>#]"), "").replace(Regex("\\s+"), " ").trim().take(280)

    private fun get(ctx: Context, url: String, etag: String?): Resp? {
        val req = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "Fitz-Android/${BuildConfig.VERSION_NAME}")
            .apply { if (etag != null) header("If-None-Match", etag) }
            .build()
        return Graph.http.newCall(req).execute().use { resp ->
            if ((resp.code == 403 || resp.code == 429) && (resp.header("X-RateLimit-Remaining") == "0" || resp.header("Retry-After") != null)) {
                val reset = resp.header("X-RateLimit-Reset")?.toLongOrNull()?.times(1000)
                val retry = resp.header("Retry-After")?.toLongOrNull()?.times(1000)?.plus(System.currentTimeMillis())
                prefs(ctx).edit { putLong("limitedUntil", reset ?: retry ?: (System.currentTimeMillis() + 15 * 60_000)) }
                throw RateLimited()
            }
            Resp(resp.code, if (resp.code == 200) resp.body?.string() else null, resp.header("ETag"))
        }
    }

    private fun json(s: String?): JsonObject? = runCatching { AppJson.parseToJsonElement(s ?: "") as? JsonObject }.getOrNull()
    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
}

class ReportStatusWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (Graph.reports.all.none { ReportTracker.tracked(it) }) return Result.success()
        ReportTracker.refresh(applicationContext)
        return Result.success()
    }
}
