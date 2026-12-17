package io.github.rulermaster1.fitz.agent

import android.content.Context
import android.graphics.BitmapFactory
import io.github.rulermaster1.fitz.agent.tools.Confirmable
import io.github.rulermaster1.fitz.agent.tools.Acting
import io.github.rulermaster1.fitz.agent.tools.FinishTool
import io.github.rulermaster1.fitz.agent.tools.Payloads
import io.github.rulermaster1.fitz.agent.tools.ProposeTool
import io.github.rulermaster1.fitz.agent.tools.ToolRegistry
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.ActionLog
import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.data.ChatMessage
import io.github.rulermaster1.fitz.data.Conversation
import io.github.rulermaster1.fitz.data.ConversationKind
import io.github.rulermaster1.fitz.data.ConversationStatus
import io.github.rulermaster1.fitz.data.JsonFileState
import io.github.rulermaster1.fitz.data.Memory
import io.github.rulermaster1.fitz.data.MemoryKind
import io.github.rulermaster1.fitz.data.MemoryScope
import io.github.rulermaster1.fitz.data.MemoryStatus
import io.github.rulermaster1.fitz.data.NotifyMode
import io.github.rulermaster1.fitz.data.Proposal
import io.github.rulermaster1.fitz.data.ProposalStatus
import io.github.rulermaster1.fitz.data.ProposalType
import io.github.rulermaster1.fitz.data.Role
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.data.RunMode
import io.github.rulermaster1.fitz.data.RunReceipt
import io.github.rulermaster1.fitz.data.SavedPrompt
import io.github.rulermaster1.fitz.data.StepStatus
import io.github.rulermaster1.fitz.data.TaskKind
import io.github.rulermaster1.fitz.data.TaskStep
import io.github.rulermaster1.fitz.data.newId
import io.github.rulermaster1.fitz.data.now
import io.github.rulermaster1.fitz.device.FitzAccessibilityService
import io.github.rulermaster1.fitz.llm.Block
import io.github.rulermaster1.fitz.llm.LlmException
import io.github.rulermaster1.fitz.llm.LlmMessage
import io.github.rulermaster1.fitz.llm.LlmRequest
import io.github.rulermaster1.fitz.llm.LlmResponse
import io.github.rulermaster1.fitz.llm.LlmRole
import io.github.rulermaster1.fitz.llm.LlmRouter
import io.github.rulermaster1.fitz.llm.StopReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * A question from a background (scheduled / worker) run, delivered as a Needs-you notification (DESIGN §3.9)
 * instead of the overlay, so it never hijacks the foreground state.
 */
data class BackgroundPrompt(
    val prompt: UserPrompt,
    val conversationId: String,
    val routineId: String?,
    val title: String,
    /** False while the run waits for the answer; true once it parked (an answer then resumes it in the background). */
    val parked: Boolean = false,
    /** Can't be answered from a notification (PAYMENT, HANDOFF, masked input): the user must open Fitz. */
    val openRequired: Boolean = false,
    val at: Long = System.currentTimeMillis(),
)

/**
 * The agent loop (DESIGN §5). One user-visible run at a time from a fair FIFO queue; background (scheduled)
 * runs pause at their next turn boundary while a user run is active (§11.6).
 */
class AgentEngine(app: Context) {
    private val ctx: Context = app.applicationContext
    private val scope = Graph.scope

    private val _state = MutableStateFlow(AgentUiState())
    val state: StateFlow<AgentUiState> = _state.asStateFlow()

    /** Live state of a background (scheduled) run, if any; mirrored into [state] only while nothing else shows. */
    private val _background = MutableStateFlow<AgentUiState?>(null)
    val backgroundState: StateFlow<AgentUiState?> = _background.asStateFlow()

    /** Open questions from background runs (waiting or parked). Shown as notifications only, never in [state]. */
    private val _bgPrompts = MutableStateFlow<List<BackgroundPrompt>>(emptyList())
    val backgroundPrompts: StateFlow<List<BackgroundPrompt>> = _bgPrompts.asStateFlow()

    private val fgLock = Mutex()
    private val bgLock = Mutex()
    private val waiting = AtomicInteger(0)
    @Volatile private var fgRun: Run? = null
    @Volatile private var bgRun: Run? = null
    private val fgActive = MutableStateFlow(false)
    private val prompts = ConcurrentHashMap<String, CompletableDeferred<String?>>()
    /** The chat that send(conversationId = null) continues; cleared by newChat() / dismissTray(). */
    @Volatile private var currentChatId: String? = null

    /** Counts of approvals per "package|verb" for the third-approval Proposal (§5.2). */
    private val approvals by lazy {
        JsonFileState(File(ctx.filesDir, "agent_approvals.json"), MapSerializer(String.serializer(), Int.serializer()), emptyMap(), scope)
    }

    private enum class Outcome { DONE, STUCK, PARKED, STOPPED, ERROR }

    init {
        // Summoning chat over a phone-mode run must not let the agent's gestures land on the chat panel:
        // pause while chat is open; resume when it leaves. A nudge lifts the pause, and the next screen
        // tool slips the chat away again (ensurePhoneMode).
        scope.launch {
            Graph.overlayVisible.collect { visible ->
                val run = fgRun ?: return@collect
                if (!run.ui.running) return@collect
                if (visible && run.ui.mode == UiMode.PHONE && !run.paused.value) pause(CHAT_OPEN)
                else if (!visible && run.paused.value && run.ui.pausedReason == CHAT_OPEN) resume()
            }
        }
    }

    // =================================================================================== public API

    fun send(
        text: String, conversationId: String? = null, attachScreen: Boolean = true, imagePaths: List<String> = emptyList(),
        source: RunSource = RunSource.OVERLAY, originPackage: String? = null,
    ): String {
        val convId = ensureConversation(conversationId ?: currentChatId, ConversationKind.CHAT, null, "New chat", source, originPackage)
        currentChatId = convId
        Graph.conversations.append(convId, ChatMessage(role = Role.USER, text = text, imagePaths = imagePaths, contextPackage = originPackage, source = source))
        enqueue(RunRequest(text, convId, attachScreen, imagePaths, source, originPackage))
        return convId
    }

    fun runRoutine(routineId: String, source: RunSource = RunSource.ROUTINE, inputs: Map<String, String> = emptyMap()): String {
        val r = Graph.routines.get(routineId) ?: return send("Run the Action $routineId", source = source)
        val convId = ensureConversation(null, ConversationKind.ROUTINE_RUN, r.id, r.name, source, null)
        Graph.conversations.append(convId, ChatMessage(role = Role.USER, text = "${r.emoji} ${r.name}", source = source))
        enqueue(RunRequest("Run the Action “${r.name}” now.", convId, attachScreen = false, source = source, routineId = r.id, inputs = inputs))
        return convId
    }

    suspend fun runRoutineInBackground(routineId: String, source: RunSource = RunSource.SCHEDULE): Boolean {
        val r = Graph.routines.get(routineId) ?: return false
        return bgLock.withLock {
            // A user run owns the phone: wait for it before starting (it pre-empts at turn boundaries afterwards).
            fgActive.first { !it }
            val convId = ensureConversation(null, ConversationKind.ROUTINE_RUN, r.id, r.name, source, null)
            Graph.conversations.append(convId, ChatMessage(role = Role.USER, text = "${r.emoji} ${r.name}", source = source))
            val req = RunRequest("Run the Action “${r.name}” now.", convId, attachScreen = false, source = source, routineId = r.id, background = true)
            execute(req) == Outcome.DONE
        }
    }

    fun answer(promptId: String, response: String?) {
        val d = prompts.remove(promptId)
        if (d != null) { d.complete(response); return }
        // A background run's parked prompt answered from its notification: resume it in the background lane.
        _bgPrompts.value.firstOrNull { it.prompt.id == promptId && it.parked }?.let { bp ->
            removeBgPrompt(promptId)
            if (response != null && !bp.openRequired) {
                val ok = bp.prompt.kind == PromptKind.CONFIRM && (response == "yes" || response == "always")
                resumeParked(bp.conversationId, response, background = true, approved = if (ok) bp.prompt.message else null)
            }
            return
        }
        // A parked prompt answered later (tray or notification) resumes the run.
        val s = _state.value
        if (s.prompt?.id == promptId && !s.running && s.conversationId != null && response != null) {
            resumeParked(s.conversationId, response)
        }
    }

    fun nudge(text: String) {
        val run = fgRun ?: bgRun
        if (run == null || !run.ui.running) {
            send(text)
            return
        }
        run.nudges.add(text)
        Graph.conversations.append(run.conversationId, ChatMessage(role = Role.USER, text = text, nudge = true, source = run.req.source))
        mutate(run) { it.copy(pendingNudges = run.nudges.size) }
        // A nudge also lifts a pause: the user is engaging.
        if (run.paused.value) resume()
    }

    fun pause(reason: String? = null) {
        val run = fgRun ?: bgRun ?: return
        run.paused.value = true
        mutate(run) { it.copy(paused = true, pausedReason = reason, phase = AgentPhase.PAUSED) }
    }

    fun resume() {
        val run = fgRun ?: bgRun ?: return
        run.paused.value = false
        mutate(run) { it.copy(paused = false, pausedReason = null, phase = if (it.phase == AgentPhase.PAUSED) AgentPhase.THINKING else it.phase) }
    }

    fun stop() {
        val run = fgRun ?: bgRun ?: return
        run.stopped = true
        run.paused.value = false
        prompts.values.forEach { it.complete(null) }
        prompts.clear()
        run.job?.cancel(CancellationException("Stopped by user"))
    }

    fun resumeParked(conversationId: String) = resumeParked(conversationId, null)

    private fun resumeParked(conversationId: String, answer: String?, background: Boolean = false, approved: String? = null) {
        val conv = Graph.conversations.get(conversationId) ?: return
        _bgPrompts.update { l -> l.filterNot { it.conversationId == conversationId } }
        val meta = conv.meta
        val parked = conv.messages.lastOrNull { it.role == Role.ASSISTANT }?.prompt
        val text = buildString {
            append("Continue the unfinished task from where it stopped")
            meta.resumeTaskIndex?.let { append(" (task ${it + 1})") }
            append(". Re-check the current state first; do not repeat steps that already happened.")
            if (parked != null) append(" Earlier you asked: “${parked.message}”.")
            if (answer != null) append(" The user's answer: $answer")
        }
        val shown = when {
            approved != null -> "Approved: ${parked?.message ?: answer}"
            answer == "no" -> "Declined: ${parked?.message ?: answer}"
            parked?.checkpoint != null -> checkpointSummary(parked.checkpoint, answer)
            else -> answer
        }
        if (answer != null) Graph.conversations.append(conversationId, ChatMessage(role = Role.USER, text = shown ?: answer, source = RunSource.RESUME))
        // A clarification answered later still teaches (e.g. which contact is "my wife").
        if (answer != null && parked != null && approved == null && (parked.kind == PromptKind.INPUT.name || parked.kind == PromptKind.CHECKPOINT.name)) {
            val task = conv.messages.lastOrNull { it.role == Role.USER && it.source != RunSource.RESUME }?.text.orEmpty()
            ClarifyLearner.learn(null, conversationId, questionText(parked.message, parked.options, parked.checkpoint), shown ?: answer, task, meta.originPackage)
        }
        Graph.conversations.updateMeta(conversationId) { it.copy(status = ConversationStatus.IDLE, unread = false) }
        val req = RunRequest(
            text, conversationId, attachScreen = false, source = RunSource.RESUME, routineId = meta.routineId, resume = true,
            background = background, approved = approved,
        )
        if (!background) { enqueue(req); return }
        // Background lane: like runRoutineInBackground, yields to user runs.
        scope.launch { bgLock.withLock { fgActive.first { !it }; execute(req) } }
    }

