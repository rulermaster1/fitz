package io.github.rulermaster1.fitz.agent.tools

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import io.github.rulermaster1.fitz.agent.MemoryInjector
import io.github.rulermaster1.fitz.agent.PromptKind
import io.github.rulermaster1.fitz.agent.Prompts
import io.github.rulermaster1.fitz.agent.RiskLevel
import io.github.rulermaster1.fitz.agent.RunCtx
import io.github.rulermaster1.fitz.agent.Tool
import io.github.rulermaster1.fitz.agent.ToolContext
import io.github.rulermaster1.fitz.agent.ToolOutput
import io.github.rulermaster1.fitz.agent.UserPrompt
import io.github.rulermaster1.fitz.agent.bool
import io.github.rulermaster1.fitz.agent.int
import io.github.rulermaster1.fitz.agent.objList
import io.github.rulermaster1.fitz.agent.str
import io.github.rulermaster1.fitz.agent.strList
import io.github.rulermaster1.fitz.agent.toolSpec
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.data.LearnMode
import io.github.rulermaster1.fitz.data.Memory
import io.github.rulermaster1.fitz.data.MemoryKind
import io.github.rulermaster1.fitz.data.MemoryScope
import io.github.rulermaster1.fitz.data.MemoryStatus
import io.github.rulermaster1.fitz.data.Proposal
import io.github.rulermaster1.fitz.data.ProposalType
import io.github.rulermaster1.fitz.data.StepStatus
import io.github.rulermaster1.fitz.data.TaskKind
import io.github.rulermaster1.fitz.data.TaskStep
import io.github.rulermaster1.fitz.data.newId
import io.github.rulermaster1.fitz.device.PhoneActions
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// ------------------------------------------------------------------ phone

internal class SetTimerTool : Tool {
    override val spec = toolSpec("set_timer", "Start a countdown timer in the clock app (no screen needed).") {
        integer("seconds", "Duration in seconds.", required = true)
        string("label", "Optional label.")
    }
    override fun riskFor(args: JsonObject) = RiskLevel.CAUTION
    override fun describe(args: JsonObject): String {
        val s = args.int("seconds") ?: 0
        return "Setting a ${if (s >= 3600) "${s / 3600} h" else if (s >= 60) "${s / 60} min" else "$s s"} timer"
    }
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val s = args.int("seconds") ?: return ToolOutput.error("seconds required")
        val ok = PhoneActions.setTimer(io.github.rulermaster1.fitz.device.FitzAccessibilityService.instance ?: Graph.app, s, args.str("label"))
        return if (ok) ToolOutput("Timer set for $s seconds.") else ToolOutput.error("No clock app accepted the timer.")
    }
}

internal class SetAlarmTool : Tool {
    override val spec = toolSpec("set_alarm", "Set an alarm in the clock app (no screen needed).") {
        integer("hour", "0–23", required = true)
        integer("minute", "0–59", required = true)
        string("label", "Optional label.")
        intArray("days", "Repeat days, 1=Monday … 7=Sunday. Omit for a one-time alarm.")
    }
    override fun riskFor(args: JsonObject) = RiskLevel.CAUTION
    override fun describe(args: JsonObject) = "Setting alarm for %02d:%02d".format(args.int("hour") ?: 0, args.int("minute") ?: 0)
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val h = args.int("hour") ?: return ToolOutput.error("hour required")
        val m = args.int("minute") ?: 0
        // Monday=1..Sunday=7 → Calendar (Sunday=1 … Saturday=7).
        val days = args.strList("days").mapNotNull { it.toIntOrNull() }.filter { it in 1..7 }.map { if (it == 7) 1 else it + 1 }
        val ok = PhoneActions.setAlarm(io.github.rulermaster1.fitz.device.FitzAccessibilityService.instance ?: Graph.app, h, m, args.str("label"), days)
        return if (ok) ToolOutput("Alarm set for %02d:%02d.".format(h, m)) else ToolOutput.error("No clock app accepted the alarm.")
    }
}

internal class ClipboardGetTool : Tool {
    override val spec = toolSpec("clipboard_get", "Read the clipboard text (only when the user asked to use it).")
    override fun describe(args: JsonObject) = "Reading the clipboard"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val t = PhoneActions.clipboardGet(io.github.rulermaster1.fitz.device.FitzAccessibilityService.instance ?: Graph.app)
        return if (t.isNullOrEmpty()) ToolOutput("The clipboard is empty or not readable right now.") else ToolOutput(t.take(10_000))
    }
}

