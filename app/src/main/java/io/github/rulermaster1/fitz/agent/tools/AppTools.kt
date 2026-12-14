package io.github.rulermaster1.fitz.agent.tools

import io.github.rulermaster1.fitz.agent.Prompts
import io.github.rulermaster1.fitz.agent.RiskLevel
import io.github.rulermaster1.fitz.agent.RunCtx
import io.github.rulermaster1.fitz.agent.Tool
import io.github.rulermaster1.fitz.agent.ToolContext
import io.github.rulermaster1.fitz.agent.ToolOutput
import io.github.rulermaster1.fitz.agent.bool
import io.github.rulermaster1.fitz.agent.clip
import io.github.rulermaster1.fitz.agent.int
import io.github.rulermaster1.fitz.agent.obj
import io.github.rulermaster1.fitz.agent.objList
import io.github.rulermaster1.fitz.agent.str
import io.github.rulermaster1.fitz.agent.strList
import io.github.rulermaster1.fitz.agent.toolSpec
import io.github.rulermaster1.fitz.applet.AppletKit
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.data.ConversationKind
import io.github.rulermaster1.fitz.data.NotifyMode
import io.github.rulermaster1.fitz.data.Proposal
import io.github.rulermaster1.fitz.data.ProposalType
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.data.RoutineInput
import io.github.rulermaster1.fitz.data.RunMode
import io.github.rulermaster1.fitz.data.Schedule
import io.github.rulermaster1.fitz.data.ScheduleType
import io.github.rulermaster1.fitz.llm.Block
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest

// ------------------------------------------------------------------ payload helpers (shared with the engine)

object Payloads {
    fun parse(json: String): JsonObject = runCatching { AppJson.parseToJsonElement(json).jsonObject }.getOrDefault(JsonObject(emptyMap()))

    fun schedule(o: JsonObject?): Schedule? {
        if (o == null) return null
        val type = runCatching { ScheduleType.valueOf(o.str("type")!!.uppercase()) }.getOrNull() ?: return null
        val days = (o.strList("daysOfWeek").ifEmpty { o.strList("days") }).mapNotNull { d ->
            d.toIntOrNull() ?: DAY_NAMES.indexOfFirst { d.lowercase().startsWith(it) }.takeIf { it >= 0 }?.plus(1)
        }.filter { it in 1..7 }
        return Schedule(
            type = type,
            hour = (o.int("hour") ?: 8).coerceIn(0, 23),
            minute = (o.int("minute") ?: 0).coerceIn(0, 59),
            daysOfWeek = days,
            intervalMinutes = (o.int("intervalMinutes") ?: o.int("interval_minutes") ?: 60).coerceAtLeast(15),
            atEpochMs = o.str("atEpochMs")?.toLongOrNull() ?: 0,
            wifiOnly = o.bool("wifiOnly") == true,
            chargingOnly = o.bool("chargingOnly") == true,
        )
    }

    private val DAY_NAMES = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

    fun routine(o: JsonObject, conversationId: String?): Routine? {
        val name = o.str("name") ?: return null
        val instructions = o.str("instructions") ?: return null
        val inputs = o.objList("inputs").mapNotNull { i ->
            val key = i.str("key") ?: return@mapNotNull null
            RoutineInput(key, i.str("label") ?: key, i.str("default") ?: "", i.strList("options"), i.bool("askEachRun") == true || i.bool("ask_each_run") == true)
        }
        return Routine(
            name = name.take(60),
            emoji = o.str("emoji") ?: "⚡",
            description = o.str("description") ?: "",
            instructions = instructions,
            inputs = inputs,
            schedule = schedule(o.obj("schedule")) ?: Schedule(),
            mode = runCatching { RunMode.valueOf(o.str("mode")!!.uppercase()) }.getOrDefault(RunMode.AUTO),
            notifyMode = runCatching { NotifyMode.valueOf((o.str("notifyMode") ?: o.str("notify"))!!.uppercase()) }.getOrDefault(NotifyMode.ALWAYS),
            appletIds = o.strList("appletIds").ifEmpty { o.strList("applet_ids") },
            contextApps = o.strList("contextApps").ifEmpty { o.strList("context_apps") },
            createdByAi = true,
            sourceConversationId = conversationId,
        )
    }

