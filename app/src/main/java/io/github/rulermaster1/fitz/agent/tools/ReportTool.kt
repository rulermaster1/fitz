package io.github.rulermaster1.fitz.agent.tools

import io.github.rulermaster1.fitz.agent.RunCtx
import io.github.rulermaster1.fitz.agent.Tool
import io.github.rulermaster1.fitz.agent.ToolContext
import io.github.rulermaster1.fitz.agent.ToolOutput
import io.github.rulermaster1.fitz.agent.bool
import io.github.rulermaster1.fitz.agent.str
import io.github.rulermaster1.fitz.agent.toolSpec
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Proposal
import io.github.rulermaster1.fitz.data.ProposalType
import io.github.rulermaster1.fitz.reports.BugReport
import io.github.rulermaster1.fitz.reports.ReportPolicy
import io.github.rulermaster1.fitz.reports.ReportSeverity
import io.github.rulermaster1.fitz.reports.ReportSource
import io.github.rulermaster1.fitz.reports.ReportType
import io.github.rulermaster1.fitz.reports.Scrubber
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** Drafts a bug / change / feature report for the user to review (never submits). One per run, deduped for 24 h. */
internal class ReportIssueTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec(
        "report_issue",
        "Draft a report about Fitz itself (bug, change or feature request) for the user to review and file on GitHub. " +
            "Never sent automatically. Use when the user asks, or when something is clearly broken (unrecoverable tool errors, " +
            "inconsistent app/screen behaviour, repeated failures, applet errors). Max one per run. No personal content.",
    ) {
        string("title", "Specific one-line title, e.g. 'Tap on Send in Gmail hits the attach button'.", required = true)
        string("what_happened", "What happened (actual behaviour), factual, no personal content.", required = true)
        string("expected", "What should have happened.")
        string("steps", "Steps to reproduce, one per line.")
        string("severity", "How bad (bugs).", enum = ReportSeverity.entries.map { it.name.lowercase() })
        string("type", "bug (default) | change | feature.", enum = listOf("bug", "change", "feature"))
        boolean("include_screen", "Attach a screenshot of the current screen (the user can remove it).")
    }

    override fun describe(args: JsonObject) = "Drafting a bug report"

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val title = args.str("title")?.trim()?.take(140)?.takeIf { it.isNotEmpty() } ?: return ToolOutput.error("title required")
        val what = args.str("what_happened")?.trim().orEmpty()
        val store = Graph.reports
        ReportPolicy.agentBlockReason(title, rc.run.id, store.all, System.currentTimeMillis())?.let { return ToolOutput(it) }
        val type = when (args.str("type")?.lowercase()) { "change" -> ReportType.CHANGE; "feature" -> ReportType.FEATURE; else -> ReportType.BUG }
        val severity = runCatching { ReportSeverity.valueOf(args.str("severity")!!.uppercase()) }.getOrDefault(ReportSeverity.MEDIUM)
        val pkg = rc.service?.foregroundPackage?.value ?: rc.run.req.originPackage
        val clean = { s: String -> Scrubber.scrub(s) }
        val report = BugReport(
            source = ReportSource.AGENT, type = type, title = clean(title),
            description = if (type == ReportType.BUG) "" else clean(what),
            actual = if (type == ReportType.BUG) clean(what) else "",
            expected = clean(args.str("expected").orEmpty()),
            stepsToReproduce = clean(args.str("steps").orEmpty()),
            conversationId = rc.run.conversationId, runId = rc.run.id, messageId = rc.run.messageId,
            appPackage = pkg, severity = severity, includeRun = true, includeLogs = type == ReportType.BUG,
        )
        store.upsert(report)
        var shot = false
        if (args.bool("include_screen") == true && rc.screenAvailable) {
            runCatching { rc.cropToFile(null, "report-${report.id}", maxEdge = 1280) }.getOrNull()?.let { path ->
                shot = store.attachScreenshot(report.id, File(path))
                runCatching { File(path).delete() }
            }
        }
        val p = Proposal(
            type = ProposalType.BUG_REPORT,
            title = "${if (type == ReportType.BUG) "Bug report" else "${type.label} request"} drafted — review",
            payloadJson = buildJsonObject { put("reportId", report.id) }.toString(),
        )
        return ToolOutput(
            "Report drafted (id ${report.id}${if (shot) ", screenshot attached" else ""}). The user reviews and files it; nothing was sent. " +
                "Don't file another one this run. Continue the task or finish, and mention the draft in your answer.",
            proposals = listOf(p),
        )
    }
}
