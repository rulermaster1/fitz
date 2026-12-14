package io.github.rulermaster1.fitz.data

import io.github.rulermaster1.fitz.agent.RiskLevel
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.llm.ProviderId
import io.github.rulermaster1.fitz.llm.ThinkingLevel
import kotlinx.serialization.Serializable
import java.util.UUID

// Vocabulary (docs/DESIGN.md): Action = saved task (type Routine). Task = plan line (TaskStep).
// Step = one tool call (ActionLog). Run = one execution of the agent loop. Applet = AI-built mini UI.

fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(16)
fun now(): Long = System.currentTimeMillis()

// ---------------------------------------------------------------------------------------------
// Conversations & history
// ---------------------------------------------------------------------------------------------

@Serializable
data class Folder(
    val id: String = newId(),
    val name: String,
    val emoji: String = "📁",
    /** ARGB colour dot, null = none. */
    val color: Long? = null,
    val collapsed: Boolean = false,
    val createdAt: Long = now(),
    val order: Int = 0,
)

@Serializable
enum class ConversationKind { CHAT, ROUTINE_RUN, APPLET_EDIT }

@Serializable
enum class ConversationStatus { IDLE, RUNNING, NEEDS_USER, FAILED, STOPPED }

/** Lightweight index entry; messages live in their own file per conversation. */
@Serializable
data class ConversationMeta(
    val id: String = newId(),
    val title: String = "New chat",
    val folderId: String? = null,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val createdAt: Long = now(),
    val updatedAt: Long = now(),
    val preview: String = "",
    val kind: ConversationKind = ConversationKind.CHAT,
    val routineId: String? = null,
    /** Applet this chat edits (kind APPLET_EDIT). */
    val appletId: String? = null,
    val messageCount: Int = 0,
    /** Unfinished = NEEDS_USER or STOPPED. */
    val status: ConversationStatus = ConversationStatus.IDLE,
    val resumeTaskIndex: Int? = null,
    val resumeHint: String? = null,
    /** App under the summon (row icon, "This app" filter, `in:` search). */
    val originPackage: String? = null,
    val originLabel: String? = null,
    val appsTouched: List<String> = emptyList(),
    val source: RunSource = RunSource.OVERLAY,
    /** A background result not yet seen. */
    val unread: Boolean = false,
    val appletIds: List<String> = emptyList(),
    /** Set once this chat was saved as an Action. */
    val savedRoutineId: String? = null,
    /** Per-conversation model choice (null = settings default). */
    val provider: ProviderId? = null,
    val model: String? = null,
    val thinking: ThinkingLevel? = null,
    /** Rolling compaction used when continuing long chats. */
    val summary: String? = null,
    /** Bead row of the last run, so History rows need not load messages. */
    val lastBeads: List<StepStatus> = emptyList(),
    /** Unsent composer text. */
    val draft: String? = null,
)

@Serializable
enum class Role { USER, ASSISTANT, NOTE }

@Serializable
enum class StepStatus { PENDING, RUNNING, DONE, FAILED, SKIPPED }

@Serializable
enum class TaskKind { THINK, SCREEN, WEB, CODE, ASK }

/** One entry of the agent's visible plan ("3 of 8"). */
@Serializable
data class TaskStep(
    val id: String = newId(),
    val title: String,
    val status: StepStatus = StepStatus.PENDING,
    val detail: String? = null,
    val kind: TaskKind = TaskKind.THINK,
    val appPackage: String? = null,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
)

/** One tool call the agent made, kept for the run strip / receipt. */
@Serializable
data class ActionLog(
    val tool: String,
    val summary: String,
    val ok: Boolean = true,
    val at: Long = now(),
    val taskId: String? = null,
    val appPackage: String? = null,
    val risk: RiskLevel = RiskLevel.SAFE,
    val irreversible: Boolean = false,
)

@Serializable
enum class ProposalType { MEMORY, RULE, ACTION, SCHEDULE, APPLET_KEEP, APPLET_UPDATE, /** Agent-drafted report (payload {reportId}); accepting opens the editor. */ BUG_REPORT }