    fun routineJson(r: Routine): String = AppJson.encodeToString(Routine.serializer(), r)

    fun hash(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.trim().toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
}

private fun actionFields(b: io.github.rulermaster1.fitz.agent.SchemaBuilder) = with(b) {
    string("name", "Short name, e.g. 'Morning brief'.", required = true)
    string("instructions", "Self-contained natural-language instructions; use {key} tokens for inputs.", required = true)
    string("emoji", "One emoji.")
    string("description", "One line for lists.")
    objectArray("inputs", "Named variables used as {key} in the instructions.") {
        string("key", "Token name.", required = true); string("label", "Label."); string("default", "Default value.")
        stringArray("options", "Allowed values."); boolean("askEachRun", "Ask the user each run.")
    }
    obj("schedule", "Optional schedule.") {
        string("type", "Schedule type.", required = true, enum = ScheduleType.entries.map { it.name })
        integer("hour", "0–23"); integer("minute", "0–59")
        intArray("daysOfWeek", "WEEKLY: 1=Mon … 7=Sun."); integer("intervalMinutes", "INTERVAL: ≥ 15.")
    }
    string("mode", "BACKGROUND = tools only (works with the screen off); SCREEN = uses apps; AUTO = decide.", enum = RunMode.entries.map { it.name })
    string("notifyMode", "When to notify.", enum = NotifyMode.entries.map { it.name })
    stringArray("appletIds", "Applets that receive each run's data.")
    stringArray("contextApps", "Package names where it is suggested.")
}

// ------------------------------------------------------------------ Actions

internal class SaveActionTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec(
        "save_action",
        "Propose saving a reusable Action (saved task). Never saved silently: the user sees a Proposal chip and confirms in the editor. Use when the user asks to save/automate, or a request is clearly repeated.",
    ) { actionFields(this) }
    override fun describe(args: JsonObject) = "Drafting an Action"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val r = Payloads.routine(args, rc.run.conversationId) ?: return ToolOutput.error("name and instructions are required")
        val p = Proposal(type = ProposalType.ACTION, title = "Save “${r.name}” as an Action?", payloadJson = Payloads.routineJson(r))
        return ToolOutput("Proposed to the user. It is saved only if they accept.", proposals = listOf(p))
    }
}

internal class ListActionsTool : Tool {
    override val spec = toolSpec("list_actions", "List saved Actions with ids, instructions summary, schedule and last result.")
    override fun describe(args: JsonObject) = "Listing Actions"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val list = Graph.routines.all
        if (list.isEmpty()) return ToolOutput("No saved Actions.")
        return ToolOutput(list.joinToString("\n\n") { r ->
            "${r.id} · ${r.emoji} ${r.name}${if (!r.enabled) " (disabled)" else ""}\n" +
                "  ${r.description.ifBlank { r.instructions.take(160) }}\n" +
                "  schedule: ${r.schedule.type.name.lowercase()}${if (r.schedule.type != ScheduleType.NONE) " %02d:%02d".format(r.schedule.hour, r.schedule.minute) else ""}" +
                (if (r.inputs.isNotEmpty()) "; inputs: ${r.inputs.joinToString { "${it.key}=${it.default}" }}" else "") +
                (r.lastResult?.let { "\n  last result: ${it.take(160)}" } ?: "")
        })
    }
}

internal class RunActionTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec("run_action", "Follow a saved Action now, inside this run. Returns its instructions (with inputs filled in) for you to carry out.") {
        string("id", "Action id or name.", required = true)
        obj("inputs", "Values for its {key} inputs.")
    }
    override fun describe(args: JsonObject) = "Running ${shortLabel(Graph.routines.all.firstOrNull { it.id == args.str("id") }?.name ?: args.str("id"), 3)}"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val key = args.str("id") ?: return ToolOutput.error("id required")
        val r = Graph.routines.get(key) ?: Graph.routines.all.firstOrNull { it.name.equals(key, true) }
            ?: return ToolOutput.error("No Action “$key”. Use list_actions.")
        val given = args.obj("inputs")?.mapValues { (it.value as? JsonPrimitive)?.content ?: it.value.toString() } ?: emptyMap()
        val values = r.inputs.associate { it.key to (given[it.key] ?: it.default) } + given
        return ToolOutput("Carry out the Action “${r.name}” now:\n" + Prompts.substitute(r.instructions, values))
    }
}

