package io.github.rulermaster1.fitz.ui

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.os.SystemClock

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.ui.hub.HubLinks
import io.github.rulermaster1.fitz.ui.hub.HubNav
import io.github.rulermaster1.fitz.ui.hub.HubRoot
import io.github.rulermaster1.fitz.ui.hub.LocalInOverlay
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.theme.FitzTheme
import io.github.rulermaster1.fitz.ui.theme.fitzColors
import io.github.rulermaster1.fitz.ui.theme.isDark

/**
 * Launcher + ASSIST entry. When Fitz is ready (onboarded, accessibility service running) a plain launch just
 * summons the overlay over whatever is on screen and finishes without animation. Otherwise — or when asked
 * explicitly via [HubLinks.open] — it shows the Hub (Settings) or onboarding.
 */
class HubActivity : ComponentActivity() {

    companion object {
        const val ACTION_SUMMON = "io.github.rulermaster1.fitz.action.SUMMON"
        const val EXTRA_OPEN_HUB = "open_hub"
        const val EXTRA_TAB = "tab"
        const val EXTRA_ROUTINE = "routine_id"
        const val EXTRA_APPLET = "applet_id"
        const val EXTRA_CONVERSATION = "conversation_id"
        /** RunSource name for ACTION_SUMMON (TILE, NOTIFICATION, …). */
        const val EXTRA_SOURCE = "source"
        /** Applet id: open Applet Studio (overlay when available, else inside the Hub's applet detail). */
        const val EXTRA_APPLET_STUDIO = "applet_studio"
    }

    private val nav = HubNav()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && openStudio(intent)) {
            finishQuietly()
            return
        }
        if (savedInstanceState == null && trySummon(intent)) {
            finishQuietly()
            return
        }
        if (savedInstanceState == null && isPlainSummon(intent) && Graph.settings.value.onboarded && serviceEnabledInSettings()) {
            // Cold start from the side key: Android starts this Activity before it has re-bound the accessibility
            // service. Wait briefly for it instead of falling back to the Hub (issue #6).
            lifecycleScope.launch {
                val deadline = SystemClock.uptimeMillis() + 2500
                while (SystemClock.uptimeMillis() < deadline && (!Graph.accessibilityRunning || Graph.overlay == null)) delay(100)
                if (trySummon(intent)) { finishQuietly(); return@launch }
                showServiceStopped()
            }
            return
        }
        showHub()
        nav.apply(intent)
    }

    private fun isPlainSummon(i: Intent?): Boolean {
        if (i == null || i.getBooleanExtra(EXTRA_OPEN_HUB, false)) return false
        val a = i.action
        return a == null || a == Intent.ACTION_MAIN || a == Intent.ACTION_ASSIST || a == ACTION_SUMMON
    }

    /** The user enabled Fitz in Accessibility settings (it may still not be bound, e.g. after a crash). */
    private fun serviceEnabledInSettings(): Boolean = runCatching {
        val enabled = android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        enabled.split(':').any { it.startsWith("$packageName/") }
    }.getOrDefault(false)

    /**
     * Enabled but not running: Android stops an accessibility service after its app crashes and keeps it stopped
     * until it is toggled or the phone restarts. Explain that instead of silently showing settings.
     */
    private fun showServiceStopped() {
        android.widget.Toast.makeText(
            this,
            "Fitz's accessibility service stopped. Turn Fitz off and on in Accessibility settings to summon it again.",
            android.widget.Toast.LENGTH_LONG,
        ).show()
        intent.putExtra(EXTRA_OPEN_HUB, true).putExtra(EXTRA_TAB, "system")
        showHub()
        nav.apply(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (openStudio(intent)) return
        if (trySummon(intent)) {
            finishQuietly()
            return
        }
        nav.apply(intent)
    }

    /** EXTRA_APPLET_STUDIO: true when the overlay took it (caller finishes); otherwise routes the Hub to the detail + Studio. */
    private fun openStudio(i: Intent?): Boolean {
        val id = i?.getStringExtra(EXTRA_APPLET_STUDIO) ?: return false
        i.removeExtra(EXTRA_APPLET_STUDIO)
        if (Graph.overlay != null && Graph.settings.value.onboarded) {
            io.github.rulermaster1.fitz.overlay.studio.AppletStudioLauncher.open(this, id)
            return true
        }
        io.github.rulermaster1.fitz.overlay.studio.AppletStudioLauncher.hubPending.value = id
        i.putExtra(EXTRA_OPEN_HUB, true).putExtra(EXTRA_APPLET, id)
        return false
    }

    private fun trySummon(i: Intent?): Boolean {
        if (i == null || i.getBooleanExtra(EXTRA_OPEN_HUB, false)) return false
        val action = i.action
        val plain = action == null || action == Intent.ACTION_MAIN || action == Intent.ACTION_ASSIST || action == ACTION_SUMMON
        if (!plain) return false
        val s = Graph.settings.value
        if (!s.onboarded || !Graph.accessibilityRunning || Graph.overlay == null) return false
        val source = when (action) {
            Intent.ACTION_ASSIST -> RunSource.ASSISTANT
            ACTION_SUMMON -> i.getStringExtra(EXTRA_SOURCE)?.let { n -> RunSource.entries.firstOrNull { it.name == n } } ?: RunSource.LAUNCHER
            else -> RunSource.LAUNCHER
        }
        Graph.summon(this, source, i.getStringExtra(EXTRA_CONVERSATION))
        return true
    }

    private fun finishQuietly() {
        finish()
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
        else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    private fun showHub() {
        // The manifest theme is translucent so the summon path never flashes; the Hub itself is opaque ink.
        runCatching { setTranslucent(false) }
        enableEdgeToEdge()
        val dark0 = Graph.settings.value.let { it.themeMode != io.github.rulermaster1.fitz.data.ThemeMode.LIGHT }
        window.setBackgroundDrawable(ColorDrawable(fitzColors(dark0).ink.toArgb()))
        val pm = getSystemService(PowerManager::class.java)
        val animScale = runCatching { android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)
        setContent {
            val settings by Graph.settings.state.collectAsState()
            val dark = isDark(settings)
            val reduce = settings.reduceMotion || animScale == 0f || pm?.isPowerSaveMode == true
            FitzTheme(dark = dark, accent = settings.accent) {
                CompositionLocalProvider(LocalReduceMotion provides reduce, LocalInOverlay provides false) {
                    HubRoot(nav = nav, onFinish = { finish() })
                }
            }
        }
    }
}
