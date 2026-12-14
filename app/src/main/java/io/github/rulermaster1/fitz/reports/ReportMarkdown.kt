package io.github.rulermaster1.fitz.reports

import java.net.URLEncoder

/**
 * The report as GitHub-flavoured markdown (sections match .github/ISSUE_TEMPLATE/bug_report.md) and the prefilled
 * "new issue" URL. Pure Kotlin; every free-text field goes through [Scrubber] so the preview is exactly what is sent.
 */
object ReportMarkdown {
    /** GitHub (and browsers) handle prefilled URLs up to ~8 KB; stay under with headroom. */
    const val MAX_URL = 7_500
    const val PASTE_MARKER = "Full report copied to the clipboard — paste it below this line."

    data class IssueLink(val url: String, val truncated: Boolean)

    fun title(r: BugReport): String {
        val t = Scrubber.scrub(r.title.trim().lines().firstOrNull().orEmpty()).take(120)
        return t.ifBlank { if (r.source == ReportSource.CRASH) "Crash" else "Bug report" }
    }

    fun marker(r: BugReport): String = "fitz-report:${r.id}"

    fun labels(r: BugReport): List<String> = buildList {
        add(r.type.issueLabel)
        when (r.source) {
            ReportSource.AGENT -> add("agent-report")
            ReportSource.CRASH -> add("crash")
            ReportSource.USER -> Unit
        }
    }

    fun sourceLine(r: BugReport): String = when (r.source) {
        ReportSource.USER -> "Reported by the user from the app"
        ReportSource.AGENT -> "Drafted by Fitz's agent during a run, reviewed by the user"
        ReportSource.CRASH -> "Crash captured by Fitz, reviewed by the user"
    }

    private fun field(s: String): String = Scrubber.scrub(s.trim()).ifBlank { "_Not provided_" }

    private fun fence(lines: List<String>): String =
        "```text\n" + lines.joinToString("\n") { it.replace("```", "'''") } + "\n```"

    /** The full report. */
    fun render(r: BugReport, d: DiagnosticsBundle): String = buildString {
        val h = r.type.sections
        append("<!-- ").append(marker(r)).append(" -->\n")
        append("### ").append(h[0]).append('\n').append(field(r.description)).append("\n\n")
        append("### ").append(h[1]).append('\n').append(field(r.stepsToReproduce)).append("\n\n")
        append("### ").append(h[2]).append('\n').append(field(r.expected)).append("\n\n")
        append("### ").append(h[3]).append('\n').append(field(r.actual)).append("\n\n")
        if (r.type == ReportType.BUG) append("### Severity\n").append(r.severity.label).append("\n\n")
        append("### Source\n").append(sourceLine(r)).append("\n\n")
        if (d.device.isNotEmpty() || d.settings.isNotEmpty()) {
            append("### Device & app\n")
            d.device.forEach { append("- ").append(it).append('\n') }
            if (d.settings.isNotEmpty()) {
                append("\n<details><summary>Settings (no keys)</summary>\n\n")
                d.settings.forEach { append("- ").append(it).append('\n') }
                append("\n</details>\n")
            }
            append('\n')
        }
        if (d.run.isNotEmpty()) {
            append("### Run\n<details><summary>Steps and actions (personal content redacted)</summary>\n\n")
            append(fence(d.run)).append("\n\n</details>\n\n")
        }
        if (d.logs.isNotEmpty()) {
            append("### Logs\n<details><summary>Recent app logs (").append(d.logs.size).append(" lines, scrubbed)</summary>\n\n")
            append(fence(d.logs)).append("\n\n</details>\n\n")
        }
        if (d.hasScreenshot) append("### Screenshot\n_Attached separately — drag the image into this issue._\n\n")
        append("<sub>Reviewed by the reporter before sending. Secrets and personal data are scrubbed on the device. Ref ").append(marker(r)).append("</sub>\n")
    }

    /** Short body for the URL when the full report is too long: the reporter's text, capped, plus a paste marker. */
    fun summary(r: BugReport, cap: Int): String = buildString {
        fun capped(s: String) = field(s).let { if (it.length > cap) it.take(cap) + " …" else it }
        val h = r.type.sections
        append("<!-- ").append(marker(r)).append(" -->\n")
        append("### ").append(h[0]).append('\n').append(capped(r.description)).append("\n\n")
        append("### ").append(h[1]).append('\n').append(capped(r.stepsToReproduce)).append("\n\n")
        append("### ").append(h[2]).append('\n').append(capped(r.expected)).append("\n\n")
        append("### ").append(h[3]).append('\n').append(capped(r.actual)).append("\n\n")
        if (r.type == ReportType.BUG) append("### Severity\n").append(r.severity.label).append("\n\n")
        append("---\n**").append(PASTE_MARKER).append("**\n\n")
    }

    fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun buildUrl(repo: String, title: String, labels: List<String>, body: String, template: String = ReportType.BUG.template): String =
        "https://github.com/$repo/issues/new?template=" + encode(template) +
            "&title=" + encode(title) +
            "&labels=" + encode(labels.joinToString(",")) +
            "&body=" + encode(body)

    /** Full body when it fits in [max]; otherwise a summary (the caller copies the full report to the clipboard). */
    fun issueUrl(repo: String, r: BugReport, d: DiagnosticsBundle, max: Int = MAX_URL): IssueLink {
        val t = title(r)
        val labels = labels(r)
        val tpl = r.type.template
        val full = buildUrl(repo, t, labels, render(r, d), tpl)
        if (full.length <= max) return IssueLink(full, false)
        for (cap in intArrayOf(1500, 900, 500, 250, 120, 40)) {
            val u = buildUrl(repo, t, labels, summary(r, cap), tpl)
            if (u.length <= max) return IssueLink(u, true)
        }
        return IssueLink(buildUrl(repo, t.take(80), labels, "<!-- ${marker(r)} -->\n**$PASTE_MARKER**\n\n", tpl), true)
    }
}

/** Agent-report throttling: one per run, no near-duplicate titles within 24 h. Pure. */
object ReportPolicy {
    const val DEDUPE_WINDOW_MS = 24L * 60 * 60 * 1000
    const val SIMILARITY = 0.6

    fun words(t: String): Set<String> =
        t.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()

    /** Jaccard similarity of the titles' word sets (1.0 for equal normalised titles). */
    fun similarity(a: String, b: String): Double {
        val na = a.lowercase().filter { it.isLetterOrDigit() }
        val nb = b.lowercase().filter { it.isLetterOrDigit() }
        if (na.isNotEmpty() && na == nb) return 1.0
        val wa = words(a)
        val wb = words(b)
        if (wa.isEmpty() || wb.isEmpty()) return 0.0
        return (wa intersect wb).size.toDouble() / (wa union wb).size
    }

    /** Why an agent report must not be filed now, or null when it may be. */
    fun agentBlockReason(title: String, runId: String?, existing: List<BugReport>, now: Long): String? {
        if (runId != null && existing.any { it.source == ReportSource.AGENT && it.runId == runId }) {
            return "A bug report was already drafted in this run (max one per run)."
        }
        val dupe = existing.firstOrNull { now - it.createdAt in 0 until DEDUPE_WINDOW_MS && similarity(it.title, title) >= SIMILARITY }
        if (dupe != null) return "A similar report (\"${dupe.title.take(80)}\") already exists from the last 24 hours; not filed again."
        return null
    }
}
