package io.github.rulermaster1.fitz.agent

import android.graphics.Rect
import io.github.rulermaster1.fitz.data.Proposal
import io.github.rulermaster1.fitz.data.RunReceipt
import io.github.rulermaster1.fitz.data.StepStatus
import io.github.rulermaster1.fitz.data.TaskStep
import io.github.rulermaster1.fitz.llm.Block
import io.github.rulermaster1.fitz.llm.ToolSpec
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

enum class AgentPhase { IDLE, THINKING, ACTING, WAITING_USER, PAUSED, DONE, ERROR }

/**
 * CHAT – chat panel over the blurred backdrop.
 * PHONE – driving apps: only Halo + Bead (+ Task list when opened).
 * TRAY – a tray (Result / Your turn / Stuck) is the visible surface; the rest of the screen is usable.
 * BACKGROUND – no overlay; progress in a notification.
 */
enum class UiMode { CHAT, PHONE, TRAY, BACKGROUND }

@Serializable
enum class RunSource { OVERLAY, ASSISTANT, TILE, A11Y_BUTTON, LAUNCHER, NOTIFICATION, ROUTINE, SCHEDULE, RESUME, APPLET }

/** DESIGN 5.2 */
@Serializable
enum class RiskLevel { SAFE, CAUTION, IRREVERSIBLE, PAYMENT }

/** CHECKPOINT = rich `ask` (card + typed questions + actions); answered with compact JSON. */
enum class PromptKind { CONFIRM, INPUT, HANDOFF, CHECKPOINT }

enum class TrayKind { RESULT, YOUR_TURN, STUCK }

data class UserPrompt(
    val id: String,
    val kind: PromptKind,
    /** One sentence ("Send to Maya?"). */
    val message: String,
    val options: List<String> = emptyList(),
    val risk: RiskLevel = RiskLevel.SAFE,
    /** Quoted preview of exactly what will happen (recipient, amount, text). */
    val preview: String? = null,
    val confirmLabel: String = "Confirm",
    val declineLabel: String = "Not yet",
    /** CONFIRM: show an Edit button (answer "edit:<new text>"). */
    val editable: Boolean = false,
    /** CONFIRM: optional "Always allow sending in Messages" checkbox label (never for PAYMENT). */
    val rememberLabel: String? = null,
    val appPackage: String? = null,
    /** INPUT masked; HANDOFF shows "Not watching". */
    val secret: Boolean = false,
    val timeoutSec: Int = 120,
    /** CHECKPOINT: the card, questions and actions. */
    val checkpoint: io.github.rulermaster1.fitz.data.Checkpoint? = null,
)

data class TouchMark(val x: Float, val y: Float, val kind: TouchKind, val at: Long = System.currentTimeMillis(), val endX: Float = x, val endY: Float = y)
enum class TouchKind { TAP, LONG_PRESS, SWIPE }

data class AgentUiState(
    val runId: String? = null,
    val phase: AgentPhase = AgentPhase.IDLE,
    val mode: UiMode = UiMode.CHAT,
    val source: RunSource = RunSource.OVERLAY,
    val conversationId: String? = null,
    /** Id of the assistant ChatMessage being built for this run. */
    val messageId: String? = null,
    val startedAt: Long = 0,
    val tasks: List<TaskStep> = emptyList(),
    /** Present participle, ≤ 6 words ("Opening Gmail"). */
    val currentAction: String? = null,
    val focusPackage: String? = null,
    val focusLabel: String? = null,
    val streamingText: String = "",
    val thinkingText: String = "",
    val prompt: UserPrompt? = null,
    val tray: TrayKind? = null,
    val result: String? = null,
    val resultAppletIds: List<String> = emptyList(),
    val error: String? = null,
    val paused: Boolean = false,
    val pausedReason: String? = null,
    /** Runs waiting in the queue ("+1" on the Bead). */
    val queued: Int = 0,
    val proposals: List<Proposal> = emptyList(),
    val quickReplies: List<String> = emptyList(),
    val appliedMemoryIds: List<String> = emptyList(),
    val learnedIds: List<String> = emptyList(),
    val pendingNudges: Int = 0,
    val lastTouch: TouchMark? = null,
    val stepCount: Int = 0,
    val maxSteps: Int = 60,
    val receipt: RunReceipt? = null,
    val routineId: String? = null,
    /** How the finished run wants to be shown (REPORT / QUIET pill / HANDOFF bar). */
    val outcome: io.github.rulermaster1.fitz.data.RunOutcome = io.github.rulermaster1.fitz.data.RunOutcome.REPORT,
    /** QUIET: instruction an Undo tap sends ("Stop the music"); null = no Undo. */
    val undo: String? = null,
) {
    val running: Boolean get() = phase == AgentPhase.THINKING || phase == AgentPhase.ACTING || phase == AgentPhase.WAITING_USER || phase == AgentPhase.PAUSED
    val doneCount: Int get() = tasks.count { it.status == StepStatus.DONE || it.status == StepStatus.SKIPPED }
    /** 1-based index of the running task ("3 of 8"). */
    val currentTaskNumber: Int get() = tasks.indexOfFirst { it.status == StepStatus.RUNNING }.let { if (it >= 0) it + 1 else doneCount }
    /** The Bead sentence. */
    val beadText: String get() = when {
        paused -> "Paused · tap to resume"
        phase == AgentPhase.WAITING_USER -> "Your turn"
        currentAction != null -> currentAction
        tasks.isEmpty() -> "Thinking…"
        else -> tasks.firstOrNull { it.status == StepStatus.RUNNING }?.title ?: "Thinking…"
    }
}

