package io.github.rulermaster1.fitz.overlay

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.input.TextFieldValue
import io.github.rulermaster1.fitz.agent.AgentUiState
import io.github.rulermaster1.fitz.agent.TouchMark
import io.github.rulermaster1.fitz.agent.TrayKind
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.data.Settings
import io.github.rulermaster1.fitz.data.SummonEffect
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow

/** Bubbles hosted inside the chat panel window (Bubble Pop). */
internal sealed interface ChatBubble {
    data object Model : ChatBubble
    data object QuickSettings : ChatBubble
    data object AppCard : ChatBubble
    data object Attach : ChatBubble
    data class Editor(val routineId: String?, val draft: Routine?) : ChatBubble
}

/** A ghost touch currently drawn in the Halo window. */
internal data class GhostTouch(val mark: TouchMark, val startNanos: Long)

internal data class CountdownUi(val routineId: String, val name: String, val emoji: String, val seconds: Int, val startedAt: Long)

/**
 * Bubble Ripple parameters (DESIGN §12, replaces the Prism Burst). FULL: front + 2 echoes, 550 ms ease-out;
 * SUBTLE: one soft ripple, 300 ms; reduce motion: 200 ms gold edge fade (no ripple). [dp] = px per dp.
 */
internal data class BurstSpec(val origin: Offset, val effect: SummonEffect, val reduce: Boolean, val maxRadius: Float, val dp: Float = 2.75f) {
    /** Front + 2 echoes (mid-range budget); SUBTLE is a single ring. */
    val rings: Int get() = if (effect == SummonEffect.SUBTLE) 1 else 3
    val durationMs: Float get() = when {
        reduce -> 200f
        effect == SummonEffect.SUBTLE -> 300f
        else -> 550f
    }
    /** The film starts cooling into the gold Halo as the front reaches the edges. */
    val handoffStartMs: Float get() = if (reduce) 0f else durationMs * 0.58f
    val handoffEndMs: Float get() = handoffStartMs + 200f

    /** 0..1 hand-off (film → gold Halo) at [ms]. */
    fun handoff(ms: Float): Float = ((ms - handoffStartMs) / 200f).coerceIn(0f, 1f)

    /** Leading wavefront radius at [ms] (ease-out cubic; overshoots the farthest corner so the band clears it). */
    fun front(ms: Float): Float {
        val t = (ms / durationMs).coerceIn(0f, 1f)
        val e = 1f - (1f - t).pow(3)
        return e * (maxRadius + 40f * dp)
    }

    /** Echo spacing: a damped spring from 0 that overshoots ~12 % then settles. */
    fun spacing(ms: Float): Float {
        val t = (ms / durationMs).coerceIn(0f, 1f)
        val s = 1f - exp(-5.5f * t) * cos(8.5f * t)
        return s * 60f * dp
    }

    /** Radius of ring [i] (0 = front) at [ms]. */
    fun radius(ms: Float, i: Int = 0): Float = front(ms) - i * spacing(ms)

    companion object {
        fun farthest(origin: Offset, w: Float, h: Float): Float = max(
            max(hypot(origin.x, origin.y), hypot(w - origin.x, origin.y)),
            max(hypot(origin.x, h - origin.y), hypot(w - origin.x, h - origin.y)),
        )
    }
}

/**
 * Snapshot state shared by every overlay window. Windows are separate ComposeViews on the same main thread, so a
 * write here invalidates exactly the readers (draw-phase reads only redraw; no recomposition per frame).
 */
@Stable
internal class OverlayModel {
    // --- mirrored stores -------------------------------------------------------------------------------------
    var engine by mutableStateOf(AgentUiState())
    var settings by mutableStateOf(Settings())
    var systemReduce by mutableStateOf(false)
    var screenOn by mutableStateOf(true)