    /** "Continue · Colour: Red · Qty: 2" for a checkpoint answer (raw JSON or typed text). */
    private fun checkpointSummary(cp: io.github.rulermaster1.fitz.data.Checkpoint, raw: String?): String? {
        val p = CheckpointAnswer.parse(raw) ?: return raw
        val parts = ArrayList<String>()
        p.action?.takeIf { it != CheckpointAnswer.REPLY }?.let { parts += it }
        CheckpointAnswer.displayAnswers(cp, p.answers).forEach { (k, v) -> parts += "${cp.questions.firstOrNull { it.id == k }?.label ?: k}: $v" }
        p.note?.let { parts += it }
        return parts.joinToString(" · ").ifBlank { raw }
    }

    private fun questionText(message: String, options: List<String>, cp: io.github.rulermaster1.fitz.data.Checkpoint?): String = buildString {
        append(message)
        if (cp != null) cp.questions.forEach { q -> append(" | ").append(q.label); if (q.options.isNotEmpty()) append(" (").append(q.options.take(8).joinToString { it.label }).append(')') }
        else if (options.isNotEmpty()) append(" (options: ").append(options.take(8).joinToString()).append(')')
    }

    /** A Learned chip for [run], also after it ended (background extraction finishing late). */
    internal fun learnedLate(run: Run, id: String) {
        val direct: Boolean
        val patchNow: Boolean
        synchronized(run.learnLock) {
            direct = !run.finishedSnapshot
            if (direct) run.learnedIds += id
            else if (!run.messagePersisted) run.lateLearned += id
            patchNow = run.finishedSnapshot && run.messagePersisted
        }
        if (direct) mutate(run) { it.copy(learnedIds = run.learnedIds.toList()) }
        if (patchNow) learnedInConversation(run.conversationId, run.messageId, id)
    }

    /** Adds a Learned chip to a stored message ([messageId] null = the latest assistant message) and the live state. */
    internal fun learnedInConversation(conversationId: String, messageId: String?, id: String) {
        val conv = Graph.conversations.get(conversationId) ?: return
        val msg = (if (messageId != null) conv.messages.firstOrNull { it.id == messageId } else conv.messages.lastOrNull { it.role == Role.ASSISTANT }) ?: return
        if (id !in msg.learnedIds) Graph.conversations.replace(conversationId, msg.copy(learnedIds = msg.learnedIds + id))
        val s = _state.value
        if (s.messageId == msg.id && id !in s.learnedIds) _state.value = s.copy(learnedIds = s.learnedIds + id)
    }

    private fun removeBgPrompt(promptId: String) = _bgPrompts.update { l -> l.filterNot { it.prompt.id == promptId } }

    private fun bgTitle(run: Run): String =
        run.routine?.let { "${it.emoji} ${it.name}".trim() }
            ?: Graph.conversations.meta(run.conversationId)?.title?.takeIf { it.isNotBlank() && it != "New chat" } ?: "Fitz"

    private fun needsOpen(p: UserPrompt): Boolean =
        p.risk == RiskLevel.PAYMENT || p.kind == PromptKind.HANDOFF || (p.kind == PromptKind.INPUT && p.secret)

    fun dismissTray() {
        currentChatId = null
        val s = _state.value
        if (s.running) {
            if (s.tray != null && s.prompt == null) _state.value = s.copy(tray = null)
            return
        }
        _state.value = AgentUiState(maxSteps = Graph.settings.value.maxSteps, queued = waiting.get())
    }

    fun newChat() {
        currentChatId = null
        if (_state.value.running) return
        _state.value = AgentUiState(maxSteps = Graph.settings.value.maxSteps, queued = waiting.get())
    }

    fun acceptProposal(conversationId: String, messageId: String, proposalId: String) {
        val (msg, p) = findProposal(conversationId, messageId, proposalId) ?: return
        if (p.status != ProposalStatus.PENDING) return
        val resultId = runCatching { applyProposal(conversationId, p) }.getOrNull()
        setProposalStatus(conversationId, msg, p.copy(status = ProposalStatus.ACCEPTED, resultId = resultId))
    }

    fun dismissProposal(conversationId: String, messageId: String, proposalId: String) {
        val (msg, p) = findProposal(conversationId, messageId, proposalId) ?: return
        if (p.type == ProposalType.MEMORY || p.type == ProposalType.RULE) {
            Payloads.parse(p.payloadJson).str("memoryId")?.let { id ->
                Graph.memories.get(id)?.takeIf { it.status == MemoryStatus.SUGGESTED }?.let { Graph.memories.remove(id) }
            }
        }
        if (p.type == ProposalType.BUG_REPORT) {
            Payloads.parse(p.payloadJson).str("reportId")?.let { id ->
                Graph.reports.get(id)?.takeIf { it.status == io.github.rulermaster1.fitz.reports.ReportStatus.DRAFT }
                    ?.let { Graph.reports.setStatus(id, io.github.rulermaster1.fitz.reports.ReportStatus.DISMISSED) }
            }
        }
        setProposalStatus(conversationId, msg, p.copy(status = ProposalStatus.DISMISSED))
    }

    fun undoLearned(memoryId: String) {
        Graph.memories.remove(memoryId)
        _state.value.let { s -> if (memoryId in s.learnedIds) _state.value = s.copy(learnedIds = s.learnedIds - memoryId) }
        val convId = _state.value.conversationId ?: return
        val conv = Graph.conversations.get(convId) ?: return
        conv.messages.filter { memoryId in it.learnedIds }.forEach { m ->
            Graph.conversations.replace(convId, m.copy(learnedIds = m.learnedIds - memoryId))
        }
    }

    suspend fun draftActionFrom(conversationId: String): Routine {
        val conv = Graph.conversations.get(conversationId)
        val meta = conv?.meta
        val transcript = conv?.messages?.takeLast(30)?.joinToString("\n") { m ->
            val who = if (m.role == Role.USER) "User" else "Fitz"
            val steps = if (m.actions.isNotEmpty()) " [steps: " + m.actions.take(25).joinToString("; ") { it.summary } + "]" else ""
            "$who: ${m.text.take(1200)}$steps"
        }.orEmpty()
        val fallback = Routine(
            name = meta?.title?.takeIf { it != "New chat" } ?: "New Action",
            instructions = conv?.messages?.firstOrNull { it.role == Role.USER }?.text ?: "",
            appletIds = meta?.appletIds.orEmpty(), createdByAi = true, sourceConversationId = conversationId,
        )
        val sys = "You turn a finished chat into a reusable saved task (an \"Action\") for a phone agent. Reply with JSON only."
        val prompt = """
From this conversation, write an Action that repeats what the user wanted, as JSON:
{"name": "≤4 words", "emoji": "one emoji", "description": "one line",
 "instructions": "self-contained step-by-step instructions for the agent; use {key} tokens for things that vary",
 "inputs": [{"key": "tickers", "label": "Tickers", "default": "AAPL, MSFT"}],
 "mode": "BACKGROUND if it needs no app screens (web/data/code only) else SCREEN",
 "schedule": {"type": "NONE|DAILY|WEEKLY|INTERVAL", "hour": 8, "minute": 0, "daysOfWeek": [1,2,3,4,5]} (only if the user mentioned timing, else type NONE),
 "notifyMode": "ALWAYS|ON_CHANGE"}
Conversation:
$transcript
""".trimIndent()
        val raw = runCatching { Graph.llm.quick(prompt, sys, background = true, maxTokens = 1500, json = true) }.getOrNull() ?: return fallback
        val obj = runCatching { AppJson.parseToJsonElement(extractJson(raw)).jsonObject }.getOrNull() ?: return fallback
        val r = Payloads.routine(obj, conversationId) ?: return fallback
        return r.copy(appletIds = (r.appletIds + meta?.appletIds.orEmpty()).distinct())
    }

    suspend fun improveInstructions(instructions: String): String {
        val sys = "You edit instructions for a phone AI agent. Reply with the improved instructions only, no preamble."
        val prompt = """
Rewrite these saved-task instructions so an agent can follow them reliably: clear numbered steps, explicit success criteria, what to report at the end, and the cheapest path (web/API before operating apps). Keep every {token} exactly. Keep the user's intent and language; do not invent requirements.

$instructions
""".trimIndent()
        return runCatching { Graph.llm.quick(prompt, sys, background = false, maxTokens = 2000).trim() }.getOrDefault(instructions).ifBlank { instructions }
    }

    suspend fun titleFor(conversationId: String) {
        val conv = Graph.conversations.get(conversationId) ?: return
        val first = conv.messages.firstOrNull { it.role == Role.USER }?.text ?: return
        val reply = conv.messages.firstOrNull { it.role == Role.ASSISTANT && it.text.isNotBlank() }?.text.orEmpty()
        val prompt = "Write a title of at most 5 words for this chat. Sentence case, no quotes, no final punctuation.\n\nUser: ${first.take(600)}\nAssistant: ${reply.take(600)}"
        val t = runCatching { Graph.llm.quick(prompt, "", background = true, maxTokens = 40) }.getOrNull()
            ?.lines()?.firstOrNull { it.isNotBlank() }?.trim()?.trim('"', '\'', '.', '*', '#', ' ')?.take(60)
        if (!t.isNullOrBlank()) Graph.conversations.rename(conversationId, t)
    }

    // =================================================================================== queue

    private fun ensureConversation(
        id: String?, kind: ConversationKind, routineId: String?, title: String, source: RunSource, origin: String?,
    ): String {
        if (id != null && Graph.conversations.meta(id) != null) return id
        val m = Graph.conversations.create(title = title, kind = kind, routineId = routineId)
        val label = origin?.let { FitzAccessibilityService.instance?.appLabel(it) }
        Graph.conversations.updateMeta(m.id) { it.copy(source = source, originPackage = origin, originLabel = label) }
        return m.id
    }

