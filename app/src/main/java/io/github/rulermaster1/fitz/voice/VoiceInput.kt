package io.github.rulermaster1.fitz.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Voice input for the composer (DESIGN §3.3 Voice). Main thread only.
 *
 * Cloud path (an OpenAI / Groq / Gemini key exists): AudioRecord + energy VAD (auto-stop after 1.2 s of silence,
 * 60 s cap), upload on stop with the personal vocabulary as prompt; falls back to the phone recogniser (fed the same
 * audio on API 33+) when offline or on failure. Phone path: SpeechRecognizer with the English variant, biasing
 * strings and optional offline preference. Every transcript then goes through [Cleanup] (vocabulary pre-pass +
 * fast-model fix-up, 3 s budget) before [start]'s onFinal.
 */
class VoiceInput(private val context: Context) {
    enum class Status { IDLE, LISTENING, TRANSCRIBING, CLEANING, ERROR }

    /** Last finished dictation: raw engine text and what was delivered. */
    data class Heard(val raw: String, val text: String, val engine: String, val cleanedBy: String?)

    private val _status = MutableStateFlow(Status.IDLE)
    val status: StateFlow<Status> = _status.asStateFlow()
    /** Live partial text (phone recogniser), the raw transcript while cleaning, or "Transcribing…". */
    private val _partial = MutableStateFlow("")
    val partial: StateFlow<String> = _partial.asStateFlow()
    /** 0..1 smoothed amplitude for the voice arc. */
    private val _rms = MutableStateFlow(0f)
    val rms: StateFlow<Float> = _rms.asStateFlow()
    private val _last = MutableStateFlow<Heard?>(null)
    val last: StateFlow<Heard?> = _last.asStateFlow()

    /** True while recording, transcribing or cleaning (the composer shows [partial]). */
    val busy: Boolean get() = _status.value == Status.LISTENING || _status.value == Status.TRANSCRIBING || _status.value == Status.CLEANING

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var recognizer: SpeechRecognizer? = null
    private var recorder: AudioRecorder? = null
    private var job: Job? = null
    private var onFinal: ((String) -> Unit)? = null
    private var onRaw: ((String) -> Unit)? = null
    private var cancelled = false
    private var heardAt = 0L
    private var startedAt = 0L
    private var autoStop = true
    private var cloud: Transcriber.Choice? = null
    private var ctx: SttContext? = null
    private var terms: List<VocabTerm> = emptyList()
    private val silenceMs = 1200L