@Serializable
enum class ProposalStatus { PENDING, ACCEPTED, DISMISSED }

/** The single approval primitive (DESIGN 5.4). [payloadJson] shape depends on [type]. */
@Serializable
data class Proposal(
    val id: String = newId(),
    val type: ProposalType,
    val title: String,
    val payloadJson: String = "{}",
    val status: ProposalStatus = ProposalStatus.PENDING,
    /** Id of what accepting created (memory id, routine id, applet id). */
    val resultId: String? = null,
)

/** A pending question persisted with the message so a parked run can resume. */
@Serializable
data class SavedPrompt(
    val kind: String,
    val message: String,
    val preview: String? = null,
    val options: List<String> = emptyList(),
    /** Set for an `ask` checkpoint. */
    val checkpoint: Checkpoint? = null,
)

/**
 * How a run ends (finish(outcome=…)):
 * REPORT – show the answer (Result tray / chat message).
 * QUIET – the agent did something and gets out of the way (call, music, alarm): a short Bead confirmation pill only.
 * HANDOFF – the agent stopped somewhere for the user to continue themselves (checkout, filled form): a small Done bar.
 */
@Serializable
enum class RunOutcome { REPORT, QUIET, HANDOFF }

// ---------------------------------------------------------------------------------------------
// Checkpoints (`ask` tool): a found item + 1–5 typed questions + 1–3 actions; the run pauses on it.
// ---------------------------------------------------------------------------------------------

@Serializable
enum class QuestionType { SINGLE, MULTI, TEXT, NUMBER, YES_NO, RATING, SLIDER, DATE, TIME, COLOR }

@Serializable
data class AskOption(
    val label: String,
    val sublabel: String? = null,
    /** Value returned to the model (defaults to [label]). */
    val value: String? = null,
    /** "#RRGGBB" swatch (COLOR questions, or a colour dot on a chip). */
    val colorHex: String? = null,
    /** Local thumbnail file (element crop / screen crop / fetched https image), resolved by the `ask` tool. */
    val image: String? = null,
) {
    val answer: String get() = value ?: label
}

@Serializable
data class AskQuestion(
    val id: String,
    val type: QuestionType = QuestionType.SINGLE,
    val label: String,
    val options: List<AskOption> = emptyList(),
    val placeholder: String? = null,
    /** Default value as text (multi: comma-separated; yes_no: "true"/"false"). */
    val default: String? = null,
    val min: Double? = null,
    val max: Double? = null,
    val step: Double? = null,
    val required: Boolean = true,
)

@Serializable
data class AskFact(val key: String, val value: String)

/** The found item shown on a checkpoint. */
@Serializable
data class AskCard(
    val title: String,
    val subtitle: String? = null,
    val price: String? = null,
    val facts: List<AskFact> = emptyList(),
    /** Absolute path of the cropped screenshot (JPEG), if any. */
    val imagePath: String? = null,
)

@Serializable
data class Checkpoint(
    val title: String,
    /** Markdown. */
    val message: String = "",
    val card: AskCard? = null,
    val questions: List<AskQuestion> = emptyList(),
    /** 1–3 bottom buttons; the first is primary. */
    val actions: List<String> = listOf("Continue"),
    val appPackage: String? = null,
)

/** A checkpoint and how the user answered it (kept with the run's message; rendered read-only in history). */
@Serializable
data class CheckpointRecord(
    val checkpoint: Checkpoint,
    /** Chosen action ("Continue", "Stop", "reply"); null = dismissed / unanswered. */
    val action: String? = null,
    /** Question id → answer as display text. */
    val answers: Map<String, String> = emptyMap(),
    /** Free text the user typed ("Something else…"). */
    val note: String? = null,
    val at: Long = now(),
)

@Serializable
data class RunReceipt(
    val durationMs: Long = 0,
    val stepCount: Int = 0,
    val tokensIn: Int = 0,
    val tokensOut: Int = 0,
    val costEstimate: Double? = null,
    val appsTouched: List<String> = emptyList(),
    val ruleIds: List<String> = emptyList(),
    val irreversibleActions: List<String> = emptyList(),
)