/** Implemented by the overlay (OverlayController). Engine → UI. */
interface ScreenHost {
    /** True while our overlay windows are attached. */
    val isShowing: Boolean

    /** Prism Burst + backdrop + chat panel. */
    fun summon(source: RunSource, conversationId: String? = null)

    /** Slip: chat away, unblur, Halo+Bead. Returns once nothing of ours intercepts touches. */
    suspend fun enterPhoneMode()

    /** Return: back to chat with a fresh blurred snapshot. */
    suspend fun enterChatMode()

    /** Show a tray (the engine may suspend on prompts separately via AgentEngine.answer). */
    suspend fun enterTrayMode(kind: TrayKind)

    /** Ghost touch in the Halo window. */
    fun showTouch(mark: TouchMark)

    /** Hop: suspends until no touchable Fitz window covers [rect] (screen px); closes Task list / collapses tray. */
    suspend fun avoid(rect: Rect)

    /** Hide Bead / dim Halo around a screenshot (API 30–33). */
    suspend fun beginCapture()
    fun endCapture()

    /** Countdown Bead before a scheduled screen run. Returns true to proceed, false if cancelled / later. */
    suspend fun showCountdown(routineId: String, seconds: Int): Boolean

    /** Emits when the user touches the screen outside our windows while the agent works (pause-on-touch). */
    val userTouched: kotlinx.coroutines.flow.Flow<Long>

    /** True while any Fitz window holds IME focus (engine must not dispatch gestures). */
    val imeFocused: StateFlow<Boolean>
}

data class ToolOutput(
    val text: String,
    val images: List<Block.Image> = emptyList(),
    val isError: Boolean = false,
    val appletIds: List<String> = emptyList(),
    val proposals: List<Proposal> = emptyList(),
    val learnedIds: List<String> = emptyList(),
    val quickReplies: List<String> = emptyList(),
    val touch: TouchMark? = null,
    /** Ends the run after this tool (finish). */
    val endRun: Boolean = false,
) {
    companion object {
        fun error(msg: String) = ToolOutput(msg, isError = true)
    }
}

interface Tool {
    val spec: ToolSpec
    /** Drives the screen; engine enters PHONE mode first. */
    val needsScreen: Boolean get() = false
    /** Can run in scheduled background runs without the screen. */
    val backgroundSafe: Boolean get() = !needsScreen
    fun riskFor(args: JsonObject): RiskLevel = RiskLevel.SAFE
    /** Bead sentence for this call, present participle ≤ 6 words ("Tapping Send"). */
    fun describe(args: JsonObject): String = spec.name.replace('_', ' ').replaceFirstChar { it.uppercase() }
    suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput
}

/** Run-scoped services for tools. Implemented by the engine. */
interface ToolContext {
    val conversationId: String
    val routineId: String?
    val source: RunSource
    val originPackage: String?
    /** False for background runs or when the overlay / accessibility service is unavailable. */
    val screenAvailable: Boolean
    /** Per-conversation scratch dir; shared area at workspaceDir.parentFile/keep. */
    val workspaceDir: java.io.File
    /** Ask the user and suspend until answered (null = dismissed / timed out / stopped). */
    suspend fun ask(prompt: UserPrompt): String?
    fun setPlan(tasks: List<TaskStep>)
    fun updateTask(index: Int, status: StepStatus, detail: String? = null)
    fun setCurrentAction(text: String?)
    fun propose(p: Proposal)
    fun reportApplied(memoryIds: List<String>)
    /** User notes typed into the Nudge field since the last call. */
    fun takeNudges(): List<String>
    /** Push an Action payload into an applet (Fitz.input). */
    fun pushAppletInput(appletId: String, json: String)
    /** One-shot call on the background model, no tools. */
    suspend fun backgroundAsk(prompt: String, system: String = ""): String
}