internal class ClipboardSetTool : Tool {
    override val spec = toolSpec("clipboard_set", "Copy text to the clipboard.") { string("text", "Text to copy.", required = true) }
    override fun describe(args: JsonObject) = "Copying to clipboard"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val t = args.str("text") ?: return ToolOutput.error("text required")
        return if (PhoneActions.clipboardSet(io.github.rulermaster1.fitz.device.FitzAccessibilityService.instance ?: Graph.app, t)) ToolOutput("Copied.") else ToolOutput.error("Could not set the clipboard.")
    }
}

internal class DeviceInfoTool : Tool {
    override val spec = toolSpec("device_info", "Battery level and charging, local date/time and time zone, network (Wi-Fi / mobile / offline), free storage, device model.")
    override fun describe(args: JsonObject) = "Checking the phone"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val app = Graph.app
        val bm = app.getSystemService(BatteryManager::class.java)
        val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val net = when {
            caps == null -> "offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "connected"
        } + if (caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) " (metered)" else ""
        val stat = StatFs(Environment.getDataDirectory().path)
        val freeGb = stat.availableBytes / 1_000_000_000.0
        val sb = StringBuilder()
        sb.append("Time: ").append(Prompts.now()).append('\n')
        sb.append("Battery: ").append(level ?: "?").append('%').append(if (bm?.isCharging == true) ", charging" else "").append('\n')
        sb.append("Network: ").append(net).append('\n')
        sb.append("Free storage: ").append("%.1f GB".format(freeGb)).append('\n')
        sb.append("Device: ").append(Prompts.deviceInfo(app)).append('\n')
        sb.append("Screen: ").append(if (io.github.rulermaster1.fitz.device.FitzAccessibilityService.instance?.isScreenInteractive == true) "on and unlocked" else "off or locked")
        sb.append(" · Android ").append(Build.VERSION.RELEASE)
        return ToolOutput(sb.toString())
    }
}

// ------------------------------------------------------------------ plan

internal class SetPlanTool : Tool {
    override val spec = toolSpec(
        "set_plan",
        "Show the visible plan for a multi-step request: 2–8 tasks, each an imperative of ≤5 words with a kind. Call first for any multi-step request; call again to revise (tasks already done keep their status if their title is unchanged).",
    ) {
        objectArray("tasks", "The tasks in order.", required = true) {
            string("title", "Imperative, ≤5 words, sentence case (e.g. 'Open Gmail').", required = true)
            string("kind", "Task kind.", required = true, enum = TaskKind.entries.map { it.name })
        }
    }
    override fun describe(args: JsonObject) = "Planning"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val tasks = args.objList("tasks").mapNotNull { o ->
            val t = o.str("title") ?: return@mapNotNull null
            TaskStep(
                title = t.split(' ').take(6).joinToString(" "),
                kind = runCatching { TaskKind.valueOf(o.str("kind")?.uppercase() ?: "THINK") }.getOrDefault(TaskKind.THINK),
            )
        }.take(8)
        if (tasks.isEmpty()) return ToolOutput.error("tasks must not be empty")
        ctx.setPlan(tasks)
        return ToolOutput("Plan set (${tasks.size} tasks). Mark task 1 RUNNING with update_task when you start it.")
    }
}

internal class UpdateTaskTool : Tool {
    override val spec = toolSpec("update_task", "Update one plan task's status. index is 1-based.") {
        integer("index", "1-based task number.", required = true)
        string("status", "New status.", required = true, enum = listOf("RUNNING", "DONE", "FAILED", "SKIPPED", "PENDING"))
        string("detail", "Optional short note (why it failed, what was found).")
    }
    override fun describe(args: JsonObject) = when (args.str("status")?.uppercase()) {
        "DONE" -> "Task ${args.int("index")} done"
        "FAILED" -> "Task ${args.int("index")} failed"
        else -> "Updating the plan"
    }
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val i = args.int("index") ?: return ToolOutput.error("index required")
        val st = runCatching { StepStatus.valueOf(args.str("status")!!.uppercase()) }.getOrNull() ?: return ToolOutput.error("bad status")
        ctx.updateTask(i - 1, st, args.str("detail"))
        return ToolOutput("Task $i → ${st.name}.")
    }
}

// ------------------------------------------------------------------ user

