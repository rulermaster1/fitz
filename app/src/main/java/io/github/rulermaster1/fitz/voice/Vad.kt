package io.github.rulermaster1.fitz.voice

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Energy voice-activity detector with an adaptive noise floor (pure; JVM-tested). Feed it 16-bit PCM frames;
 * it reports a 0..1 level for the voice arc and when the utterance is over.
 */
class Vad(
    private val silenceMs: Int = 1200,
    private val noSpeechMs: Int = 8000,
    private val maxMs: Int = 60_000,
    private val autoStop: Boolean = true,
) {
    enum class End { NONE, SILENCE, NO_SPEECH, MAX }

    var floorDb = -60.0; private set
    var heard = false; private set
    var elapsedMs = 0; private set
    /** Offset (ms) of the first speech frame, for trimming leading silence. */
    var speechStartMs = -1; private set
    private var speechRun = 0
    private var silentMs = 0
    private var primed = 0

    /** Returns the frame's level in dBFS (−90..0). */
    fun levelDb(frame: ShortArray, n: Int = frame.size): Double {
        if (n == 0) return -90.0
        var sum = 0.0
        for (i in 0 until n) { val v = frame[i].toDouble(); sum += v * v }
        val rms = sqrt(sum / n)
        return if (rms < 1) -90.0 else 20 * log10(rms / 32768.0)
    }

    /** 0..1 for the arc, relative to the noise floor. */
    fun level(db: Double): Float = ((db - floorDb - 3) / 35.0).coerceIn(0.0, 1.0).toFloat()

    fun feed(db: Double, frameMs: Int): End {
        elapsedMs += frameMs
        if (primed < 5) { // first ~100 ms calibrate the floor
            floorDb = if (primed == 0) db else minOf(floorDb, db)
            primed++
        }
        val threshold = maxOf(floorDb + 10, -55.0)
        val speech = db > threshold
        if (speech) {
            speechRun += frameMs
            if (speechRun >= 60 && !heard) { heard = true; speechStartMs = (elapsedMs - speechRun).coerceAtLeast(0) }
            silentMs = 0
            floorDb += (db - floorDb) * 0.002 // steady loud noise slowly stops counting as speech
        } else {
            speechRun = 0
            silentMs += frameMs
            // Floor follows quieter frames quickly, louder background slowly.
            floorDb = if (db < floorDb) floorDb * 0.7 + db * 0.3 else floorDb + (db - floorDb) * 0.02
        }
        return when {
            elapsedMs >= maxMs -> End.MAX
            autoStop && heard && silentMs >= silenceMs -> End.SILENCE
            autoStop && !heard && elapsedMs >= noSpeechMs -> End.NO_SPEECH
            else -> End.NONE
        }
    }
}

object Wav {
    /** 16-bit little-endian mono PCM → RIFF/WAVE bytes. */
    fun fromPcm(pcm: ByteArray, sampleRate: Int = 16_000): ByteArray {
        val out = ByteArray(44 + pcm.size)
        fun int(at: Int, v: Int) { for (k in 0..3) out[at + k] = (v shr (8 * k)).toByte() }
        fun short(at: Int, v: Int) { out[at] = v.toByte(); out[at + 1] = (v shr 8).toByte() }
        "RIFF".toByteArray().copyInto(out, 0)
        int(4, 36 + pcm.size)
        "WAVEfmt ".toByteArray().copyInto(out, 8)
        int(16, 16); short(20, 1); short(22, 1)
        int(24, sampleRate); int(28, sampleRate * 2); short(32, 2); short(34, 16)
        "data".toByteArray().copyInto(out, 36)
        int(40, pcm.size)
        pcm.copyInto(out, 44)
        return out
    }
}
