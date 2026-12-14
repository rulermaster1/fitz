package io.github.rulermaster1.fitz.reports

import kotlinx.serialization.Serializable
import java.util.UUID

// Bug reports: drafted by the user, the agent (report_issue) or the crash handler; reviewed by the user, then
// filed by the user in their own browser. Nothing leaves the device on its own.

@Serializable
enum class ReportSource { USER, AGENT, CRASH }

@Serializable
enum class ReportStatus { DRAFT, READY, SUBMITTED, DISMISSED }

/** What kind of issue it becomes on GitHub: template, labels and section headings follow the type. */
@Serializable
enum class ReportType(
    val label: String,
    val template: String,
    val issueLabel: String,
    /** Section headings for description, stepsToReproduce, expected, actual. */
    val sections: List<String>,
) {
    BUG("Bug", "bug_report.md", "bug", listOf("What happened", "Steps to reproduce", "Expected behaviour", "Actual behaviour")),
    CHANGE("Change", "change_request.md", "change", listOf("What should change", "Why", "Proposed behaviour", "Current behaviour")),
    FEATURE("Feature", "feature_request.md", "enhancement", listOf("What would you like", "Why / use case", "How it could work", "Alternatives considered")),
}

/** Last fetched state of the linked GitHub issue (unauthenticated API). */
@Serializable
data class IssueSnapshot(
    /** "open" | "closed". */
    val state: String = "open",
    /** "completed" | "not_planned" | "reopened" | null. */
    val stateReason: String? = null,
    val labels: List<String> = emptyList(),
    val milestone: String? = null,
    val closedAt: String? = null,
    val comments: Int = 0,
    val etag: String? = null,
    /** Latest comment, first ~280 chars, and its author. */
    val lastComment: String? = null,
    val lastCommentBy: String? = null,
)

@Serializable
enum class ReportSeverity(val label: String) { LOW("Low"), MEDIUM("Medium"), HIGH("High"), CRITICAL("Critical") }

@Serializable
data class BugReport(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(16),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val source: ReportSource = ReportSource.USER,
    val type: ReportType = ReportType.BUG,
    val title: String = "",
    /** What happened, in the reporter's words. */
    val description: String = "",
    val stepsToReproduce: String = "",
    val expected: String = "",
    val actual: String = "",
    val conversationId: String? = null,
    /** Agent run id (Run.id) when filed from inside a run. */
    val runId: String? = null,
    /** The assistant ChatMessage holding the run's steps / actions / receipt. */
    val messageId: String? = null,
    val appPackage: String? = null,
    val severity: ReportSeverity = ReportSeverity.MEDIUM,
    /** Device, app version, provider + model id and a settings summary (no secrets). */
    val includeDevice: Boolean = true,
    /** The linked run's steps, actions and receipt (scrubbed). */
    val includeRun: Boolean = true,
    val includeLogs: Boolean = false,
    val includeScreenshot: Boolean = false,
    /** Absolute path of the screenshot inside the app's private reports dir. */
    val screenshotPath: String? = null,
    val status: ReportStatus = ReportStatus.DRAFT,
    val submittedUrl: String? = null,
    /** When the user said they filed it (starts automatic linking). */
    val filedAt: Long? = null,
    /** GitHub issue linked by marker search or a pasted URL / number. */
    val issueNumber: Int? = null,
    val issue: IssueSnapshot? = null,
    /** Last successful status check. */
    val checkedAt: Long? = null,
    /** Last derived [TrackKind] name (to notify on changes). */
    val lastStatus: String? = null,
    /** Log lines captured at crash time (already scrubbed); used instead of live logcat when present. */
    val logSnapshot: List<String> = emptyList(),
    /** CRASH: false until the user has been asked "Fitz crashed last time — send a report?". */
    val seen: Boolean = true,
)

/** Everything optional that goes with a report, as plain text, already scrubbed. Built by [Diagnostics]. */
data class DiagnosticsBundle(
    /** "Fitz 1.2.0 (9)", "Android 14 (API 34)", "Google Pixel 7", "Provider: ANTHROPIC · model …" … */
    val device: List<String> = emptyList(),
    val settings: List<String> = emptyList(),
    /** Run summary lines (plan, steps, receipt). */
    val run: List<String> = emptyList(),
    val logs: List<String> = emptyList(),
    val hasScreenshot: Boolean = false,
)
