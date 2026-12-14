package io.github.rulermaster1.fitz.reports

import android.content.Context
import android.os.Build
import io.github.rulermaster1.fitz.BuildConfig
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.ChatMessage
import io.github.rulermaster1.fitz.data.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Builds the opt-in [DiagnosticsBundle] for a report. Every string is scrubbed; API keys are never read. */
object Diagnostics {

    suspend fun build(ctx: Context, r: BugReport): DiagnosticsBundle = withContext(Dispatchers.IO) {
        DiagnosticsBundle(
            device = if (r.includeDevice) runCatching { device(r) }.getOrDefault(emptyList()) else emptyList(),
            settings = if (r.includeDevice) runCatching { settings() }.getOrDefault(emptyList()) else emptyList(),
            run = if (r.includeRun) runCatching { run(r) }.getOrDefault(emptyList()) else emptyList(),
            logs = if (r.includeLogs) r.logSnapshot.ifEmpty { logcat() } else emptyList(),
            hasScreenshot = r.includeScreenshot && r.screenshotPath?.let { File(it).exists() } == true,
        )
    }

    fun device(r: BugReport): List<String> = buildList {
        add("Fitz ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})")
        add("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        add("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        add("Locale: ${Locale.getDefault().toLanguageTag()}")
        val meta = r.conversationId?.let { Graph.conversations.meta(it) }
        runCatching { Graph.llm.mainTarget(meta) }.getOrNull()?.let { t ->
            add("Provider: ${t.provider.name} · model ${Scrubber.secrets(t.model)} · thinking ${t.thinking.name.lowercase()}")
        }
        add("Accessibility service: ${if (Graph.accessibilityRunning) "running" else "off"}")
        r.appPackage?.let { add("App in front: $it") }
    }

    /** Non-secret settings that change agent behaviour. No custom instructions, names, base URLs or keys. */
    fun settings(): List<String> {
        val s = Graph.settings.value
        return listOf(
            "Leash: ${s.leash.name.lowercase()} · pause on touch ${on(s.pauseOnTouch)} · max steps ${s.maxSteps}",
            "Vision: ${on(s.vision)} · attach screen on summon ${on(s.attachScreenOnSummon)}",
            "Background model: ${s.backgroundProvider?.name ?: "same as main"}${s.backgroundModel?.let { " · ${Scrubber.secrets(it)}" } ?: ""}",
            "Learning: ${s.learning.name.lowercase()} · trails ${on(s.trailsEnabled)} · suggestions ${on(s.suggestions)}",
            "Voice: stt ${s.sttEngine.name.lowercase()} · cleanup ${on(s.sttCleanup)} · voice replies ${on(s.voiceReplies)} · listen on summon ${on(s.listenOnSummon)}",
            "Look: theme ${s.themeMode.name.lowercase()} · reduce motion ${on(s.reduceMotion)} · ripple ${s.summonEffect.name.lowercase()} · haptics ${on(s.haptics)}",
            "Tools: search ${s.searchEngine.name.lowercase()} · python ${on(s.pythonEnabled)}",
            "Per-app policies: ${s.appPolicies.size} · custom instructions ${if (s.customInstructions.isBlank()) "none" else "set (not included)"}",
        )
    }

    private fun on(b: Boolean) = if (b) "on" else "off"

    /** The linked run: plan, steps (tool + scrubbed summary), outcome and receipt. Message bodies are never included. */
    fun run(r: BugReport): List<String> {
        val convId = r.conversationId ?: return emptyList()
        val conv = Graph.conversations.get(convId) ?: return emptyList()
        val msg: ChatMessage = r.messageId?.let { id -> conv.messages.firstOrNull { it.id == id } }
            ?: conv.messages.lastOrNull { it.role == Role.ASSISTANT } ?: return emptyList()
        return runLines(msg, conv.meta.kind.name)
    }

    fun runLines(msg: ChatMessage, kind: String): List<String> = buildList {
        add("Conversation kind: ${kind.lowercase()} · source ${msg.source.name.lowercase()}")
        add("Model: ${msg.model?.let { Scrubber.secrets(it) } ?: "unknown"} · outcome ${(msg.outcome?.name ?: "REPORT").lowercase()}${if (msg.error) " · ended with an error" else ""}")
        if (msg.error) add("Error: " + clean(msg.text).take(300))
        if (msg.steps.isNotEmpty()) {
            add("Plan:")
            msg.steps.forEachIndexed { i, t ->
                add("  ${i + 1}. [${t.status.name}] ${clean(t.title)}${t.detail?.let { " — " + clean(it).take(120) } ?: ""}")
            }
        }
        if (msg.actions.isNotEmpty()) {
            add("Steps (${msg.actions.size}):")
            msg.actions.takeLast(60).forEach { a ->
                val summary = if (a.tool == "type_text" || a.tool == "clipboard_set") "Typing ${Scrubber.TEXT}" else clean(a.summary).take(120)
                add("  ${if (a.ok) "ok  " else "FAIL"} ${a.tool} — $summary${a.appPackage?.let { " ($it)" } ?: ""}${if (a.irreversible) " [irreversible]" else ""}")
            }
        }
        if (msg.checkpoints.isNotEmpty()) add("Checkpoints: ${msg.checkpoints.size} (answers not included)")
        msg.receipt?.let { rc ->
            add("Receipt: %.1f s · %d steps · tokens in %d / out %d".format(Locale.US, rc.durationMs / 1000.0, rc.stepCount, rc.tokensIn, rc.tokensOut))
            if (rc.appsTouched.isNotEmpty()) add("Apps touched: ${rc.appsTouched.joinToString()}")
            if (rc.irreversibleActions.isNotEmpty()) add("Irreversible: ${rc.irreversibleActions.joinToString { clean(it).take(60) }}")
        }
    }

    private fun clean(s: String) = Scrubber.scrub(Scrubber.redactQuoted(s)).replace('\n', ' ')

    /** This process's own recent log lines (`logcat -d --pid`), scrubbed and capped. Empty on failure. */
    fun logcat(maxLines: Int = 200, timeoutMs: Long = 2500): List<String> = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-v", "time", "--pid=${android.os.Process.myPid()}", "-t", "800")
            .redirectErrorStream(true).start()
        val lines = ArrayList<String>()
        val reader = Thread {
            runCatching { p.inputStream.bufferedReader().useLines { seq -> seq.forEach { synchronized(lines) { lines += it } } } }
        }.apply { isDaemon = true; start() }
        reader.join(timeoutMs)
        if (!p.waitFor(100, TimeUnit.MILLISECONDS)) p.destroy()
        Scrubber.scrubLogLines(synchronized(lines) { lines.toList() }, maxLines)
    }.getOrDefault(emptyList())
}
