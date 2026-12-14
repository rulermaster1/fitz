package io.github.rulermaster1.fitz.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Speaks short answers when settings.voiceReplies is on. Created lazily, shut down 60 s after the last utterance so an
 * idle Fitz holds no TTS engine.
 */
class Speaker(private val context: Context) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var voiceName: String? = null
    private val main = Handler(Looper.getMainLooper())
    private val idleShutdown = Runnable { shutdown() }

    fun speak(text: String, voice: String? = null) {
        val t = text.trim().take(400)
        if (t.isEmpty()) return
        voiceName = voice
        main.removeCallbacks(idleShutdown)
        val engine = tts
        if (engine == null) {
            pending = t
            tts = TextToSpeech(context) { status ->
                ready = status == TextToSpeech.SUCCESS
                if (ready) { applyVoice(); pending?.let { say(it) }; pending = null }
            }
        } else if (ready) say(t) else pending = t
        main.postDelayed(idleShutdown, 60_000)
    }

    private fun applyVoice() {
        val e = tts ?: return
        val name = voiceName
        val v = if (name != null) runCatching { e.voices?.firstOrNull { it.name == name } }.getOrNull() else null
        if (v != null) e.voice = v else runCatching { e.language = Locale.getDefault() }
    }

    private fun say(t: String) { tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "fitz-reply") }

    fun stop() { runCatching { tts?.stop() } }

    fun shutdown() {
        main.removeCallbacks(idleShutdown)
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
        ready = false
    }
}
