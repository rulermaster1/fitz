package io.github.rulermaster1.fitz.agent

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Base64
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.ActionLog
import io.github.rulermaster1.fitz.data.Proposal
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.data.StepStatus
import io.github.rulermaster1.fitz.data.TaskStep
import io.github.rulermaster1.fitz.data.now
import io.github.rulermaster1.fitz.device.FitzAccessibilityService
import io.github.rulermaster1.fitz.device.DeviceController
import io.github.rulermaster1.fitz.device.ScreenObservation
import io.github.rulermaster1.fitz.device.Settled
import io.github.rulermaster1.fitz.llm.Block
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

/** Raised when the foreground app is Hands-off (DESIGN §11.4): the run ends in the Stuck tray. */
class HandsOffException(val pkg: String, val label: String) : Exception("$label is hands-off")

/** Raised to end a run in the Stuck tray. */
class StuckException(message: String) : Exception(message)

/** Raised when a prompt timed out: the run parks (conversation NEEDS_USER, resumable). */
class ParkedException(val prompt: UserPrompt) : Exception("parked")

/** Marker between a screen tool's own summary and the screen text, so older observations can be collapsed. */
const val SCREEN_MARK = "\n── screen ──\n"

/** Mutable state of one run. Owned by the engine; tools reach it through [RunCtx]. */
class Run(
    val id: String,
    val req: RunRequest,
    val conversationId: String,
    val messageId: String,
    val routine: Routine?,
    val workspace: File,
) {
    val background: Boolean get() = req.background
    @Volatile var ui: AgentUiState = AgentUiState()
    @Volatile var screen: ScreenObservation? = null
    val actions = ArrayList<ActionLog>()
    val appsTouched = LinkedHashSet<String>()
    val actedApps = HashSet<String>()
    val proposals = ArrayList<Proposal>()
    val learnedIds = LinkedHashSet<String>()
    val appliedIds = LinkedHashSet<String>()
    val appletIds = LinkedHashSet<String>()
    val quickReplies = ArrayList<String>()
    val irreversible = ArrayList<String>()
    val ruleIds = LinkedHashSet<String>()
    val nudges = ConcurrentLinkedQueue<String>()
    var tokensIn = 0
    var tokensOut = 0
    var screenUsed = false
    var finalAnswer: String? = null
    var finishData: String? = null
    var thinking = StringBuilder()
    var consecutiveScreenErrors = 0
    val failedAttempts = HashMap<Int, Int>()
    var lastForeground: String? = null
    var startedAt = now()
    var modelName: String? = null
    @Volatile var stopped = false
    val paused = kotlinx.coroutines.flow.MutableStateFlow(false)
    @Volatile var armed = false
    var vision = false
    /** The model can see images at all (user attachments go through even when screen vision is off). */
    var modelVision = false
    var noScreen = false
    var lastText: String? = null
    var job: kotlinx.coroutines.Job? = null
    /** Index into the conversation's LLM history where this run's own turns start. */
    var userText: String = ""
    /** [RunRequest.approved] was consumed. */
    var approvedUsed = false
    /** Set by finish(outcome=…) or a Stop at a checkpoint; null = infer at the end. */
    var outcome: io.github.rulermaster1.fitz.data.RunOutcome? = null
    /** QUIET: what an Undo tap asks for. */
    var undo: String? = null
    /** Checkpoints asked in this run, with answers. */
    val checkpoints = ArrayList<io.github.rulermaster1.fitz.data.CheckpointRecord>()
    /** Last successful acting call (tool name + its args) — used to infer the outcome. */
    var lastActing: Pair<String, kotlinx.serialization.json.JsonObject>? = null
    /** actions.size when the model last received a screenshot (coordinate taps need one within 2 steps). */
    @Volatile var lastShotStep = -100
    /** Set by the engine when something went wrong; the next observation attaches a screenshot with this note. */
    @Volatile var pendingHitch: String? = null
    /** Acting steps inside apps, for AppMap paths. */
    val mapSteps = ArrayList<MapStep>()
    /** Packages whose AppMap note was already given this run. */
    val mapNoted = HashSet<String>()
    /** Screen hashes already shown with an "ambiguous tree" screenshot (once per screen state). */
    val ambiguousShown = HashSet<Int>()
    /** Learned chips arriving after the run ended (background extraction): see AgentEngine.learnedLate. */
    val learnLock = Any()
    var finishedSnapshot = false
    var messagePersisted = false
    val lateLearned = ArrayList<String>()

    fun appLabelOf(pkg: String): String = FitzAccessibilityService.instance?.appLabel(pkg) ?: pkg
}