    private fun enqueue(req: RunRequest) {
        waiting.incrementAndGet()
        publishQueued()
        scope.launch {
            var started = false
            try {
                fgLock.withLock {
                    waiting.decrementAndGet()
                    started = true
                    publishQueued()
                    execute(req)
                }
            } finally {
                if (!started) { waiting.decrementAndGet(); publishQueued() }
            }
        }
    }

    private fun publishQueued() {
        val q = waiting.get()
        val s = _state.value
        if (s.queued != q) _state.value = s.copy(queued = q)
    }

    // =================================================================================== state helpers

    internal fun mutate(run: Run, fn: (AgentUiState) -> AgentUiState) {
        synchronized(run) { run.ui = fn(run.ui) }
        publish(run)
    }

    private fun publish(run: Run) {
        val ui = run.ui
        if (run === fgRun) {
            _state.value = ui.copy(queued = waiting.get())
        } else if (run === bgRun) {
            _background.value = ui
            val cur = _state.value
            if (fgRun == null && (cur.runId == ui.runId || cur.phase == AgentPhase.IDLE)) _state.value = mirror(ui)
        }
    }

    /** A background run as shown in [state]: never its prompt (that goes to a notification), never "your turn" haptics/trays. */
    private fun mirror(ui: AgentUiState): AgentUiState = when {
        ui.phase == AgentPhase.WAITING_USER -> ui.copy(phase = AgentPhase.ACTING, prompt = null, tray = null, currentAction = "Waiting for your reply")
        else -> ui.copy(prompt = null, tray = null)
    }

    internal suspend fun onMain(block: suspend () -> Unit) = withContext(Dispatchers.Main.immediate) { runCatching { block() } }
    internal fun post(block: () -> Unit) { scope.launch(Dispatchers.Main) { runCatching { block() } } }

    internal fun screenAvailable(): Boolean {
        val s = FitzAccessibilityService.instance ?: return false
        return Graph.overlay != null && s.isScreenInteractive
    }

    internal fun screenUnavailableReason(run: Run): String {
        val why = when {
            run.background -> "This is a background run, so the screen is not available."
            run.noScreen -> "This Action runs tools-only (no screen)."
            FitzAccessibilityService.instance == null -> "The accessibility service is off, so Fitz can't use the screen."
            Graph.overlay == null -> "Fitz's overlay isn't running, so the screen can't be used."
            FitzAccessibilityService.instance?.isScreenInteractive != true -> "The phone is locked or the screen is off."
            else -> "The screen is unavailable."
        }
        return "$why Use non-screen tools, or finish and tell the user what is needed."
    }

    internal fun visionEnabled(run: Run) = run.vision

    internal fun noteApp(run: Run, pkg: String, label: String?) {
        if (pkg == "com.android.systemui") return
        run.appsTouched += pkg
        if (run.ui.focusPackage != pkg) mutate(run) { it.copy(focusPackage = pkg, focusLabel = label ?: pkg) }
    }

    internal suspend fun waitWhilePaused(run: Run) {
        if (!run.paused.value) return
        mutate(run) { it.copy(phase = AgentPhase.PAUSED, paused = true) }
        run.paused.first { !it }
        mutate(run) { it.copy(phase = AgentPhase.ACTING, paused = false, pausedReason = null) }
    }

    /** §11.2: no gestures while an Fitz window holds IME focus. */
    internal suspend fun waitForImeRelease(run: Run) {
        val host = Graph.overlay ?: return
        if (!host.imeFocused.value) return
        mutate(run) { it.copy(phase = AgentPhase.PAUSED, pausedReason = "typing") }
        host.imeFocused.first { !it }
        mutate(run) { it.copy(phase = AgentPhase.ACTING, pausedReason = null) }
    }

    internal suspend fun ask(run: Run, prompt: UserPrompt): String? {
        if (run.stopped) return null
        if (run.background) return askInBackground(run, prompt)
        val d = CompletableDeferred<String?>()
        prompts[prompt.id] = d
        val wasPhone = run.ui.mode == UiMode.PHONE || run.ui.mode == UiMode.TRAY
        mutate(run) { it.copy(phase = AgentPhase.WAITING_USER, prompt = prompt, currentAction = null) }
        if (wasPhone) {
            Graph.overlay?.let { host -> onMain { host.enterTrayMode(TrayKind.YOUR_TURN) } }
            mutate(run) { it.copy(mode = UiMode.TRAY, tray = TrayKind.YOUR_TURN) }
        }
        persistProgress(run, saved(prompt))
        val result = withTimeoutOrNull(prompt.timeoutSec.coerceAtLeast(5) * 1000L) { d.await() }
        prompts.remove(prompt.id)
        if (result == null && !d.isCompleted) throw ParkedException(prompt)
        mutate(run) { it.copy(phase = AgentPhase.THINKING, prompt = null, tray = if (it.tray == TrayKind.YOUR_TURN) null else it.tray) }
        persistProgress(run, null)
        return d.getCompleted().also { learnFromAnswer(run, prompt, it) }
    }

    /** Clarifications (free-text inputs and checkpoints) feed the background fact extractor. */
    private fun learnFromAnswer(run: Run, prompt: UserPrompt, answer: String?) {
        if (answer == null || prompt.secret) return
        if (prompt.kind != PromptKind.INPUT && prompt.kind != PromptKind.CHECKPOINT) return
        val shown = prompt.checkpoint?.let { checkpointSummary(it, answer) } ?: answer
        val pkg = run.screen?.packageName ?: run.lastForeground ?: run.req.originPackage
        ClarifyLearner.learn(run, run.conversationId, questionText(prompt.message, prompt.options, prompt.checkpoint), shown, run.userText, pkg)
    }

    /**
     * Background runs ask through a Needs-you notification (AgentNotifier) and wait up to max(timeoutSec, 15 min);
     * unanswered → park (NEEDS_USER, resumable). PAYMENT, HANDOFF and masked input are never asked from the
     * background: the run parks at once and the notification asks the user to open Fitz.
     */
    private suspend fun askInBackground(run: Run, prompt: UserPrompt): String? {
        if (needsOpen(prompt)) throw ParkedException(prompt)
        val d = CompletableDeferred<String?>()
        prompts[prompt.id] = d
        _bgPrompts.update { l -> l.filterNot { it.prompt.id == prompt.id } + BackgroundPrompt(prompt, run.conversationId, run.routine?.id, bgTitle(run)) }
        mutate(run) { it.copy(phase = AgentPhase.WAITING_USER, prompt = prompt, currentAction = null) }
        persistProgress(run, saved(prompt))
        val result = try {
            withTimeoutOrNull(maxOf(prompt.timeoutSec, BG_PROMPT_TIMEOUT_SEC) * 1000L) { d.await() }
        } finally {
            prompts.remove(prompt.id)
            removeBgPrompt(prompt.id)
        }
        if (result == null && !d.isCompleted) throw ParkedException(prompt)
        mutate(run) { it.copy(phase = AgentPhase.THINKING, prompt = null) }
        persistProgress(run, null)
        return d.getCompleted().also { learnFromAnswer(run, prompt, it) }
    }

    private fun saved(p: UserPrompt) = SavedPrompt(p.kind.name, p.message, p.preview, p.options, p.checkpoint)

    /** A checkpoint was answered (or closed): keep it with the run's message. */
    internal fun recordCheckpoint(run: Run, rec: io.github.rulermaster1.fitz.data.CheckpointRecord) {
        run.checkpoints += rec
        persistProgress(run)
    }

    internal fun setPlan(run: Run, tasks: List<TaskStep>) {
        val old = run.ui.tasks
        val merged = tasks.map { t -> old.firstOrNull { it.title.equals(t.title, true) }?.copy(kind = t.kind) ?: t }
        mutate(run) { it.copy(tasks = merged) }
        persistProgress(run)
    }

    internal fun updateTask(run: Run, index: Int, status: StepStatus, detail: String?) {
        val tasks = run.ui.tasks
        if (index !in tasks.indices) return
        val fg = if (tasks[index].kind == TaskKind.SCREEN) run.ui.focusPackage else null
        val updated = tasks.mapIndexed { i, t ->
            when {
                i == index -> t.copy(
                    status = status, detail = detail ?: t.detail,
                    appPackage = t.appPackage ?: fg,
                    startedAt = t.startedAt ?: if (status == StepStatus.RUNNING) now() else null,
                    endedAt = if (status == StepStatus.DONE || status == StepStatus.FAILED || status == StepStatus.SKIPPED) now() else null,
                )
                // Only one running task at a time.
                status == StepStatus.RUNNING && t.status == StepStatus.RUNNING -> t.copy(status = StepStatus.DONE, endedAt = now())
                else -> t
            }
        }
        mutate(run) { it.copy(tasks = updated) }
        persistProgress(run)
        if (status == StepStatus.FAILED) {
            val n = (run.failedAttempts[index] ?: 0) + 1
            run.failedAttempts[index] = n
            if (run.screenUsed) run.pendingHitch = "A task step just failed — here is a screenshot; check the real state before trying a different approach."
            if (n >= 2) throw StuckException("Couldn't ${tasks[index].title.replaceFirstChar { it.lowercase() }}${detail?.let { ": $it" } ?: ""}")
        }
    }

    internal fun addProposal(run: Run, p: Proposal) {
        // At most one AI proposal per result (§5.4). A drafted bug report outranks other suggestions.
        if (p.type == ProposalType.BUG_REPORT && run.proposals.none { it.type == ProposalType.BUG_REPORT }) run.proposals.clear()
        if (run.proposals.isNotEmpty()) return
        run.proposals += p
        mutate(run) { it.copy(proposals = run.proposals.toList()) }
    }

    private fun currentTaskIndex(run: Run): Int {
        val t = run.ui.tasks
        val i = t.indexOfFirst { it.status == StepStatus.RUNNING }
        return if (i >= 0) i else t.indexOfFirst { it.status == StepStatus.PENDING }.let { if (it >= 0) it else t.size }
    }

    /** Writes the in-progress assistant message (plan, steps, pending prompt) so History shows live state. */
    private fun persistProgress(run: Run, prompt: SavedPrompt? = null) {
        if (run.background && run.ui.tasks.isEmpty() && run.checkpoints.isEmpty()) return
        val cur = Graph.conversations.get(run.conversationId)?.messages?.firstOrNull { it.id == run.messageId } ?: return
        Graph.conversations.replace(run.conversationId, cur.copy(steps = run.ui.tasks, actions = run.actions.toList(), prompt = prompt, checkpoints = run.checkpoints.toList()))
    }

    // =================================================================================== run

