package io.github.rulermaster1.fitz.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The Updates notification's "Skip this version" action. */
class UpdateReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_SKIP = "io.github.rulermaster1.fitz.action.UPDATE_SKIP"
        const val EXTRA_VERSION = "version"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_SKIP) intent.getStringExtra(EXTRA_VERSION)?.let { Updates.skip(it) }
    }
}