    // --- display metrics (px) --------------------------------------------------------------------------------
    var screenW by mutableFloatStateOf(1080f)
    var screenH by mutableFloatStateOf(2400f)
    var statusBarH by mutableFloatStateOf(0f)
    var navBarH by mutableFloatStateOf(0f)
    var cornerRadius by mutableFloatStateOf(0f)

    // --- chat context -----------------------------------------------------------------------------------------
    var conversationId by mutableStateOf<String?>(null)
    var originPackage by mutableStateOf<String?>(null)
    var originLabel by mutableStateOf<String?>(null)
    var composer by mutableStateOf(TextFieldValue(""))
    var attachScreen by mutableStateOf(true)
    /** Photos / files staged in the composer (already copied into app storage). */
    val attachments = mutableStateListOf<io.github.rulermaster1.fitz.ui.Attachment>()
    var bubble by mutableStateOf<ChatBubble?>(null)
    var drawerOpen by mutableStateOf(false)
    var fullApplet by mutableStateOf<String?>(null)
    var renaming by mutableStateOf(false)
    /** Send animation: the text that just left the composer (fades/lifts out) and when the Dot was pressed. */
    var sendGhost by mutableStateOf("")
    var sendPulse by mutableLongStateOf(0L)
    /** Bumped to ask the composer to take focus (and the IME). */
    var focusComposer by mutableLongStateOf(0L)

    // --- backdrop ---------------------------------------------------------------------------------------------
    var backdrop by mutableStateOf<ImageBitmap?>(null)
    var backdropAt by mutableLongStateOf(0L)
    var backdropAlpha by mutableFloatStateOf(1f)
    var thumb by mutableStateOf<ImageBitmap?>(null)
    var snapshotPath by mutableStateOf<String?>(null)

    // --- burst / halo -----------------------------------------------------------------------------------------
    var burst by mutableStateOf<BurstSpec?>(null)
    /** ms since the burst's first frame; -1 before it. Written by the Halo frame loop. */
    var burstMs by mutableFloatStateOf(-1f)
    /** Frame time of the burst's first frame (0 = not started). Not observed. */
    var burstStart = 0L
    var haloPresence by mutableFloatStateOf(0f)
    var haloAngle by mutableFloatStateOf(0f)
    var haloTime by mutableFloatStateOf(0f)
    var captureDim by mutableFloatStateOf(1f)
    /** Nanos (frame clock) of the last agent action; acting runs at 60 fps for 400 ms after it. */
    var lastActionAt by mutableLongStateOf(0L)
    val touches = mutableStateListOf<GhostTouch>()

    // --- slip / return ----------------------------------------------------------------------------------------
    /** 0 = chat fully shown, 1 = collapsed into the Bead. */
    var slip by mutableFloatStateOf(0f)
    /** Screen position (px) the Dot travels to (Bead centre). */
    var slipTarget by mutableStateOf(Offset.Zero)
    var panelExit by mutableFloatStateOf(0f)

    // --- phone mode -------------------------------------------------------------------------------------------
    var beadHidden by mutableStateOf(false)
    var beadAtTop by mutableStateOf(true)
    var taskListOpen by mutableStateOf(false)
    var countdown by mutableStateOf<CountdownUi?>(null)

    // --- tray -------------------------------------------------------------------------------------------------
    var tray by mutableStateOf<TrayKind?>(null)
    var trayCollapsed by mutableStateOf(false)
    var trayKeepMenu by mutableStateOf(false)
    var trayEditor by mutableStateOf<ChatBubble.Editor?>(null)
    /** Checkpoint form state per prompt id (survives collapse and tray ↔ chat). */
    val checkpointForms = HashMap<String, CheckpointForm>()

    // --- voice ------------------------------------------------------------------------------------------------
    var listening by mutableStateOf(false)
    var partial by mutableStateOf("")
    var rms by mutableFloatStateOf(0f)

    val reduceMotion: Boolean get() = settings.reduceMotion || systemReduce
}