/** What the engine was asked to do. */
data class RunRequest(
    val text: String,
    val conversationId: String?,
    val attachScreen: Boolean = true,
    val imagePaths: List<String> = emptyList(),
    val source: RunSource = RunSource.OVERLAY,
    val originPackage: String? = null,
    val routineId: String? = null,
    val inputs: Map<String, String> = emptyMap(),
    val background: Boolean = false,
    val resume: Boolean = false,
    /** Message of a parked CONFIRM the user approved from a notification; the resumed run's matching gate passes once. */
    val approved: String? = null,
)

/** ToolContext implementation plus the device helpers screen tools share. */
class RunCtx(internal val engine: AgentEngine, internal val run: Run) : ToolContext {
    override val conversationId: String get() = run.conversationId
    override val routineId: String? get() = run.routine?.id
    override val source: RunSource get() = run.req.source
    override val originPackage: String? get() = run.req.originPackage
    override val screenAvailable: Boolean get() = !run.background && engine.screenAvailable()
    override val workspaceDir: File get() = run.workspace

    val service: FitzAccessibilityService? get() = FitzAccessibilityService.instance
    val device: DeviceController? get() = service?.controller
    val lastScreen: ScreenObservation? get() = run.screen

    override suspend fun ask(prompt: UserPrompt): String? = engine.ask(run, prompt)
    override fun setPlan(tasks: List<TaskStep>) = engine.setPlan(run, tasks)
    override fun updateTask(index: Int, status: StepStatus, detail: String?) = engine.updateTask(run, index, status, detail)
    override fun setCurrentAction(text: String?) = engine.mutate(run) { it.copy(currentAction = text) }
    override fun propose(p: Proposal) = engine.addProposal(run, p)
    override fun reportApplied(memoryIds: List<String>) { run.appliedIds += memoryIds; engine.mutate(run) { it.copy(appliedMemoryIds = run.appliedIds.toList()) } }
    override fun takeNudges(): List<String> = buildList { while (true) add(run.nudges.poll() ?: break) }.also {
        if (it.isNotEmpty()) engine.mutate(run) { s -> s.copy(pendingNudges = 0) }
    }
    override fun pushAppletInput(appletId: String, json: String) {
        runCatching { io.github.rulermaster1.fitz.applet.AppletKit.pushInput(appletId, json) }
    }
    override suspend fun backgroundAsk(prompt: String, system: String): String = Graph.llm.quick(prompt, system, background = true)

    fun learned(id: String) { run.learnedIds += id; engine.mutate(run) { it.copy(learnedIds = run.learnedIds.toList()) } }
    fun addApplet(id: String) { run.appletIds += id; engine.mutate(run) { it.copy(resultAppletIds = run.appletIds.toList()) } }

    val visionEnabled: Boolean get() = engine.visionEnabled(run)

    // ------------------------------------------------------------------ screen helpers

    /** Throws when the screen can't be used or the foreground app is Hands-off. */
    fun guard() {
        if (!screenAvailable) throw IllegalStateException(engine.screenUnavailableReason(run))
        val pkg = service?.foregroundPackage?.value
        if (pkg != null && LeashPolicy.isHandsOff(pkg)) throw HandsOffException(pkg, service?.appLabel(pkg) ?: pkg)
    }

    /** Pause / IME / Hands-off checks, then Hop the Bead off [target]. */
    suspend fun beforeGesture(target: Rect) {
        engine.waitWhilePaused(run)
        engine.waitForImeRelease(run)
        guard()
        val host = Graph.overlay ?: return
        val r = Rect(target).apply { inset(-24, -24) }
        engine.onMain { host.avoid(r) }
    }

    fun touch(mark: TouchMark) {
        engine.mutate(run) { it.copy(lastTouch = mark) }
        if (!Graph.settings.value.showTouches) return
        val host = Graph.overlay ?: return
        engine.post { host.showTouch(mark) }
    }