    private suspend fun execute(req: RunRequest): Outcome {
        val convId = req.conversationId ?: return Outcome.ERROR
        val routine = req.routineId?.let { Graph.routines.get(it) }
        val workspace = File(ctx.filesDir, "workspace/$convId").apply { mkdirs() }
        File(ctx.filesDir, "workspace/keep").mkdirs()
        val run = Run(newId(), req, convId, newId(), routine, workspace)
        run.job = currentCoroutineContext().job
        run.noScreen = req.background || routine?.mode == RunMode.BACKGROUND
        val settings = Graph.settings.value
        if (req.background) bgRun = run else { fgRun = run; fgActive.value = true }

        val meta = Graph.conversations.meta(convId)
        val target = targetFor(run, meta)
        run.modelName = target.model
        run.modelVision = runCatching { Graph.llm.supportsVision(target.provider, target.model) }.getOrDefault(false)
        run.vision = settings.vision && run.modelVision

        run.ui = AgentUiState(
            runId = run.id, phase = AgentPhase.THINKING,
            mode = if (req.background) UiMode.BACKGROUND else UiMode.CHAT,
            source = req.source, conversationId = convId, messageId = run.messageId, startedAt = run.startedAt,
            maxSteps = settings.maxSteps, routineId = routine?.id,
        )
        publish(run)
        Graph.conversations.append(convId, ChatMessage(id = run.messageId, role = Role.ASSISTANT, text = "", model = target.model, source = req.source))
        Graph.conversations.updateMeta(convId) { it.copy(status = ConversationStatus.RUNNING, resumeHint = null) }

        val touchJob: Job? = if (!req.background) Graph.overlay?.let { host ->
            scope.launch { host.userTouched.collect { if (Graph.settings.value.pauseOnTouch && run.ui.mode == UiMode.PHONE && !run.paused.value) pause("touch") } }
        } else null

        var outcome = Outcome.DONE
        var text: String? = null
        var parked: UserPrompt? = null
        try {
            loop(run, target)
        } catch (e: ParkedException) {
            outcome = Outcome.PARKED; parked = e.prompt
        } catch (e: HandsOffException) {
            outcome = Outcome.STUCK; text = "${e.label} is hands-off, so Fitz stopped without reading it."
        } catch (e: StuckException) {
            outcome = Outcome.STUCK; text = e.message
        } catch (e: CancellationException) {
            outcome = Outcome.STOPPED
        } catch (e: LlmException) {
            outcome = Outcome.ERROR; text = (e.message ?: "The model call failed") + ". Retry?"
        } catch (e: Exception) {
            outcome = Outcome.ERROR; text = "Something broke: ${e.message ?: e.javaClass.simpleName}. Retry?"
        } finally {
            touchJob?.cancel()
            withContext(NonCancellable) { finishRun(run, outcome, text, parked) }
        }
        return outcome
    }

    private fun targetFor(run: Run, meta: io.github.rulermaster1.fitz.data.ConversationMeta?): LlmRouter.Target {
        val base = if (run.background) Graph.llm.backgroundTarget() else Graph.llm.mainTarget(meta)
        val r = run.routine ?: return base
        if (r.provider == null && r.model == null && r.thinking == null) return base
        val provider = r.provider ?: base.provider
        val model = r.model ?: if (r.provider != null && r.provider != base.provider) (Graph.settings.value.configFor(provider).model ?: provider.defaultModel) else base.model
        return LlmRouter.Target(provider, model, r.thinking ?: base.thinking)
    }

    private suspend fun loop(run: Run, target: LlmRouter.Target) {
        val req = run.req
        val rc = RunCtx(this, run)
        val settings = Graph.settings.value
        val allTools = ToolRegistry.forRun(rc)
        val tools = allTools.filter { !(run.noScreen && it.needsScreen) && !(req.background && !it.backgroundSafe) }
        val toolMap = tools.associateBy { it.spec.name }

        // Inputs for the Action (ask each run when needed).
        var routineText: String? = null
        run.routine?.let { r ->
            val values = HashMap<String, String>()
            for (inp in r.inputs) {
                var v = req.inputs[inp.key]
                if (v == null && inp.askEachRun && !req.background) {
                    v = ask(run, UserPrompt(newId(), PromptKind.INPUT, inp.label.ifBlank { inp.key }, options = inp.options))
                }
                values[inp.key] = v ?: inp.default
            }
            routineText = Prompts.substitute(r.instructions, values)
        }

        // Foreground app at the start.
        val service = FitzAccessibilityService.instance
        val fg = req.originPackage ?: service?.foregroundPackage?.value
        run.lastForeground = fg

        // Memories.
        val memories = MemoryInjector.select(fg, run.routine?.id, req.text + " " + (routineText ?: ""))
        run.appliedIds += memories.map { it.id }
        run.ruleIds += memories.filter { it.kind == MemoryKind.RULE }.map { it.id }
        if (memories.isNotEmpty()) mutate(run) { it.copy(appliedMemoryIds = run.appliedIds.toList()) }

        val meta = Graph.conversations.meta(run.conversationId)
        // AppMap: what is known about the app in front and apps the request names.
        val mapNote = if (settings.trailsEnabled && !req.background) {
            val q = req.text + " " + (routineText ?: "")
            (listOfNotNull(fg) + AppMap.mentioned(q)).distinct().mapNotNull { p -> AppMap.note(p, q)?.also { run.mapNoted += p } }.take(2).joinToString("\n").take(1000).ifBlank { null }
        } else null
        // The user answered a question Fitz ended its last turn with: learn from the reply.
        if (!req.resume && run.routine == null) {
            val prevMsgs = Graph.conversations.get(run.conversationId)?.messages.orEmpty().filter { it.id != run.messageId }
            val lastUser = prevMsgs.lastOrNull()?.takeIf { it.role == Role.USER }
            val asked = prevMsgs.dropLast(1).lastOrNull()?.takeIf { it.role == Role.ASSISTANT }?.text?.trim()
            if (lastUser != null && asked != null && asked.takeLast(240).contains('?')) {
                val task = prevMsgs.dropLast(2).lastOrNull { it.role == Role.USER }?.text.orEmpty()
                ClarifyLearner.learn(run, run.conversationId, asked.takeLast(400), req.text, task, run.lastForeground)
            }
        }
        val system = Prompts.system(
            Prompts.Input(
                ctx = ctx, foregroundPackage = fg, foregroundLabel = fg?.let { service?.appLabel(it) },
                memories = memories, routine = run.routine, routineInstructions = routineText, background = req.background,
                screenAvailable = rc.screenAvailable && !run.noScreen, visionEnabled = run.vision,
                conversationAppletId = meta?.appletId, conversationId = run.conversationId,
                appletEdit = meta?.kind == ConversationKind.APPLET_EDIT && meta.appletId != null,
                appMapNote = mapNote,
            ),
        )

        // Conversation so far + this turn.
        val conv = ArrayList<LlmMessage>()
        Graph.conversations.get(run.conversationId)?.let { conv += history(it, run) }
        conv += currentTurn(run, rc, fg)
        mergeRoles(conv)

        // maxSteps 0 = no limit (issue #1): loop protection (repeated failures → Stuck) and a high safety cap remain.
        val unlimited = settings.maxSteps <= 0
        val budgetUnit = if (unlimited) 0 else settings.maxSteps.coerceAtLeast(10)
        var maxSteps = if (unlimited) SAFETY_CAP else budgetUnit
        var askedBudget = false
        var wrapUp = false
        var finalCall = false
        var turns = 0
        val client = Graph.llm.client(target.provider)

        while (true) {
            turnBoundary(run, rc, conv)
            if (++turns > maxSteps + 15) throw StuckException("Ran too many turns without finishing")
            val steps = run.actions.size
            // Step budget (§3.4: at 80 % ask "Keep going?").
            if (!unlimited && !askedBudget && steps >= (maxSteps * 0.8).toInt()) {
                askedBudget = true
                val keep = if (req.background) null else ask(
                    run, UserPrompt(newId(), PromptKind.CONFIRM, "Keep going?", preview = "$steps of $maxSteps steps used", confirmLabel = "Keep going", declineLabel = "Wrap up", risk = RiskLevel.SAFE, timeoutSec = 60),
                )
                if (keep == "yes" || keep == "always") {
                    // Each yes adds a full budget and asks again next time it runs low.
                    maxSteps += budgetUnit
                    askedBudget = false
                    mutate(run) { it.copy(maxSteps = maxSteps) }
                } else {
                    wrapUp = true
                    appendToLastUser(conv, "[System] The step budget is nearly used. Finish now with what you have: call finish with a short summary of what was done and what is left.")
                }
            }
            if (steps >= maxSteps && !finalCall) {
                finalCall = true
                appendToLastUser(conv, "[System] Step limit reached. Call finish now.")
            } else if (finalCall && steps >= maxSteps) {
                if (run.finalAnswer == null) run.finalAnswer = run.lastText ?: "Stopped at the step limit ($maxSteps steps)."
                return
            }

            val specs = if (finalCall || (wrapUp && steps >= maxSteps)) tools.filter { it.spec.name == "finish" }.map { it.spec } else tools.map { it.spec }
            mutate(run) { it.copy(phase = AgentPhase.THINKING, streamingText = "", thinkingText = "") }
            val resp = callModel(run, client, LlmRequest(target.model, system, conv.toList(), specs, target.thinking))
            run.tokensIn += resp.usage.inputTokens
            run.tokensOut += resp.usage.outputTokens
            resp.blocks.filterIsInstance<Block.Thinking>().forEach { if (it.text.isNotBlank()) run.thinking.append(it.text).append('\n') }
            val blocks = resp.blocks.ifEmpty { listOf(Block.Text("(no output)")) }
            conv += LlmMessage(LlmRole.ASSISTANT, blocks)
            resp.text.takeIf { it.isNotBlank() }?.let { run.lastText = it }

            val uses = resp.toolUses
            if (uses.isEmpty()) {
                var t = resp.text.trim()
                if (resp.stopReason == StopReason.MAX_TOKENS) t += "\n\n(Answer cut off at the length limit.)"
                if (resp.stopReason == StopReason.REFUSAL && t.isBlank()) t = "The model declined this request."
                run.finalAnswer = run.finalAnswer ?: t.ifBlank { "Done." }
                return
            }

            val results = executeCalls(run, rc, toolMap, uses)
            conv += LlmMessage(LlmRole.USER, results.map { it.first })
            collapseObservations(conv)
            mutate(run) { it.copy(stepCount = run.actions.size) }
            if (results.any { it.second?.endRun == true } || run.stopped) return
        }
    }

    private suspend fun callModel(run: Run, client: io.github.rulermaster1.fitz.llm.LlmClient, req: LlmRequest): LlmResponse = coroutineScope {
        val text = StringBuilder()
        val think = StringBuilder()
        val dirty = java.util.concurrent.atomic.AtomicBoolean(false)
        val ticker = launch {
            while (isActive) {
                delay(50)
                if (dirty.getAndSet(false)) {
                    val t = synchronized(text) { text.toString() }
                    val th = synchronized(think) { think.toString() }
                    mutate(run) { it.copy(streamingText = t, thinkingText = th.takeLast(4000)) }
                }
            }
        }
        try {
            client.complete(
                req,
                onText = { d -> synchronized(text) { text.append(d) }; dirty.set(true) },
                onThinking = { d -> synchronized(think) { think.append(d) }; dirty.set(true) },
            )
        } finally {
            ticker.cancel()
        }
    }

