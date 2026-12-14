package io.github.rulermaster1.fitz.overlay

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings as SysSettings
import android.view.RoundedCorner
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.github.rulermaster1.fitz.agent.AgentPhase
import io.github.rulermaster1.fitz.agent.AgentUiState
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.agent.ScreenHost
import io.github.rulermaster1.fitz.agent.TouchMark
import io.github.rulermaster1.fitz.agent.TrayKind
import io.github.rulermaster1.fitz.agent.UiMode
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppPolicyLevel
import io.github.rulermaster1.fitz.data.BeadEdge
import io.github.rulermaster1.fitz.data.StepStatus
import io.github.rulermaster1.fitz.data.RunOutcome
import io.github.rulermaster1.fitz.data.SummonEffect
import io.github.rulermaster1.fitz.data.ScreenSide
import io.github.rulermaster1.fitz.device.FitzAccessibilityService
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.voice.Speaker
import io.github.rulermaster1.fitz.voice.VoiceInput
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private const val NOTIF_ASKED = "notif_permission_asked"

/** Quiet time after the last agent gesture before a hopped Bead glides home. */
private const val BEAD_RETURN_SETTLE_MS = 500L

/** Most attachments staged in the composer at once. */
private const val MAX_ATTACHMENTS = 8
/** Text-like attachments are inlined into the message up to this many bytes. */
private const val INLINE_TEXT_BYTES = 8 * 1024

/**
 * Owns every overlay window (DESIGN §3.1) and implements [ScreenHost] for the engine. Windows are created on demand
 * and removed when unused: idle = zero windows, zero animations. All window work happens on the main thread.
 */
class OverlayController(private val service: AccessibilityService) : ScreenHost {

    internal val model = OverlayModel()
    private val wm = service.getSystemService(WindowManager::class.java)
    private val power = service.getSystemService(PowerManager::class.java)
    private val main = AndroidUiDispatcher.Main
    private val scope = CoroutineScope(SupervisorJob() + main)
    internal val haptics = Haptics(service)
    internal val voice = VoiceInput(service)
    private val speaker = Speaker(service)
    internal val uri = OverlayUriHandler(service) { dismiss() }
    internal val context: Context get() = service
    internal val density: Float get() = service.resources.displayMetrics.density

    private enum class Surface { NONE, CHAT, PHONE, TRAY }
    private var surface = Surface.NONE
    private val transition = Mutex()

    private var backdropWin: OverlayWindow? = null
    private var chatWin: OverlayWindow? = null
    private var haloWin: OverlayWindow? = null
    private var beadWin: OverlayWindow? = null
    private var tasksWin: OverlayWindow? = null
    private var trayWin: OverlayWindow? = null
    private var modalWin: OverlayWindow? = null

    private val _ime = MutableStateFlow(false)
    override val imeFocused: StateFlow<Boolean> = _ime.asStateFlow()
    private val focused = HashSet<String>()
    private val _touched = MutableSharedFlow<Long>(extraBufferCapacity = 4)
    override val userTouched: Flow<Long> = _touched.asSharedFlow()
    @Volatile private var lastAgentGestureAt = 0L

    private var beadAnchor = Offset.Zero
    /** Where the Bead lives when it is not hopping out of the way (null = beadAnchor is home). */
    private var beadHome: Offset? = null
    private var beadReturnJob: Job? = null
    private var countdownResult: CompletableDeferred<Boolean>? = null
    private var haloRemoval: Job? = null
    private var reconcileJob: Job? = null
    private var phoneIdleJob: Job? = null
    private var snapshotUsed = false
    /** True while re-summoning after the attachment picker (suppresses listen-on-summon). */
    private var resumingFromPicker = false
    private var lastTouchAt = 0L

