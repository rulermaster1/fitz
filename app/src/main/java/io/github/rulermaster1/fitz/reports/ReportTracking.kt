package io.github.rulermaster1.fitz.reports

import io.github.rulermaster1.fitz.update.Semver

/** Where a report stands, derived from its local state and the linked issue (see CONTRIBUTING.md › Triage). */
enum class TrackKind {
    DRAFT, LINKING, FILED, NEEDS_INFO, PLANNED, IN_PROGRESS,
    FIXED_INCLUDED, FIXED_UPDATE, FIXED_UNRELEASED, FIXED, CLOSED, DISMISSED;

    val isFixed: Boolean get() = this == FIXED_INCLUDED || this == FIXED_UPDATE || this == FIXED_UNRELEASED || this == FIXED
}

data class TrackStatus(
    val kind: TrackKind,
    /** Short pill text ("Fixed in 0.9.1"). */
    val label: String,
    /** One plain sentence for the detail view. */
    val explanation: String,
    /** Version that ships the fix (milestone or `fixed-in:` label), when known. */
    val fixedIn: String? = null,
)

/** Pure status derivation; unit tested. */
object ReportTracking {
    private val FIXED_LABEL = Regex("""^fixed[- ]in[:/ ]\s*v?(\S+)$""", RegexOption.IGNORE_CASE)

    /** `fixed-in:X` label wins; otherwise a semver-looking milestone title. Returned without a leading `v`. */
    fun fixedVersion(issue: IssueSnapshot): String? {
        issue.labels.forEach { l -> FIXED_LABEL.matchEntire(l.trim())?.let { m -> Semver.parse(m.groupValues[1])?.let { return it.toString() } } }
        return issue.milestone?.let { Semver.parse(it.trim())?.toString() }
    }

    fun derive(r: BugReport, installed: String, latestRelease: String?): TrackStatus {
        if (r.status == ReportStatus.DISMISSED) return TrackStatus(TrackKind.DISMISSED, "Dismissed", "Dismissed on this phone; nothing was sent.")
        val issue = r.issue
        val num = r.issueNumber
        if (issue == null) {
            return when {
                num != null -> TrackStatus(TrackKind.FILED, "Filed #$num", "Filed as issue #$num. Status not checked yet.")
                r.status == ReportStatus.SUBMITTED -> TrackStatus(TrackKind.LINKING, "Filed · linking", "Filed. Looking for the issue on GitHub — or paste its link.")
                else -> TrackStatus(TrackKind.DRAFT, "Draft", "Not sent yet. Review it, then open it on GitHub.")
            }
        }
        val labels = issue.labels.map { it.trim().lowercase() }
        val closed = issue.state.equals("closed", true)
        val fixed = fixedVersion(issue)
        val hasFixedLabel = issue.labels.any { FIXED_LABEL.matches(it.trim()) }

        if ("wontfix" in labels || "won't fix" in labels) return closedStatus("Won't fix", "The maintainers decided not to change this.")
        if ("duplicate" in labels) return closedStatus("Duplicate", "Tracked in another issue (see the link).")
        if ("invalid" in labels) return closedStatus("Closed", "Closed as invalid.")
        if (closed && issue.stateReason == "not_planned") return closedStatus("Not planned", "Closed as not planned.")

        if (fixed != null && (hasFixedLabel || closed)) return fixedStatus(fixed, installed, latestRelease)
        if (closed) {
            return if (issue.stateReason == null || issue.stateReason == "completed") TrackStatus(TrackKind.FIXED, "Fixed", "Closed as fixed; the version wasn't stated.")
            else closedStatus("Closed", "The issue was closed.")
        }
        return when {
            "needs-info" in labels || "needs info" in labels -> TrackStatus(TrackKind.NEEDS_INFO, "Needs info", "The maintainers need more details — open the issue to reply.")
            "in-progress" in labels || "in progress" in labels -> TrackStatus(TrackKind.IN_PROGRESS, "In progress", "Someone is working on it.", fixed)
            "planned" in labels || fixed != null -> TrackStatus(
                TrackKind.PLANNED, fixed?.let { "Planned · $it" } ?: "Planned",
                fixed?.let { "Planned for version $it." } ?: "Accepted and planned.", fixed,
            )
            else -> TrackStatus(TrackKind.FILED, "Open #${num ?: "?"}", "Filed and open; not triaged yet.")
        }
    }

    private fun closedStatus(label: String, why: String) = TrackStatus(TrackKind.CLOSED, label, why)

    private fun fixedStatus(fixed: String, installed: String, latest: String?): TrackStatus {
        val f = Semver.parse(fixed)
        val have = Semver.parse(installed)
        val rel = Semver.parse(latest)
        return when {
            f != null && have != null && have >= f ->
                TrackStatus(TrackKind.FIXED_INCLUDED, "Fixed in $fixed", "Fixed in $fixed — included in your version ($installed).", fixed)
            f != null && rel != null && f <= rel ->
                TrackStatus(TrackKind.FIXED_UPDATE, "Fixed in $fixed · update", "Fixed in $fixed — you have $installed. Update to get it.", fixed)
            else ->
                TrackStatus(TrackKind.FIXED_UNRELEASED, "Fixed in $fixed · soon", "Fixed in $fixed — not released yet${latest?.let { " (latest is $it)" } ?: ""}.", fixed)
        }
    }

    /** Group order for the list. */
    fun group(k: TrackKind): Int = when (k) {
        TrackKind.NEEDS_INFO -> 0
        TrackKind.FIXED_UPDATE -> 1
        TrackKind.DRAFT -> 2
        TrackKind.IN_PROGRESS, TrackKind.PLANNED -> 3
        TrackKind.LINKING, TrackKind.FILED -> 4
        TrackKind.FIXED_UNRELEASED -> 5
        TrackKind.FIXED_INCLUDED, TrackKind.FIXED -> 6
        TrackKind.CLOSED -> 7
        TrackKind.DISMISSED -> 8
    }

    fun groupTitle(g: Int): String = when (g) {
        0 -> "Needs you"
        1 -> "Fixed · update available"
        2 -> "Drafts"
        3 -> "Being worked on"
        4 -> "Filed"
        5 -> "Fixed · coming soon"
        6 -> "Fixed"
        7 -> "Closed"
        else -> "Dismissed"
    }

    /** Issue number from "#123", "123" or an issue URL of [repo] (any repo's URL is rejected). */
    fun parseIssueRef(text: String, repo: String): Int? {
        val t = text.trim()
        Regex("""^#?(\d{1,7})$""").matchEntire(t)?.let { return it.groupValues[1].toIntOrNull() }
        val m = Regex("""github\.com/([^/\s]+/[^/\s]+)/(?:issues|pull)/(\d{1,7})""", RegexOption.IGNORE_CASE).find(t) ?: return null
        if (!m.groupValues[1].equals(repo, true)) return null
        return m.groupValues[2].toIntOrNull()
    }
}
