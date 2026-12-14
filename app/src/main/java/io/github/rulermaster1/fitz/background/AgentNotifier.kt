package io.github.rulermaster1.fitz.background

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import io.github.rulermaster1.fitz.R
import io.github.rulermaster1.fitz.agent.AgentPhase
import io.github.rulermaster1.fitz.agent.AgentUiState
import io.github.rulermaster1.fitz.agent.BackgroundPrompt
import io.github.rulermaster1.fitz.agent.RiskLevel
import io.github.rulermaster1.fitz.agent.PromptKind
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.agent.UiMode
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.NotifyMode
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.data.StepStatus
import io.github.rulermaster1.fitz.ui.HubActivity
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Notifications (DESIGN §3.9): Working (ongoing, low), Results, Needs you (high), Scheduled.
 * Observes the engine and posts only when the overlay isn't already showing the run. ≤ 1 update per second.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
object AgentNotifier {
    const val CH_WORKING = "working"
    const val CH_RESULTS = "results"
    const val CH_NEEDS = "needs_you"
    const val CH_SCHEDULED = "scheduled"

    const val WORKING_ID = 4101
    const val NEEDS_ID = 4102
    private const val RESULT_BASE = 6000
    private const val SCHEDULED_BASE = 9000
    private const val BG_NEEDS_BASE = 7000

    const val KEY_REPLY = "reply_text"

    private lateinit var app: Application
    private var lastResultRun: String? = null
    private var lastPromptId: String? = null
    private var workingPosted = false
    /** Background prompt id → parked flag of the notification currently posted for it. */
    private val bgPosted = HashMap<String, Boolean>()

    fun init(app: Application) {
        this.app = app
        createChannels(app)
        Graph.scope.launch(Dispatchers.Main) {
            // The tick re-checks overlay visibility / screen state (not flows) while a run is live, so pressing Home
            // or the screen turning off mid-run surfaces the Working notification within ~1.5 s.
            val tick = Graph.engine.state.map { it.running }.distinctUntilChanged().flatMapLatest { running ->
                if (running) flow { while (true) { emit(System.nanoTime()); delay(1500) } } else flowOf(0L)
            }
            combine(Graph.engine.state, Graph.overlayVisible, tick) { s, v, _ -> s to v }
                .conflate()
                .collect { (s, chatVisible) ->
                    runCatching { handle(s, chatVisible) }
                    delay(1000)
                }
        }
        // Background-run questions: one Needs-you notification each, answered inline; cancelled once answered / gone.
        Graph.scope.launch(Dispatchers.Main) {
            Graph.engine.backgroundPrompts.collect { list -> runCatching { handleBackground(list) } }
        }
    }

    fun bgNeedsId(promptId: String) = BG_NEEDS_BASE + (promptId.hashCode() and 0x7ff)

    private fun handleBackground(list: List<BackgroundPrompt>) {
        val nm = NotificationManagerCompat.from(app)
        val live = list.associateBy { it.prompt.id }
        bgPosted.keys.filter { it !in live }.forEach { id -> nm.cancel(bgNeedsId(id)); bgPosted.remove(id) }
        for (bp in list) {
            if (bgPosted[bp.prompt.id] == bp.parked) continue
            notify(bgNeedsId(bp.prompt.id), backgroundNeedsYou(bp))
            bgPosted[bp.prompt.id] = bp.parked
        }
    }

