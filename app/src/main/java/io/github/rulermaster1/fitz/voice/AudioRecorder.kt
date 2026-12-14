package io.github.rulermaster1.fitz.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import kotlin.concurrent.thread
import kotlin.coroutines.resume

/**
 * 16 kHz mono PCM capture for cloud STT, with the [Vad] deciding when the utterance is over. Level and end
 * callbacks arrive on the recording thread.
 */
class AudioRecorder {
    @Volatile private var running = false
    @Volatile private var cancelled = false
    private var worker: Thread? = null
    private val pcm = ByteArrayOutputStream()
    @Volatile var heard = false; private set
    @Volatile private var speechStartMs = -1

    /** Starts capturing. [onLevel] 0..1; [onEnd] once, with why it stopped (not called after [cancel]). */
    @SuppressLint("MissingPermission")
    fun start(autoStop: Boolean, onLevel: (Float) -> Unit, onEnd: (Vad.End) -> Unit): Boolean {
        cancel()
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME * 2 * 8))
        }.getOrNull() ?: return false
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return false }
        synchronized(pcm) { pcm.reset() }
        heard = false; speechStartMs = -1
        cancelled = false
        running = true
        runCatching { rec.startRecording() }.onFailure { rec.release(); running = false; return false }
        worker = thread(name = "fitz-stt-rec", priority = Thread.MAX_PRIORITY) {
            val vad = Vad(autoStop = autoStop)
            val buf = ShortArray(FRAME)
            val bytes = ByteArray(FRAME * 2)
            var end = Vad.End.NONE
            try {
                while (running) {
                    val n = rec.read(buf, 0, FRAME)
                    if (n <= 0) { if (n < 0) break else continue }
                    for (i in 0 until n) { bytes[2 * i] = buf[i].toInt().toByte(); bytes[2 * i + 1] = (buf[i].toInt() shr 8).toByte() }
                    synchronized(pcm) { pcm.write(bytes, 0, n * 2) }
                    val db = vad.levelDb(buf, n)
                    end = vad.feed(db, n * 1000 / RATE)
                    heard = vad.heard; speechStartMs = vad.speechStartMs
                    onLevel(vad.level(db))
                    if (end != Vad.End.NONE) break
                }
            } finally {
                runCatching { rec.stop() }
                rec.release()
                val wasCancelled = cancelled
                running = false
                if (!wasCancelled) onEnd(if (end == Vad.End.NONE) Vad.End.SILENCE else end)
            }
        }
        return true
    }

    /** Ends capture; onEnd follows from the recording thread. */
    fun stop() { running = false }

    fun cancel() {
        cancelled = true
        running = false
        worker?.join(300)
        worker = null
    }

    /** Captured PCM with leading silence trimmed to 300 ms. */
    fun audio(): ByteArray {
        val all = synchronized(pcm) { pcm.toByteArray() }
        val startMs = (speechStartMs - 300).coerceAtLeast(0)
        val from = (startMs.toLong() * RATE / 1000 * 2).toInt().coerceIn(0, all.size) and 1.inv()
        return all.copyOfRange(from, all.size)
    }

    companion object {
        const val RATE = 16_000
        const val FRAME = 320 // 20 ms

        /**
         * Fallback: runs already-recorded PCM through the phone recogniser (API 33+ audio-source extras), e.g. when
         * the cloud call failed. Null if unsupported or nothing recognised.
         */
        suspend fun recognizeFile(ctx: Context, pcm: ByteArray, locale: String, biasing: List<String>): String? {
            if (Build.VERSION.SDK_INT < 33 || pcm.isEmpty() || !SpeechRecognizer.isRecognitionAvailable(ctx)) return null
            return withTimeoutOrNull(12_000) {
                withContext(Dispatchers.Main) {
                    val pipe = ParcelFileDescriptor.createPipe()
                    val r = SpeechRecognizer.createSpeechRecognizer(ctx)
                    try {
                        suspendCancellableCoroutine { cont ->
                            r.setRecognitionListener(object : RecognitionListener {
                                override fun onResults(results: Bundle?) { if (cont.isActive) cont.resume(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()) }
                                override fun onError(error: Int) { if (cont.isActive) cont.resume(null) }
                                override fun onReadyForSpeech(params: Bundle?) = Unit
                                override fun onBeginningOfSpeech() = Unit
                                override fun onRmsChanged(rmsdB: Float) = Unit
                                override fun onBufferReceived(buffer: ByteArray?) = Unit
                                override fun onEndOfSpeech() = Unit
                                override fun onPartialResults(partialResults: Bundle?) = Unit
                                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                            })
                            val intent = VoiceInput.recognizerIntent(ctx, locale, biasing, preferOffline = false)
                                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE)
                                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                            r.startListening(intent)
                            thread(name = "fitz-stt-feed") {
                                runCatching { FileOutputStream(pipe[1].fileDescriptor).use { it.write(pcm) } }
                                runCatching { pipe[1].close() }
                            }
                            cont.invokeOnCancellation { runCatching { r.cancel() } }
                        }
                    } finally {
                        runCatching { r.destroy() }
                        runCatching { pipe[0].close() }
                    }
                }
            }?.trim()?.takeIf { it.isNotEmpty() }
        }
    }
}