// ------------------------------------------------------------------ Applets

internal class MakeAppletTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec(
        "make_applet",
        "Build an applet: a small interactive card (Film Kit HTML fragment) shown in the chat — dashboards, charts, trackers, calculators, lists the user will revisit. It starts as a draft; keeping it is the user's choice.\n\n" + AppletKit.AUTHORING_GUIDE,
    ) {
        string("html", "One HTML fragment following the Film Kit rules (manifest comment on line 1).", required = true)
        string("name", "Name (overrides the manifest).")
        string("description", "One line describing it.")
        string("theme", "film | ledger | paper | arcade (omit to inherit).")
        obj("params", "Default Fitz.params values.")
    }
    override fun describe(args: JsonObject) = "Building an applet"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val html = args.str("html") ?: return ToolOutput.error("html required")
        val a = AppletKit.create(
            html = html, conversationId = rc.run.conversationId, name = args.str("name"),
            description = args.str("description") ?: "", theme = args.str("theme"), params = args.obj("params")?.toString() ?: "{}",
        )
        rc.addApplet(a.id)
        return ToolOutput("Applet created: ${a.id} (${a.emoji} ${a.name}, draft). It is shown in the result. To change it later use update_applet with this id.", appletIds = listOf(a.id))
    }
}

internal class UpdateAppletTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec(
        "update_applet",
        "Change an existing applet with exact find→replace edits (preferred) or a full html replacement. The previous version is kept. Kept applets that were not made in this chat are changed only after the user accepts a proposal.",
    ) {
        string("applet_id", "Applet id.", required = true)
        objectArray("edits", "Exact find→replace edits applied in order.") {
            string("find", "Exact existing text.", required = true); string("replace", "Replacement.", required = true)
        }
        string("html", "Full replacement HTML (only for big rewrites).")
        string("note", "What changed, a few words.")
    }
    override fun describe(args: JsonObject) = "Updating the applet"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val id = args.str("applet_id") ?: return ToolOutput.error("applet_id required")
        val a = Graph.applets.get(id) ?: return ToolOutput.error("No applet $id.")
        val edits = args.objList("edits").mapNotNull { e -> e.str("find")?.let { f -> f to (e.str("replace") ?: "") } }
        val html = args.str("html")
        if (edits.isEmpty() && html == null) return ToolOutput.error("Give edits or html.")
        val meta = Graph.conversations.meta(rc.run.conversationId)
        val ownedHere = a.draft || a.sourceConversationId == rc.run.conversationId ||
            (meta?.kind == ConversationKind.APPLET_EDIT && meta.appletId == id)
        if (!ownedHere) {
            val payload = buildJsonObject {
                put("appletId", id)
                put("edits", buildJsonArray { edits.forEach { (f, r) -> add(buildJsonObject { put("find", f); put("replace", r) }) } })
                html?.let { put("html", it) }
                put("note", args.str("note") ?: "")
            }
            val p = Proposal(type = ProposalType.APPLET_UPDATE, title = "Update ${a.emoji} ${a.name}?", payloadJson = payload.toString())
            return ToolOutput("Proposed the change; it applies when the user accepts.", proposals = listOf(p), appletIds = listOf(id))
        }
        return try {
            val updated = AppletKit.update(id, edits, html, args.str("note") ?: "")
            rc.addApplet(updated.id)
            ToolOutput("Applet ${updated.id} updated (previous version kept).", appletIds = listOf(updated.id))
        } catch (e: Exception) {
            ToolOutput.error("Update failed: ${e.message}. Check that each find string matches the current HTML exactly.")
        }
    }
}