    private fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_WORKING, "Working", NotificationManager.IMPORTANCE_LOW).apply { description = "Progress while Fitz works in the background"; setShowBadge(false) },
                NotificationChannel(CH_RESULTS, "Results", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Answers from finished runs" },
                NotificationChannel(CH_NEEDS, "Needs you", NotificationManager.IMPORTANCE_HIGH).apply { description = "Questions and confirmations from a run" },
                NotificationChannel(CH_SCHEDULED, "Scheduled", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Scheduled Actions waiting for you" },
            ),
        )
    }

    /** The user can see the run on screen right now (chat, Bead or tray attached AND the display on/unlocked). */
    private fun overlayShowing(s: AgentUiState, chatVisible: Boolean): Boolean {
        val pm = app.getSystemService(android.os.PowerManager::class.java)
        val km = app.getSystemService(android.app.KeyguardManager::class.java)
        val screenUsable = pm?.isInteractive != false && km?.isKeyguardLocked != true
        if (!screenUsable) return false
        return chatVisible || (Graph.overlay?.isShowing == true && s.mode != UiMode.BACKGROUND)
    }

    private var lastWorkingKey: String? = null

    private fun handle(s: AgentUiState, chatVisible: Boolean) {
        val showing = overlayShowing(s, chatVisible)
        val nm = NotificationManagerCompat.from(app)

        // Working
        if (s.running && !showing) {
            val key = listOf(runName(s), s.phase, s.paused, s.pausedReason, s.beadText, s.doneCount, s.tasks.map { it.status to it.title }).toString()
            if (!workingPosted || key != lastWorkingKey) { notify(WORKING_ID, working(s)); workingPosted = true; lastWorkingKey = key }
        } else if (workingPosted) { nm.cancel(WORKING_ID); workingPosted = false; lastWorkingKey = null }

        // Needs you
        val p = s.prompt
        if (s.phase == AgentPhase.WAITING_USER && p != null && !showing) {
            if (lastPromptId != p.id) { notify(NEEDS_ID, needsYou(s)); lastPromptId = p.id }
        } else if (lastPromptId != null) { nm.cancel(NEEDS_ID); lastPromptId = null }

        // Results
        val runKey = s.runId ?: s.conversationId
        val finished = (s.phase == AgentPhase.DONE || s.phase == AgentPhase.ERROR) && runKey != null
        if (finished && runKey != lastResultRun) {
            lastResultRun = runKey
            val background = s.mode == UiMode.BACKGROUND || s.source == RunSource.SCHEDULE
            if (!showing || background) postResult(s)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Builders
    // -----------------------------------------------------------------------------------------

    private fun runName(s: AgentUiState): String =
        s.routineId?.let { Graph.routines.get(it)?.name }
            ?: s.conversationId?.let { Graph.conversations.meta(it)?.title }?.takeIf { it.isNotBlank() && it != "New chat" }
            ?: "Fitz"

    private fun phaseColor(p: AgentPhase): Int = when (p) {
        AgentPhase.THINKING -> Spectrum.Brass
        AgentPhase.ACTING -> Spectrum.Brass
        AgentPhase.WAITING_USER -> androidx.compose.ui.graphics.Color(0xFFFF9F1C)
        AgentPhase.PAUSED -> androidx.compose.ui.graphics.Color(0xFF8189A3)
        AgentPhase.ERROR -> androidx.compose.ui.graphics.Color(0xFFFF4D6A)
        AgentPhase.DONE -> androidx.compose.ui.graphics.Color(0xFF0FA877)
        AgentPhase.IDLE -> Spectrum.Brass
    }.toArgb()

    private fun base(ctx: Context, channel: String) = NotificationCompat.Builder(ctx, channel).setSmallIcon(R.drawable.ic_stat_fitz)

    /** Shown by the background worker before the engine state arrives. */
    fun workingPlaceholder(ctx: Context, name: String): Notification =
        base(ctx, CH_WORKING).setContentTitle(name).setContentText("Starting…").setOngoing(true).setSilent(true)
            .setColor(Spectrum.Brass.toArgb()).setProgress(0, 0, true).setCategory(NotificationCompat.CATEGORY_PROGRESS).build()

    private fun working(s: AgentUiState): Notification {
        val name = runName(s)
        val title = if (s.tasks.isNotEmpty()) "$name · ${s.currentTaskNumber.coerceAtLeast(1)} of ${s.tasks.size}" else name
        val style = NotificationCompat.InboxStyle().setBigContentTitle(title)
        s.tasks.take(8).forEach { t ->
            val glyph = when (t.status) { StepStatus.DONE -> "✓"; StepStatus.RUNNING -> "▸"; StepStatus.FAILED -> "✕"; StepStatus.SKIPPED -> "–"; StepStatus.PENDING -> "○" }
            style.addLine("$glyph  ${t.title}")
        }
        val b = base(app, CH_WORKING)
            .setContentTitle(title)
            .setContentText(statusLine(s))
            .setStyle(style)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setColor(phaseColor(s.phase))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openIntent(s.conversationId))
        if (s.tasks.isNotEmpty()) b.setProgress(s.tasks.size, s.doneCount, false) else b.setProgress(0, 0, true)
        b.addAction(0, "Stop", receiver(NotificationActionReceiver.ACTION_STOP, 1))
        if (s.paused) b.addAction(0, "Resume", receiver(NotificationActionReceiver.ACTION_RESUME, 2))
        else b.addAction(0, "Pause", receiver(NotificationActionReceiver.ACTION_PAUSE, 3))
        b.addAction(0, "Open", openIntent(s.conversationId))
        return b.build()
    }

    /** "Opening Gmail", or why it is paused and how to continue. */
    private fun statusLine(s: AgentUiState): String = when {
        s.paused && s.pausedReason == "touch" -> "Paused — you touched the screen. Tap Resume to continue."
        s.paused -> "Paused. Tap Resume to continue."
        s.phase == AgentPhase.PAUSED && s.pausedReason != null -> "Paused · ${s.pausedReason}"
        else -> s.beadText
    }

    private fun needsYou(s: AgentUiState): Notification {
        val p = s.prompt!!
        if (p.kind == PromptKind.CHECKPOINT) return checkpointNotification(p, runName(s), s.conversationId, NEEDS_CODE_BASE, parked = false)
        val text = listOfNotNull(p.message, p.preview?.let { "“$it”" }).joinToString("\n")
        val b = base(app, CH_NEEDS)
            .setContentTitle(runName(s))
            .setContentText(p.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setColor(phaseColor(AgentPhase.WAITING_USER))
            .setAutoCancel(true)
            .setContentIntent(openIntent(s.conversationId))
        when (p.kind) {
            PromptKind.CONFIRM -> {
                b.addAction(0, p.confirmLabel, answerIntent(p.id, "yes", 10))
                b.addAction(0, p.declineLabel, answerIntent(p.id, "no", 11))
            }
            PromptKind.INPUT -> {
                if (p.options.isNotEmpty() && p.options.size <= 2 && !p.secret) p.options.forEachIndexed { i, o -> b.addAction(0, o, answerIntent(p.id, o, 20 + i)) }
                if (!p.secret) {
                    val ri = RemoteInput.Builder(KEY_REPLY).setLabel("Answer").build()
                    val pi = PendingIntent.getBroadcast(
                        app, 30, Intent(app, NotificationActionReceiver::class.java).setAction(NotificationActionReceiver.ACTION_ANSWER).putExtra(NotificationActionReceiver.EXTRA_PROMPT, p.id),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    )
                    b.addAction(NotificationCompat.Action.Builder(0, "Answer", pi).addRemoteInput(ri).setAllowGeneratedReplies(false).build())
                }
            }
            PromptKind.HANDOFF, PromptKind.CHECKPOINT -> Unit
        }
        b.addAction(0, "Open", openIntent(s.conversationId))
        return b.build()
    }

    /**
     * Needs you for a background run (DESIGN §3.9): CONFIRM answers inline with its verb buttons, INPUT by reply
     * (+ up to 3 options as chips, 2 as buttons). PAYMENT / HANDOFF / masked input only offer "Open" — they are
     * never answered from a notification. Body tap opens the overlay on the conversation.
     */
    private fun backgroundNeedsYou(bp: BackgroundPrompt): Notification {
        val p = bp.prompt
        val conv = bp.conversationId
        if (p.kind == PromptKind.CHECKPOINT && !bp.openRequired) return checkpointNotification(p, bp.title, conv, (p.id.hashCode() and 0xfff) * 8, bp.parked, bp.at)
        val payment = p.risk == RiskLevel.PAYMENT
        val lead = when {
            payment -> "Open Fitz to approve: ${p.message}"
            p.kind == PromptKind.HANDOFF -> "Your turn: ${p.message}"
            bp.parked -> "Waiting for you: ${p.message}"
            else -> p.message
        }
        val big = listOfNotNull(lead, p.preview?.takeIf { it.isNotBlank() }?.let { "“${it.take(1500)}”" }).joinToString("\n")
        val code = (p.id.hashCode() and 0xfff) * 8
        val b = base(app, CH_NEEDS)
            .setContentTitle(bp.title)
            .setContentText(lead)
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setColor(phaseColor(AgentPhase.WAITING_USER))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setWhen(bp.at).setShowWhen(true)
            .setContentIntent(openIntent(conv))
        if (bp.parked) b.setSubText("Unfinished")
        when {
            bp.openRequired -> b.addAction(0, if (payment) "Open to approve" else "Open", openIntent(conv))
            p.kind == PromptKind.CONFIRM -> {
                b.addAction(0, p.confirmLabel, answerIntent(p.id, "yes", code + 1))
                b.addAction(0, p.declineLabel, answerIntent(p.id, "no", code + 2))
                b.addAction(0, "Open", openIntent(conv))
            }
            p.kind == PromptKind.INPUT -> {
                val opts = p.options.filter { it.isNotBlank() }
                opts.take(2).forEachIndexed { i, o -> b.addAction(0, o.take(30), answerIntent(p.id, o, code + 3 + i)) }
                val ri = RemoteInput.Builder(KEY_REPLY).setLabel(p.message.take(60)).apply {
                    if (opts.isNotEmpty()) setChoices(opts.take(3).toTypedArray<CharSequence>())
                }.build()
                val pi = PendingIntent.getBroadcast(
                    app, code + 6,
                    Intent(app, NotificationActionReceiver::class.java).setAction(NotificationActionReceiver.ACTION_ANSWER)
                        .putExtra(NotificationActionReceiver.EXTRA_PROMPT, p.id),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                b.addAction(NotificationCompat.Action.Builder(0, "Reply", pi).addRemoteInput(ri).setAllowGeneratedReplies(false).build())
            }
            else -> b.addAction(0, "Open", openIntent(conv))
        }
        return b.build()
    }

    /**
     * A checkpoint (`ask`) as a Needs-you notification: title + message (+ the item and price); up to 2 buttons from the
     * first single-choice question (answered with the primary action) or else from the actions; Reply for free text.
     * Tapping opens the overlay on the conversation, where the full checkpoint is answerable.
     */
    private fun checkpointNotification(p: io.github.rulermaster1.fitz.agent.UserPrompt, title: String, conv: String?, code: Int, parked: Boolean, at: Long = System.currentTimeMillis()): Notification {
        val cp = p.checkpoint
        val lead = if (parked) "Waiting for you: ${p.message}" else p.message
        val big = listOfNotNull(
            lead,
            cp?.card?.let { c -> listOfNotNull(c.title, c.price).joinToString(" · ") },
            cp?.message?.takeIf { it.isNotBlank() }?.take(600),
            cp?.questions?.takeIf { it.isNotEmpty() }?.joinToString(" · ") { it.label }?.let { "Asks: $it" },
        ).joinToString("\n")
        val b = base(app, CH_NEEDS)
            .setContentTitle(title)
            .setContentText(lead)
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setColor(phaseColor(AgentPhase.WAITING_USER))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setWhen(at).setShowWhen(true)
            .setContentIntent(openIntent(conv))
        cp?.card?.imagePath?.let { path -> runCatching { android.graphics.BitmapFactory.decodeFile(path) }.getOrNull() }?.let { b.setLargeIcon(it) }
        if (parked) b.setSubText("Unfinished")
        val primary = cp?.actions?.firstOrNull() ?: "Continue"
        val single = cp?.questions?.firstOrNull { it.type == io.github.rulermaster1.fitz.data.QuestionType.SINGLE && it.options.isNotEmpty() }
        val onlyQuestion = cp != null && cp.questions.size <= 1
        if (single != null && onlyQuestion) {
            single.options.take(2).forEachIndexed { i, o ->
                val json = io.github.rulermaster1.fitz.agent.CheckpointAnswer.encode(primary, mapOf(single.id to kotlinx.serialization.json.JsonPrimitive(o.answer)))
                b.addAction(0, o.label.take(30), answerIntent(p.id, json, code + 1 + i))
            }
        } else if (cp != null && cp.questions.all { !it.required }) {
            cp.actions.take(2).forEachIndexed { i, a ->
                b.addAction(0, a.take(30), answerIntent(p.id, io.github.rulermaster1.fitz.agent.CheckpointAnswer.encode(a, emptyMap()), code + 1 + i))
            }
        }
        val ri = RemoteInput.Builder(KEY_REPLY).setLabel(p.message.take(60)).build()
        val pi = PendingIntent.getBroadcast(
            app, code + 6,
            Intent(app, NotificationActionReceiver::class.java).setAction(NotificationActionReceiver.ACTION_ANSWER).putExtra(NotificationActionReceiver.EXTRA_PROMPT, p.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        b.addAction(NotificationCompat.Action.Builder(0, "Reply", pi).addRemoteInput(ri).setAllowGeneratedReplies(false).build())
        return b.build()
    }

    private const val NEEDS_CODE_BASE = 40

    private fun postResult(s: AgentUiState) {
        val conv = s.conversationId ?: return
        // A parked background run already has its Needs-you notification.
        if (Graph.engine.backgroundPrompts.value.any { it.conversationId == conv }) return
        val routine: Routine? = s.routineId?.let { Graph.routines.get(it) }
        val text = (if (s.phase == AgentPhase.ERROR) s.error ?: s.result else s.result ?: s.error)?.trim().orEmpty()
        if (text.isEmpty()) return
        if (routine != null) {
            if (routine.notifyMode == NotifyMode.SILENT) return
            if (routine.notifyMode == NotifyMode.ON_CHANGE) {
                val prefs = app.getSharedPreferences("notify_hash", Context.MODE_PRIVATE)
                val h = text.hashCode().toString()
                val prev = prefs.getString(routine.id, null)
                prefs.edit().putString(routine.id, h).apply()
                if (prev == h) return
            }
        }
        val title = routine?.let { "${it.emoji} ${it.name}" } ?: runName(s).takeIf { it != "Fitz" } ?: text.lineSequence().first().take(60)
        val ri = RemoteInput.Builder(KEY_REPLY).setLabel("Reply").build()
        val replyPi = PendingIntent.getBroadcast(
            app, conv.hashCode() and 0xffff,
            Intent(app, NotificationActionReceiver::class.java).setAction(NotificationActionReceiver.ACTION_REPLY).putExtra(NotificationActionReceiver.EXTRA_CONVERSATION, conv),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val thumb = s.resultAppletIds.firstOrNull()?.let { Graph.applets.get(it)?.thumbnailPath }
            ?.let { path -> runCatching { android.graphics.BitmapFactory.decodeFile(path) }.getOrNull() }
        val style: NotificationCompat.Style = if (thumb != null) NotificationCompat.BigPictureStyle().bigPicture(thumb).setSummaryText(text.take(240))
        else NotificationCompat.BigTextStyle().bigText(text.take(4000))
        val n = base(app, CH_RESULTS)
            .setContentTitle(title)
            .setContentText(text.lineSequence().firstOrNull { it.isNotBlank() }?.take(120))
            .setStyle(style)
            .setColor(phaseColor(s.phase))
            .setAutoCancel(true)
            .setContentIntent(openIntent(conv))
            .addAction(0, "Open", openIntent(conv))
            .addAction(NotificationCompat.Action.Builder(0, "Reply", replyPi).addRemoteInput(ri).build())
            .build()
        notify(resultId(conv), n)
    }

    fun resultId(conversationId: String) = RESULT_BASE + (conversationId.hashCode() and 0x7ff)

    fun postScheduled(ctx: Context, r: Routine) {
        val id = SCHEDULED_BASE + (r.id.hashCode() and 0x7ff)
        val n = base(ctx, CH_SCHEDULED)
            .setContentTitle("Ready: ${r.name}")
            .setContentText("Runs when you unlock, or run it now.")
            .setColor(Spectrum.Brass.toArgb())
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(0, "Run now", routineIntent(ctx, NotificationActionReceiver.ACTION_RUN_NOW, r.id, 1))
            .addAction(0, "Skip", routineIntent(ctx, NotificationActionReceiver.ACTION_SKIP, r.id, 2))
            .build()
        notify(id, n, ctx)
    }

    fun cancelScheduled(ctx: Context, routineId: String) =
        NotificationManagerCompat.from(ctx).cancel(SCHEDULED_BASE + (routineId.hashCode() and 0x7ff))

    // -----------------------------------------------------------------------------------------
    // Intents
    // -----------------------------------------------------------------------------------------

    /** Activity PendingIntent (no trampoline): HubActivity summons the overlay on this conversation. */
    fun openIntent(conversationId: String?, ctx: Context = app): PendingIntent {
        val i = Intent(ctx, HubActivity::class.java)
            .setAction(HubActivity.ACTION_SUMMON)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(HubActivity.EXTRA_SOURCE, RunSource.NOTIFICATION.name)
            .apply { if (conversationId != null) putExtra(HubActivity.EXTRA_CONVERSATION, conversationId) }
        return PendingIntent.getActivity(ctx, (conversationId?.hashCode() ?: 0) and 0xffff, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun receiver(action: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(app, code, Intent(app, NotificationActionReceiver::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun answerIntent(promptId: String, answer: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            app, code,
            Intent(app, NotificationActionReceiver::class.java).setAction(NotificationActionReceiver.ACTION_ANSWER)
                .putExtra(NotificationActionReceiver.EXTRA_PROMPT, promptId).putExtra(NotificationActionReceiver.EXTRA_ANSWER, answer),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun routineIntent(ctx: Context, action: String, routineId: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, (routineId.hashCode() and 0xfff) * 4 + code,
            Intent(ctx, NotificationActionReceiver::class.java).setAction(action).putExtra(NotificationActionReceiver.EXTRA_ROUTINE, routineId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    @android.annotation.SuppressLint("MissingPermission")
    private fun notify(id: Int, n: Notification, ctx: Context = app) {
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return
        runCatching { nm.notify(id, n) }
    }

    internal fun cancel(ctx: Context, id: Int) = NotificationManagerCompat.from(ctx).cancel(id)
}
