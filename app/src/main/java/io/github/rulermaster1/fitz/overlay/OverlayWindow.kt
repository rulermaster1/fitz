package io.github.rulermaster1.fitz.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/** Owners a ComposeView needs when it lives in a service-owned window (no Activity). One per window. */
internal class WindowOwners : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val viewModelStore = ViewModelStore()
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    init {
        saved.performAttach()
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
    }

    fun resume() { if (registry.currentState != Lifecycle.State.DESTROYED) registry.currentState = Lifecycle.State.RESUMED }

    fun destroy() {
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}

/** Root view of every overlay window: forwards Back and outside touches to the controller. */
@SuppressLint("ViewConstructor")
internal class OverlayFrame(context: Context) : FrameLayout(context) {
    var onBack: (() -> Boolean)? = null
    var onOutside: (() -> Unit)? = null
    var onAnyTouch: (() -> Unit)? = null

    private var backCallback: Any? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // With enableOnBackInvokedCallback the system no longer delivers KEYCODE_BACK; register on the window.
        if (android.os.Build.VERSION.SDK_INT >= 33 && onBack != null) {
            val cb = android.window.OnBackInvokedCallback { onBack?.invoke() }
            findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
            backCallback = cb
        }
    }

    override fun onDetachedFromWindow() {
        if (android.os.Build.VERSION.SDK_INT >= 33) (backCallback as? android.window.OnBackInvokedCallback)?.let {
            findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(it)
        }
        backCallback = null
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && onBack != null) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) { if (onBack?.invoke() == true) return true }
            else if (event.action == KeyEvent.ACTION_DOWN) return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) { onOutside?.invoke(); return false }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) onAnyTouch?.invoke()
        return super.dispatchTouchEvent(ev)
    }
}

/**
 * One TYPE_ACCESSIBILITY_OVERLAY window hosting a ComposeView. Create on demand, [remove] when unused.
 * All calls on the main thread.
 */
internal class OverlayWindow(
    private val context: Context,
    private val wm: WindowManager,
    val name: String,
    val params: WindowManager.LayoutParams,
    content: @Composable () -> Unit,
) {
    private val owners = WindowOwners()
    val frame = OverlayFrame(context)
    val compose = ComposeView(context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent(content)
    }
    var attached = false
        private set

    init {
        frame.setViewTreeLifecycleOwner(owners)
        frame.setViewTreeSavedStateRegistryOwner(owners)
        frame.setViewTreeViewModelStoreOwner(owners)
        frame.addView(compose, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        params.title = "Fitz $name"
    }

    fun attach(): Boolean {
        if (attached) return true
        return try {
            owners.resume()
            wm.addView(frame, params)
            attached = true
            true
        } catch (e: RuntimeException) {
            android.util.Log.w("FitzOverlay", "addView $name failed", e)
            owners.destroy()
            false
        }
    }

    fun update() {
        if (attached) runCatching { wm.updateViewLayout(frame, params) }
    }

    fun setFocusable(focusable: Boolean) {
        val f = params.flags
        val nf = if (focusable) f and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() else f or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (nf != f) { params.flags = nf; update() }
    }

    fun setTouchable(touchable: Boolean) {
        val f = params.flags
        val nf = if (touchable) f and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() else f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (nf != f) { params.flags = nf; update() }
    }

    /** Window bounds on screen (px), or null when not laid out. */
    fun screenRect(): Rect? {
        if (!attached || frame.width == 0) return null
        val loc = IntArray(2)
        frame.getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + frame.width, loc[1] + frame.height)
    }

    fun remove() {
        if (attached) runCatching { wm.removeViewImmediate(frame) }
        attached = false
        owners.destroy()
    }

    companion object {
        private const val BASE = WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

        fun params(
            width: Int = WindowManager.LayoutParams.MATCH_PARENT,
            height: Int = WindowManager.LayoutParams.MATCH_PARENT,
            flags: Int,
            gravity: Int = Gravity.TOP or Gravity.START,
            fitInsets: Int = 0,
        ) = WindowManager.LayoutParams(
            width, height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, BASE or flags, PixelFormat.TRANSLUCENT,
        ).apply {
            this.gravity = gravity
            fitInsetsTypes = fitInsets
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            @Suppress("DEPRECATION")
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        }

        /** Full screen, never touchable or focusable (Halo). */
        fun passThrough() = params(
            flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        )

        /**
         * Below the status bar (porthole), consumes touches (Backdrop, Chat, editor). With [cutout] the window also
         * fits the display cutout's top edge, so on punch-hole phones (or when an immersive app hides the status
         * bar) no control ever sits under the camera. Side cutouts (landscape) are handled inside the content.
         */
        fun belowStatusBar(focusable: Boolean, cutout: Boolean = false) = params(
            flags = (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            fitInsets = WindowInsets.Type.statusBars() or (if (cutout) WindowInsets.Type.displayCutout() else 0),
        ).apply {
            if (cutout) {
                fitInsetsSides = WindowInsets.Side.TOP
                // Fit the status bar even while an immersive app has it hidden.
                isFitInsetsIgnoringVisibility = true
            }
        }

        /** Wrap-content floating window positioned by x/y from the top-left (Bead, Task list). */
        fun floating() = params(
            width = WindowManager.LayoutParams.WRAP_CONTENT,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        )

        /** Bottom, full width, wrap content (Tray). */
        fun bottom() = params(
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            gravity = Gravity.BOTTOM,
        )
    }
}

internal fun View.onLayoutSize(fn: (Int, Int) -> Unit) {
    addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
        if (r - l != or - ol || b - t != ob - ot) fn(r - l, b - t)
    }
}