internal class ShowAppletTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec("show_applet", "Show an existing applet in the result (e.g. the user asks for their portfolio card). Optionally push fresh data into it.") {
        string("applet_id", "Applet id.", required = true)
        obj("data", "Optional JSON payload pushed as Fitz.input.")
        boolean("include_source", "Also return its current HTML (to edit it).")
    }
    override fun describe(args: JsonObject) = "Showing ${shortLabel(Graph.applets.get(args.str("applet_id") ?: "")?.name ?: "the applet", 3)}"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val id = args.str("applet_id") ?: return ToolOutput.error("applet_id required")
        val a = Graph.applets.get(id) ?: return ToolOutput.error("No applet $id.")
        args.obj("data")?.let { ctx.pushAppletInput(id, it.toString()) }
        rc.addApplet(id)
        val src = if (args.bool("include_source") == true) "\n\nSource:\n" + a.html.clip(20_000) else ""
        return ToolOutput("Showing ${a.emoji} ${a.name}.$src", appletIds = listOf(id))
    }
}

internal class ListAppletsTool : Tool {
    override val spec = toolSpec("list_applets", "List applets (id, name, description, theme, linked Action).")
    override fun describe(args: JsonObject) = "Listing applets"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val list = Graph.applets.all.filter { it.availableToAi }
        if (list.isEmpty()) return ToolOutput("No applets.")
        return ToolOutput(list.joinToString("\n") { a ->
            "${a.id} · ${a.emoji} ${a.name}${if (a.draft) " (draft)" else ""} — ${a.description.take(100)}" +
                (a.refreshRoutineId?.let { " · refreshed by Action $it" } ?: "")
        })
    }
}

// ------------------------------------------------------------------ dev environment

internal class WebSearchTool : Tool {
    override val spec = toolSpec("web_search", "Search the web. Returns titles, URLs and snippets; use fetch_page to read a result.") {
        string("query", "Search query.", required = true); integer("count", "Results, default 8.")
    }
    override fun describe(args: JsonObject) = "Searching “${shortLabel(args.str("query"), 3)}”"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val q = args.str("query") ?: return ToolOutput.error("query required")
        val res = Graph.web.search(q, (args.int("count") ?: 8).coerceIn(1, 20))
        if (res.isEmpty()) return ToolOutput("No results.")
        return ToolOutput(res.mapIndexed { i, r -> "${i + 1}. ${r.title}\n   ${r.url}\n   ${r.snippet}" }.joinToString("\n"))
    }
}

internal class FetchPageTool : Tool {
    override val spec = toolSpec("fetch_page", "Fetch a web page as readable Markdown (no browser, no screen).") {
        string("url", "Page URL.", required = true); integer("max_chars", "Default 20000.")
    }
    override fun describe(args: JsonObject) = "Reading ${runCatching { java.net.URI(args.str("url")).host?.removePrefix("www.") }.getOrNull() ?: "a page"}"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val url = args.str("url") ?: return ToolOutput.error("url required")
        val p = Graph.web.fetchPage(url, (args.int("max_chars") ?: 20_000).coerceIn(1000, 60_000))
        return ToolOutput("# ${p.title}\n${p.url} (HTTP ${p.status})\n\n${p.markdown}")
    }
}

internal class HttpRequestTool : Tool {
    override val spec = toolSpec("http_request", "Make an HTTP request to an API (JSON etc.). Never send the user's secrets unless they gave them for this purpose.") {
        string("method", "GET, POST, PUT, PATCH, DELETE, HEAD", required = true)
        string("url", "URL", required = true)
        obj("headers", "Request headers.")
        string("body", "Request body (string; JSON as text).")
    }
    override fun riskFor(args: JsonObject): RiskLevel = when (args.str("method")?.uppercase()) {
        null, "GET", "HEAD" -> RiskLevel.SAFE
        "DELETE" -> RiskLevel.IRREVERSIBLE
        else -> RiskLevel.CAUTION
    }
    override fun describe(args: JsonObject) = "Calling ${runCatching { java.net.URI(args.str("url")).host?.removePrefix("www.") }.getOrNull() ?: "an API"}"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val url = args.str("url") ?: return ToolOutput.error("url required")
        val headers = args.obj("headers")?.mapValues { (it.value as? JsonPrimitive)?.content ?: it.value.toString() } ?: emptyMap()
        val r = Graph.web.http(args.str("method")?.uppercase() ?: "GET", url, headers, args.str("body"))
        val hs = r.headers.entries.take(12).joinToString("\n") { "${it.key}: ${it.value}" }
        return ToolOutput("HTTP ${r.status}\n$hs\n\n${r.body}", isError = r.status >= 400)
    }
}

