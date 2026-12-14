package io.github.rulermaster1.fitz.reports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportMarkdownTest {
    private val repo = "rulermaster1/fitz"

    @Test fun renderHasSectionsMarkerAndScrubs() {
        val r = BugReport(id = "abc123", title = "Wrong tap", description = "Mail jane@example.com failed", actual = "Tapped attach")
        val md = ReportMarkdown.render(r, DiagnosticsBundle(device = listOf("Android 14"), logs = listOf("x")))
        assertTrue(md.contains("<!-- fitz-report:abc123 -->"))
        assertTrue(md.contains("### What happened"))
        assertTrue(md.contains("### Severity"))
        assertTrue(md.contains("[email]"))
        assertFalse(md.contains("jane@"))
        assertTrue(md.contains("### Logs"))
    }

    @Test fun featureUsesItsTemplateAndLabels() {
        val r = BugReport(type = ReportType.FEATURE, title = "Dark widgets")
        val link = ReportMarkdown.issueUrl(repo, r, DiagnosticsBundle())
        assertTrue(link.url.contains("template=feature_request.md"))
        assertTrue(link.url.contains("labels=enhancement"))
        assertFalse(ReportMarkdown.render(r, DiagnosticsBundle()).contains("### Severity"))
        assertTrue(ReportMarkdown.render(r, DiagnosticsBundle()).contains("### What would you like"))
    }

    @Test fun longReportsFallBackToSummary() {
        val r = BugReport(id = "longone", title = "Big", description = "word ".repeat(400))
        val d = DiagnosticsBundle(logs = (1..400).map { "log line number $it with some text" })
        val link = ReportMarkdown.issueUrl(repo, r, d)
        assertTrue(link.truncated)
        assertTrue(link.url.length <= ReportMarkdown.MAX_URL)
        assertTrue(link.url.contains(ReportMarkdown.encode("fitz-report:longone")))
        val short = ReportMarkdown.issueUrl(repo, BugReport(title = "Small"), DiagnosticsBundle())
        assertFalse(short.truncated)
        assertTrue(short.url.startsWith("https://github.com/$repo/issues/new?template=bug_report.md&title=Small&labels=bug&body="))
    }

    @Test fun agentAndCrashLabels() {
        assertEquals(listOf("bug", "agent-report"), ReportMarkdown.labels(BugReport(source = ReportSource.AGENT)))
        assertEquals(listOf("bug", "crash"), ReportMarkdown.labels(BugReport(source = ReportSource.CRASH)))
    }
}

class ReportPolicyTest {
    private val now = 1_000_000_000_000L

    @Test fun onePerRun() {
        val existing = listOf(BugReport(source = ReportSource.AGENT, runId = "run1", title = "Something else entirely", createdAt = now))
        assertNotNull(ReportPolicy.agentBlockReason("New problem here", "run1", existing, now))
        assertNull(ReportPolicy.agentBlockReason("New problem here", "run2", existing, now))
    }

    @Test fun dedupeWithin24h() {
        val old = BugReport(title = "Tap on Send hits the attach button", createdAt = now - 3_600_000)
        assertNotNull(ReportPolicy.agentBlockReason("Tap on Send hits attach button", "r", listOf(old), now))
        assertNull(ReportPolicy.agentBlockReason("Tap on Send hits attach button", "r", listOf(old.copy(createdAt = now - 25 * 3_600_000L)), now))
        assertNull(ReportPolicy.agentBlockReason("Calendar app freezes on open", "r", listOf(old), now))
    }
}

class ReportTrackingTest {
    private fun filed(issue: IssueSnapshot?, num: Int? = 7) =
        BugReport(status = ReportStatus.SUBMITTED, issueNumber = num, issue = issue)

    private fun kind(r: BugReport, installed: String = "0.9.0", latest: String? = "0.9.1") = ReportTracking.derive(r, installed, latest)

    @Test fun localStates() {
        assertEquals(TrackKind.DRAFT, kind(BugReport()).kind)
        assertEquals(TrackKind.LINKING, kind(filed(null, null)).kind)
        assertEquals(TrackKind.FILED, kind(filed(null)).kind)
        assertEquals(TrackKind.DISMISSED, kind(BugReport(status = ReportStatus.DISMISSED)).kind)
    }

    @Test fun openLabels() {
        assertEquals(TrackKind.FILED, kind(filed(IssueSnapshot())).kind)
        assertEquals(TrackKind.NEEDS_INFO, kind(filed(IssueSnapshot(labels = listOf("bug", "needs-info", "planned")))).kind)
        assertEquals(TrackKind.IN_PROGRESS, kind(filed(IssueSnapshot(labels = listOf("In-Progress", "planned")))).kind)
        assertEquals(TrackKind.PLANNED, kind(filed(IssueSnapshot(labels = listOf("planned")))).kind)
        val m = kind(filed(IssueSnapshot(milestone = "0.9.2")))
        assertEquals(TrackKind.PLANNED, m.kind)
        assertEquals("0.9.2", m.fixedIn)
    }

    @Test fun fixedVersions() {
        val closed = IssueSnapshot(state = "closed", stateReason = "completed", milestone = "v0.9.0")
        assertEquals(TrackKind.FIXED_INCLUDED, kind(filed(closed)).kind)
        assertEquals(TrackKind.FIXED_UPDATE, kind(filed(closed.copy(milestone = "0.9.1"))).kind)
        assertEquals(TrackKind.FIXED_UNRELEASED, kind(filed(closed.copy(milestone = "0.10.0"))).kind)
        assertEquals(TrackKind.FIXED_UNRELEASED, kind(filed(closed.copy(milestone = "0.9.1")), latest = null).kind)
        // A fixed-in label counts even while the issue is still open, and beats the milestone.
        val label = IssueSnapshot(labels = listOf("fixed-in:0.9.1"), milestone = "1.0.0")
        val st = kind(filed(label))
        assertEquals(TrackKind.FIXED_UPDATE, st.kind)
        assertEquals("0.9.1", st.fixedIn)
        // Semver, not string order: 0.10.0 > 0.9.0, and a pre-release is older than its release.
        assertEquals(TrackKind.FIXED_INCLUDED, kind(filed(closed.copy(milestone = "0.9.0")), installed = "0.10.0").kind)
        assertEquals(TrackKind.FIXED_UPDATE, kind(filed(closed.copy(milestone = "0.9.1")), installed = "0.9.1-beta.2").kind)
        assertEquals(TrackKind.FIXED, kind(filed(IssueSnapshot(state = "closed", stateReason = "completed"))).kind)
    }

    @Test fun closedWithoutFix() {
        assertEquals(TrackKind.CLOSED, kind(filed(IssueSnapshot(state = "closed", stateReason = "not_planned", milestone = "0.9.0"))).kind)
        assertEquals(TrackKind.CLOSED, kind(filed(IssueSnapshot(state = "closed", labels = listOf("duplicate")))).kind)
        assertEquals(TrackKind.CLOSED, kind(filed(IssueSnapshot(labels = listOf("wontfix")))).kind)
    }

    @Test fun issueRefs() {
        val repo = "rulermaster1/fitz"
        assertEquals(12, ReportTracking.parseIssueRef("#12", repo))
        assertEquals(34, ReportTracking.parseIssueRef("34", repo))
        assertEquals(56, ReportTracking.parseIssueRef("https://github.com/rulermaster1/fitz/issues/56#issuecomment-1", repo))
        assertNull(ReportTracking.parseIssueRef("https://github.com/other/repo/issues/56", repo))
        assertNull(ReportTracking.parseIssueRef("not an issue", repo))
    }
}