    private suspend fun turnBoundary(run: Run, rc: RunCtx, conv: MutableList<LlmMessage>) {
        waitWhilePaused(run)
        if (run.background && fgActive.value) {
            mutate(run) { it.copy(phase = AgentPhase.PAUSED, pausedReason = "Waiting for your run") }
            fgActive.first { !it }
            mutate(run) { it.copy(phase = AgentPhase.THINKING, pausedReason = null) }
        }
        val notes = rc.takeNudges()
        notes.forEach { appendToLastUser(conv, "[User note — added while you work; it takes priority] $it") }
        if (notes.isNotEmpty()) mutate(run) { it.copy(pendingNudges = 0) }
        // Foreground changed: re-inject that app's rules and Trails.
        val fg = FitzAccessibilityService.instance?.foregroundPackage?.value
        if (fg != null && fg != run.lastForeground && !run.background) {
            run.lastForeground = fg
            val label = FitzAccessibilityService.instance?.appLabel(fg) ?: fg
            MemoryInjector.appNote(fg, label, run.appliedIds)?.let { (note, ids) ->
                appendToLastUser(conv, note)
                rc.reportApplied(ids)
                run.ruleIds += ids.filter { Graph.memories.get(it)?.kind == MemoryKind.RULE }
            }
            if (fg !in run.mapNoted && run.mapNoted.add(fg)) AppMap.note(fg, run.userText)?.let { appendToLastUser(conv, it) }
        }
    }

    // =================================================================================== tool calls

    private sealed interface Gate {
        data class Allow(val args: JsonObject, val risk: RiskLevel, val pkg: String?) : Gate
        data class Decline(val message: String) : Gate
    }

    private fun dryDecision(run: Run, tool: Tool, args: JsonObject): LeashDecision {
        val risk = runCatching { tool.riskFor(args) }.getOrDefault(RiskLevel.SAFE)
        val pkg = if (tool.needsScreen) run.screen?.packageName ?: FitzAccessibilityService.instance?.foregroundPackage?.value else null
        val info = (tool as? Confirmable)?.let { runCatching { it.confirmInfo(args, risk) }.getOrNull() }
        val pre = risk == RiskLevel.IRREVERSIBLE && LeashPolicy.preApproved(pkg, info?.verb) != null
        val acting = tool is Acting
        return LeashPolicy.decide(risk, LeashPolicy.effective(pkg, run.routine?.leash), pre, acting && pkg != null && pkg !in run.actedApps, acting)
    }

    private suspend fun gate(run: Run, tool: Tool, args: JsonObject): Gate {
        val risk = runCatching { tool.riskFor(args) }.getOrDefault(RiskLevel.SAFE)
        val pkg = if (tool.needsScreen) run.screen?.packageName ?: FitzAccessibilityService.instance?.foregroundPackage?.value else null
        val acting = tool is Acting
        val info = (tool as? Confirmable)?.let { runCatching { it.confirmInfo(args, risk) }.getOrNull() }
        val verb = info?.verb ?: if (risk >= RiskLevel.IRREVERSIBLE) tool.spec.name.substringBefore('_') else null
        val preApproval = if (risk == RiskLevel.IRREVERSIBLE) LeashPolicy.preApproved(pkg, verb) else null
        preApproval?.memoryId?.let { run.ruleIds += it; run.appliedIds += it }
        val firstInApp = acting && pkg != null && pkg !in run.actedApps
        val decision = LeashPolicy.decide(risk, LeashPolicy.effective(pkg, run.routine?.leash), preApproval != null, firstInApp, acting)
        if (decision == LeashDecision.ALLOW) {
            if (acting && pkg != null) run.actedApps += pkg
            return Gate.Allow(args, risk, pkg)
        }
        val app = pkg?.let { FitzAccessibilityService.instance?.appLabel(it) ?: it }
        val describe = runCatching { tool.describe(args) }.getOrDefault(tool.spec.name)
        val message = info?.message ?: if (risk <= RiskLevel.CAUTION && firstInApp && app != null) "Let Fitz act in $app?" else "$describe?"
        // Approved from a parked notification: the same step passes once in the resumed run (never PAYMENT).
        if (risk != RiskLevel.PAYMENT && !run.approvedUsed && run.req.approved == message) {
            run.approvedUsed = true
            if (acting && pkg != null) run.actedApps += pkg
            return Gate.Allow(args, risk, pkg)
        }
        val remember = if (risk == RiskLevel.IRREVERSIBLE && verb != null && app != null) "Always allow ${RiskWords.gerund(verb)} in $app" else null
        val prompt = UserPrompt(
            id = newId(), kind = PromptKind.CONFIRM, message = message,
            risk = risk, preview = info?.preview ?: argsPreview(args),
            confirmLabel = info?.confirmLabel ?: if (firstInApp && risk <= RiskLevel.CAUTION) "Start" else "Allow",
            declineLabel = "Not yet", editable = info?.editable == true, rememberLabel = remember, appPackage = pkg,
        )
        val ans = ask(run, prompt)
        return when {
            ans == "yes" || ans == "always" -> {
                if (acting && pkg != null) run.actedApps += pkg
                if (risk == RiskLevel.IRREVERSIBLE && verb != null && pkg != null) {
                    if (ans == "always") grantAlways(run, pkg, app ?: pkg, verb) else countApproval(run, pkg, app ?: pkg, verb)
                }
                Gate.Allow(args, risk, pkg)
            }
            ans != null && ans.startsWith("edit:") -> {
                val newText = ans.removePrefix("edit:")
                val edited = (tool as? Confirmable)?.applyEdit(args, newText) ?: args
                if (acting && pkg != null) run.actedApps += pkg
                Gate.Allow(edited, risk, pkg)
            }
            else -> Gate.Decline("The user declined (“$message”). Do not retry it; ask what to do instead, or finish.")
        }
    }

    private fun argsPreview(args: JsonObject): String? =
        args.entries.filter { it.key != "why" }.joinToString("\n") { (k, v) -> "$k: ${v.asText()?.take(200)}" }.ifBlank { null }

    private fun grantAlways(run: Run, pkg: String, app: String, verb: String) {
        val existing = LeashPolicy.preApproved(pkg, verb)
        if (existing != null) return
        val m = Memory(
            text = "Always allow ${RiskWords.gerund(verb)} in $app without asking", kind = MemoryKind.RULE, scope = MemoryScope.APP,
            target = pkg, targetLabel = app, preApprovedVerb = verb, keywords = listOf(verb, app.lowercase()),
            sourceConversationId = run.conversationId,
        )
        Graph.memories.add(m)
        run.learnedIds += m.id
        mutate(run) { it.copy(learnedIds = run.learnedIds.toList()) }
    }

    private fun countApproval(run: Run, pkg: String, app: String, verb: String) {
        val key = "$pkg|$verb"
        var count = 0
        approvals.update { m -> count = (m[key] ?: 0) + 1; m + (key to count) }
        if (count >= 3 && Graph.settings.value.suggestions && LeashPolicy.preApproved(pkg, verb) == null) {
            addProposal(
                run,
                Proposal(
                    type = ProposalType.RULE,
                    title = "Always allow ${RiskWords.gerund(verb)} in $app?",
                    payloadJson = buildJsonObject {
                        put("text", "Always allow ${RiskWords.gerund(verb)} in $app without asking")
                        put("kind", "RULE"); put("scope", "APP"); put("target", pkg); put("targetLabel", app)
                        put("preApprovedVerb", verb)
                    }.toString(),
                ),
            )
            approvals.update { it + (key to 0) }
        }
    }

    private suspend fun executeCalls(run: Run, rc: RunCtx, tools: Map<String, Tool>, uses: List<Block.ToolUse>): List<Pair<Block.ToolResult, ToolOutput?>> {
        val out = arrayOfNulls<Pair<Block.ToolResult, ToolOutput?>>(uses.size)
        val batch = ArrayList<Int>()
        suspend fun flush() {
            if (batch.isEmpty()) return
            val idx = batch.toList()
            batch.clear()
            if (idx.size == 1) { out[idx[0]] = executeOne(run, rc, tools, uses[idx[0]]); return }
            coroutineScope { idx.map { i -> async { i to executeOne(run, rc, tools, uses[i]) } }.awaitAll() }.forEach { (i, r) -> out[i] = r }
        }
        for ((i, use) in uses.withIndex()) {
            val tool = tools[use.name]
            val parallel = tool != null && !tool.needsScreen && use.name !in ToolRegistry.SEQUENTIAL &&
                runCatching { dryDecision(run, tool, use.input) }.getOrDefault(LeashDecision.CONFIRM) == LeashDecision.ALLOW
            if (parallel) batch += i else { flush(); out[i] = executeOne(run, rc, tools, uses[i]) }
            if (run.stopped) break
        }
        flush()
        return out.mapIndexed { i, r ->
            r ?: (Block.ToolResult(uses[i].id, uses[i].name, listOf(Block.Text("Not run: the run was stopped.")), isError = true) to null)
        }
    }