    /** Reads the screen (after an optional settle) and returns it as a tool result. */
    suspend fun observe(prefix: String = "", shot: Boolean = false, settle: Boolean = false, appLaunch: Boolean = false): ToolOutput {
        val d = device ?: return ToolOutput.error("The accessibility service is off. Ask the user to enable Fitz in Accessibility settings.")
        var settled: Settled? = null
        if (settle) settled = d.settle(afterAction = true, appLaunch = appLaunch)
        guard()
        var obs = d.read()
        // An app still starting shows nothing yet: give it one more short settle.
        if (obs.elements.isEmpty() && !obs.ownAppInFront) {
            d.settle(afterAction = false)
            obs = d.read()
        }
        val pkg = obs.packageName
        if (pkg != null && LeashPolicy.isHandsOff(pkg)) {
            throw HandsOffException(pkg, obs.appLabel ?: pkg)
        }
        val prev = run.screen
        run.screen = obs
        pkg?.let { engine.noteApp(run, it, obs.appLabel) }
        val images = ArrayList<Block.Image>()
        // Hitches get a screenshot whenever the model can see images, even with routine screenshots off.
        val unchanged = settle && (settled == Settled.NO_CHANGE || (prev != null && prev.packageName == obs.packageName && prev.hash == obs.hash))
        val hitch = run.pendingHitch ?: when {
            obs.ownAppInFront -> null
            unchanged -> "Screen unchanged after that action — here is a screenshot; verify visually what happened (numbered tags = element indices)."
            ambiguous(obs) && run.ambiguousShown.add(obs.hash) -> "The element list is thin or ambiguous here (unlabeled controls / canvas) — here is a screenshot with numbered tags matching the element indices; verify visually and act by index."
            else -> null
        }
        run.pendingHitch = null
        val routine = ((shot || obs.elements.size < 4) && visionEnabled) || (shot && run.modelVision)
        val marks = shot || hitch != null
        if ((routine || (hitch != null && run.modelVision)) && !obs.ownAppInFront) {
            capture(if (marks) obs else null)?.let { images += it; run.lastShotStep = run.actions.size }
        }
        val sb = StringBuilder()
        if (prefix.isNotEmpty()) sb.append(prefix)
        if (unchanged) sb.append(if (sb.isEmpty()) "" else " ").append("(The screen did not change.)")
        if (obs.ownAppInFront) sb.append(if (sb.isEmpty()) "" else " ").append("(Fitz's own Hub is in front; press home or open an app.)")
        sb.append(SCREEN_MARK).append(obs.text)
        if (images.isNotEmpty()) {
            sb.append("\n(screenshot attached").append(if (marks) "; numbered tags = element indices" else "").append(')')
            if (hitch != null) sb.append("\n[Hitch] ").append(hitch)
        }
        return ToolOutput(sb.toString(), images)
    }

    /** Many unlabeled actionable controls, or one big unlabeled surface (canvas, game, map, custom keypad). */
    private fun ambiguous(obs: ScreenObservation): Boolean {
        val acts = obs.elements.filter { it.clickable || it.longClickable }
        if (acts.isEmpty()) return obs.elements.size in 1..3
        val unlabeled = acts.count { it.label.isBlank() || it.derived && it.label.length > 12 }
        if (unlabeled >= 4 && unlabeled * 10 >= acts.size * 4) return true
        val area = obs.width.toLong() * obs.height
        return obs.elements.any { e ->
            e.label.isBlank() && e.bounds.width().toLong() * e.bounds.height() * 3 > area &&
                (e.clickable || e.simpleClass.contains("Surface") || e.simpleClass.contains("Texture") || e.simpleClass.contains("Canvas") || e.simpleClass == "WebView")
        }
    }

    /** The model saw a screenshot within the last 2 steps (coordinate taps are allowed). */
    val recentlySawScreen: Boolean get() = run.actions.size - run.lastShotStep <= 2

    /** Engine: a screen step failed — the next observation (attached now when possible) includes a screenshot. */
    suspend fun hitchShot(note: String): ToolOutput? {
        if (!run.modelVision || !screenAvailable) return null
        run.pendingHitch = note
        return runCatching { observe() }.getOrNull()
    }

    /** Settles after an action, then observes. */
    suspend fun afterAction(summary: String, appLaunch: Boolean = false): ToolOutput =
        observe(prefix = summary, settle = true, appLaunch = appLaunch)

    /**
     * Screenshot of the app window, ≤768 px long edge, JPEG 70, base64. With [marks], actionable elements of that
     * observation get small numbered tags (Set-of-Mark) so the model can act by index from the image.
     */
    suspend fun capture(marks: ScreenObservation? = null): Block.Image? {
        val s = service ?: return null
        val host = Graph.overlay
        val hide = !s.windowCaptureSupported && host != null
        if (hide) engine.onMain { host!!.beginCapture() }
        val shot = try {
            s.captureAppWindowWithOrigin()
        } finally {
            if (hide) engine.post { host!!.endCapture() }
        } ?: return null
        return withContext(Dispatchers.Default) {
            val (bmp, origin) = shot
            val img = if (marks != null && origin != null) runCatching { SetOfMark.draw(bmp, origin, marks) }.getOrNull() ?: bmp else bmp
            if (img !== bmp) bmp.recycle()
            encode(img, maxEdge = if (marks != null) 1024 else 768)
        }
    }