private fun execOutput(r: io.github.rulermaster1.fitz.sandbox.Sandbox.ExecResult, vision: Boolean): ToolOutput {
    val sb = StringBuilder()
    sb.append(if (r.ok) "ok" else "error").append(" in ").append(r.durationMs).append(" ms")
    if (r.stdout.isNotBlank()) sb.append("\nstdout:\n").append(r.stdout.clip(12_000))
    if (r.stderr.isNotBlank()) sb.append("\nstderr:\n").append(r.stderr.clip(6_000))
    r.result?.takeIf { it.isNotBlank() && it != "undefined" && it != "None" }?.let { sb.append("\nresult:\n").append(it.clip(12_000)) }
    if (r.images.isNotEmpty()) sb.append("\n(${r.images.size} image(s) produced${if (vision) ", attached" else ""})")
    val imgs = if (vision) r.images.take(3).map { Block.Image(it, "image/png") } else emptyList()
    return ToolOutput(sb.toString(), images = imgs, isError = !r.ok)
}

internal class RunJsTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec("run_js", "Run JavaScript in a sandboxed headless WebView (no DOM of any site). The workspace is available; console.log goes to stdout; the last expression is the result. Good for quick calculations and data shaping.") {
        string("code", "JavaScript source.", required = true); integer("timeout_ms", "Default 30000.")
    }
    override fun describe(args: JsonObject) = "Crunching numbers"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val code = args.str("code") ?: return ToolOutput.error("code required")
        return execOutput(Graph.sandbox.runJs(code, ctx.workspaceDir, (args.int("timeout_ms") ?: 30_000).toLong().coerceIn(1000, 120_000)), rc.visionEnabled)
    }
}

internal class RunPythonTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec("run_python", "Run Python (Pyodide: numpy, pandas, matplotlib available; first use downloads it). Files in the workspace are at /work. print() goes to stdout; matplotlib figures are returned as images.") {
        string("code", "Python source.", required = true); integer("timeout_ms", "Default 30000.")
    }
    override fun describe(args: JsonObject) = "Running Python"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        if (!Graph.settings.value.pythonEnabled) return ToolOutput.error("Python is turned off in settings. Use run_js instead.")
        val code = args.str("code") ?: return ToolOutput.error("code required")
        return execOutput(Graph.sandbox.runPython(code, ctx.workspaceDir, (args.int("timeout_ms") ?: 30_000).toLong().coerceIn(1000, 180_000)), rc.visionEnabled)
    }
}

