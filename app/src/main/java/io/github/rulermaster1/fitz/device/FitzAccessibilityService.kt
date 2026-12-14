package io.github.rulermaster1.fitz.device

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.overlay.OverlayController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * The core service: reads screens, performs gestures, hosts the overlay windows.
 *
 * Battery (DESIGN §8.1): while idle it subscribes only to TYPE_WINDOW_STATE_CHANGED (foreground tracking); content,
 * windows and scroll events are armed only while a run needs the screen ([armRun]).
 */
class FitzAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: FitzAccessibilityService? = null
            private set

        private const val IDLE_EVENTS = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        private const val RUN_EVENTS = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED or
            AccessibilityEvent.TYPE_VIEW_SCROLLED
        private const val MIN_SHOT_INTERVAL_MS = 1050L
        private const val SHOT_TIMEOUT_MS = 3000L
        private val SHOT_EXECUTOR = Dispatchers.Default.asExecutor()
        private val IGNORED_FOREGROUND = setOf("com.android.systemui")
    }

    private val _foreground = MutableStateFlow<String?>(null)
    val foregroundPackage: StateFlow<String?> = _foreground.asStateFlow()

    val settleWaiter by lazy { SettleWaiter(packageName) }
    val controller by lazy { DeviceController(this) }

    private val labels = ConcurrentHashMap<String, String>()
    private val runRefs = AtomicInteger(0)
    private val shotLock = Mutex()
    @Volatile private var lastShotAt = 0L
    private var buttonCallback: AccessibilityButtonController.AccessibilityButtonCallback? = null
    /** Watches the "Accessibility button" setting; the floating button is opt-in. */
    private var buttonPrefJob: kotlinx.coroutines.Job? = null
    private var overlay: OverlayController? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        applyEventMask(runRefs.get() > 0)
        rootInActiveWindow?.packageName?.toString()?.let { updateForeground(it) }
        runCatching {
            overlay?.destroy()
            val o = OverlayController(this)
            overlay = o
            Graph.overlay = o
        }
        val cb = object : AccessibilityButtonController.AccessibilityButtonCallback() {
            override fun onClicked(controller: AccessibilityButtonController) {
                Graph.summon(source = RunSource.A11Y_BUTTON)
            }
        }
        runCatching { accessibilityButtonController.registerAccessibilityButtonCallback(cb) }
        buttonCallback = cb
        buttonPrefJob?.cancel()
        buttonPrefJob = kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
            Graph.settings.state.collect { s -> setAccessibilityButton(s.accessibilityButton) }
        }
    }

    /** Shows / hides Android's floating accessibility button (opt-in summon path). */
    private fun setAccessibilityButton(enabled: Boolean) {
        runCatching {
            val info: AccessibilityServiceInfo = serviceInfo ?: return
            val flag = AccessibilityServiceInfo.FLAG_REQUEST_ACCESSIBILITY_BUTTON
            val want = if (enabled) info.flags or flag else info.flags and flag.inv()
            if (want != info.flags) { info.flags = want; serviceInfo = info }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            e.packageName?.toString()?.let { updateForeground(it); noteActivity(it, e.className?.toString()) }
        }
        if (e.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED || e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (runRefs.get() > 0) refreshIgnoredWindows()
        }
        if (runRefs.get() > 0) settleWaiter.onEvent(e)
    }

    private fun updateForeground(pkg: String) {
        if (pkg == packageName || pkg in IGNORED_FOREGROUND || pkg == currentImePackage()) return
        // A state change from a non-app window (a toast, a dialog of the system) does not change the foreground app.
        val appWindowPkg = runCatching {
            windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }?.root?.packageName?.toString()
        }.getOrNull()
        val next = when {
            appWindowPkg != null && appWindowPkg != packageName -> appWindowPkg
            else -> pkg
        }
        if (_foreground.value != next) _foreground.value = next
    }

    /** Last activity-like window class per package (for AppMap screen signatures). */
    private val activities = ConcurrentHashMap<String, String>()

    private fun noteActivity(pkg: String, cls: String?) {
        if (cls.isNullOrBlank() || pkg == packageName) return
        // Activities (and fragments hosts) only; dialogs, toasts and plain views don't change the screen identity.
        val simple = cls.substringAfterLast('.')
        if (simple.endsWith("Activity") || (cls.startsWith(pkg) && !cls.startsWith("android.") && simple.first().isUpperCase() && "Dialog" !in simple && "Toast" !in simple && "Layout" !in simple && "View" !in simple)) {
            activities[pkg] = simple
        }
    }

    fun activityOf(pkg: String?): String? = pkg?.let { activities[it] }

    private fun currentImePackage(): String? = runCatching {
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
    }.getOrNull()

    /** Marks keyboard, overlays and small system bars as noise for the settle waiter. */
    private fun refreshIgnoredWindows() {
        val ws = runCatching { windows }.getOrNull() ?: return
        val dm = resources.displayMetrics
        val area = dm.widthPixels.toLong() * dm.heightPixels
        val r = Rect()
        settleWaiter.ignoredWindows = ws.filter { w ->
            when (w.type) {
                AccessibilityWindowInfo.TYPE_INPUT_METHOD,
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
                AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY,
                AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> true
                AccessibilityWindowInfo.TYPE_SYSTEM -> { w.getBoundsInScreen(r); r.width().toLong() * r.height() * 4 < area }
                else -> false
            }
        }.map { it.id }.toSet()
    }

    /** Arms content/window/scroll events for the duration of a run that uses the screen; ref-counted. */
    fun armRun(active: Boolean) {
        val n = if (active) runRefs.incrementAndGet() else runRefs.updateAndGet { (it - 1).coerceAtLeast(0) }
        applyEventMask(n > 0)
        if (n > 0) refreshIgnoredWindows()
    }

    private fun applyEventMask(running: Boolean) {
        runCatching {
            val info: AccessibilityServiceInfo = serviceInfo ?: return
            val want = if (running) RUN_EVENTS else IDLE_EVENTS
            if (info.eventTypes != want) {
                info.eventTypes = want
                info.notificationTimeout = if (running) 50 else 100
                serviceInfo = info
            }
        }
    }

    fun appLabel(pkg: String): String = labels.getOrPut(pkg) {
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }
            .getOrDefault(pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() })
    }

    /** Screen on and unlocked. */
    val isScreenInteractive: Boolean
        get() {
            val pm = getSystemService(PowerManager::class.java)
            val km = getSystemService(KeyguardManager::class.java)
            return (pm?.isInteractive ?: false) && !(km?.isKeyguardLocked ?: true)
        }

    /** Full-display screenshot as software ARGB_8888 bitmap (null on failure / rate limit). */
    suspend fun captureScreen(): Bitmap? = shot(windowId = null)

    /**
     * Agent observation capture. API 34+: the top app window only (our overlays never appear). Below 34 (or if
     * no app window is found) a full-display capture; the caller hides overlays around it (beginCapture/endCapture).
     */
    suspend fun captureAppWindow(): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val w = runCatching {
                windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root?.packageName?.toString() != packageName }
                    .maxByOrNull { it.layer }
            }.getOrNull()
            if (w != null) shot(w.id)?.let { return it }
        }
        return shot(null)
    }

    /**
     * Like [captureAppWindow], plus the captured area's origin in screen pixels (null = the full display, origin 0,0),
     * so callers can map element bounds onto the image (Set-of-Mark tags). Origin null = unknown mapping.
     */
    suspend fun captureAppWindowWithOrigin(): Pair<Bitmap, Rect?>? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val w = runCatching {
                windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root?.packageName?.toString() != packageName }
                    .maxByOrNull { it.layer }
            }.getOrNull()
            if (w != null) {
                val origin = Rect().also { w.getBoundsInScreen(it) }
                shot(w.id)?.let { bmp -> return bmp to origin.takeIf { kotlin.math.abs(bmp.width - it.width()) <= 2 } }
            }
        }
        return shot(null)?.let { it to Rect(0, 0, it.width, it.height) }
    }

    /** True when window-scoped capture is used (overlays need not hide). */
    val windowCaptureSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    private suspend fun shot(windowId: Int?): Bitmap? = shotLock.withLock {
        val wait = MIN_SHOT_INTERVAL_MS - (SystemClock.uptimeMillis() - lastShotAt)
        if (wait > 0) delay(wait)
        var r = shotOnce(windowId)
        if (r.second == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
            delay(400)
            r = shotOnce(windowId)
        }
        lastShotAt = SystemClock.uptimeMillis()
        r.first
    }

    private suspend fun shotOnce(windowId: Int?): Pair<Bitmap?, Int> = withTimeoutOrNull(SHOT_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            val cb = object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val buffer = result.hardwareBuffer
                    val bmp = try {
                        val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                        val copy = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        hw?.recycle()
                        copy
                    } catch (_: Throwable) {
                        null
                    } finally {
                        buffer.close()
                    }
                    if (cont.isActive) cont.resume(bmp to 0) else bmp?.recycle()
                }

                override fun onFailure(errorCode: Int) {
                    if (cont.isActive) cont.resume(null to errorCode)
                }
            }
            try {
                if (windowId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    takeScreenshotOfWindow(windowId, SHOT_EXECUTOR, cb)
                } else {
                    takeScreenshot(Display.DEFAULT_DISPLAY, SHOT_EXECUTOR, cb)
                }
            } catch (_: Throwable) {
                if (cont.isActive) cont.resume(null to -1)
            }
        }
    } ?: (null to -2)

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        clear()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clear()
        super.onDestroy()
    }

    private fun clear() {
        buttonPrefJob?.cancel(); buttonPrefJob = null
        buttonCallback?.let { cb -> runCatching { accessibilityButtonController.unregisterAccessibilityButtonCallback(cb) } }
        buttonCallback = null
        overlay?.let { o ->
            runCatching { o.destroy() }
            if (Graph.overlay === o) Graph.overlay = null
        }
        overlay = null
        if (instance === this) instance = null
    }
}
