package io.github.rulermaster1.fitz.update

import android.app.DownloadManager
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SemverTest {
    private fun v(s: String) = Semver.parse(s)!!

    @Test fun parsesLeniently() {
        assertEquals(Semver(0, 9, 1), v("v0.9.1"))
        assertEquals(Semver(1, 0, 0), v("1"))
        assertEquals(Semver(1, 2, 0), v("V1.2"))
        assertEquals(Semver(1, 0, 0, listOf("beta", "2")), v("1.0.0-beta.2+build.7"))
        assertNull(Semver.parse("latest"))
        assertNull(Semver.parse("1.0.0-"))
        assertNull(Semver.parse(""))
    }

    @Test fun ordersPerSpec() {
        // semver.org §11 example chain
        val chain = listOf("1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-alpha.beta", "1.0.0-beta", "1.0.0-beta.2", "1.0.0-beta.11", "1.0.0-rc.1", "1.0.0")
        chain.zipWithNext().forEach { (a, b) -> assertTrue("$a < $b", v(a) < v(b)) }
        assertTrue(v("0.10.0") > v("0.9.9"))
        assertTrue(v("0.9.1-beta.10") > v("0.9.1-beta.9"))
        assertTrue(v("0.9.1-beta.1") > v("0.9.0"))
        assertEquals(0, v("1.0.0+a").compareTo(v("1.0.0+b")))
    }

    @Test fun isNewer() {
        assertTrue(Semver.isNewer("v0.9.1", "0.9.0"))
        assertFalse(Semver.isNewer("v0.9.0", "0.9.0"))
        assertFalse(Semver.isNewer("0.9.1-beta.1", "0.9.1"))
        assertTrue(Semver.isNewer("0.9.1", "0.9.1-beta.3"))
        assertFalse(Semver.isNewer("nightly", "0.9.0"))
    }
}

class Sha256ParseTest {
    private val hex = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"
    private val name = "fitz-0.9.1.apk"

    @Test fun bareDigest() = assertEquals(hex, Releases.parseSha256("$hex\n", name))
    @Test fun upperCaseIsNormalised() = assertEquals(hex, Releases.parseSha256(hex.uppercase(), name))
    @Test fun sha256sumFormat() = assertEquals(hex, Releases.parseSha256("$hex  $name\n", name))
    @Test fun binaryMarkerAndPath() = assertEquals(hex, Releases.parseSha256("$hex *dist/$name", name))
    @Test fun bsdFormat() = assertEquals(hex, Releases.parseSha256("SHA256 ($name) = $hex", name))

    @Test fun picksMatchingLineFromMany() {
        val other = "a".repeat(64)
        assertEquals(hex, Releases.parseSha256("$other  fitz-0.9.0.apk\n$hex  $name\n", name))
    }

    @Test fun rejectsWrongFileOrGarbage() {
        assertNull(Releases.parseSha256("$hex  fitz-0.9.0.apk", name))
        assertNull(Releases.parseSha256("not a digest", name))
        assertNull(Releases.parseSha256("abc123  $name", name))
        assertNull(Releases.parseSha256("", name))
    }
}

class ReleaseResolveTest {
    private fun release(tag: String, pre: Boolean = false, withSha: Boolean = true, draft: Boolean = false): String {
        val ver = tag.removePrefix("v")
        val sha = if (withSha) """,{"name":"fitz-$ver.apk.sha256","size":80,"browser_download_url":"https://x/fitz-$ver.apk.sha256"}""" else ""
        return """{"tag_name":"$tag","name":"Fitz $ver","body":"## Changes\n- thing","draft":$draft,"prerelease":$pre,
            "published_at":"2026-12-01T10:00:00Z","html_url":"https://github.com/x","unknown_field":1,
            "assets":[{"name":"fitz-$ver.apk","size":1234,"browser_download_url":"https://x/fitz-$ver.apk"}$sha]}"""
    }

    @Test fun resolvesConvention() {
        val r = Releases.resolve(Releases.parseOne(release("v0.9.1")))!!
        assertEquals("0.9.1", r.version)
        assertEquals("fitz-0.9.1.apk", r.apkName)
        assertEquals("https://x/fitz-0.9.1.apk.sha256", r.shaUrl)
        assertEquals(1234L, r.apkSize)
        assertFalse(r.prerelease)
    }

    @Test fun downloadNamesFollowConvention() {
        val r = Releases.resolve(Releases.parseOne(release("v0.9.1")))!!
        assertEquals(Releases.apkName(r.version), r.apkName) // DownloadManager saves Downloads/fitz-0.9.1.apk
        assertEquals("fitz-0.9.1.apk.sha256", Releases.shaName(r.version))
        assertEquals("Fitz 0.9.1 update", Releases.downloadTitle(r.version))
    }