    private suspend fun executeOne(run: Run, rc: RunCtx, tools: Map<String, Tool>, use: Block.ToolUse): Pair<Block.ToolResult, ToolOutput?> {
        fun result(o: ToolOutput) = Block.ToolResult(use.id, use.name, listOf<Block>(Block.Text(o.text.ifEmpty { "ok" })) + o.images, o.isError) to o
        val tool = tools[use.name] ?: return result(ToolOutput.error("Unknown tool ${use.name}."))
        if (run.background && !tool.backgroundSafe) return result(ToolOutput.error("${use.name} is not available in background runs."))
        if (tool.needsScreen) {
            if (run.noScreen || !rc.screenAvailable) return result(ToolOutput.error(screenUnavailableReason(run)))
            ensurePhoneMode(run)
        }
        val g = gate(run, tool, use.input)
        if (g is Gate.Decline) {
            run.actions += ActionLog(use.name, runCatching { tool.describe(use.input) }.getOrDefault(use.name), ok = false, taskId = currentTaskId(run))
            return result(ToolOutput(g.message, isError = true))
        }
        g as Gate.Allow
        val describe = runCatching { tool.describe(g.args) }.getOrDefault(use.name).let(::beadText)
        mutate(run) { it.copy(phase = AgentPhase.ACTING, currentAction = describe) }
        if (tool.needsScreen) run.screenUsed = true
        val preScreen = run.screen
        var o = try {
            tool.run(g.args, rc)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HandsOffException) {
            throw e
        } catch (e: StuckException) {
            throw e
        } catch (e: ParkedException) {
            throw e
        } catch (e: IllegalStateException) {
            ToolOutput.error(e.message ?: "${use.name} failed.")
        } catch (e: Exception) {
            ToolOutput.error("${use.name} failed: ${e.message ?: e.javaClass.simpleName}")
        }
        // Bookkeeping.
        val irreversible = !o.isError && g.risk >= RiskLevel.IRREVERSIBLE
        run.actions += ActionLog(
            tool = use.name, summary = describe, ok = !o.isError, taskId = currentTaskId(run),
            appPackage = if (tool.needsScreen) g.pkg ?: run.screen?.packageName else null, risk = g.risk, irreversible = irreversible,
        )
        if (!o.isError && (tool is Acting || use.name in OUTCOME_HINT_TOOLS)) run.lastActing = use.name to g.args
        if (irreversible) run.irreversible += describe + (g.pkg?.let { " in " + (FitzAccessibilityService.instance?.appLabel(it) ?: it) } ?: "")
        val suggestionsOn = Graph.settings.value.suggestions
        o.proposals.forEach { p -> if (suggestionsOn || (tool !is ProposeTool && tool !is FinishTool)) addProposal(run, p) }
        if (o.learnedIds.isNotEmpty()) { run.learnedIds += o.learnedIds; mutate(run) { it.copy(learnedIds = run.learnedIds.toList()) } }
        if (o.appletIds.isNotEmpty()) { run.appletIds += o.appletIds; mutate(run) { it.copy(resultAppletIds = run.appletIds.toList()) } }
        if (o.quickReplies.isNotEmpty()) { run.quickReplies.clear(); run.quickReplies += o.quickReplies; mutate(run) { it.copy(quickReplies = run.quickReplies.toList()) } }
        o.touch?.let { t -> mutate(run) { it.copy(lastTouch = t) } }
        if (irreversible) o = o.copy(text = o.text + "\n(Irreversible step done: verify on the screen that it worked before reporting.)")

        // Passive app learning (no model call).
        if (tool.needsScreen && !o.isError) runCatching { AppMap.onStep(run, use.name, g.args, preScreen, run.screen) }
        // Vision fallback: a failed screen action gets a (marked) screenshot of what is actually there.
        if (tool.needsScreen && o.isError && tool is Acting && o.images.isEmpty() && !o.text.startsWith("Not tapped") && run.screenUsed) {
            rc.hitchShot("That action failed — here is a screenshot of the actual screen; verify visually before retrying.")?.let { obs ->
                o = o.copy(text = o.text + "\n" + obs.text, images = obs.images)
            }
        }
        // Two failed attempts at a task → Stuck (§5.1).
        if (tool.needsScreen) {
            if (o.isError) {
                run.consecutiveScreenErrors++
                if (run.consecutiveScreenErrors >= 2) {
                    run.consecutiveScreenErrors = 0
                    val idx = currentTaskIndex(run)
                    val n = (run.failedAttempts[idx] ?: 0) + 1
                    run.failedAttempts[idx] = n
                    if (n >= 2) {
                        val title = run.ui.tasks.getOrNull(idx)?.title?.replaceFirstChar { it.lowercase() }
                        throw StuckException(if (title != null) "Couldn't $title: ${o.text.take(160)}" else "Couldn't finish on screen: ${o.text.take(160)}")
                    }
                    o = o.copy(text = o.text + "\n(Two attempts failed. Try a clearly different approach; if that fails, mark the task FAILED and finish.)")
                }
            } else run.consecutiveScreenErrors = 0
        }
        mutate(run) { it.copy(stepCount = run.actions.size) }
        return result(o)
    }

    private fun currentTaskId(run: Run): String? = run.ui.tasks.getOrNull(currentTaskIndex(run))?.id

    private fun beadText(s: String): String {
        val words = s.trim().split(Regex("\\s+"))
        return if (words.size <= 6) s.trim() else words.take(6).joinToString(" ") + "…"
    }

    private suspend fun ensurePhoneMode(run: Run) {
        if (!run.armed) {
            FitzAccessibilityService.instance?.armRun(true)
            run.armed = true
        }
        if (run.ui.mode == UiMode.PHONE && !Graph.overlayVisible.value) return
        Graph.overlay?.let { host -> onMain { host.enterPhoneMode() } }
        mutate(run) { it.copy(mode = UiMode.PHONE, tray = null) }
    }

    // =================================================================================== conversation building

    private fun history(conv: Conversation, run: Run): List<LlmMessage> {
        val msgs = conv.messages.filter { it.id != run.messageId && it.role != Role.NOTE }
        // The newest user message belongs to this run's turn (built separately), unless resuming.
        val body = if (!run.req.resume) msgs.dropLastWhile { it.role == Role.USER } else msgs
        val recent = body.takeLast(24)
        val out = ArrayList<LlmMessage>()
        conv.meta.summary?.takeIf { it.isNotBlank() && body.size > recent.size }?.let {
            out += LlmMessage.user("[Summary of the earlier conversation]\n$it")
        }
        for (m in recent) {
            when (m.role) {
                Role.USER -> out += LlmMessage.user(if (m.nudge) "[Note added during a run] ${m.text}" else m.text.ifBlank { "(empty)" })
                Role.ASSISTANT -> {
                    val extra = buildString {
                        if (m.actions.isNotEmpty()) {
                            append("\n\n[Run: ${m.actions.size} steps")
                            m.receipt?.appsTouched?.takeIf { it.isNotEmpty() }?.let { a -> append(" in ").append(a.joinToString { FitzAccessibilityService.instance?.appLabel(it) ?: it }) }
                            append("]")
                        }
                        if (m.appletIds.isNotEmpty()) append("\n[Applets shown: ${m.appletIds.joinToString()}]")
                        m.checkpoints.forEach { r ->
                            append("\n[Checkpoint “${r.checkpoint.title}”")
                            r.checkpoint.card?.let { c -> append(" for ${c.title}${c.price?.let { p -> " ($p)" } ?: ""}") }
                            append(" → ${r.action ?: "no answer"}")
                            if (r.answers.isNotEmpty()) append("; ").append(r.answers.entries.joinToString { "${it.key}=${it.value}" })
                            r.note?.let { append("; note: ").append(it) }
                            append("]")
                        }
                        m.prompt?.let { append("\n[Asked the user: ${it.message}]") }
                    }
                    val t = (m.text + extra).trim()
                    if (t.isNotEmpty()) out += LlmMessage.assistant(t)
                }
                Role.NOTE -> Unit
            }
        }
        return out
    }

    private suspend fun currentTurn(run: Run, rc: RunCtx, fg: String?): LlmMessage {
        val req = run.req
        val blocks = ArrayList<Block>()
        val sb = StringBuilder()
        sb.append(
            when {
                req.resume -> req.text
                run.routine != null -> req.text + if (req.inputs.isNotEmpty()) "\nInputs: " + req.inputs.entries.joinToString { "${it.key}=${it.value}" } else ""
                else -> req.text
            },
        )
        run.userText = req.text
        // Attach the screen the user summoned over (tree; window-scoped screenshot on API 34+).
        if (req.attachScreen && !run.noScreen && rc.screenAvailable && !req.background) {
            val pkg = fg
            if (pkg != null && LeashPolicy.isHandsOff(pkg)) {
                sb.append("\n\n[The user is in ${FitzAccessibilityService.instance?.appLabel(pkg) ?: pkg}, which is hands-off: do not open or read it.]")
            } else {
                runCatching {
                    val d = rc.device
                    if (d != null) {
                        val obs = d.read()
                        if (obs.packageName != null && !LeashPolicy.isHandsOff(obs.packageName) && obs.elements.isNotEmpty()) {
                            run.screen = obs
                            noteApp(run, obs.packageName, obs.appLabel)
                            sb.append("\n\n[Context: the user summoned Fitz over this screen. Use it if the request refers to it (\"this\", \"here\").]")
                            sb.append(SCREEN_MARK).append(obs.text)
                            if (run.vision && req.imagePaths.isEmpty() && FitzAccessibilityService.instance?.windowCaptureSupported == true && Graph.settings.value.attachScreenOnSummon) {
                                rc.capture()?.let { blocks += it }
                            }
                        }
                    }
                }
            }
        }
        // User attachments (photos, annotations) are sent whenever the model can see images; the vision
        // setting only governs automatic screenshots.
        if (run.modelVision) {
            for (p in req.imagePaths.take(4)) {
                runCatching {
                    val f = File(p)
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(f.path, opts)
                    var sample = 1
                    while (maxOf(opts.outWidth, opts.outHeight) / sample > 1536) sample *= 2
                    BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
                }.getOrNull()?.let { bmp -> blocks += RunCtx.encode(bmp, maxEdge = 1024, quality = 80) }
            }
        } else if (req.imagePaths.isNotEmpty()) {
            sb.append("\n\n[${req.imagePaths.size} image(s) attached, but this model can't see images.]")
        }
        return LlmMessage(LlmRole.USER, listOf<Block>(Block.Text(sb.toString())) + blocks)
    }

    private fun mergeRoles(conv: MutableList<LlmMessage>) {
        val merged = ArrayList<LlmMessage>()
        for (m in conv) {
            val last = merged.lastOrNull()
            if (last != null && last.role == m.role) merged[merged.size - 1] = LlmMessage(m.role, last.blocks + m.blocks)
            else merged += m
        }
        if (merged.firstOrNull()?.role == LlmRole.ASSISTANT) merged.add(0, LlmMessage.user("(continuing an earlier conversation)"))
        conv.clear(); conv += merged
    }

    private fun appendToLastUser(conv: MutableList<LlmMessage>, text: String) {
        val last = conv.lastOrNull()
        if (last != null && last.role == LlmRole.USER) conv[conv.size - 1] = LlmMessage(LlmRole.USER, last.blocks + Block.Text(text))
        else conv += LlmMessage.user(text)
    }

    /** §8.2: only the newest tree + screenshot stay in full; older observations collapse to one line. */
    private fun collapseObservations(conv: MutableList<LlmMessage>) {
        // Locate the newest observation (message index, block index).
        var newest: Pair<Int, Int>? = null
        for (i in conv.indices.reversed()) {
            val bs = conv[i].blocks
            for (j in bs.indices.reversed()) {
                if (hasScreen(bs[j])) { newest = i to j; break }
            }
            if (newest != null) break
        }
        val keep = newest ?: return
        for (i in conv.indices) {
            val m = conv[i]
            var changed = false
            val nb = m.blocks.mapIndexed { j, b ->
                if (i == keep.first && j == keep.second) return@mapIndexed b
                when {
                    b is Block.ToolResult && (hasScreen(b) || (b.content.any { it is Block.Image } && (i < keep.first || (i == keep.first && j < keep.second)))) -> {
                        changed = true
                        Block.ToolResult(b.toolUseId, b.name, b.content.filterIsInstance<Block.Text>().map { Block.Text(collapseText(it.text)) }, b.isError)
                    }
                    b is Block.Text && b.text.contains(SCREEN_MARK) -> { changed = true; Block.Text(collapseText(b.text)) }
                    else -> b
                }
            }
            if (changed) conv[i] = LlmMessage(m.role, nb)
        }
    }

