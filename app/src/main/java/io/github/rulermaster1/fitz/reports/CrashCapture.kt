package io.github.rulermaster1.fitz.reports

import android.app.Application
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppJson
import kotlinx.coroutines.launch
import java.io.File

/**
 * Uncaught-exception hook: writes a scrubbed CRASH report draft synchronously, then delegates to the previous
 * (default) handler so Android still shows / logs the crash. On the next start the draft is merged into
 * [ReportStore] and the user is asked "Fitz crashed last time — send a report?".
 */
object CrashCapture {
    @Volatile private var installed = false

    fun install(app: Application) {
        if (installed) return
        installed = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { write(app, t, e) }
            if (prev != null) prev.uncaughtException(t, e)
            else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    /** On start: post the crash notice once for a fresh crash draft (the Hub also asks when opened). */
    fun onStart(app: Application) {
        Graph.scope.launch {
            runCatching {
                val r = Graph.reports.unseenCrash() ?: return@runCatching
                ReportNotifier.crash(app, r)
            }
            runCatching { ReportTracker.schedule(app) }
        }
    }

    fun buildReport(t: Thread, e: Throwable, logs: List<String>): BugReport {
        var root = e
        while (root.cause != null && root.cause !== root) root = root.cause!!
        val frame = (root.stackTrace + e.stackTrace).firstOrNull { it.className.startsWith("io.github.rulermaster1.fitz") }
        val where = frame?.let { " in ${it.className.substringAfterLast('.')}.${it.methodName}" }.orEmpty()
        val trace = e.stackTraceToString().lines().take(80).joinToString("\n")
        return BugReport(
            source = ReportSource.CRASH,
            title = "Crash: ${root.javaClass.simpleName}$where".take(120),
            description = "Fitz stopped unexpectedly (thread ${Scrubber.scrub(t.name)}).",
            actual = "```\n${Scrubber.scrub(trace).replace("```", "'''")}\n```",
            severity = ReportSeverity.HIGH,
            includeRun = false,
            includeLogs = logs.isNotEmpty(),
            logSnapshot = logs,
            seen = false,
        )
    }

    private fun write(app: Application, t: Thread, e: Throwable) {
        val logs = runCatching { Diagnostics.logcat(maxLines = 150, timeoutMs = 1200) }.getOrDefault(emptyList())
        val r = buildReport(t, e, logs)
        val dir = ReportStore.dir(app)
        val tmp = File(dir, ReportStore.CRASH_FILE + ".tmp")
        tmp.writeText(AppJson.encodeToString(BugReport.serializer(), r))
        tmp.renameTo(File(dir, ReportStore.CRASH_FILE))
    }
}
