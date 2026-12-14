package io.github.rulermaster1.fitz.overlay.studio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.view.WindowManager
import androidx.compose.runtime.mutableStateOf
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.overlay.OverlayController
import io.github.rulermaster1.fitz.overlay.OverlayRoot
import io.github.rulermaster1.fitz.overlay.OverlayWindow
import io.github.rulermaster1.fitz.ui.HubActivity

/**
 * Applet Studio in the overlay: one full-screen focusable accessibility window above everything (chat hidden while
 * it is open and restored afterwards). Back walks out of menus/modes, then closes; Home / Recents close it.
 */
internal class StudioWindow(private val ctl: OverlayController, private val appletId: String) {
    private var win: OverlayWindow? = null
    private val back = StudioBack()
    private var chatWasHidden = false
    private var receiver: BroadcastReceiver? = null

    fun open(): Boolean {
        val ctx = ctl.context
        val wm = ctx.getSystemService(WindowManager::class.java)
        val params = OverlayWindow.params(flags = 0)
        val w = OverlayWindow(ctx, wm, "studio", params) {
            OverlayRoot(ctl.model, ctl.uri) {
                AppletStudioScreen(appletId, onClose = { close() }, env = StudioEnv(stepAside = { stepAside() }), back = back)
            }
        }
        w.frame.onBack = { back.handler?.invoke() ?: run { close(); true } }
        ctl.setChatHidden(true)
        chatWasHidden = true
        if (!w.attach()) { ctl.setChatHidden(false); return false }
        win = w
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                val reason = i?.getStringExtra("reason")
                if (reason == "homekey" || reason == "recentapps") close()
            }
        }
        runCatching {
            @Suppress("DEPRECATION") val f = IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ctx.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else ctx.registerReceiver(r, f)
            receiver = r
        }
        return true
    }

    /** Hides the Studio for a system dialog (mic permission); returns the restore function. */
    private fun stepAside(): () -> Unit {
        val w = win ?: return {}
        w.frame.visibility = android.view.View.INVISIBLE
        w.setTouchable(false); w.setFocusable(false)
        var done = false
        return { if (!done) { done = true; if (w.attached) { w.frame.visibility = android.view.View.VISIBLE; w.setTouchable(true); w.setFocusable(true) } } }
    }

    fun close() {
        val w = win ?: return
        win = null
        receiver?.let { runCatching { ctl.context.unregisterReceiver(it) } }
        receiver = null
        w.remove()
        if (chatWasHidden) ctl.setChatHidden(false)
        if (current === this) current = null
    }

    companion object {
        internal var current: StudioWindow? = null
    }
}

/** Opens Applet Studio for [appletId] as a full-screen overlay surface (replaces any open Studio). */
internal fun openStudioWindow(ctl: OverlayController, appletId: String) {
    if (Graph.applets.get(appletId) == null) return
    StudioWindow.current?.close()
    val w = StudioWindow(ctl, appletId)
    if (w.open()) StudioWindow.current = w
}

/** Entry used by applet cards, the full-screen applet header and the Hub. */
object AppletStudioLauncher {
    /** Hub fallback (no overlay): the applet whose Studio the Hub's applet detail should show. */
    val hubPending = mutableStateOf<String?>(null)

    fun open(context: Context, appletId: String) {
        val o = Graph.overlay
        if (o != null) { o.openAppletStudio(appletId); return }
        hubPending.value = appletId
        if (context !is HubActivity) runCatching {
            context.startActivity(
                Intent(context, HubActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(HubActivity.EXTRA_OPEN_HUB, true).putExtra(HubActivity.EXTRA_APPLET, appletId),
            )
        }
    }
}