    override val isShowing: Boolean
        get() = listOf(backdropWin, chatWin, haloWin, beadWin, tasksWin, trayWin, modalWin).any { it?.attached == true }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_SCREEN_OFF -> model.screenOn = false
                Intent.ACTION_SCREEN_ON -> model.screenOn = true
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> refreshReduce()
                // Home / Recents close the chat like any assistant; a phone-mode run keeps its Halo + Bead.
                @Suppress("DEPRECATION") Intent.ACTION_CLOSE_SYSTEM_DIALOGS -> {
                    val reason = i.getStringExtra("reason")
                    if ((reason == "homekey" || reason == "recentapps") && surface == Surface.CHAT) dismiss()
                }
            }
        }
    }

    private val config = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            refreshMetrics()
            if (beadWin != null && model.countdown == null) { beadReturnJob?.cancel(); beadHome = null; beadAnchor = defaultBeadAnchor(); positionBead() }
        }
        @Deprecated("Deprecated in Java") override fun onLowMemory() = Unit
    }

    init {
        scope.launch { Graph.settings.state.collect { model.settings = it } }
        scope.launch { Graph.engine.state.collect { onEngine(it) } }
        scope.launch { voice.status.collect { model.listening = it == VoiceInput.Status.LISTENING || it == VoiceInput.Status.TRANSCRIBING || it == VoiceInput.Status.CLEANING } }
        scope.launch { voice.partial.collect { model.partial = it } }
        scope.launch { voice.rms.collect { model.rms = it } }
        runCatching {
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                @Suppress("DEPRECATION") addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) service.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
            else service.registerReceiver(receiver, f)
        }
        service.registerComponentCallbacks(config)
        refreshMetrics()
    }

    // =========================================================================================================
    // Contract (CONTRACTS.md)
    // =========================================================================================================

    /** Remove chat windows (runs continue in phone/background mode). */
    fun dismiss() {
        scope.launch { transition.withLock { doDismiss() }; reconcileSoon() }
    }

    fun destroy() {
        countdownResult?.complete(false)
        voice.destroy()
        speaker.shutdown()
        listOf(backdropWin, chatWin, haloWin, beadWin, tasksWin, trayWin, modalWin).forEach { it?.remove() }
        backdropWin = null; chatWin = null; haloWin = null; beadWin = null; tasksWin = null; trayWin = null; modalWin = null
        surface = Surface.NONE
        Graph.overlayVisible.value = false
        runCatching { service.unregisterReceiver(receiver) }
        runCatching { service.unregisterComponentCallbacks(config) }
        setImeFocused(clear = true)
        scope.cancel()
    }

    fun openConversation(conversationId: String) {
        scope.launch {
            if (surface == Surface.CHAT) setConversation(conversationId)
            else summon(RunSource.NOTIFICATION, conversationId)
        }
    }

    // =========================================================================================================
    // ScreenHost
    // =========================================================================================================

    override fun summon(source: RunSource, conversationId: String?) {
        scope.launch { transition.withLock { doSummon(source, conversationId) }; reconcileSoon() }
    }

    override suspend fun enterPhoneMode() = withContext(main) {
        transition.withLock { doEnterPhone() }
        reconcileSoon()
    }

    override suspend fun enterChatMode() = withContext(main) {
        transition.withLock { doEnterChat(null) }
        reconcileSoon()
    }

    override suspend fun enterTrayMode(kind: TrayKind) = withContext(main) {
        transition.withLock { doEnterTray(kind) }
        reconcileSoon()
    }

    override fun showTouch(mark: TouchMark) {
        lastAgentGestureAt = SystemClock.uptimeMillis()
        scope.launch {
            if (mark.at == lastTouchAt) return@launch
            lastTouchAt = mark.at
            model.lastActionAt = System.nanoTime()
            if (!model.settings.showTouches || surface == Surface.NONE) return@launch
            ensureHalo()
            model.touches += GhostTouch(mark, System.nanoTime())
        }
    }

    override suspend fun avoid(rect: Rect) = withContext(main) {
        lastAgentGestureAt = SystemClock.uptimeMillis()
        beadReturnJob?.cancel()
        val pad = (8 * density).toInt()
        val target = Rect(rect).apply { inset(-pad, -pad) }
        // The task sheet's scrim covers the whole screen: hold the gesture until the user closes it (or it
        // auto-collapses). Never tap through the user's open menu.
        if (model.taskListOpen || tasksWin != null) {
            androidx.compose.runtime.snapshotFlow { model.taskListOpen }.first { !it }
            while (tasksWin != null) delay(30)
        }
        if (trayWin?.screenRect()?.let { Rect.intersects(it, target) } == true && !model.trayCollapsed) {
            model.trayCollapsed = true
            model.trayKeepMenu = false
            awaitFrames(4)
        }
        if (beadWin?.screenRect()?.let { Rect.intersects(it, target) } == true) hop(target)
        awaitFrames(2)
        lastAgentGestureAt = SystemClock.uptimeMillis()
        scheduleBeadReturn()
    }

    /**
     * After a hop the Bead goes home once the gesture finished and the screen settled (~500 ms without agent
     * gestures), along a short Bounce arc. Another avoid() cancels and re-schedules it.
     */
    private fun scheduleBeadReturn() {
        val home = beadHome ?: return
        beadReturnJob?.cancel()
        beadReturnJob = scope.launch {
            while (true) {
                val quiet = SystemClock.uptimeMillis() - lastAgentGestureAt
                if (quiet >= BEAD_RETURN_SETTLE_MS) break
                delay(BEAD_RETURN_SETTLE_MS - quiet + 20)
            }
            if (beadWin == null || beadHome != home) return@launch
            glideBead(home, arc = true)
            if (beadHome == home) beadHome = null
        }
    }

    override suspend fun beginCapture() = withContext(main) {
        model.beadHidden = true
        model.captureDim = 0.2f
        awaitFrames(2)
    }

    override fun endCapture() {
        scope.launch {
            delay(60)
            model.beadHidden = false
            model.captureDim = 1f
        }
    }

    override suspend fun showCountdown(routineId: String, seconds: Int): Boolean = withContext(main) {
        val r = Graph.routines.get(routineId)
        val result = CompletableDeferred<Boolean>()
        transition.withLock {
            refreshMetrics()
            countdownResult?.complete(false)
            countdownResult = result
            model.countdown = CountdownUi(routineId, r?.name ?: "Action", r?.emoji ?: "⚡", seconds, SystemClock.uptimeMillis())
            beadAnchor = defaultBeadAnchor()
            ensureBead()
        }
        val ok = withTimeoutOrNull(seconds * 1000L) { result.await() } ?: true
        countdownResult = null
        model.countdown = null
        if (!ok && surface != Surface.PHONE) removeBead()
        ok
    }

    internal fun countdownAnswer(proceed: Boolean) { countdownResult?.complete(proceed) }

    // =========================================================================================================
    // IME
    // =========================================================================================================

    internal fun wantIme(win: Win) {
        when (win) {
            Win.TASKS -> tasksWin?.setFocusable(true)
            Win.TRAY -> trayWin?.setFocusable(true)
            else -> Unit
        }
    }

    internal fun fieldFocus(win: Win, key: String, focused: Boolean) {
        val k = "${win.name}:$key"
        if (focused) this.focused += k else this.focused -= k
        if (!focused && this.focused.none { it.startsWith(win.name) }) {
            when (win) {
                Win.TASKS -> tasksWin?.setFocusable(false)
                Win.TRAY -> trayWin?.setFocusable(false)
                else -> Unit
            }
        }
        setImeFocused()
    }

    private fun setImeFocused(clear: Boolean = false) {
        if (clear) focused.clear()
        _ime.value = focused.isNotEmpty()
    }

    private fun clearWindowFocus(win: Win) {
        focused.removeAll { it.startsWith(win.name) }
        setImeFocused()
    }

    // =========================================================================================================
    // Engine state → surfaces
    // =========================================================================================================

    private fun onEngine(s: AgentUiState) {
        val prev = model.engine
        model.engine = s
        if (prev.phase != AgentPhase.DONE && s.phase == AgentPhase.DONE) doneAt = SystemClock.uptimeMillis()
        val visible = surface != Surface.NONE
        val bg = isBackground(s)
        if (visible && !bg) {
            val prevDone = prev.tasks.count { it.status == StepStatus.DONE }
            val nowDone = s.tasks.count { it.status == StepStatus.DONE }
            if (nowDone > prevDone && prev.runId == s.runId) haptics.taskDone()
            if (prev.phase != s.phase) when (s.phase) {
                AgentPhase.WAITING_USER -> haptics.yourTurn()
                AgentPhase.DONE -> haptics.done()
                AgentPhase.ERROR -> haptics.error()
                else -> Unit
            }
        }
        if (prev.phase != s.phase && s.phase == AgentPhase.DONE && model.settings.voiceReplies && visible && s.outcome != RunOutcome.QUIET) {
            val text = s.result?.let { plainText(it) }.orEmpty()
            if (text.isNotEmpty() && text.length <= 600) speaker.speak(text, model.settings.ttsVoice)
        }
        if (!prev.paused && s.paused && s.running && surface == Surface.PHONE && !bg) explainPause(s)
        val t = s.lastTouch
        if (t != null && t.at != prev.lastTouch?.at) showTouch(t)
        val modeChanged = prev.mode != s.mode || prev.runId != s.runId
        val trayChanged = prev.tray != s.tray || (s.tray != null && prev.prompt?.id != s.prompt?.id)
        if (modeChanged || trayChanged) scope.launch { reconcile(s, modeChanged, trayChanged) } else reconcileSoon()
    }

    private var pauseExplained = HashSet<String>()

    /** Pause on touch / explicit pause: a one-time toast per run and reason saying why and how to continue. */
    private fun explainPause(s: AgentUiState) {
        val key = "${s.runId}|${s.pausedReason}"
        if (!pauseExplained.add(key)) return
        val msg = when (s.pausedReason) {
            "touch" -> "Fitz paused because you touched the screen. Tap the pill to resume."
            null -> "Fitz is paused. Tap the pill to resume."
            else -> return
        }
        runCatching { android.widget.Toast.makeText(service, msg, android.widget.Toast.LENGTH_LONG).show() }
    }

    /**
     * A Your-turn / checkpoint answer clears the tray while the engine still reports mode TRAY; the run continues on
     * the screen, so keep the Halo and Bead windows attached (no tear-down + re-create flash).
     */
    private fun resumesInPhone(s: AgentUiState) = s.running && (s.mode == UiMode.PHONE || s.mode == UiMode.TRAY)

    private fun isQuiet(s: AgentUiState) = s.phase == AgentPhase.DONE && s.outcome == RunOutcome.QUIET && !s.running

    private fun isBackground(s: AgentUiState) = s.mode == UiMode.BACKGROUND || s.source == RunSource.SCHEDULE

    /** Steady-state housekeeping only (no mode switches): idle cleanup + Halo. */
    private fun reconcileSoon() {
        reconcileJob?.cancel()
        reconcileJob = scope.launch {
            if (transition.isLocked) return@launch
            housekeeping(model.engine)
        }
    }

    /** Event-driven: follows engine mode / tray transitions the engine did not drive through ScreenHost itself. */
    private suspend fun reconcile(s: AgentUiState, modeChanged: Boolean, trayChanged: Boolean) {
        transition.withLock {
            val tray = s.tray
            when {
                // QUIET end after a tray (e.g. Stop at a checkpoint): bring the Bead back for its confirmation pill.
                modeChanged && isQuiet(s) && s.mode == UiMode.PHONE && surface != Surface.PHONE && surface != Surface.CHAT && !isBackground(s) -> doEnterPhone()
                trayChanged && tray != null && surface != Surface.CHAT -> doEnterTray(tray)
                trayChanged && tray == null && surface == Surface.TRAY ->
                    if (resumesInPhone(s)) doEnterPhone() else { removeTray(); removeBead(); surface = Surface.NONE }
                modeChanged && s.mode == UiMode.PHONE && s.running && surface != Surface.PHONE && surface != Surface.TRAY && !isBackground(s) -> doEnterPhone()
                modeChanged && s.mode == UiMode.CHAT && s.running && surface == Surface.PHONE -> doEnterChat(s.conversationId)
            }
        }
        housekeeping(model.engine)
    }

    private fun housekeeping(s: AgentUiState) {
        // A phone-mode run that ended without a tray: clear Halo + Bead after a grace period (a tray may follow).
        if (surface == Surface.PHONE && !s.running && s.tray == null && model.countdown == null) {
            if (phoneIdleJob?.isActive != true) phoneIdleJob = scope.launch {
                // QUIET: the Bead shows its confirmation pill first (Halo holds for the done-sweep).
                delay(if (isQuiet(s)) QUIET_PILL_MS + 150 else 900)
                val e = model.engine
                if (surface == Surface.PHONE && !e.running && e.tray == null) transition.withLock {
                    removeTasks(); removeBead(); surface = Surface.NONE
                }
                updateHalo()
            }
        } else phoneIdleJob?.cancel()
        if (!model.taskListOpen && tasksWin != null) scope.launch { delay(200); if (!model.taskListOpen) removeTasks() }
        updateHalo()
    }

    // =========================================================================================================
    // Summon / Return / Slip / Tray / Dismiss
    // =========================================================================================================

    private suspend fun doSummon(source: RunSource, conversationId: String?) {
        refreshMetrics()
        val s = model.engine
        val userRun = s.running && !isBackground(s)
        val conv = conversationId ?: if (userRun) s.conversationId else null
        if (surface == Surface.CHAT) { if (conv != null) setConversation(conv); return }
        if ((surface == Surface.PHONE || surface == Surface.TRAY) && userRun) { doEnterChat(conv ?: s.conversationId); return }
        if (surface == Surface.TRAY) {
            val resultConv = s.conversationId
            removeTray(); removeBead()
            if (s.tray == TrayKind.RESULT || s.tray == TrayKind.STUCK) Graph.engine.dismissTray()
            surface = Surface.NONE
            if (conv == null && resultConv != null) { summonInto(source, resultConv); return }
        }
        if (conv == null && !s.running) runCatching { Graph.engine.newChat() }
        summonInto(source, conv)
    }

    private suspend fun summonInto(source: RunSource, conv: String?) {
        setConversation(conv)
        val svc = FitzAccessibilityService.instance
        val pkg = svc?.foregroundPackage?.value?.takeIf { it != service.packageName }
        model.originPackage = pkg
        model.originLabel = pkg?.let { runCatching { svc?.appLabel(it) }.getOrNull() ?: AppIcons.label(service, it) }
        val handsOff = model.settings.policyFor(pkg) == AppPolicyLevel.HANDS_OFF
        model.attachScreen = model.settings.attachScreenOnSummon && !handsOff
        snapshotUsed = false
        model.snapshotPath = null
        model.thumb = null
        haptics.summon()

        // §11.1: request the screenshot BEFORE attaching the Halo; the first ring draws on the following frame.
        val shot = scope.async(start = CoroutineStart.UNDISPATCHED) { runCatching { svc?.captureScreen() }.getOrNull() }

        model.backdrop = null
        model.backdropAlpha = 1f
        model.slip = 0f
        model.panelExit = 0f
        model.bubble = null
        model.drawerOpen = false
        model.fullApplet = null
        val effect = model.settings.summonEffect
        val origin = summonOrigin(source)
        model.burst = BurstSpec(origin, effect, model.reduceMotion, BurstSpec.farthest(origin, model.screenW, model.screenH), service.resources.displayMetrics.density)
        model.burstMs = -1f
        model.burstStart = 0L
        ensureBackdrop()
        if (effect != SummonEffect.OFF) { model.haloPresence = 1f; ensureHalo(fadeIn = false) }
        surface = Surface.CHAT
        Graph.overlayVisible.value = true

        scope.launch { shot.await()?.let { onSnapshot(it) } }

        delay(180)
        ensureChat()
        if (model.settings.listenOnSummon && !resumingFromPicker) scope.launch { delay(200); startVoice(autoStop = true) }
        val spec = model.burst
        scope.launch {
            delay(((spec?.handoffEndMs ?: 200f) + 600f).toLong())
            if (model.burst === spec) model.burst = null
            updateHalo()
        }
    }

    private fun summonOrigin(source: RunSource): Offset {
        val w = model.screenW
        val h = model.screenH
        return when (source) {
            RunSource.TILE, RunSource.LAUNCHER, RunSource.A11Y_BUTTON, RunSource.NOTIFICATION -> Offset(w / 2f, h)
            else -> when (model.settings.summonOriginSide) {
                ScreenSide.LEFT -> Offset(0f, h * model.settings.summonOriginY)
                ScreenSide.RIGHT -> Offset(w, h * model.settings.summonOriginY)
                ScreenSide.BOTTOM -> Offset(w * model.settings.summonOriginY.coerceIn(0f, 1f), h)
            }
        }
    }

    private suspend fun onSnapshot(bmp: Bitmap) {
        val blurred = Blur.blurSnapshot(bmp)
        if (surface != Surface.CHAT) return
        model.thumb = withContext(kotlinx.coroutines.Dispatchers.Default) { Blur.thumbnail(bmp)?.asImageBitmap() }
        model.backdrop = blurred?.asImageBitmap()
        model.backdropAt = SystemClock.uptimeMillis()
        model.snapshotPath = Blur.saveForAttach(bmp, File(service.cacheDir, "summon"))
    }

    private suspend fun doEnterPhone() {
        if (surface == Surface.PHONE) { ensureHalo(); ensureBead(); return }
        refreshMetrics()
        if (model.countdown == null && beadWin == null) beadAnchor = defaultBeadAnchor()
        model.slipTarget = beadAnchor
        val from = surface
        if (from == Surface.CHAT && chatWin != null) {
            voice.cancel()
            clearWindowFocus(Win.CHAT)
            saveDraft()
            haptics.slip()
            model.bubble = null
            model.drawerOpen = false
            val reduce = model.reduceMotion
            val backdropFade = scope.launch { animate(1f, 0f, animationSpec = tween(200, delayMillis = if (reduce) 0 else 60)) { v, _ -> model.backdropAlpha = v } }
            animate(0f, 1f, animationSpec = tween(if (reduce) 150 else 560)) { v, _ -> model.slip = v }
            backdropFade.join()
            ensureHalo(); ensureBead()
            awaitFrames(1)
            removeChatWindows()
        } else {
            removeTray()
            ensureHalo(); ensureBead()
        }
        model.tray = null
        surface = Surface.PHONE
        Graph.overlayVisible.value = false
        awaitFrames(2)
    }

    private suspend fun doEnterChat(conversationId: String?) {
        if (surface == Surface.CHAT) { conversationId?.let { setConversation(it) }; return }
        refreshMetrics()
        val conv = conversationId ?: model.engine.conversationId ?: model.conversationId
        // Fresh snapshot without our own Bead in it.
        model.beadHidden = true
        model.captureDim = 0.2f
        closeTaskList()
        awaitFrames(2)
        val bmp = withTimeoutOrNull(700) { runCatching { FitzAccessibilityService.instance?.captureScreen() }.getOrNull() }
        model.captureDim = 1f
        removeTray()
        setConversation(conv)
        model.slipTarget = if (beadWin != null) beadAnchor else Offset(model.screenW / 2f, model.screenH)
        model.slip = if (beadWin != null) 1f else 0f
        model.panelExit = 0f
        model.burst = null
        model.backdrop = null
        model.backdropAlpha = 1f
        snapshotUsed = false
        model.snapshotPath = null
        model.thumb = null
        val pkg = FitzAccessibilityService.instance?.foregroundPackage?.value?.takeIf { it != service.packageName }
        if (pkg != null) { model.originPackage = pkg; model.originLabel = AppIcons.label(service, pkg) }
        ensureBackdrop()
        ensureChat()
        surface = Surface.CHAT
        Graph.overlayVisible.value = true
        if (bmp != null) scope.launch { onSnapshot(bmp) }
        awaitFrames(1)
        removeBead()
        model.beadHidden = false
        if (model.slip > 0f) animate(1f, 0f, animationSpec = tween(if (model.reduceMotion) 150 else 460)) { v, _ -> model.slip = v }
        updateHalo()
    }

    private suspend fun doEnterTray(kind: TrayKind) {
        if (surface == Surface.CHAT) return // the chat transcript shows results and prompts inline
        if (resultBelongsInChat(kind, model.engine)) { doReturnWithResult(); return }
        refreshMetrics()
        removeTasks()
        if (kind != TrayKind.YOUR_TURN) removeBead()
        model.tray = kind
        model.trayCollapsed = false
        model.trayKeepMenu = false
        ensureTray()
        ensureHalo()
        surface = Surface.TRAY
        Graph.overlayVisible.value = false
        haloRemoval?.cancel()
        if (kind != TrayKind.YOUR_TURN) haloRemoval = scope.launch { delay(2900); updateHalo(force = true) }
        delay(420)
    }

    /**
     * A finished run whose result is better read in chat: it made applets (they render properly only in the chat
     * panel), or the user started it from chat and it didn't end handing the screen over (REPORT outcome).
     */
    private fun resultBelongsInChat(kind: TrayKind, s: AgentUiState): Boolean {
        if (kind != TrayKind.RESULT || s.running || isBackground(s) || s.conversationId == null) return false
        if (s.resultAppletIds.isNotEmpty()) return true
        val fromChat = s.source in setOf(RunSource.OVERLAY, RunSource.ASSISTANT, RunSource.TILE, RunSource.A11Y_BUTTON, RunSource.LAUNCHER, RunSource.NOTIFICATION)
        return fromChat && s.outcome == RunOutcome.REPORT
    }

    /** Return (reverse Slip) into the run's conversation instead of raising the Result tray. */
    private suspend fun doReturnWithResult() {
        val conv = model.engine.conversationId
        removeTray()
        doEnterChat(conv)
        Graph.engine.dismissTray()
    }

    private suspend fun doDismiss() {
        if (surface != Surface.CHAT) return
        saveDraft()
        voice.cancel()
        clearWindowFocus(Win.CHAT)
        val reduce = model.reduceMotion
        val f = scope.launch { animate(model.backdropAlpha, 0f, animationSpec = tween(180)) { v, _ -> model.backdropAlpha = v } }
        animate(0f, 1f, animationSpec = tween(if (reduce) 120 else 200)) { v, _ -> model.panelExit = v }
        f.join()
        removeChatWindows()
        model.backdrop = null
        model.burst = null
        surface = if (beadWin != null) Surface.PHONE else Surface.NONE
        Graph.overlayVisible.value = false
        updateHalo()
    }

    // =========================================================================================================
    // Actions used by the surfaces
    // =========================================================================================================

    internal fun setConversation(id: String?) {
        if (id != model.conversationId) { saveDraft(); model.attachments.clear() }
        model.conversationId = id
        val draft = id?.let { Graph.conversations.meta(it)?.draft }.orEmpty()
        model.composer = TextFieldValue(draft, androidx.compose.ui.text.TextRange(draft.length))
        model.bubble = null
        model.drawerOpen = false
        model.fullApplet = null
        model.renaming = false
    }

    private fun saveDraft() {
        val id = model.conversationId ?: return
        val text = model.composer.text
        if (Graph.conversations.meta(id) != null) Graph.conversations.updateMeta(id) { it.copy(draft = text.ifBlank { null }) }
    }

    internal val handsOff: Boolean get() = model.settings.policyFor(model.originPackage) == AppPolicyLevel.HANDS_OFF

    /**
     * Composer `+` Photos / Files / Camera: the overlay steps aside (its windows would cover the picker), the transparent
     * [io.github.rulermaster1.fitz.ui.PickerActivity] hosts the system UI, and on return the chat is re-summoned on the same conversation
     * with the composer text and the new attachments staged.
     */
    internal fun pickAttachments(kind: io.github.rulermaster1.fitz.ui.PickerActivity.Kind) {
        model.bubble = null
        voice.cancel()
        val conv = model.conversationId
        val draft = model.composer
        val origin = model.originPackage
        val originLabel = model.originLabel
        val attachScreen = model.attachScreen
        val restore = stepAside()
        io.github.rulermaster1.fitz.ui.PickerActivity.pick(service, kind) { picked ->
            restore()
            scope.launch {
                delay(220) // let the transparent activity leave the foreground before the summon snapshot
                resumingFromPicker = true
                try {
                    transition.withLock { doSummon(RunSource.OVERLAY, conv) }
                } finally { resumingFromPicker = false }
                if (model.conversationId == conv) {
                    if (model.composer.text.isEmpty() && draft.text.isNotEmpty()) model.composer = draft
                    if (model.originPackage == null && origin != null) {
                        model.originPackage = origin
                        model.originLabel = originLabel
                        model.attachScreen = attachScreen && !handsOff
                    }
                }
                val room = (MAX_ATTACHMENTS - model.attachments.size).coerceAtLeast(0)
                model.attachments.addAll(picked.filter { p -> model.attachments.none { it.path == p.path } }.take(room))
                if (picked.isNotEmpty()) model.focusComposer = System.nanoTime()
                reconcileSoon()
            }
        }
        dismiss()
    }

    internal fun removeAttachment(a: io.github.rulermaster1.fitz.ui.Attachment) {
        model.attachments.remove(a)
        // Copies are only useful once sent; drop the staged copy (kept files are referenced by sent messages only).
        runCatching { File(a.path).delete(); a.thumbnailPath?.takeIf { it != a.path }?.let { File(it).delete() } }
    }

    /** Message text for staged non-image files: a reference line each (files tool, keep area) + inlined text content. */
    private fun fileAttachmentText(files: List<io.github.rulermaster1.fitz.ui.Attachment>): String = buildString {
        for (a in files) {
            val rel = a.keepRelativePath ?: a.path
            val size = io.github.rulermaster1.fitz.ui.PickerActivity.humanSize(a.sizeBytes)
            val textLike = io.github.rulermaster1.fitz.ui.PickerActivity.isTextLike(a.mime)
            val how = when {
                textLike -> "use the files tool (area \"keep\", path \"$rel\") to read it"
                a.mime == "application/pdf" && a.thumbnailPath != null -> "page 1 is attached as an image; the files tool (area \"keep\", path \"$rel\") reads text only"
                else -> "stored in the keep area at \"$rel\"; the files tool reads text only"
            }
            append("\n[Attached file: keep/$rel (${a.mime}, $size) — $how]")
            if (textLike) {
                val bytes = runCatching { File(a.path).inputStream().use { it.readNBytes(INLINE_TEXT_BYTES + 1) } }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    val clipped = bytes.size > INLINE_TEXT_BYTES
                    val body = String(bytes, 0, minOf(bytes.size, INLINE_TEXT_BYTES), Charsets.UTF_8).trimEnd().replace("```", "ˋˋˋ")
                    append("\n```\n").append(body).append("\n```")
                    if (clipped) append("\n(first 8 KB shown; read the rest with the files tool)")
                }
            }
        }
    }

    /** Composer send: nudges a user-started run on this conversation, otherwise sends (the engine queues if busy). */
    internal fun send(text: String) {
        // First send: make sure background status / done / needs-you notifications can be posted (§3.9). The overlay
        // steps aside for the system dialog, and the message goes out once it is answered.
        if (text.isNotBlank() && needsNotificationAsk()) {
            val prefs = service.getSharedPreferences("overlay_prefs", Context.MODE_PRIVATE)
            prefs.edit().putBoolean(NOTIF_ASKED, true).apply()
            val restore = stepAside()
            io.github.rulermaster1.fitz.ui.PermissionActivity.request(service, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS)) {
                restore()
                sendNow(text)
            }
            return
        }
        sendNow(text)
    }

    private fun needsNotificationAsk(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        if (io.github.rulermaster1.fitz.ui.PermissionActivity.granted(service, android.Manifest.permission.POST_NOTIFICATIONS)) return false
        return !service.getSharedPreferences("overlay_prefs", Context.MODE_PRIVATE).getBoolean(NOTIF_ASKED, false)
    }

    private fun sendNow(text: String) {
        val staged = model.attachments.toList()
        val t0 = text.trim()
        if (t0.isEmpty() && staged.isEmpty()) return
        io.github.rulermaster1.fitz.voice.VoiceLearning.onSent(io.github.rulermaster1.fitz.voice.VoiceLearning.takePending(), t0)
        speaker.stop()
        val s = model.engine
        val conv = model.conversationId
        val userImages = staged.filter { it.isImage }.map { it.path } + staged.filter { !it.isImage }.mapNotNull { it.thumbnailPath }
        val files = staged.filter { !it.isImage }
        val t = (t0.ifEmpty { if (files.isEmpty()) "(see attached image${if (userImages.size > 1) "s" else ""})" else "(see attached file${if (files.size > 1) "s" else ""})" }) +
            fileAttachmentText(files)
        if (staged.isEmpty() && s.running && conv != null && s.conversationId == conv && !isBackground(s)) {
            Graph.engine.nudge(t)
        } else {
            val attach = model.attachScreen && !handsOff
            val shot = if (attach && !snapshotUsed) listOfNotNull(model.snapshotPath) else emptyList()
            if (shot.isNotEmpty()) snapshotUsed = true
            // Explicit attachments first: the engine sends at most 4 images per turn.
            val images = (userImages + shot).distinct()
            model.attachments.clear()
            val id = Graph.engine.send(t, conv, attachScreen = attach, imagePaths = images, source = RunSource.OVERLAY, originPackage = model.originPackage)
            model.conversationId = id
            val pkg = model.originPackage
            Graph.conversations.updateMeta(id) { m ->
                m.copy(draft = null, originPackage = m.originPackage ?: pkg, originLabel = m.originLabel ?: model.originLabel)
            }
        }
        model.composer = TextFieldValue("")
    }

    internal fun startVoice(autoStop: Boolean) {
        speaker.stop()
        VoiceInput.withPermission(service, aside = { stepAside() }) {
            // STT wiring (voice/): vocabulary context, optional review-before-send (edits teach the vocabulary).
            val prefix = model.composer.text.trim()
            fun full(t: String) = if (prefix.isEmpty()) t else "$prefix $t"
            val review = model.settings.sttReviewBeforeSend
            var shown: String? = null
            val ctx = io.github.rulermaster1.fitz.voice.SttContext(model.originPackage, model.originLabel, model.conversationId)
            voice.start(autoStop, ctx, onRaw = if (review) { raw -> shown = full(raw); model.composer = TextFieldValue(full(raw), TextRange(full(raw).length)) } else null) { text ->
                val keep = review && shown != null && model.composer.text != shown // edited while cleaning: keep theirs
                io.github.rulermaster1.fitz.voice.VoiceLearning.remember(if (keep) shown!! else full(text))
                if (!review) send(full(text))
                else if (!keep) model.composer = TextFieldValue(full(text), TextRange(full(text).length))
            }
        }
    }

    internal fun newChat() {
        saveDraft()
        runCatching { Graph.engine.newChat() }
        setConversation(null)
    }

    /** QUIET pill Undo: a follow-up instruction on the same conversation (opens the chat while it runs). */
    internal fun quietUndo(text: String) {
        val conv = model.engine.conversationId ?: model.conversationId
        model.conversationId = conv
        phoneIdleJob?.cancel()
        Graph.engine.send(text, conv, attachScreen = false, source = RunSource.OVERLAY, originPackage = model.engine.focusPackage)
    }

    /** Bead double-tap, tray swipe up / Reply, Task list "Open chat". */
    internal fun returnToChat() {
        scope.launch {
            transition.withLock { doEnterChat(model.engine.conversationId ?: model.conversationId) }
            reconcileSoon()
        }
    }

    /** Opens a bug report in the Hub's editor (the overlay steps aside). */
    internal fun openReport(reportId: String?) {
        runCatching { io.github.rulermaster1.fitz.reports.ReportLinks.open(service, reportId) }
        dismiss()
    }

    internal fun openHub(tab: String? = null, routineId: String? = null, appletId: String? = null) {
        runCatching { io.github.rulermaster1.fitz.ui.hub.HubLinks.open(service, tab, routineId, appletId) }
        dismiss()
    }

    internal fun handleBack(): Boolean {
        val chatFrame = chatWin?.frame
        val imeShown = chatFrame?.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        when {
            // Back closes the keyboard first, then bubbles / drawer / applet, then the chat.
            imeShown -> chatFrame?.windowInsetsController?.hide(WindowInsets.Type.ime())
            model.bubble != null -> model.bubble = null
            model.fullApplet != null -> model.fullApplet = null
            model.drawerOpen -> model.drawerOpen = false
            model.renaming -> model.renaming = false
            else -> dismiss()
        }
        return true
    }

    // ---- Bead / Task list ---------------------------------------------------------------------------------

    internal fun toggleTaskList() { if (model.taskListOpen) closeTaskList() else openTaskList() }

    /**
     * Task list + Nudge as a bottom sheet (§3.4, user feedback): one full-screen window whose transparent scrim
     * catches every touch outside the sheet (tap-away closes it) and whose sheet sits at the bottom above the IME.
     * The engine holds gestures while it is open (avoid() waits for it to close; it auto-collapses after 4 s idle).
     */
    internal fun openTaskList() {
        if (beadWin == null) return
        model.taskListOpen = true
        if (tasksWin == null) {
            val p = OverlayWindow.params(
                flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            )
            val w = OverlayWindow(service, wm, "tasks", p) { OverlayRoot(model, uri) { TaskListContent(this) } }
            w.frame.onBack = { closeTaskList(); true }
            tasksWin = w
            if (!w.attach()) tasksWin = null
        }
    }

    internal fun closeTaskList() {
        if (!model.taskListOpen && tasksWin == null) return
        model.taskListOpen = false
        sheetClosedAt = SystemClock.uptimeMillis()
        clearWindowFocus(Win.TASKS)
        tasksWin?.setFocusable(false)
        scope.launch { delay(220); if (!model.taskListOpen) removeTasks() }
    }

    private var sheetClosedAt = 0L

    internal fun moveBeadBy(dx: Float, dy: Float) {
        // A drag makes wherever the user drops it the new home.
        beadReturnJob?.cancel(); beadHome = null
        val half = 22 * density
        beadAnchor = Offset(
            (beadAnchor.x + dx).coerceIn(half, model.screenW - half),
            (beadAnchor.y + dy).coerceIn(model.statusBarH + half, model.screenH - half),
        )
        positionBead()
    }

    internal fun endBeadDrag() {
        beadReturnJob?.cancel(); beadHome = null
        val w = beadWin?.frame?.width?.toFloat()?.takeIf { it > 0 } ?: (200 * density)
        val h = 44 * density
        val m = 10 * density
        val a = beadAnchor
        val dl = a.x; val dr = model.screenW - a.x; val dt = a.y; val db = model.screenH - a.y
        val mn = min(min(dl, dr), min(dt, db))
        val (edge, target) = when (mn) {
            dt -> BeadEdge.TOP to Offset(a.x.coerceIn(w / 2 + m, model.screenW - w / 2 - m), model.statusBarH + m + h / 2)
            db -> BeadEdge.BOTTOM to Offset(a.x.coerceIn(w / 2 + m, model.screenW - w / 2 - m), model.screenH - model.navBarH - m - h / 2)
            dl -> BeadEdge.LEFT to Offset(w / 2 + m, a.y)
            else -> BeadEdge.RIGHT to Offset(model.screenW - w / 2 - m, a.y)
        }
        val offset = if (edge == BeadEdge.TOP || edge == BeadEdge.BOTTOM) target.x / model.screenW else target.y / model.screenH
        Graph.settings.update { it.copy(beadEdge = edge, beadOffset = offset.coerceIn(0f, 1f)) }
        // Dropped near the punch-hole: snap beside / below it.
        val (bw, bh) = beadSize()
        val safe = clearOfCutouts(target, bw, bh)
        scope.launch { glideBead(safe, arc = false) }
    }

    private suspend fun glideBead(target: Offset, arc: Boolean) {
        val start = beadAnchor
        if (model.reduceMotion) { beadAnchor = target; positionBead(); return }
        val dist = hypot(target.x - start.x, target.y - start.y)
        val mid = Offset((start.x + target.x) / 2f, (start.y + target.y) / 2f)
        // Lift the arc toward the screen centre so the Bead "hops".
        val toCentre = Offset(model.screenW / 2f - mid.x, model.screenH / 2f - mid.y)
        val len = max(1f, hypot(toCentre.x, toCentre.y))
        val ctrl = if (arc) Offset(mid.x + toCentre.x / len * dist * 0.35f, mid.y + toCentre.y / len * dist * 0.35f) else mid
        val t = Animatable(0f)
        t.animateTo(1f, Motion.bounce()) {
            val u = value
            val iu = 1f - u
            beadAnchor = Offset(
                iu * iu * start.x + 2 * iu * u * ctrl.x + u * u * target.x,
                iu * iu * start.y + 2 * iu * u * ctrl.y + u * u * target.y,
            )
            positionBead()
        }
    }

    /** Hop (§3.4): arc to the nearest edge slot whose Bead rect stays clear of [target]. */
    private suspend fun hop(target: Rect) {
        val w = beadWin?.frame?.width?.toFloat()?.takeIf { it > 0 } ?: (200 * density)
        val h = beadWin?.frame?.height?.toFloat()?.takeIf { it > 0 } ?: (44 * density)
        val m = 10 * density
        val sw = model.screenW; val sh = model.screenH
        val topY = model.statusBarH + m + h / 2
        val botY = sh - model.navBarH - m - h / 2
        val xs = listOf(0.5f, 0.25f, 0.75f).map { (sw * it).coerceIn(w / 2 + m, sw - w / 2 - m) }
        val candidates = xs.map { Offset(it, topY) } + xs.map { Offset(it, botY) } +
            listOf(0.3f, 0.5f, 0.7f).flatMap { f -> listOf(Offset(w / 2 + m, sh * f), Offset(sw - w / 2 - m, sh * f)) }
        fun rectAt(o: Offset) = Rect((o.x - w / 2).toInt(), (o.y - h / 2).toInt(), (o.x + w / 2).toInt(), (o.y + h / 2).toInt())
        val best = candidates.map { clearOfCutouts(it, w, h) }.filter { !Rect.intersects(rectAt(it), target) }
            .minByOrNull { hypot(it.x - beadAnchor.x, it.y - beadAnchor.y) } ?: return
        if (beadHome == null) beadHome = beadAnchor
        glideBead(best, arc = true)
        awaitFrames(2)
    }

    /** Display cutout bounding rects (screen px), refreshed with the metrics. */
    private var cutouts: List<Rect> = emptyList()

    /**
     * Moves a Bead centred at [a] (size [w]×[h]) the shortest way out of every display cutout (plus a margin) so
     * it sits beside or below a punch-hole, never over it.
     */
    private fun clearOfCutouts(a: Offset, w: Float, h: Float): Offset {
        if (cutouts.isEmpty()) return a
        val m = 8 * density
        var p = a
        repeat(2) {
            for (c in cutouts) {
                val l = c.left - m; val t = c.top - m; val r = c.right + m; val b = c.bottom + m
                if (p.x + w / 2 <= l || p.x - w / 2 >= r || p.y + h / 2 <= t || p.y - h / 2 >= b) continue
                val opts = listOf(
                    Offset(p.x, b + h / 2), Offset(p.x, t - h / 2),
                    Offset(l - w / 2, p.y), Offset(r + w / 2, p.y),
                ).filter { it.x - w / 2 >= 0f && it.x + w / 2 <= model.screenW && it.y - h / 2 >= 0f && it.y + h / 2 <= model.screenH }
                p = opts.minByOrNull { hypot(it.x - p.x, it.y - p.y) } ?: Offset(p.x, b + h / 2)
            }
        }
        return p
    }

    /** The visible pill's size (the Bead window adds 14 dp of glow padding on every side). */
    private fun beadSize(): Pair<Float, Float> {
        val pad = 28 * density
        val w = beadWin?.frame?.width?.toFloat()?.takeIf { it > pad }?.minus(pad) ?: (200 * density)
        val h = beadWin?.frame?.height?.toFloat()?.takeIf { it > pad }?.minus(pad) ?: (48 * density)
        return w to h
    }

    private fun defaultBeadAnchor(): Offset = beadSize().let { (w, h) -> clearOfCutouts(rawDefaultBeadAnchor(), w, h) }

    private fun rawDefaultBeadAnchor(): Offset {
        val s = model.settings
        val w = beadWin?.frame?.width?.toFloat()?.takeIf { it > 0 } ?: (200 * density)
        val h = 44 * density
        val m = 10 * density
        val sw = model.screenW; val sh = model.screenH
        return when (s.beadEdge) {
            BeadEdge.TOP -> Offset((sw * s.beadOffset).coerceIn(w / 2 + m, sw - w / 2 - m), model.statusBarH + m + h / 2)
            BeadEdge.BOTTOM -> Offset((sw * s.beadOffset).coerceIn(w / 2 + m, sw - w / 2 - m), sh - model.navBarH - m - h / 2)
            BeadEdge.LEFT -> Offset(w / 2 + m, (sh * s.beadOffset).coerceIn(model.statusBarH + h, sh - h))
            BeadEdge.RIGHT -> Offset(sw - w / 2 - m, (sh * s.beadOffset).coerceIn(model.statusBarH + h, sh - h))
        }
    }

    private fun positionBead() {
        val w = beadWin ?: return
        val bh = w.frame.height.takeIf { it > 0 } ?: (44 * density).toInt()
        // Gravity TOP|CENTER_HORIZONTAL: x is the offset of the window centre from the screen centre, so a width
        // change (text change) never needs a second, out-of-sync position update.
        val nx = (beadAnchor.x - model.screenW / 2f).toInt()
        val ny = (beadAnchor.y - bh / 2f).toInt()
        if (nx != w.params.x || ny != w.params.y) { w.params.x = nx; w.params.y = ny; w.update() }
        model.beadAtTop = beadAnchor.y < model.screenH / 2f
    }

    private fun onBeadOutside() {
        if (SystemClock.uptimeMillis() - lastAgentGestureAt < 1500) return
        // Touches on our own task sheet / its scrim are not "the user grabbing the phone".
        if (model.taskListOpen || tasksWin != null || SystemClock.uptimeMillis() - sheetClosedAt < 800) return
        val s = model.engine
        if (s.running && surface == Surface.PHONE && !s.paused) _touched.tryEmit(System.currentTimeMillis())
    }

    // ---- Tray -----------------------------------------------------------------------------------------------

    internal fun trayDismiss() {
        scope.launch {
            transition.withLock { removeTray(); if (!model.engine.running) removeBead(); surface = if (beadWin != null) Surface.PHONE else Surface.NONE }
            runCatching { Graph.engine.dismissTray() }
            updateHalo(force = true)
        }
    }

    /** Collapsed tray bar: shrink the window to the bar so the rest of the bottom edge stays usable. */
    internal fun setTrayCompact(compact: Boolean) {
        val w = trayWin ?: return
        val width = if (compact) WindowManager.LayoutParams.WRAP_CONTENT else WindowManager.LayoutParams.MATCH_PARENT
        if (w.params.width != width) {
            w.params.width = width
            w.params.gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
            w.update()
        }
    }

    internal fun openTrayEditor(editor: ChatBubble.Editor) {
        model.trayEditor = editor
        if (modalWin == null) {
            val w = OverlayWindow(service, wm, "editor", OverlayWindow.belowStatusBar(focusable = true, cutout = true)) {
                OverlayRoot(model, uri) { EditorModal(this) }
            }
            w.frame.onBack = { closeTrayEditor(); true }
            modalWin = w
            if (!w.attach()) modalWin = null
        }
    }

    internal fun closeTrayEditor() {
        model.trayEditor = null
        clearWindowFocus(Win.MODAL)
        scope.launch { delay(160); if (model.trayEditor == null) { modalWin?.remove(); modalWin = null } }
    }

    // =========================================================================================================
    // Windows
    // =========================================================================================================

    private fun ensureBackdrop() {
        if (backdropWin != null) return
        val w = OverlayWindow(service, wm, "backdrop", OverlayWindow.belowStatusBar(focusable = false)) {
            OverlayRoot(model, uri) { BackdropLayer(model) { dismiss() } }
        }
        backdropWin = w
        if (!w.attach()) backdropWin = null
    }

    private fun ensureChat() {
        if (chatWin != null) return
        val w = OverlayWindow(service, wm, "chat", OverlayWindow.belowStatusBar(focusable = true, cutout = true)) {
            OverlayRoot(model, uri) { ChatWindow(this) }
        }
        w.frame.onBack = { handleBack() }
        chatWin = w
        if (!w.attach()) chatWin = null
    }

    private fun removeChatWindows() {
        annotator?.abort()
        chatWin?.remove(); chatWin = null
        backdropWin?.remove(); backdropWin = null
        clearWindowFocus(Win.CHAT)
    }

    private fun ensureHalo(fadeIn: Boolean = true) {
        haloFadeJob?.cancel()
        haloRemoval?.takeIf { it.isActive }?.let { if (surface != Surface.TRAY) it.cancel() }
        if (haloWin == null) {
            val w = OverlayWindow(service, wm, "halo", OverlayWindow.passThrough()) { OverlayRoot(model, uri) { HaloLayer(model) } }
            haloWin = w
            if (!w.attach()) { haloWin = null; return }
            if (fadeIn) { model.haloPresence = 0f }
        }
        if (model.haloPresence < 1f) scope.launch {
            animate(model.haloPresence, 1f, animationSpec = tween(if (fadeIn) 220 else 0)) { v, _ -> model.haloPresence = v }
        }
    }

    private var haloFadeJob: Job? = null
    private var doneAt = 0L

    /** Lets the (slow, ~1 s) done sweep finish before the Halo fades out. */
    private fun doneSweepHold(s: AgentUiState): Boolean {
        if (s.phase != AgentPhase.DONE || haloWin == null || isBackground(s)) return false
        val left = DONE_SWEEP_MS + 800L - (SystemClock.uptimeMillis() - doneAt)
        if (left <= 0) return false
        scope.launch { delay(left + 20); updateHalo() }
        return true
    }

    /** Halo present while: summon burst, a running phase with the overlay attached, tray hand-off, ghost touches. */
    private fun updateHalo(force: Boolean = false) {
        val s = model.engine
        val trayHold = surface == Surface.TRAY && (s.phase == AgentPhase.WAITING_USER || (!force && haloRemoval?.isActive == true))
        val quietHold = surface == Surface.PHONE && beadWin != null && isQuiet(s)
        val wanted = model.burst != null || (s.running && surface != Surface.NONE && !isBackground(s)) || trayHold || quietHold || doneSweepHold(s)
        if (wanted) {
            haloFadeJob?.cancel()
            if (haloWin == null && surface != Surface.NONE) ensureHalo()
            else if (haloWin != null && model.haloPresence < 1f) ensureHalo()
        } else if (haloWin != null && haloFadeJob?.isActive != true) {
            haloFadeJob = scope.launch {
                animate(model.haloPresence, 0f, animationSpec = tween(if (model.reduceMotion) 150 else 420)) { v, _ -> model.haloPresence = v }
                model.touches.clear()
                haloWin?.remove(); haloWin = null
            }
        }
    }

    private fun ensureBead() {
        if (beadWin != null) return
        val p = OverlayWindow.floating().apply { gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL }
        val w = OverlayWindow(service, wm, "bead", p) { OverlayRoot(model, uri) { BeadWindow(this) } }
        w.frame.onOutside = { onBeadOutside() }
        w.frame.onLayoutSize { _, _ -> positionBead() }
        beadWin = w
        positionBead()
        if (!w.attach()) beadWin = null
    }

    private fun removeBead() {
        beadReturnJob?.cancel(); beadHome = null
        removeTasks()
        model.taskListOpen = false
        beadWin?.remove(); beadWin = null
    }

    private fun removeTasks() {
        tasksWin?.remove(); tasksWin = null
        clearWindowFocus(Win.TASKS)
    }

    private fun ensureTray() {
        if (trayWin != null) return
        val w = OverlayWindow(service, wm, "tray", OverlayWindow.bottom()) {
            // Applets in a tray show a tappable teaser (no inline WebView in the tray window); tap opens the chat.
            OverlayRoot(model, uri) { androidx.compose.runtime.CompositionLocalProvider(LocalAppletTeaser provides true) { TrayWindow(this) } }
        }
        w.frame.onBack = { if (model.trayKeepMenu) model.trayKeepMenu = false else model.trayCollapsed = true; true }
        trayWin = w
        if (!w.attach()) trayWin = null
    }

    private fun removeTray() {
        trayWin?.remove(); trayWin = null
        model.tray = null
        clearWindowFocus(Win.TRAY)
    }

    // =========================================================================================================
    // Metrics
    // =========================================================================================================

    private fun refreshMetrics() {
        runCatching {
            val metrics = wm.currentWindowMetrics
            val b = metrics.bounds
            val ins = metrics.windowInsets
            model.screenW = b.width().toFloat()
            model.screenH = b.height().toFloat()
            val cut = ins.displayCutout
            cutouts = cut?.boundingRects?.filter { !it.isEmpty }.orEmpty()
            // Status bar may be hidden (immersive apps) or shorter than a punch-hole: take the safest top.
            model.statusBarH = maxOf(
                ins.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top,
                ins.getInsets(WindowInsets.Type.displayCutout()).top,
                cut?.safeInsetTop ?: 0,
            ).toFloat()
            model.navBarH = ins.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom.toFloat()
            model.cornerRadius = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                (ins.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0).toFloat() else 0f
        }.onFailure {
            val dm = service.resources.displayMetrics
            model.screenW = dm.widthPixels.toFloat()
            model.screenH = dm.heightPixels.toFloat()
            val id = service.resources.getIdentifier("status_bar_height", "dimen", "android")
            model.statusBarH = if (id != 0) service.resources.getDimensionPixelSize(id).toFloat() else 24 * dm.density
            cutouts = emptyList()
        }
        if (model.cornerRadius <= 0f) model.cornerRadius = 28 * density
        model.screenOn = power?.isInteractive != false
        refreshReduce()
    }

    private fun refreshReduce() {
        val scale = runCatching { SysSettings.Global.getFloat(service.contentResolver, SysSettings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)
        model.systemReduce = scale == 0f || power?.isPowerSaveMode == true
    }

    // ---- Stepping aside for system UI (runtime-permission dialog, picker) -------------------------------------

    private var asideFlags: Map<OverlayWindow, Int>? = null

    /**
     * Accessibility overlays sit above every activity, so a system permission dialog or picker would open UNDER
     * our windows (and Android blocks touches on obscured permission dialogs). Hide every overlay window and make it
     * untouchable/unfocusable; the returned function restores them (idempotent). Main thread.
     */
    internal fun stepAside(): () -> Unit {
        if (asideFlags != null) return {}
        val wins = listOfNotNull(backdropWin, chatWin, haloWin, beadWin, tasksWin, trayWin, modalWin)
        asideFlags = wins.associateWith { it.params.flags }
        chatWin?.frame?.windowInsetsController?.hide(WindowInsets.Type.ime())
        for (w in wins) {
            w.frame.visibility = android.view.View.INVISIBLE
            w.params.flags = w.params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            w.update()
        }
        var done = false
        return { if (!done) { done = true; restoreAside() } }
    }

    private fun restoreAside() {
        val saved = asideFlags ?: return
        asideFlags = null
        for ((w, flags) in saved) if (w.attached) {
            w.frame.visibility = android.view.View.VISIBLE
            w.params.flags = flags
            w.update()
        }
    }

    private suspend fun awaitFrames(n: Int) { repeat(n) { withFrameNanos { } } }

    // ---- Annotator (Annotator.kt) ---------------------------------------------------------------------------

    private var annotator: Annotator? = null

    /** Composer pen / `+` › Annotate: freeze the screen under the chat and draw on it; Done stages the image. */
    internal fun openAnnotator() {
        if (annotator != null || surface != Surface.CHAT || chatWin == null) return
        model.bubble = null
        voice.cancel()
        annotator = Annotator(this) { annotator = null }.also { it.open() }
    }

    /** Hides (keeping their state) or re-shows the chat windows around the annotator. */
    internal fun setChatHidden(hidden: Boolean) {
        val v = if (hidden) android.view.View.INVISIBLE else android.view.View.VISIBLE
        listOfNotNull(backdropWin, chatWin, haloWin).forEach { it.frame.visibility = v }
        backdropWin?.setTouchable(!hidden)
        chatWin?.setTouchable(!hidden)
        chatWin?.setFocusable(!hidden)
        if (hidden) clearWindowFocus(Win.CHAT)
    }

    // ---- Applet Studio (overlay/studio) ----------------------------------------------------------------------

    /** Opens Applet Studio for [appletId]: a full-screen editor window; the chat is hidden while it is open. */
    internal fun openAppletStudio(appletId: String) = io.github.rulermaster1.fitz.overlay.studio.openStudioWindow(this, appletId)
}