    private val silenceCheck = object : Runnable {
        override fun run() {
            if (_status.value != Status.LISTENING || cloud != null) return
            if (autoStop && heardAt > 0 && _partial.value.isNotBlank() && SystemClock.uptimeMillis() - heardAt > silenceMs) {
                recognizer?.stopListening()
                return
            }
            // No words for 10 s (silent mic, or a recogniser that never times out), or the 60 s cap: give up / finish.
            val elapsed = SystemClock.uptimeMillis() - startedAt
            if (elapsed > 60_000 && _partial.value.isNotBlank()) { recognizer?.stopListening(); return }
            if ((autoStop && _partial.value.isBlank() && elapsed > 10_000) || elapsed > 61_000) {
                runCatching { recognizer?.cancel() }
                idle()
                return
            }
            main.postDelayed(this, 150)
        }
    }

    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context) || Transcriber.choose(Graph.settings.value).cloud

    /** Engine the next [start] will use (for UI). */
    fun engineLabel(): String = Transcriber.choose(Graph.settings.value).label

    fun hasPermission(): Boolean = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * Starts listening. [autoStop] = finish after 1.2 s of silence (tap mode); false while the user holds the mic.
     * [onRaw] gets the engine's text before cleanup; [onFinal] the cleaned transcript (never called after [cancel]).
     */
    fun start(autoStop: Boolean = true, sttContext: SttContext? = null, onRaw: ((String) -> Unit)? = null, onFinal: (String) -> Unit) {
        if (!hasPermission()) { _status.value = Status.ERROR; return }
        cancel()
        val s = Graph.settings.value
        this.autoStop = autoStop
        this.onFinal = onFinal
        this.onRaw = onRaw
        this.ctx = sttContext
        cancelled = false
        heardAt = 0L
        startedAt = SystemClock.uptimeMillis()
        _partial.value = ""
        _rms.value = 0f
        NounDictionary.watch()
        terms = runCatching { NounDictionary.terms(sttContext) }.getOrDefault(emptyList())
        val choice = Transcriber.choose(s)
        if (choice.cloud && online() && startCloud(choice)) return
        startPhone(s)
    }

    private fun startCloud(choice: Transcriber.Choice): Boolean {
        val rec = AudioRecorder()
        val ok = rec.start(autoStop,
            onLevel = { v -> main.post { if (_status.value == Status.LISTENING) _rms.value = _rms.value * 0.6f + v * 0.4f } },
            onEnd = { _ -> main.post { onRecorded(rec, choice) } })
        if (!ok) return false
        recorder = rec
        cloud = choice
        _status.value = Status.LISTENING
        return true
    }

    private fun onRecorded(rec: AudioRecorder, choice: Transcriber.Choice) {
        if (cancelled || recorder !== rec) return
        _rms.value = 0f
        if (!rec.heard) { idle(); return }
        val pcm = rec.audio()
        _status.value = Status.TRANSCRIBING
        _partial.value = "Transcribing…"
        val locale = Graph.settings.value.sttLocale
        job = scope.launch {
            val raw = try {
                withContext(Dispatchers.IO) { Transcriber.transcribe(choice, pcm, terms, locale) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("FitzVoice", "cloud STT failed: ${e.message}")
                AudioRecorder.recognizeFile(context, pcm, locale, biasing(terms))
            }
            if (cancelled) return@launch
            if (raw.isNullOrBlank()) { idle(); return@launch }
            deliver(raw.trim(), choice.label)
        }
    }

    private fun startPhone(s: Settings) {
        cloud = null
        if (!SpeechRecognizer.isRecognitionAvailable(context)) { _status.value = Status.ERROR; return }
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also { recognizer = it }
        r.setRecognitionListener(listener)
        val intent = recognizerIntent(context, s.sttLocale, biasing(terms), s.sttPreferOffline)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, silenceMs)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, silenceMs)
        _status.value = Status.LISTENING
        runCatching { r.startListening(intent) }.onFailure { _status.value = Status.ERROR }
        main.postDelayed(silenceCheck, 300)
    }

    private fun deliver(raw: String, engine: String) {
        _status.value = Status.CLEANING
        _partial.value = raw
        onRaw?.invoke(raw)
        if (cancelled) return
        job = scope.launch {
            val res = Cleanup.run(raw, terms, ctx?.appLabel)
            if (cancelled) return@launch
            _last.value = Heard(raw, res.text, engine, res.model)
            val cb = onFinal
            idle()
            if (res.text.isNotBlank()) cb?.invoke(res.text)
        }
    }

    private fun idle() {
        main.removeCallbacks(silenceCheck)
        _status.value = Status.IDLE
        _partial.value = ""
        _rms.value = 0f
        recorder = null
    }

    /** Finish now; the transcript is delivered to onFinal. */
    fun stop() {
        if (_status.value != Status.LISTENING) return
        val rec = recorder
        if (rec != null) rec.stop() else runCatching { recognizer?.stopListening() }
    }

    /** Discard (swipe-left cancel). */
    fun cancel() {
        cancelled = true
        main.removeCallbacks(silenceCheck)
        job?.cancel(); job = null
        recorder?.cancel(); recorder = null
        if (_status.value == Status.LISTENING && cloud == null) runCatching { recognizer?.cancel() }
        _status.value = Status.IDLE
        _partial.value = ""
        _rms.value = 0f
    }

    fun destroy() {
        cancel()
        runCatching { recognizer?.destroy() }
        recognizer = null
        onFinal = null
        onRaw = null
        scope.cancel()
    }

    private fun online(): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(true)

    private fun phoneFinished(text: String?) {
        main.removeCallbacks(silenceCheck)
        _rms.value = 0f
        val t = text?.trim().orEmpty().ifEmpty { _partial.value.trim() }
        if (cancelled || t.isEmpty()) { idle(); return }
        deliver(t, "Phone recogniser")
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() { heardAt = SystemClock.uptimeMillis() }
        override fun onRmsChanged(rmsdB: Float) {
            val v = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            _rms.value = _rms.value * 0.6f + v * 0.4f
            if (rmsdB > 4f) heardAt = SystemClock.uptimeMillis()
        }
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onError(error: Int) {
            if (cancelled || cloud != null) return
            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_CLIENT) phoneFinished(null)
            else { val p = _partial.value; if (p.isNotBlank()) phoneFinished(p) else { idle(); _status.value = Status.ERROR } }
        }
        override fun onResults(results: Bundle?) {
            if (cloud != null) return
            phoneFinished(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
        }
        override fun onPartialResults(partialResults: Bundle?) {
            val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (p.isNotBlank() && p != _partial.value) { _partial.value = p; heardAt = SystemClock.uptimeMillis() }
        }
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    companion object {
        private const val MAX_BIASING = 100

        fun biasing(terms: List<VocabTerm>): List<String> = terms.map { it.text }.filter { it.length in 2..40 }.distinct().take(MAX_BIASING)

        /** Phone recogniser intent: English variant, vocabulary biasing (API 33+), optional offline preference. */
        fun recognizerIntent(context: Context, locale: String, biasing: List<String>, preferOffline: Boolean): Intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                .apply {
                    if (preferOffline) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    if (Build.VERSION.SDK_INT >= 33 && biasing.isNotEmpty()) putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(biasing))
                }

        /**
         * Runs [then] once RECORD_AUDIO is granted, asking through PermissionActivity if needed. [aside] hides the
         * caller's overlay windows while the system dialog is up (overlays would otherwise cover it) and returns the
         * function that brings them back; it is called when the dialog returns, before [then].
         */
        fun withPermission(context: Context, aside: (() -> (() -> Unit))? = null, then: () -> Unit) {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { then(); return }
            val restore = aside?.invoke()
            io.github.rulermaster1.fitz.ui.PermissionActivity.request(context, arrayOf(Manifest.permission.RECORD_AUDIO)) { ok ->
                val main = Handler(Looper.getMainLooper())
                // Let the transparent activity leave before the overlay reappears.
                main.postDelayed({ restore?.invoke(); if (ok) then() }, 160)
            }
        }
    }
}

/** Learning from the user's edits of a voice transcript (called from the composer's send path). */
object VoiceLearning {
    @Volatile private var pending: String? = null
    @Volatile private var pendingAt = 0L

    /** The text a dictation put into the composer / sent. */
    fun remember(text: String) { pending = text; pendingAt = System.currentTimeMillis() }

    /** The remembered dictation if recent (10 min), cleared. */
    fun takePending(): String? {
        val p = pending
        pending = null
        return p?.takeIf { System.currentTimeMillis() - pendingAt < 600_000 }
    }

    /** Diffs [original] (the dictation) against what was [sent]; corrected words become learned vocabulary. */
    fun onSent(original: String?, sent: String) {
        if (original.isNullOrBlank() || original.trim() == sent.trim()) return
        val learned = runCatching { EditLearning.diff(original, sent) }.getOrDefault(emptyList())
        learned.take(5).forEach { NounDictionary.store.learn(it.term, it.misheard) }
    }
}