internal class FilesTool : Tool {
    override val spec = toolSpec(
        "files",
        "Workspace files. area 'scratch' (default) is this conversation's folder; 'keep' is shared across conversations. ops: list, read, write, delete.",
    ) {
        string("op", "Operation.", required = true, enum = listOf("list", "read", "write", "delete"))
        string("path", "Relative path (e.g. 'data/prices.csv').")
        string("content", "Text to write.")
        string("area", "scratch or keep.", enum = listOf("scratch", "keep"))
    }
    override fun riskFor(args: JsonObject) = if (args.str("op") == "delete") RiskLevel.CAUTION else RiskLevel.SAFE
    override fun describe(args: JsonObject) = when (args.str("op")) {
        "write" -> "Saving ${args.str("path")?.substringAfterLast('/') ?: "a file"}"
        "read" -> "Reading ${args.str("path")?.substringAfterLast('/') ?: "a file"}"
        "delete" -> "Deleting ${args.str("path")?.substringAfterLast('/') ?: "a file"}"
        else -> "Listing files"
    }
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val base = (if (args.str("area") == "keep") File(ctx.workspaceDir.parentFile, "keep") else ctx.workspaceDir).apply { mkdirs() }
        val rel = args.str("path") ?: ""
        val f = File(base, rel).canonicalFile
        if (!f.path.startsWith(base.canonicalPath)) return ToolOutput.error("Path escapes the workspace.")
        return when (args.str("op")) {
            "list" -> {
                val dir = if (f.isDirectory) f else base
                val items = dir.walkTopDown().maxDepth(3).filter { it != dir }.take(200).map {
                    it.relativeTo(base).path + if (it.isDirectory) "/" else " (${it.length()} B)"
                }.toList()
                ToolOutput(if (items.isEmpty()) "(empty)" else items.joinToString("\n"))
            }
            "read" -> if (!f.isFile) ToolOutput.error("No such file.") else ToolOutput(f.readText().clip(40_000))
            "write" -> {
                f.parentFile?.mkdirs(); f.writeText(args.str("content") ?: ""); ToolOutput("Wrote ${f.relativeTo(base).path} (${f.length()} B).")
            }
            "delete" -> if (f == base.canonicalFile) ToolOutput.error("Refusing to delete the workspace root.") else if (f.deleteRecursively()) ToolOutput("Deleted.") else ToolOutput.error("Not found.")
            else -> ToolOutput.error("Unknown op.")
        }
    }
}

internal class StockQuoteTool : Tool {
    override val spec = toolSpec("stock_quote", "Live quotes for tickers (stocks, ETFs, indices like ^GSPC, crypto like BTC-USD). Unknown ticker? pass the company name in `search`.") {
        stringArray("symbols", "Ticker symbols.")
        string("search", "Company name to look up symbols for.")
    }
    override fun describe(args: JsonObject) = "Checking ${args.strList("symbols").take(3).joinToString().ifEmpty { "quotes" }}"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        args.str("search")?.let { q ->
            val m = Graph.web.symbolSearch(q)
            if (args.strList("symbols").isEmpty()) return ToolOutput(m.take(8).joinToString("\n") { "${it.symbol} — ${it.name} (${it.exchange}, ${it.type})" }.ifEmpty { "No symbols found." })
        }
        val syms = args.strList("symbols").map { it.uppercase() }
        if (syms.isEmpty()) return ToolOutput.error("symbols required")
        val qs = Graph.web.quotes(syms)
        return ToolOutput(qs.joinToString("\n") { q ->
            "${q.symbol} (${q.name}): ${"%.2f".format(q.price)} ${q.currency} ${if (q.change >= 0) "+" else ""}${"%.2f".format(q.change)} (${"%.2f".format(q.changePct)}%) · ${q.marketState}" +
                (q.dayLow?.let { l -> " · day ${"%.2f".format(l)}–${"%.2f".format(q.dayHigh ?: l)}" } ?: "")
        }.ifEmpty { "No quotes returned." })
    }
}

internal class StockHistoryTool : Tool {
    override val spec = toolSpec("stock_history", "Price history (OHLCV candles) for one symbol.") {
        string("symbol", "Ticker.", required = true)
        string("range", "1d 5d 1mo 3mo 6mo 1y 2y 5y max (default 1mo).")
        string("interval", "5m 15m 1h 1d 1wk (default 1d).")
    }
    override fun describe(args: JsonObject) = "Fetching ${args.str("symbol")?.uppercase() ?: ""} history"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val h = Graph.web.history(args.str("symbol")?.uppercase() ?: return ToolOutput.error("symbol required"), args.str("range") ?: "1mo", args.str("interval") ?: "1d")
        val rows = h.candles.takeLast(120).joinToString("\n") { c -> "${c.t},${c.o},${c.h},${c.l},${c.c},${c.v}" }
        return ToolOutput("${h.symbol} ${h.range}/${h.interval} in ${h.currency}; ${h.candles.size} candles (last 120 shown)\nt,open,high,low,close,volume\n$rows")
    }
}