@Serializable
data class ChatMessage(
    val id: String = newId(),
    val role: Role,
    val text: String,
    val createdAt: Long = now(),
    /** Absolute paths of attached images. */
    val imagePaths: List<String> = emptyList(),
    /** Applets produced or shown in this message. */
    val appletIds: List<String> = emptyList(),
    val steps: List<TaskStep> = emptyList(),
    val actions: List<ActionLog> = emptyList(),
    val error: Boolean = false,
    val model: String? = null,
    /** Collapsed reasoning summary. */
    val thinking: String? = null,
    val proposals: List<Proposal> = emptyList(),
    val quickReplies: List<String> = emptyList(),
    val appliedMemoryIds: List<String> = emptyList(),
    /** Memories saved during this run (Learned chip with Undo). */
    val learnedIds: List<String> = emptyList(),
    /** Non-null when the run stopped because it needs the user. */
    val prompt: SavedPrompt? = null,
    val receipt: RunReceipt? = null,
    /** What the Screen chip attached. */
    val screenThumbPath: String? = null,
    val contextPackage: String? = null,
    /** A user note injected mid-run. */
    val nudge: Boolean = false,
    val source: RunSource = RunSource.OVERLAY,
    /** How the run ended (null = REPORT, also for older messages). */
    val outcome: RunOutcome? = null,
    /** Checkpoints asked during this run, with the user's answers. */
    val checkpoints: List<CheckpointRecord> = emptyList(),
)

@Serializable
data class Conversation(
    val meta: ConversationMeta,
    val messages: List<ChatMessage> = emptyList(),
)

// ---------------------------------------------------------------------------------------------
// Memories, rules, trails
// ---------------------------------------------------------------------------------------------

@Serializable
enum class MemoryKind { FACT, PREFERENCE, RULE, TRAIL }

@Serializable
enum class MemoryScope { GLOBAL, APP, ROUTINE }

@Serializable
enum class MemoryStatus { ACTIVE, SUGGESTED }

@Serializable
data class Memory(
    val id: String = newId(),
    val text: String,
    val kind: MemoryKind = MemoryKind.FACT,
    val scope: MemoryScope = MemoryScope.GLOBAL,
    /** Package name for APP scope, routine id for ROUTINE scope. */
    val target: String? = null,
    val targetLabel: String? = null,
    /** User switch. */
    val enabled: Boolean = true,
    /** SUGGESTED = waiting in the Suggested inbox. */
    val status: MemoryStatus = MemoryStatus.ACTIVE,
    /** Rules: hard = constraint, soft = preference. */
    val hard: Boolean = false,
    /** Always injected. */
    val pinned: Boolean = false,
    val keywords: List<String> = emptyList(),
    /** Set when the rule is an "always allow <verb>" grant in its app. */
    val preApprovedVerb: String? = null,
    val useCount: Int = 0,
    val lastUsedAt: Long? = null,
    val failCount: Int = 0,
    val createdAt: Long = now(),
    val updatedAt: Long = now(),
    val fromAi: Boolean = false,
    val sourceConversationId: String? = null,
)

// ---------------------------------------------------------------------------------------------
// Actions (code type Routine)
// ---------------------------------------------------------------------------------------------

@Serializable
enum class ScheduleType { NONE, ONCE, DAILY, WEEKLY, INTERVAL }

@Serializable
data class Schedule(
    val type: ScheduleType = ScheduleType.NONE,
    val hour: Int = 8,
    val minute: Int = 0,
    /** 1 = Monday ... 7 = Sunday (java.time.DayOfWeek values). */
    val daysOfWeek: List<Int> = emptyList(),
    /** >= 15. */
    val intervalMinutes: Int = 60,
    val atEpochMs: Long = 0,
    val wifiOnly: Boolean = false,
    val chargingOnly: Boolean = false,
    val minBattery: Int = 0,
    /** Window during which a deferred screen run may still start at unlock. */
    val graceMinutes: Int = 60,
    /** Computed next run, for lists. */
    val nextRunAt: Long? = null,
)

