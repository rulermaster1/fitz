package io.github.rulermaster1.fitz.core

import android.app.Application
import android.content.Context
import android.content.Intent
import io.github.rulermaster1.fitz.agent.AgentEngine
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.data.AppletStore
import io.github.rulermaster1.fitz.data.ConversationStore
import io.github.rulermaster1.fitz.data.MemoryStore
import io.github.rulermaster1.fitz.data.RoutineStore
import io.github.rulermaster1.fitz.data.SecretStore
import io.github.rulermaster1.fitz.data.SettingsStore
import io.github.rulermaster1.fitz.device.FitzAccessibilityService
import io.github.rulermaster1.fitz.llm.LlmRouter
import io.github.rulermaster1.fitz.overlay.OverlayController
import io.github.rulermaster1.fitz.sandbox.Sandbox
import io.github.rulermaster1.fitz.sandbox.WebTools
import io.github.rulermaster1.fitz.ui.HubActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Tiny service locator: every long-lived singleton of the app. */
object Graph {
    lateinit var app: Application
        private set

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.MINUTES)
            .writeTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    val settings by lazy { SettingsStore(app, scope) }
    val secrets by lazy { SecretStore(app) }
    val conversations by lazy { ConversationStore(app, scope) }
    val memories by lazy { MemoryStore(app, scope) }
    val routines by lazy { RoutineStore(app, scope) }
    val applets by lazy { AppletStore(app, scope) }
    val reports by lazy { io.github.rulermaster1.fitz.reports.ReportStore(app, scope) }

    val llm by lazy { LlmRouter(http, settings, secrets) }
    val sandbox by lazy { Sandbox(app) }
    val web by lazy { WebTools(http, settings, secrets) }
    val engine by lazy { AgentEngine(app) }

    /** Set by the accessibility service while it runs. */
    @Volatile var overlay: OverlayController? = null

    /** True while the overlay chat panel (CHAT mode) is on screen. */
    val overlayVisible = MutableStateFlow(false)

    fun init(app: Application) {
        this.app = app
    }

    val accessibilityRunning: Boolean get() = FitzAccessibilityService.instance != null

    /**
     * Bring up Fitz over whatever is on screen. Falls back to the setup activity when the accessibility
     * service is not enabled yet.
     */
    fun summon(context: Context = app, source: RunSource = RunSource.OVERLAY, conversationId: String? = null) {
        val o = overlay
        if (o != null) {
            o.summon(source, conversationId)
        } else {
            context.startActivity(
                Intent(context, HubActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            )
        }
    }
}
