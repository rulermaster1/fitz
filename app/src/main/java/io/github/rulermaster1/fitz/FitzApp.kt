package io.github.rulermaster1.fitz

import android.app.Application
import io.github.rulermaster1.fitz.background.AgentNotifier
import io.github.rulermaster1.fitz.background.RoutineScheduler
import io.github.rulermaster1.fitz.core.Graph

class FitzApp : Application() {
    override fun onCreate() {
        super.onCreate()
        io.github.rulermaster1.fitz.reports.CrashCapture.install(this)
        Graph.init(this)
        AgentNotifier.init(this)
        RoutineScheduler.observe(this)
        io.github.rulermaster1.fitz.reports.CrashCapture.onStart(this)
        io.github.rulermaster1.fitz.update.Updates.init(this)
    }
}
