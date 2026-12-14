package io.github.rulermaster1.fitz.update

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Conditional-request cache + rate-limit back-off used by [UpdateChecker] (in-memory in tests). */
interface CheckCache {
    var rateLimitedUntil: Long
    fun etag(url: String): String?
    fun body(url: String): String?
    fun saveConditional(url: String, etag: String?, body: String?)
}

/** Small persisted state of the updater (SharedPreferences; nothing secret). */
class UpdateStore(ctx: Context) : CheckCache {
    private val p = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)

    var lastCheckedAt: Long
        get() = p.getLong("lastCheckedAt", 0)
        set(v) = p.edit { putLong("lastCheckedAt", v) }
    override var rateLimitedUntil: Long
        get() = p.getLong("rateLimitedUntil", 0)
        set(v) = p.edit { putLong("rateLimitedUntil", v) }
    /** Newest release found by the last successful check (may be older than / equal to the installed version). */
    var release: ReleaseInfo?
        get() = p.getString("release", null)?.let { runCatching { Releases.json.decodeFromString(ReleaseInfo.serializer(), it) }.getOrNull() }
        set(v) = p.edit { if (v == null) remove("release") else putString("release", Releases.json.encodeToString(ReleaseInfo.serializer(), v)) }
    /** Version whose APK sits fully downloaded and verified in Downloads (DownloadManager entry [downloadId]). */
    var readyVersion: String?
        get() = p.getString("readyVersion", null)
        set(v) = p.edit { putString("readyVersion", v) }
    /** DownloadManager id of the release APK being / already downloaded (-1 = none), and its version. */
    var downloadId: Long
        get() = p.getLong("downloadId", -1)
        set(v) = p.edit { putLong("downloadId", v) }
    var downloadVersion: String?
        get() = p.getString("downloadVersion", null)
        set(v) = p.edit { putString("downloadVersion", v) }
    var lastRunVersionCode: Int
        get() = p.getInt("lastRunVersionCode", 0)
        set(v) = p.edit { putInt("lastRunVersionCode", v) }
    /** True until the "What's new" sheet for [whatsNewVersion] has been shown once. */
    var whatsNewPending: Boolean
        get() = p.getBoolean("whatsNewPending", false)
        set(v) = p.edit { putBoolean("whatsNewPending", v) }
    /** Release notes of the installed version (version + markdown), once known. */
    var whatsNewVersion: String?
        get() = p.getString("whatsNewVersion", null)
        set(v) = p.edit { putString("whatsNewVersion", v) }
    var whatsNewNotes: String?
        get() = p.getString("whatsNewNotes", null)
        set(v) = p.edit { putString("whatsNewNotes", v) }

    override fun etag(url: String): String? = p.getString("etag:$url", null)
    override fun body(url: String): String? = p.getString("body:$url", null)
    override fun saveConditional(url: String, etag: String?, body: String?) = p.edit {
        if (etag == null || body == null) { remove("etag:$url"); remove("body:$url") } else { putString("etag:$url", etag); putString("body:$url", body) }
    }
}

class RateLimitedException(val until: Long) : IOException(
    "GitHub rate limit reached; next check after " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(until)),
)

/**
 * Asks GitHub for the newest release of [repo], unauthenticated (60 requests/h per IP). Uses ETag / If-None-Match so
 * repeat checks are 304s that don't count against the limit, and backs off until `X-RateLimit-Reset` when limited.
 */
class UpdateChecker(private val http: OkHttpClient, private val store: CheckCache, private val repo: String, private val userAgent: String) {

    /** [best] = highest installable release (null when none); [noReleases] = the repo has no published release at all. */
    data class Outcome(val best: ReleaseInfo?, val noReleases: Boolean)

    suspend fun check(includePrereleases: Boolean): Outcome = withContext(Dispatchers.IO) {
        if (includePrereleases) {
            val body = get("$API/repos/$repo/releases?per_page=20") ?: return@withContext Outcome(null, true)
            val list = Releases.parseList(body)
            Outcome(Releases.pickBest(list, includePre = true), list.none { !it.draft })
        } else {
            // /releases/latest never returns drafts or pre-releases; 404 = nothing published yet.
            val body = get("$API/repos/$repo/releases/latest") ?: return@withContext Outcome(null, true)
            Outcome(Releases.pickBest(listOf(Releases.parseOne(body)), includePre = false), false)
        }
    }

    /** Release notes of an exact version (for "What's new" after an update installed elsewhere). */
    suspend fun notesFor(version: String): String? = withContext(Dispatchers.IO) {
        runCatching { get("$API/repos/$repo/releases/tags/v$version")?.let { Releases.parseOne(it).body?.trim() } }.getOrNull()
    }

    /** GET with conditional caching. Returns the body, or null for 404. */
    private fun get(url: String, retried: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (now < store.rateLimitedUntil) throw RateLimitedException(store.rateLimitedUntil)
        val etag = store.etag(url)?.takeIf { store.body(url) != null }
        val req = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", userAgent)
            .apply { if (etag != null) header("If-None-Match", etag) }
            .build()
        http.newCall(req).execute().use { r ->
            when {
                r.code == 304 -> return store.body(url) ?: if (!retried) { store.saveConditional(url, null, null); return get(url, true) } else throw IOException("Empty cached response")
                r.code == 404 -> { store.saveConditional(url, null, null); return null }
                r.isSuccessful -> {
                    val body = r.body.string()
                    store.saveConditional(url, r.header("ETag"), body)
                    return body
                }
                r.code == 403 || r.code == 429 -> {
                    val reset = r.header("X-RateLimit-Reset")?.toLongOrNull()?.times(1000)
                    val retryAfter = r.header("Retry-After")?.toLongOrNull()?.times(1000)?.plus(now)
                    val limited = r.header("X-RateLimit-Remaining") == "0" || retryAfter != null || r.code == 429
                    if (limited) {
                        val until = (retryAfter ?: reset ?: (now + 60 * 60_000L)).coerceIn(now + 60_000L, now + 24 * 60 * 60_000L)
                        store.rateLimitedUntil = until
                        throw RateLimitedException(until)
                    }
                    throw IOException("GitHub refused the request (HTTP ${r.code})")
                }
                else -> throw IOException("GitHub returned HTTP ${r.code}")
            }
        }
    }

    companion object { const val API = "https://api.github.com" }
}
