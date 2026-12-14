package io.github.rulermaster1.fitz.overlay

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import io.github.rulermaster1.fitz.core.Graph

/**
 * The single gate for every vibration in the app: [Haptics] (overlay), Compose [HapticFeedback] (gated via
 * [GatedHapticFeedback], installed in FitzTheme so Hub, overlay, annotator and pickers all go through it) and the
 * applet bridge (`Fitz.ui.haptic`). Off unless settings.haptics; when on, a global rate limit keeps it sparse.
 */
object HapticGate {
    private var last = 0L
    val enabled: Boolean get() = runCatching { Graph.settings.value.haptics }.getOrDefault(false)

    /** True if a haptic may fire now (setting on and at least [minGapMs] since the last one). */
    @Synchronized
    fun allow(minGapMs: Long = 80): Boolean {
        if (!enabled) return false
        val t = SystemClock.uptimeMillis()
        if (t - last < minGapMs) return false
        last = t
        return true
    }
}

/** Compose haptics routed through [HapticGate]; long-press style feedback is downgraded to a light tick. */
class GatedHapticFeedback(private val base: HapticFeedback) : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
        // Continuous feedback (text handle moves, slider/segment ticks) is dropped entirely: it is what made the app buzz.
        if (hapticFeedbackType == HapticFeedbackType.TextHandleMove || hapticFeedbackType == HapticFeedbackType.SegmentFrequentTick ||
            hapticFeedbackType == HapticFeedbackType.SegmentTick || hapticFeedbackType == HapticFeedbackType.GestureThresholdActivate) return
        if (!HapticGate.allow(150)) return
        base.performHapticFeedback(
            if (hapticFeedbackType == HapticFeedbackType.LongPress) HapticFeedbackType.ContextClick else hapticFeedbackType,
        )
    }
}

/**
 * DESIGN §6.5 haptics map. Composition primitives when the device supports them, predefined effects otherwise.
 * Every call goes through [HapticGate] (settings.haptics + rate limit); callers never fire these for background runs.
 * Kept light: low primitive scales throughout.
 */
internal class Haptics(context: Context) {
    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) (context.getSystemService(VibratorManager::class.java))?.defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
    }.getOrNull()
    private var lastTaskTick = 0L


    private fun supports(vararg p: Int) = vibrator?.areAllPrimitivesSupported(*p) == true

    private fun play(composed: () -> VibrationEffect?, fallback: Int) {
        val v = vibrator ?: return
        if (!v.hasVibrator() || !HapticGate.allow()) return
        runCatching { v.vibrate(composed() ?: VibrationEffect.createPredefined(fallback)) }
    }

    private fun comp(vararg steps: Triple<Int, Float, Int>): VibrationEffect? {
        if (!supports(*steps.map { it.first }.distinct().toIntArray())) return null
        val c = VibrationEffect.startComposition()
        steps.forEach { (p, scale, delay) -> c.addPrimitive(p, scale, delay) }
        return c.compose()
    }

    /** Rising double tick. */
    fun summon() = play({
        comp(Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.3f, 0), Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.6f, 70))
    }, VibrationEffect.EFFECT_DOUBLE_CLICK)

    /** Soft thud. */
    fun slip() = play({ comp(Triple(VibrationEffect.Composition.PRIMITIVE_THUD, 0.35f, 0)) ?: comp(Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.3f, 0)) }, VibrationEffect.EFFECT_TICK)

    /** Light tick, at most one per 400 ms. */
    fun taskDone() {
        val t = SystemClock.uptimeMillis()
        if (t - lastTaskTick < 400) return
        lastTaskTick = t
        play({ comp(Triple(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.5f, 0)) ?: comp(Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.3f, 0)) }, VibrationEffect.EFFECT_TICK)
    }

    /** Two medium pulses 120 ms apart. */
    fun yourTurn() = play({
        comp(Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.45f, 0), Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.45f, 120))
    }, VibrationEffect.EFFECT_DOUBLE_CLICK)

    /** Heartbeat (light + heavy). */
    fun done() = play({
        comp(Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.25f, 0), Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.6f, 90))
    }, VibrationEffect.EFFECT_CLICK)

    /** Three short buzzes. */
    fun error() = play({
        comp(
            Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.5f, 0),
            Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.5f, 80),
            Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.5f, 80),
        )
    }, VibrationEffect.EFFECT_DOUBLE_CLICK)

    /** Clock tick on release (Squish, long-press ring complete). */
    fun tick() = play({ comp(Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.4f, 0)) }, VibrationEffect.EFFECT_TICK)
}