    private fun hasScreen(b: Block): Boolean = when (b) {
        is Block.Text -> b.text.contains(SCREEN_MARK)
        is Block.ToolResult -> b.content.any { it is Block.Text && it.text.contains(SCREEN_MARK) }
        else -> false
    }

    private fun collapseText(t: String): String {
        val i = t.indexOf(SCREEN_MARK)
        if (i < 0) return t.replace("\n(screenshot attached)", "")
        val head = t.substring(0, i)
        val appLine = t.substring(i + SCREEN_MARK.length).lineSequence().firstOrNull().orEmpty()
        val app = appLine.substringAfter("App: ", "").substringBefore(" ·").ifBlank { "screen" }
        return (head + "\n[earlier screen: $app — superseded by a newer read]").trim()
    }

    // =================================================================================== end of run

    private suspend fun finishRun(run: Run, outcome: Outcome, errorText: String?, parked: UserPrompt?) {
        val settings = Graph.settings.value
        prompts.values.forEach { it.complete(null) }
        if (run.armed) { FitzAccessibilityService.instance?.armRun(false); run.armed = false }

        // Close out the plan.
        var tasks = run.ui.tasks
        if (outcome == Outcome.DONE) tasks = tasks.map { if (it.status == StepStatus.RUNNING) it.copy(status = StepStatus.DONE, endedAt = now()) else it }
        if (outcome == Outcome.STUCK || outcome == Outcome.ERROR) tasks = tasks.map { if (it.status == StepStatus.RUNNING) it.copy(status = StepStatus.FAILED, endedAt = now()) else it }
        val resumeIndex = tasks.indexOfFirst { it.status == StepStatus.RUNNING || it.status == StepStatus.PENDING }.takeIf { it >= 0 }
        val lastFailed = tasks.lastOrNull { it.status != StepStatus.SKIPPED && it.status != StepStatus.PENDING }?.status == StepStatus.FAILED

        val text = when (outcome) {
            Outcome.DONE -> run.finalAnswer ?: run.lastText ?: "Done."
            Outcome.STUCK -> (errorText ?: "Couldn't finish.") + (run.finalAnswer?.let { "\n\n$it" } ?: "")
            Outcome.PARKED -> "Waiting for you: ${parked?.message ?: "a question"}"
            Outcome.STOPPED -> run.finalAnswer ?: "Stopped${resumeIndex?.let { " at task ${it + 1} of ${tasks.size}" } ?: ""}."
            Outcome.ERROR -> errorText ?: "Something went wrong. Retry?"
        }
        val receipt = RunReceipt(
            durationMs = now() - run.startedAt, stepCount = run.actions.size, tokensIn = run.tokensIn, tokensOut = run.tokensOut,
            appsTouched = run.appsTouched.toList(), ruleIds = run.ruleIds.toList(), irreversibleActions = run.irreversible.toList(),
        )
        val savedPrompt = parked?.let { saved(it) }
        synchronized(run.learnLock) { run.finishedSnapshot = true }
        // APPLET_EDIT chats: the applet rides along with every finished answer so its preview refreshes.
        Graph.conversations.meta(run.conversationId)?.takeIf { it.kind == ConversationKind.APPLET_EDIT && outcome == Outcome.DONE }?.appletId
            ?.takeIf { Graph.applets.get(it) != null }?.let { run.appletIds += it }
        val runOutcome = if (outcome == Outcome.DONE && !lastFailed) (run.outcome ?: inferOutcome(run, text)) else io.github.rulermaster1.fitz.data.RunOutcome.REPORT
        val existing = Graph.conversations.get(run.conversationId)?.messages?.firstOrNull { it.id == run.messageId }
        val msg = ChatMessage(
            id = run.messageId, role = Role.ASSISTANT, text = text, createdAt = existing?.createdAt ?: run.startedAt,
            appletIds = run.appletIds.toList(), steps = tasks, actions = run.actions.toList(),
            error = outcome == Outcome.ERROR || outcome == Outcome.STUCK, model = run.modelName,
            thinking = run.thinking.toString().trim().ifBlank { null }?.take(8000),
            proposals = run.proposals.take(1), quickReplies = run.quickReplies.take(3),
            appliedMemoryIds = run.appliedIds.toList(), learnedIds = run.learnedIds.toList(),
            prompt = savedPrompt, receipt = receipt, contextPackage = run.req.originPackage, source = run.req.source,
            outcome = runOutcome.takeIf { it != io.github.rulermaster1.fitz.data.RunOutcome.REPORT }, checkpoints = run.checkpoints.toList(),
        )
        if (existing != null) Graph.conversations.replace(run.conversationId, msg) else Graph.conversations.append(run.conversationId, msg)
        val late = synchronized(run.learnLock) { run.messagePersisted = true; run.lateLearned.toList() }
        late.forEach { run.learnedIds += it; learnedInConversation(run.conversationId, run.messageId, it) }

        // Routine bookkeeping (stats, applet push, notify-on-change).
        var notify = true
        run.routine?.let { r ->
            val ok = outcome == Outcome.DONE
            val payload = run.finishData ?: buildJsonObject { put("text", text); put("at", now()) }.toString()
            val hash = Payloads.hash(run.finishData ?: text)
            val changed = hash != r.lastResultHash
            notify = when (r.notifyMode) { NotifyMode.ALWAYS -> true; NotifyMode.ON_CHANGE -> changed || !ok; NotifyMode.SILENT -> !ok }
            if (ok) r.appletIds.forEach { id -> runCatching { io.github.rulermaster1.fitz.applet.AppletKit.pushInput(id, payload) } }
            Graph.routines.update(r.id) {
                it.copy(
                    runCount = it.runCount + 1, lastRunAt = now(), lastStatus = if (ok) StepStatus.DONE else StepStatus.FAILED,
                    lastDurationMs = receipt.durationMs, lastResult = text.take(1000),
                    lastResultHash = if (ok) hash else it.lastResultHash, lastConversationId = run.conversationId,
                )
            }
        }

        Graph.conversations.updateMeta(run.conversationId) { m ->
            m.copy(
                status = when (outcome) {
                    Outcome.DONE -> ConversationStatus.IDLE
                    Outcome.PARKED -> ConversationStatus.NEEDS_USER
                    Outcome.STOPPED -> ConversationStatus.STOPPED
                    Outcome.STUCK, Outcome.ERROR -> ConversationStatus.FAILED
                },
                resumeTaskIndex = if (outcome == Outcome.PARKED || outcome == Outcome.STOPPED) resumeIndex ?: m.resumeTaskIndex else null,
                resumeHint = when (outcome) { Outcome.PARKED -> parked?.message; Outcome.STOPPED -> "Stopped"; else -> null },
                appsTouched = (m.appsTouched + run.appsTouched).distinct(),
                lastBeads = tasks.map { it.status },
                appletIds = (m.appletIds + run.appletIds).distinct(),
                unread = (run.background || Graph.overlay?.isShowing != true) && notify,
            )
        }

        // Memory use counts.
        if (run.appliedIds.isNotEmpty()) {
            val t = now()
            run.appliedIds.mapNotNull { Graph.memories.get(it) }.forEach { Graph.memories.upsert(it.copy(useCount = it.useCount + 1, lastUsedAt = t)) }
        }

        // Background run parked on a question: keep it answerable from a Needs-you notification.
        if (run.background && outcome == Outcome.PARKED && parked != null) {
            val bp = BackgroundPrompt(parked, run.conversationId, run.routine?.id, bgTitle(run), parked = true, openRequired = needsOpen(parked))
            _bgPrompts.update { l -> l.filterNot { it.prompt.id == parked.id || it.conversationId == run.conversationId } + bp }
        }

        // UI: tray if we were driving the phone, else stay in chat.
        val trayKind = when (outcome) {
            Outcome.DONE -> if (lastFailed) TrayKind.STUCK else TrayKind.RESULT
            Outcome.PARKED -> TrayKind.YOUR_TURN
            Outcome.STUCK, Outcome.ERROR -> TrayKind.STUCK
            Outcome.STOPPED -> TrayKind.RESULT
        }
        val inPhone = run.ui.mode == UiMode.PHONE || run.ui.mode == UiMode.TRAY
        // QUIET: no tray — the Bead morphs into a confirmation pill, then everything fades (overlay side).
        val quiet = runOutcome == io.github.rulermaster1.fitz.data.RunOutcome.QUIET && outcome == Outcome.DONE
        val showTray = !run.background && inPhone && Graph.overlay != null && !quiet
        val phase = when (outcome) { Outcome.STUCK, Outcome.ERROR -> AgentPhase.ERROR; else -> AgentPhase.DONE }
        mutate(run) {
            it.copy(
                phase = phase, tasks = tasks, currentAction = null, streamingText = "", prompt = parked,
                result = text, error = if (phase == AgentPhase.ERROR) text else null, paused = false, pausedReason = null,
                proposals = run.proposals.take(1), quickReplies = run.quickReplies.take(3), receipt = receipt,
                learnedIds = run.learnedIds.toList(), appliedMemoryIds = run.appliedIds.toList(), resultAppletIds = run.appletIds.toList(),
                stepCount = run.actions.size,
                mode = if (run.background) UiMode.BACKGROUND else if (showTray) UiMode.TRAY else if (quiet && inPhone && Graph.overlay != null) UiMode.PHONE else UiMode.CHAT,
                tray = if (showTray) trayKind else null,
                outcome = runOutcome, undo = if (quiet) run.undo else null,
            )
        }
        if (showTray) Graph.overlay?.let { host -> onMain { host.enterTrayMode(trayKind) } }

        // Release the slot.
        if (run === fgRun) { fgRun = null; fgActive.value = false; _state.value = run.ui.copy(queued = waiting.get()) }
        if (run === bgRun) {
            bgRun = null
            _background.value = null
            if (_state.value.runId == run.id && fgRun == null) _state.value = mirror(run.ui)
        }

        // Background follow-ups: Trail, title, compaction.
        if (outcome == Outcome.DONE && run.screenUsed && settings.trailsEnabled && !lastFailed) distillTrail(run)
        val meta = Graph.conversations.meta(run.conversationId)
        if (meta != null && meta.kind == ConversationKind.CHAT && meta.title == "New chat" && outcome != Outcome.ERROR) scope.launch { titleFor(run.conversationId) }
        if ((Graph.conversations.get(run.conversationId)?.messages?.size ?: 0) > 36) scope.launch { compact(run.conversationId) }
    }

