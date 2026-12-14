package io.github.rulermaster1.fitz.background

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.core.Graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Handles every notification action (Stop / Pause / Resume / Answer / Reply / Run now / Skip). */
class NotificationActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_STOP = "io.github.rulermaster1.fitz.action.STOP"
        const val ACTION_PAUSE = "io.github.rulermaster1.fitz.action.PAUSE"
        const val ACTION_RESUME = "io.github.rulermaster1.fitz.action.RESUME"
        const val ACTION_ANSWER = "io.github.rulermaster1.fitz.action.ANSWER"
        const val ACTION_REPLY = "io.github.rulermaster1.fitz.action.REPLY"
        const val ACTION_RUN_NOW = "io.github.rulermaster1.fitz.action.RUN_NOW"
        const val ACTION_SKIP = "io.github.rulermaster1.fitz.action.SKIP"

        const val EXTRA_PROMPT = "prompt_id"
        const val EXTRA_ANSWER = "answer"
        const val EXTRA_CONVERSATION = "conversation_id"
        const val EXTRA_ROUTINE = "routine_id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        Graph.scope.launch(Dispatchers.Main) {
            try {
                when (intent.action) {
                    ACTION_STOP -> Graph.engine.stop()
                    ACTION_PAUSE -> Graph.engine.pause("notification")
                    ACTION_RESUME -> Graph.engine.resume()
                    ACTION_ANSWER -> {
                        val id = intent.getStringExtra(EXTRA_PROMPT) ?: return@launch
                        val typed = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(AgentNotifier.KEY_REPLY)?.toString()
                        Graph.engine.answer(id, typed ?: intent.getStringExtra(EXTRA_ANSWER))
                        AgentNotifier.cancel(app, AgentNotifier.NEEDS_ID)
                        AgentNotifier.cancel(app, AgentNotifier.bgNeedsId(id))
                    }
                    ACTION_REPLY -> {
                        val conv = intent.getStringExtra(EXTRA_CONVERSATION) ?: return@launch
                        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(AgentNotifier.KEY_REPLY)?.toString()?.trim()
                        if (!text.isNullOrEmpty()) Graph.engine.send(text, conv, attachScreen = false, source = RunSource.NOTIFICATION)
                        AgentNotifier.cancel(app, AgentNotifier.resultId(conv))
                    }
                    ACTION_RUN_NOW -> {
                        val id = intent.getStringExtra(EXTRA_ROUTINE) ?: return@launch
                        RoutineScheduler.clearPending(app, id)
                        AgentNotifier.cancelScheduled(app, id)
                        Graph.engine.runRoutine(id, RunSource.SCHEDULE)
                    }
                    ACTION_SKIP -> {
                        val id = intent.getStringExtra(EXTRA_ROUTINE) ?: return@launch
                        RoutineScheduler.clearPending(app, id)
                        AgentNotifier.cancelScheduled(app, id)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