internal class AskUserTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec("ask_user", "Ask the user a question and wait for the answer. Offer options when the choices are known. Use only when you truly cannot proceed with a sensible default.") {
        string("question", "One short sentence.", required = true)
        stringArray("options", "Suggested answers shown as chips (optional).")
        boolean("secret", "Mask the input (never for passwords — use hand_to_user for those).")
    }
    override fun describe(args: JsonObject) = "Asking you"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val q = args.str("question") ?: return ToolOutput.error("question required")
        val a = ctx.ask(UserPrompt(newId(), PromptKind.INPUT, q, options = args.strList("options"), secret = args.bool("secret") == true))
        return if (a.isNullOrBlank()) ToolOutput("The user dismissed the question without answering.") else ToolOutput("User answered: $a")
    }
}

internal class ConfirmTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec("confirm", "Ask the user to approve something that the Leash would not catch (e.g. a plan with consequences). Risky screen steps are confirmed automatically — do not double-ask.") {
        string("question", "Consequence-naming question, e.g. 'Book the 7:40 flight?'", required = true)
        string("preview", "Exactly what will happen (recipient, amount, text).")
        string("confirm_label", "Verb for the yes button, e.g. 'Book'.")
    }
    override fun describe(args: JsonObject) = "Asking you to confirm"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val q = args.str("question") ?: return ToolOutput.error("question required")
        val a = ctx.ask(
            UserPrompt(newId(), PromptKind.CONFIRM, q, preview = args.str("preview"), confirmLabel = args.str("confirm_label") ?: "Confirm", risk = RiskLevel.CAUTION),
        )
        return when {
            a == null -> ToolOutput("The user dismissed the confirmation. Treat it as no.")
            a == "yes" || a == "always" -> ToolOutput("User confirmed.")
            a.startsWith("edit:") -> ToolOutput("User wants a change: ${a.removePrefix("edit:")}")
            else -> ToolOutput("User declined. Do not proceed with it.")
        }
    }
}

internal class HandToUserTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec(
        "hand_to_user",
        "Hand the screen to the user for something only they should do: sign in, captcha, payment details, biometrics, a choice only they can make on screen. While handed off Fitz reads nothing. Returns when they tap Done.",
    ) {
        string("instruction", "Imperative for the user, e.g. 'Sign in to Fidelity, then tap Done'.", required = true)
    }
    override fun describe(args: JsonObject) = "Your turn"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val text = args.str("instruction") ?: return ToolOutput.error("instruction required")
        val pkg = rc.service?.foregroundPackage?.value
        val a = ctx.ask(UserPrompt(newId(), PromptKind.HANDOFF, text, appPackage = pkg, secret = true, confirmLabel = "Done", declineLabel = "Cancel", timeoutSec = 300))
        return if (a == "done") {
            if (rc.screenAvailable && rc.run.screenUsed) rc.observe("The user finished and handed back.") else ToolOutput("The user finished and handed back.")
        } else ToolOutput("The user cancelled the handoff. Do not continue that part; finish and explain.")
    }
}

// ------------------------------------------------------------------ memory