    /**
     * finish() without an outcome: QUIET when the run's last act launched a call, media, an alarm/timer or navigation and
     * the answer is a short line; otherwise REPORT.
     */
    private fun inferOutcome(run: Run, text: String): io.github.rulermaster1.fitz.data.RunOutcome {
        val (tool, args) = run.lastActing ?: return io.github.rulermaster1.fitz.data.RunOutcome.REPORT
        if (text.length > 120 || text.trim().contains('\n')) return io.github.rulermaster1.fitz.data.RunOutcome.REPORT
        val url = args.str("url")?.lowercase().orEmpty()
        val fg = FitzAccessibilityService.instance?.foregroundPackage?.value?.lowercase().orEmpty()
        val media = runCatching { ctx.getSystemService(android.media.AudioManager::class.java)?.isMusicActive == true }.getOrDefault(false)
        val launched = when {
            tool == "set_timer" || tool == "set_alarm" -> true
            tool == "open_url" && (url.startsWith("tel:") || url.startsWith("google.navigation:") || url.startsWith("geo:")) -> true
            listOf("dialer", "incallui", "telecom", "server.telecom").any { it in fg } -> true
            media && run.screenUsed -> true
            else -> false
        }
        return if (launched) io.github.rulermaster1.fitz.data.RunOutcome.QUIET else io.github.rulermaster1.fitz.data.RunOutcome.REPORT
    }

    private fun distillTrail(run: Run) = scope.launch {
        val counts = run.actions.filter { it.appPackage != null && it.ok }.groupingBy { it.appPackage!! }.eachCount()
        val pkg = counts.filterKeys { !it.contains("launcher", true) && it != "com.android.systemui" }.maxByOrNull { it.value }?.key ?: return@launch
        val label = FitzAccessibilityService.instance?.appLabel(pkg) ?: pkg
        val steps = run.actions.filter { it.appPackage == pkg }.joinToString("\n") { "${it.tool}: ${it.summary}" }.take(3000)
        val mapPath = run.mapSteps.filter { it.pkg == pkg }.joinToString(" ") { "[${it.from}] ${it.action}" + if (it.to != it.from) " → [${it.to}]" else "" }.take(1200)
        if (steps.lines().size < 2) {
            AppMap.recordPath(run, pkg, AppMap.scrubGoal(run.userText, label))
            return@launch
        }
        val prompt = """
Distil the path that worked into a reusable hint (≤300 characters) for doing this kind of task in $label next time,
and name the kind of task generically (≤8 words, no names, numbers, amounts or message text — e.g. "send money to a contact", "multiply two numbers").
Only structural hints: control labels and their order (e.g. "Compose (bottom right) → To → Subject → Send icon (top right)").
NO names, addresses, phone numbers, amounts, dates, message text or other personal data. If nothing reusable, use "NONE" as the hint.
Reply as JSON: {"hint": "…", "goal": "…"}
Task: ${run.userText.take(160)}
Steps:
$steps
${if (mapPath.isNotBlank()) "Screens and controls passed (structural):\n$mapPath" else ""}
""".trimIndent()
        val raw = runCatching { Graph.llm.quick(prompt, "", background = true, maxTokens = 300, json = true) }.getOrNull()?.trim()
        val obj = raw?.let { r -> runCatching { AppJson.parseToJsonElement(extractJson(r)).jsonObject }.getOrNull() }
        val goal = obj?.str("goal")?.let { scrub(it) }?.takeIf { it.isNotBlank() && !it.uppercase().startsWith("NONE") } ?: AppMap.scrubGoal(run.userText, label)
        AppMap.recordPath(run, pkg, goal)
        val hintRaw = obj?.str("hint") ?: raw?.takeIf { obj == null } ?: return@launch
        if (hintRaw.isBlank() || hintRaw.uppercase().startsWith("NONE")) return@launch
        val hint = scrub(hintRaw).take(300)
        val scope = if (run.routine != null) MemoryScope.ROUTINE else MemoryScope.APP
        val target = run.routine?.id ?: pkg
        val existing = Graph.memories.all.firstOrNull { it.kind == MemoryKind.TRAIL && it.scope == scope && it.target == target && MemoryInjector.score(it, MemoryInjector.words(hint)) >= 3 }
        val m = existing?.copy(text = hint, updatedAt = now(), failCount = 0)
            ?: Memory(text = hint, kind = MemoryKind.TRAIL, scope = scope, target = target, targetLabel = if (scope == MemoryScope.APP) label else run.routine?.name, fromAi = true, sourceConversationId = run.conversationId, keywords = listOf(label.lowercase()))
        Graph.memories.upsert(m)
        if (existing != null) return@launch
        learnedInConversation(run.conversationId, run.messageId, m.id)
    }

    private fun scrub(t: String): String = t
        .replace(Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+"), "<email>")
        .replace(Regex("\\+?\\d[\\d ()-]{5,}\\d"), "<number>")
        .replace(Regex("[$€£¥]\\s?\\d[\\d.,]*"), "<amount>")
        .lines().joinToString(" ").trim().trim('"')

    private suspend fun compact(conversationId: String) {
        val conv = Graph.conversations.get(conversationId) ?: return
        val older = conv.messages.dropLast(24)
        if (older.isEmpty()) return
        val text = older.joinToString("\n") { "${if (it.role == Role.USER) "User" else "Fitz"}: ${it.text.take(600)}" }.take(16_000)
        val prompt = "Summarise this earlier part of a chat between a user and their phone agent in ≤12 bullet points: facts, decisions, open items, preferences. Be concrete.\n\n" +
            (conv.meta.summary?.let { "Previous summary:\n$it\n\n" } ?: "") + text
        val s = runCatching { Graph.llm.quick(prompt, "", background = true, maxTokens = 800) }.getOrNull()?.trim() ?: return
        if (s.isNotBlank()) Graph.conversations.updateMeta(conversationId) { it.copy(summary = s) }
    }

    // =================================================================================== proposals

    private fun findProposal(conversationId: String, messageId: String, proposalId: String): Pair<ChatMessage, Proposal>? {
        val msg = Graph.conversations.get(conversationId)?.messages?.firstOrNull { it.id == messageId } ?: return null
        val p = msg.proposals.firstOrNull { it.id == proposalId } ?: return null
        return msg to p
    }

    private fun setProposalStatus(conversationId: String, msg: ChatMessage, p: Proposal) {
        val updated = msg.copy(proposals = msg.proposals.map { if (it.id == p.id) p else it })
        Graph.conversations.replace(conversationId, updated)
        val s = _state.value
        if (s.messageId == msg.id) _state.value = s.copy(proposals = s.proposals.map { if (it.id == p.id) p else it })
    }

    /** Applies an accepted proposal; returns the id of what it created. */
    private fun applyProposal(conversationId: String, p: Proposal): String? {
        val o = Payloads.parse(p.payloadJson)
        return when (p.type) {
            ProposalType.MEMORY, ProposalType.RULE -> {
                val mid = o.str("memoryId")
                val existing = mid?.let { Graph.memories.get(it) }
                if (existing != null) {
                    Graph.memories.upsert(existing.copy(status = MemoryStatus.ACTIVE, enabled = true, updatedAt = now()))
                    existing.id
                } else {
                    val text = o.str("text") ?: p.title
                    val scope = runCatching { MemoryScope.valueOf(o.str("scope")!!.uppercase()) }.getOrDefault(MemoryScope.GLOBAL)
                    val m = Memory(
                        text = text,
                        kind = runCatching { MemoryKind.valueOf(o.str("kind")!!.uppercase()) }.getOrDefault(if (p.type == ProposalType.RULE) MemoryKind.RULE else MemoryKind.FACT),
                        scope = scope, target = o.str("target"), targetLabel = o.str("targetLabel") ?: o.str("target")?.let { FitzAccessibilityService.instance?.appLabel(it) },
                        hard = o.bool("hard") == true,
                        preApprovedVerb = o.str("preApprovedVerb")?.takeIf { RiskWords.classify(it).risk != RiskLevel.PAYMENT },
                        fromAi = true, sourceConversationId = conversationId,
                    )
                    Graph.memories.add(m).id
                }
            }
            ProposalType.ACTION -> {
                val r = runCatching { AppJson.decodeFromString(Routine.serializer(), p.payloadJson) }.getOrNull()
                    ?: Payloads.routine(o, conversationId) ?: return null
                val routine = r.copy(sourceConversationId = r.sourceConversationId ?: conversationId)
                Graph.routines.upsert(routine)
                routine.appletIds.forEach { id -> runCatching { io.github.rulermaster1.fitz.applet.AppletKit.keep(id) }; Graph.applets.update(id) { a -> a.copy(refreshRoutineId = a.refreshRoutineId ?: routine.id) } }
                Graph.conversations.updateMeta(conversationId) { it.copy(savedRoutineId = routine.id) }
                routine.id
            }
            ProposalType.SCHEDULE -> {
                val rid = o.str("routineId") ?: return null
                val sched = Payloads.schedule(o.obj("schedule") ?: o) ?: return null
                Graph.routines.update(rid) { it.copy(schedule = sched) }
                rid
            }
            ProposalType.APPLET_KEEP -> {
                val aid = o.str("appletId") ?: return null
                io.github.rulermaster1.fitz.applet.AppletKit.keep(aid)
                var rid = o.str("routineId")
                o.obj("action")?.let { a -> Payloads.routine(a, conversationId)?.let { r -> val rr = r.copy(appletIds = (r.appletIds + aid).distinct()); Graph.routines.upsert(rr); rid = rr.id } }
                rid?.let { id ->
                    Graph.routines.update(id) { it.copy(appletIds = (it.appletIds + aid).distinct()) }
                    Graph.applets.update(aid) { it.copy(refreshRoutineId = id) }
                }
                aid
            }
            // Accepting = "review": the chip opens the editor; nothing is sent.
            ProposalType.BUG_REPORT -> o.str("reportId")
            ProposalType.APPLET_UPDATE -> {
                val aid = o.str("appletId") ?: return null
                val edits = o.objList("edits").mapNotNull { e -> e.str("find")?.let { f -> f to (e.str("replace") ?: "") } }
                io.github.rulermaster1.fitz.applet.AppletKit.update(aid, edits, o.str("html"), o.str("note") ?: "Accepted proposal").id
            }
        }
    }

    private fun extractJson(raw: String): String {
        val s = raw.indexOf('{')
        val e = raw.lastIndexOf('}')
        return if (s >= 0 && e > s) raw.substring(s, e + 1) else raw
    }

    private companion object {
        const val CHAT_OPEN = "chat open"
        /** Absolute ceiling for "no limit" runs; a runaway loop still ends. */
        const val SAFETY_CAP = 1000
        /** Non-Acting tools whose success hints at a do-and-leave run. */
        val OUTCOME_HINT_TOOLS = setOf("set_timer", "set_alarm", "open_url", "open_app")
        /** Background prompts wait at least this long for a notification answer before parking (DESIGN §3.9). */
        const val BG_PROMPT_TIMEOUT_SEC = 15 * 60
    }
}