internal class NewsTool : Tool {
    override val spec = toolSpec("news", "Recent news headlines for a topic or ticker.") {
        string("query", "Topic or ticker.", required = true); integer("days", "Look-back days, default 7."); integer("limit", "Default 10.")
    }
    override fun describe(args: JsonObject) = "Reading news"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val items = Graph.web.news(args.str("query") ?: return ToolOutput.error("query required"), args.int("days") ?: 7, (args.int("limit") ?: 10).coerceIn(1, 30))
        if (items.isEmpty()) return ToolOutput("No news found.")
        return ToolOutput(items.joinToString("\n") { n ->
            "- ${n.title} — ${n.source}${n.publishedAt?.let { " (" + java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it)) + ")" } ?: ""}\n  ${n.url}"
        })
    }
}

// ------------------------------------------------------------------ propose / finish

private const val PROPOSAL_DOC = "Proposal: {type, title, payload}. type MEMORY|RULE payload {text, kind, scope, target, hard}; ACTION payload = save_action fields; SCHEDULE payload {routineId, schedule}; APPLET_KEEP payload {appletId, routineId?, action?}; APPLET_UPDATE payload {appletId, edits:[{find,replace}], html?, note}."

internal class ProposeTool : Tool {
    override val spec = toolSpec("propose", "Offer the user one thing to keep (a single approval chip). At most one per result. $PROPOSAL_DOC") {
        string("type", "Proposal type.", required = true, enum = ProposalType.entries.filter { it != ProposalType.BUG_REPORT }.map { it.name })
        string("title", "Short question, e.g. 'Keep this card and refresh it weekdays at 9:30?'", required = true)
        obj("payload", "Type-specific payload.")
    }
    override fun describe(args: JsonObject) = "Suggesting a shortcut"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val p = proposalFrom(args) ?: return ToolOutput.error("Bad proposal: need a valid type and title.")
        return ToolOutput("Proposal shown to the user.", proposals = listOf(p))
    }
}

internal class FinishTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec(
        "finish",
        "End the run with the answer for the user (markdown; lead with the result; brief). Pick the outcome: " +
            "report = show the answer (questions, lookups, summaries); quiet = you did something and get out of the way (calls, music, " +
            "navigation, alarms, timers, opening something) — the answer is a ≤5-word past-tense confirmation like 'Calling Mom' or " +
            "'Playing Shape of You'; handoff = you stopped at a place the user must finish themselves (checkout, payment, a filled form) — " +
            "the answer starts with an imperative like 'Your turn — review and pay'. Optional 2–3 quick replies, at most one proposal, and structured data for linked applets.",
    ) {
        string("answer", "The final answer.", required = true)
        string("outcome", "report (default) | quiet | handoff.", enum = listOf("report", "quiet", "handoff"))
        string("undo", "quiet only: an instruction that undoes it if the user taps Undo, e.g. 'Stop the music', 'Cancel the 7:00 alarm'.")
        stringArray("quick_replies", "2–3 short follow-ups the user might tap.")
        obj("proposal", "Optional single proposal. $PROPOSAL_DOC")
        obj("data", "Structured payload (JSON) pushed into the Action's linked applets as Fitz.input.")
    }
    override fun describe(args: JsonObject) = "Wrapping up"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val answer = args.str("answer") ?: ""
        rc.run.finalAnswer = answer
        args.str("outcome")?.lowercase()?.let { o ->
            rc.run.outcome = when (o) { "quiet" -> io.github.rulermaster1.fitz.data.RunOutcome.QUIET; "handoff", "hand_off" -> io.github.rulermaster1.fitz.data.RunOutcome.HANDOFF; else -> io.github.rulermaster1.fitz.data.RunOutcome.REPORT }
        }
        rc.run.undo = args.str("undo")?.take(160)
        args["data"]?.let { d: JsonElement -> rc.run.finishData = if (d is JsonObject || d is JsonArray) d.toString() else null }
        val p = proposalFrom(args.obj("proposal"))
        return ToolOutput(
            "Done.",
            proposals = listOfNotNull(p),
            quickReplies = args.strList("quick_replies").take(3),
            endRun = true,
        )
    }
}