internal class RememberTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec(
        "remember",
        "Save something to remember. explicit=true when the user plainly said it (always / never / from now on / remember that): saved at once and shown as 'Learned' with Undo. explicit=false for things you inferred: becomes a suggestion the user approves.",
    ) {
        string("text", "The memory in one plain sentence (e.g. 'In Gmail, label instead of archiving').", required = true)
        string("kind", "FACT about the user, PREFERENCE, or RULE (an instruction to follow).", required = true, enum = listOf("FACT", "PREFERENCE", "RULE"))
        string("scope", "Where it applies.", enum = listOf("GLOBAL", "APP", "ACTION"))
        string("app", "For scope APP: app name or package (default: the current app).")
        boolean("hard", "Rules: true = constraint that must hold; false = preference.")
        boolean("explicit", "The user stated it directly.", required = true)
        stringArray("keywords", "A few retrieval keywords.")
    }
    override fun describe(args: JsonObject) = "Remembering that"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val text = args.str("text") ?: return ToolOutput.error("text required")
        val kind = runCatching { MemoryKind.valueOf(args.str("kind")!!.uppercase()) }.getOrDefault(MemoryKind.FACT).let { if (it == MemoryKind.TRAIL) MemoryKind.FACT else it }
        val scopeArg = args.str("scope")?.uppercase()
        var scope = when (scopeArg) { "APP" -> MemoryScope.APP; "ACTION", "ROUTINE" -> MemoryScope.ROUTINE; else -> MemoryScope.GLOBAL }
        var target: String? = null
        var targetLabel: String? = null
        if (scope == MemoryScope.APP) {
            val appArg = args.str("app")
            val pkg = if (appArg == null) rc.service?.foregroundPackage?.value ?: rc.run.req.originPackage
            else if (appArg.contains('.') && !appArg.contains(' ')) appArg else PhoneActions.findApp(Graph.app, appArg).app?.packageName
            if (pkg == null) scope = MemoryScope.GLOBAL else { target = pkg; targetLabel = appName(pkg) }
        } else if (scope == MemoryScope.ROUTINE) {
            target = rc.run.routine?.id
            if (target == null) scope = MemoryScope.GLOBAL else targetLabel = rc.run.routine?.name
        }
        val explicit = args.bool("explicit") == true
        val mode = Graph.settings.value.learning
        val dupe = Graph.memories.all.firstOrNull { it.text.equals(text, true) && it.scope == scope && it.target == target }
        if (dupe != null) return ToolOutput("Already remembered (id ${dupe.id}).")
        val activeNow = explicit || (mode == LearnMode.AUTO_FACTS && kind == MemoryKind.FACT)
        if (!activeNow && mode == LearnMode.OFF) return ToolOutput("Learning is off; not saved. Mention it in your answer if it matters.")
        val m = Memory(
            text = text, kind = kind, scope = scope, target = target, targetLabel = targetLabel,
            hard = args.bool("hard") == true, keywords = args.strList("keywords"),
            status = if (activeNow) MemoryStatus.ACTIVE else MemoryStatus.SUGGESTED,
            fromAi = !explicit, sourceConversationId = rc.run.conversationId,
        )
        Graph.memories.add(m)
        return if (activeNow) {
            rc.learned(m.id)
            ToolOutput("Saved (id ${m.id}). The user sees it as Learned with Undo.", learnedIds = listOf(m.id))
        } else {
            val title = when {
                kind == MemoryKind.RULE && targetLabel != null && scope == MemoryScope.APP -> "Remember for $targetLabel?"
                kind == MemoryKind.RULE -> "Keep this rule?"
                else -> "Remember this?"
            }
            val p = Proposal(
                type = if (kind == MemoryKind.RULE) ProposalType.RULE else ProposalType.MEMORY,
                title = title,
                payloadJson = buildJsonObject { put("memoryId", m.id); put("text", text) }.toString(),
            )
            ToolOutput("Suggested to the user (waits in Suggested until accepted).", proposals = listOf(p))
        }
    }
}

internal class RecallTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec("recall", "Search everything remembered (facts, preferences, rules, trails) beyond what is in the prompt.") {
        string("query", "What to look for.", required = true)
    }
    override fun describe(args: JsonObject) = "Recalling"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val q = MemoryInjector.expand(MemoryInjector.words(args.str("query").orEmpty()))
        val hits = Graph.memories.all.filter { it.enabled && it.status == MemoryStatus.ACTIVE }
            .map { it to MemoryInjector.score(it, q) }.filter { it.second >= 1.0 }
            .sortedByDescending { it.second }.take(12).map { it.first }
        if (hits.isEmpty()) return ToolOutput("Nothing remembered matches.")
        ctx.reportApplied(hits.map { it.id })
        return ToolOutput(hits.joinToString("\n") { "- " + MemoryInjector.fmt(it) })
    }
}

internal class ForgetTool(private val rc: RunCtx) : Tool {
    override val spec = toolSpec("forget", "Delete a memory by id (ids appear in the Memory section and in recall results). Only when the user asks to forget something.") {
        string("id", "Memory id.", required = true)
    }
    override fun riskFor(args: JsonObject) = RiskLevel.SAFE
    override fun describe(args: JsonObject) = "Forgetting that"
    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput {
        val id = args.str("id") ?: return ToolOutput.error("id required")
        val m = Graph.memories.get(id) ?: return ToolOutput.error("No memory with id $id. Use recall to find it.")
        Graph.memories.remove(id)
        return ToolOutput("Forgot: ${m.text}")
    }
}

/** Parses the shared proposal shape used by propose / finish. */
internal fun proposalFrom(o: JsonObject?): Proposal? {
    if (o == null) return null
    val type = runCatching { ProposalType.valueOf(o.str("type")!!.uppercase()) }.getOrNull() ?: return null
    if (type == ProposalType.BUG_REPORT) return null // only report_issue creates these (needs a real report)
    val title = o.str("title") ?: return null
    val payload = o["payload"]?.let { if (it is JsonObject) it.toString() else it.toString().trim('"') } ?: "{}"
    // Validate JSON so acceptance can parse it.
    val valid = runCatching { AppJson.parseToJsonElement(payload) }.isSuccess
    return Proposal(type = type, title = title, payloadJson = if (valid) payload else "{}")
}
