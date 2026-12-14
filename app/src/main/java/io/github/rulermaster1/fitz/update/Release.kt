package io.github.rulermaster1.fitz.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * # Release convention (the release script must match this exactly)
 *
 * Releases are published on the public GitHub repo `BuildConfig.GITHUB_REPO` (rulermaster1/fitz):
 * - **Tag:** `v<versionName>`, semver, e.g. `v0.9.1` or `v0.10.0-beta.2`. Pre-releases carry a `-<id>.<n>` suffix and
 *   are published with GitHub's "pre-release" flag (only offered when *Include pre-releases* is on).
 * - **Assets:**
 *   - `fitz-<versionName>.apk` — the release APK, signed with the same key as the installed app, with a higher
 *     `versionCode` and package `io.github.rulermaster1.fitz`.
 *   - `fitz-<versionName>.apk.sha256` — lowercase hex SHA-256 of the APK, optionally followed by whitespace and the file
 *     name (plain `sha256sum` output: `<hex>  fitz-<versionName>.apk`).
 * - **Body:** the changelog in Markdown, shown in Hub › System › Updates and in the "What's new" sheet.
 *
 * The APK is downloaded by the system DownloadManager to the public Downloads folder as `fitz-<versionName>.apk`
 * (see [SystemDownloads]); Fitz never installs it itself (no REQUEST_INSTALL_PACKAGES). A download is deleted and never
 * offered when the checksum asset is missing or does not match, or when the APK's signing certificate, package name or
 * versionCode don't check out (see [ApkVerifier]). Once verified, the user opens it from Downloads and Android's
 * installer does the update.
 */
@Serializable
data class GhAsset(
    val name: String = "",
    val size: Long = 0,
    @SerialName("browser_download_url") val url: String = "",
)

@Serializable
data class GhRelease(
    @SerialName("tag_name") val tag: String = "",
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    val assets: List<GhAsset> = emptyList(),
)

/** A release Fitz could install, resolved against the naming convention. Persisted between checks. */
@Serializable
data class ReleaseInfo(
    val version: String,
    val tag: String,
    val title: String,
    val notes: String,
    val prerelease: Boolean,
    val publishedAt: String? = null,
    val pageUrl: String = "",
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    /** Null when the release has no checksum asset: shown, but never downloaded or installed. */
    val shaUrl: String?,
)

object Releases {
    val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false; encodeDefaults = true }

    fun apkName(version: String) = "fitz-$version.apk"
    fun shaName(version: String) = "fitz-$version.apk.sha256"
    /** Title of the system download (DownloadManager notification and the Downloads app). */
    fun downloadTitle(version: String) = "Fitz $version update"

    fun parseOne(text: String): GhRelease = json.decodeFromString(GhRelease.serializer(), text)
    fun parseList(text: String): List<GhRelease> = json.decodeFromString(ListSerializer(GhRelease.serializer()), text)

    /** Resolves a GitHub release to [ReleaseInfo]; null when the tag isn't semver or there is no APK asset. */
    fun resolve(r: GhRelease): ReleaseInfo? {
        if (r.draft) return null
        val v = Semver.parse(r.tag) ?: return null
        val version = r.tag.trim().removePrefix("v").removePrefix("V")
        val apk = r.assets.firstOrNull { it.name == apkName(version) } ?: return null
        val sha = r.assets.firstOrNull { it.name == shaName(version) }
        return ReleaseInfo(
            version = version, tag = r.tag, title = r.name?.takeIf { it.isNotBlank() } ?: "Fitz $version",
            notes = r.body.orEmpty().trim(), prerelease = r.prerelease || v.isPrerelease, publishedAt = r.publishedAt,
            pageUrl = r.htmlUrl, apkName = apk.name, apkUrl = apk.url, apkSize = apk.size, shaUrl = sha?.url,
        )
    }

    /** Highest installable release in [list] (drafts dropped; pre-releases only when [includePre]). */
    fun pickBest(list: List<GhRelease>, includePre: Boolean): ReleaseInfo? =
        list.mapNotNull { resolve(it) }
            .filter { includePre || !it.prerelease }
            .maxWithOrNull(compareBy { Semver.parse(it.version)!! })

    private val HEX64 = Regex("^[0-9a-fA-F]{64}$")
    private val BSD = Regex("""^SHA256\s*\((.+)\)\s*=\s*([0-9a-fA-F]{64})$""")

    /**
     * Parses a `.sha256` asset: `<hex>`, `<hex>  <file>`, `<hex> *<file>` (sha256sum) or `SHA256 (<file>) = <hex>` (BSD).
     * With several lines the one naming [fileName] wins. Returns lowercase hex, or null when nothing valid is found.
     */
    fun parseSha256(text: String, fileName: String? = null): String? {
        val entries = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.mapNotNull { line ->
            BSD.matchEntire(line)?.let { m -> return@mapNotNull m.groupValues[2] to m.groupValues[1].trim() }
            val parts = line.split(Regex("\\s+"), limit = 2)
            val hex = parts[0]
            if (!HEX64.matches(hex)) return@mapNotNull null
            hex to parts.getOrNull(1)?.trim()?.removePrefix("*")?.substringAfterLast('/')
        }.toList()
        if (entries.isEmpty()) return null
        // A lone bare digest applies to our file; a lone entry naming a *different* file does not.
        val pick = if (fileName == null) entries.first()
        else entries.firstOrNull { it.second == fileName } ?: entries.singleOrNull()?.takeIf { it.second == null }
        return pick?.first?.lowercase()
    }
}