@Serializable
enum class RunMode { BACKGROUND, SCREEN, AUTO }

@Serializable
enum class NotifyMode { ALWAYS, ON_CHANGE, SILENT }

@Serializable
enum class Leash { FREE_REIN, ASK_RISKY, ASK_FIRST }

@Serializable
data class RoutineInput(
    val key: String,
    val label: String,
    val default: String = "",
    val options: List<String> = emptyList(),
    val askEachRun: Boolean = false,
)

@Serializable
data class InstructionVersion(
    val instructions: String,
    val at: Long = now(),
    val byAi: Boolean = false,
)

@Serializable
data class Routine(
    val id: String = newId(),
    val name: String,
    val emoji: String = "⚡",
    val description: String = "",
    /** Natural-language instructions; `{key}` tokens are replaced by [inputs]. */
    val instructions: String,
    val inputs: List<RoutineInput> = emptyList(),
    val schedule: Schedule = Schedule(),
    val mode: RunMode = RunMode.AUTO,
    val notifyMode: NotifyMode = NotifyMode.ALWAYS,
    /** Single source of truth for applet data push; first is primary. */
    val appletIds: List<String> = emptyList(),
    /** Packages where it is suggested in Chat. */
    val contextApps: List<String> = emptyList(),
    /** Per-Action override (null = inherit). */
    val leash: Leash? = null,
    val provider: ProviderId? = null,
    val model: String? = null,
    val thinking: ThinkingLevel? = null,
    /** Previous instructions (newest last). */
    val versions: List<InstructionVersion> = emptyList(),
    val enabled: Boolean = true,
    val pinned: Boolean = false,
    /** Shelf membership and order (null = not on Shelf). */
    val shelfOrder: Int? = null,
    val createdAt: Long = now(),
    val createdByAi: Boolean = false,
    val sourceConversationId: String? = null,
    val runCount: Int = 0,
    val lastRunAt: Long? = null,
    val lastStatus: StepStatus? = null,
    val lastDurationMs: Long? = null,
    val lastResult: String? = null,
    val lastResultHash: String? = null,
    val lastConversationId: String? = null,
)

// ---------------------------------------------------------------------------------------------
// Applets (Film Kit)
// ---------------------------------------------------------------------------------------------

@Serializable
data class AppletVersion(val html: String, val at: Long = now(), val note: String = "")

@Serializable
data class Applet(
    val id: String = newId(),
    val name: String,
    val emoji: String = "✨",
    val description: String = "",
    /** One HTML fragment (Film Kit). Host injects film.css/film.js, theme tokens and the Fitz bridge. */
    val html: String,
    /** film | ledger | paper | arcade (LATER: terminal, clay, neon). Empty = default from settings. */
    val theme: String = "",
    val kitVersion: Int = 1,
    /** Not yet kept (made in chat, purged with its conversation). */
    val draft: Boolean = true,
    val availableToAi: Boolean = true,
    /** Persistent JSON state written by the applet (Fitz.state). */
    val stateJson: String = "{}",
    /** Last payload pushed by its Action (Fitz.input), separate from user state. */
    val inputJson: String = "null",
    val inputUpdatedAt: Long? = null,
    /** Default params (Fitz.params). */
    val paramsJson: String = "{}",
    val allowedHosts: List<String> = emptyList(),
    val canAsk: Boolean = true,
    val askDailyLimit: Int = 20,
    val canRun: Boolean = true,
    val canNotify: Boolean = false,
    val refreshMinutes: Int? = null,
    val heightDp: Int = 360,
    val versions: List<AppletVersion> = emptyList(),
    /** The Action that Refresh runs. */
    val refreshRoutineId: String? = null,
    val pinned: Boolean = false,
    val shelfOrder: Int? = null,
    val thumbnailPath: String? = null,
    val sourceConversationId: String? = null,
    val lastOpenedAt: Long? = null,
    val lastError: String? = null,
    val createdAt: Long = now(),
    val updatedAt: Long = now(),
)