    /**
     * Crops [bounds] (screen px; null = the whole app window) into a JPEG in the workspace and returns its path.
     * API 34+: a window-scoped capture of [windowId] (the element's own window) or of the largest app window, so our
     * Bead / Halo never appear. Older: a full-display capture with our overlays hidden.
     */
    suspend fun cropToFile(bounds: Rect?, name: String, windowId: Int? = null, maxEdge: Int = 720): String? {
        val s = service ?: return null
        var bmp: Bitmap? = null
        var origin: Rect? = null
        if (s.windowCaptureSupported) {
            val win = runCatching {
                val apps = s.windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.root?.packageName?.toString() != s.packageName }
                apps.firstOrNull { it.id == windowId } ?: apps.maxByOrNull { w -> Rect().also { w.getBoundsInScreen(it) }.let { it.width().toLong() * it.height() } }
            }.getOrNull()
            if (win != null) {
                origin = Rect().also { win.getBoundsInScreen(it) }
                bmp = shotWindow(s, win.id) ?: run { delay(450); shotWindow(s, win.id) }
                if (bmp != null && kotlin.math.abs(bmp.width - origin.width()) > 2) origin = null
            }
        }
        if (bmp == null) {
            origin = null
            val host = Graph.overlay
            if (host != null) engine.onMain { host.beginCapture() }
            bmp = try { s.captureScreen() } finally { if (host != null) engine.post { host.endCapture() } }
        }
        val full = bmp ?: return null
        val o = origin
        return withContext(Dispatchers.Default) {
            runCatching {
                val r = bounds?.let { b -> Rect(b).apply { if (o != null) offset(-o.left, -o.top); intersect(0, 0, full.width, full.height) } }?.takeIf { it.width() > 8 && it.height() > 8 }
                val cropped = if (r != null) Bitmap.createBitmap(full, r.left, r.top, r.width(), r.height()) else full
                val longest = maxOf(cropped.width, cropped.height)
                val scaled = if (longest > maxEdge) {
                    val f = maxEdge.toFloat() / longest
                    Bitmap.createScaledBitmap(cropped, (cropped.width * f).toInt().coerceAtLeast(1), (cropped.height * f).toInt().coerceAtLeast(1), true)
                } else cropped
                val f = File(run.workspace, "$name.jpg")
                f.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                if (scaled !== cropped) scaled.recycle()
                if (cropped !== full) cropped.recycle()
                f.absolutePath
            }.getOrNull().also { full.recycle() }
        }
    }

    /** One window-scoped screenshot (API 34+) as a software bitmap; null on failure or rate limit. */
    @android.annotation.SuppressLint("NewApi")
    private suspend fun shotWindow(s: FitzAccessibilityService, windowId: Int): Bitmap? = kotlinx.coroutines.withTimeoutOrNull(3000) {
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val cb = object : android.accessibilityservice.AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: android.accessibilityservice.AccessibilityService.ScreenshotResult) {
                    val buffer = result.hardwareBuffer
                    val out = try {
                        Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.let { hw -> hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() } }
                    } catch (_: Throwable) { null } finally { buffer.close() }
                    if (cont.isActive) cont.resume(out) { _, v, _ -> v?.recycle() } else out?.recycle()
                }
                override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume(null) { _, _, _ -> } }
            }
            try { s.takeScreenshotOfWindow(windowId, s.mainExecutor, cb) } catch (_: Throwable) { if (cont.isActive) cont.resume(null) { _, _, _ -> } }
        }
    }

    companion object {
        fun encode(src: Bitmap, maxEdge: Int = 768, quality: Int = 70): Block.Image {
            val longest = maxOf(src.width, src.height)
            val scaled = if (longest > maxEdge) {
                val f = maxEdge.toFloat() / longest
                Bitmap.createScaledBitmap(src, (src.width * f).toInt().coerceAtLeast(1), (src.height * f).toInt().coerceAtLeast(1), true)
            } else src
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (scaled !== src) scaled.recycle()
            src.recycle()
            return Block.Image(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP), "image/jpeg")
        }
    }
}
