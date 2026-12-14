package io.github.rulermaster1.fitz.background

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.rulermaster1.fitz.core.Graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** After boot / app update: recompute every Action schedule (WorkManager also persists work across reboots). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val app = context.applicationContext
        Graph.scope.launch(Dispatchers.IO) {
            try { RoutineScheduler.reschedule(app) } finally { pending.finish() }
        }
    }
}
