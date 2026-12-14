package io.github.rulermaster1.fitz.assist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.ui.HubActivity

/** Creates a UI-less session that hands straight over to the overlay (or the Hub when it isn't available). */
class FitzSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = FitzSession(this)
}

private class FitzSession(ctx: Context) : VoiceInteractionSession(ctx) {
    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        setUiEnabled(false) // no session window: the overlay is our UI
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        if (Graph.overlay != null) {
            Graph.summon(context, RunSource.ASSISTANT)
        } else {
            val i = Intent(context, HubActivity::class.java).setAction(Intent.ACTION_ASSIST)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            runCatching { startAssistantActivity(i) }.onFailure { runCatching { context.startActivity(i) } }
        }
        hide()
        finish()
    }
}