    @Test fun missingShaIsFlagged() = assertNull(Releases.resolve(Releases.parseOne(release("v0.9.1", withSha = false)))!!.shaUrl)

    @Test fun pickBestRespectsPrereleaseToggle() {
        val list = Releases.parseList("[" + listOf(release("v0.9.1"), release("v0.10.0-beta.1", pre = true), release("v0.11.0", draft = true), release("nightly")).joinToString(",") + "]")
        assertEquals("0.9.1", Releases.pickBest(list, includePre = false)!!.version)
        assertEquals("0.10.0-beta.1", Releases.pickBest(list, includePre = true)!!.version)
    }
}

class UpdateCheckerTest {
    private class MemCache : CheckCache {
        override var rateLimitedUntil = 0L
        val etags = HashMap<String, String>()
        val bodies = HashMap<String, String>()
        override fun etag(url: String) = etags[url]
        override fun body(url: String) = bodies[url]
        override fun saveConditional(url: String, etag: String?, body: String?) {
            if (etag == null || body == null) { etags.remove(url); bodies.remove(url) } else { etags[url] = etag; bodies[url] = body }
        }
    }

    private val latest = """{"tag_name":"v9.9.9","assets":[{"name":"fitz-9.9.9.apk","size":5,"browser_download_url":"u"},{"name":"fitz-9.9.9.apk.sha256","size":5,"browser_download_url":"s"}]}"""

    /** Fake GitHub: [respond] gets the If-None-Match header and returns (code, body, headers). */
    private fun checker(cache: CheckCache, respond: (String?) -> Triple<Int, String, Map<String, String>>): UpdateChecker {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val (code, body, headers) = respond(chain.request().header("If-None-Match"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        return UpdateChecker(http, cache, "owner/repo", "test")
    }

    @Test fun notFoundMeansNoReleasesYet() = runBlocking {
        val out = checker(MemCache()) { Triple(404, """{"message":"Not Found"}""", emptyMap()) }.check(false)
        assertNull(out.best)
        assertTrue(out.noReleases)
    }

    @Test fun etagRoundTripUsesCachedBodyOn304() = runBlocking {
        val cache = MemCache()
        var sent: String? = "unset"
        val c = checker(cache) { inm -> sent = inm; if (inm == "\"e1\"") Triple(304, "", emptyMap()) else Triple(200, latest, mapOf("ETag" to "\"e1\"")) }
        assertEquals("9.9.9", c.check(false).best!!.version)
        assertNull(sent)
        assertEquals("9.9.9", c.check(false).best!!.version)
        assertEquals("\"e1\"", sent)
    }

    @Test fun rateLimitBacksOff() = runBlocking {
        val cache = MemCache()
        val reset = System.currentTimeMillis() / 1000 + 600
        var calls = 0
        val c = checker(cache) { calls++; Triple(403, "{}", mapOf("X-RateLimit-Remaining" to "0", "X-RateLimit-Reset" to "$reset")) }
        try { c.check(false); fail() } catch (e: RateLimitedException) { assertEquals(reset * 1000, e.until) }
        try { c.check(false); fail() } catch (_: RateLimitedException) {}
        assertEquals(1, calls) // second check didn't hit the network
    }
}

class SystemDownloadsTextTest {
    @Test fun failureReasons() {
        assertEquals("Not enough storage for the download", SystemDownloads.failureText(DownloadManager.ERROR_INSUFFICIENT_SPACE))
        assertEquals("The download failed (HTTP 404)", SystemDownloads.failureText(404))
        assertEquals("The download failed (network error)", SystemDownloads.failureText(DownloadManager.ERROR_HTTP_DATA_ERROR))
        assertEquals("The download failed", SystemDownloads.failureText(DownloadManager.ERROR_UNKNOWN))
    }

    @Test fun pausedReasons() {
        assertEquals("Waiting for Wi-Fi", SystemDownloads.pausedText(DownloadManager.PAUSED_QUEUED_FOR_WIFI))
        assertEquals("Waiting for a connection", SystemDownloads.pausedText(DownloadManager.PAUSED_WAITING_FOR_NETWORK))
        assertEquals("Paused", SystemDownloads.pausedText(DownloadManager.PAUSED_UNKNOWN))
    }

    @Test fun sha256OfStreamMatchesKnownDigest() {
        assertEquals("9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08", UpdateDownloader.sha256("test".byteInputStream()))
    }
}
