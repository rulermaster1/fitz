package io.github.rulermaster1.fitz.ui.hub

import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.ScreenSide
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlin.math.roundToInt

/** Opens the full-screen ripple-origin calibrator from anywhere in the Hub (onboarding, System › Summon). */
object OriginCalibration {
    var open by mutableStateOf(false)
}

/** Hosted once at the Hub root, above everything else (including onboarding and bubbles). */
@Composable
fun OriginCalibratorHost() {
    AnimatedVisibility(OriginCalibration.open, enter = fadeIn(tween(160)), exit = fadeOut(tween(140))) {
        FullScreenOriginCalibrator(onClose = { OriginCalibration.open = false })
    }
}

/**
 * Full-screen, edge-to-edge calibrator: drag the dot next to the physical side key. The dot snaps to the left or
 * right edge; its height is the finger's y. Saved as settings.summonOriginSide + summonOriginY, a fraction of the
 * full screen height (the overlay's coordinate space), so this window's on-screen offset is added back in.
 */
@Composable
fun FullScreenOriginCalibrator(onClose: () -> Unit) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val reduce = LocalReduceMotion.current
    val s0 = remember { Graph.settings.value }
    var side by remember { mutableStateOf(if (s0.summonOriginSide == ScreenSide.LEFT) ScreenSide.LEFT else ScreenSide.RIGHT) }
    var frac by remember { mutableFloatStateOf(if (s0.summonOriginSide == ScreenSide.BOTTOM) 0.34f else s0.summonOriginY.coerceIn(0.03f, 0.97f)) }
    // Full physical screen height, same source as the overlay's model.screenH (window metrics bounds).
    val screenH = remember {
        runCatching { ctx.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds.height().toFloat() }
            .getOrNull()?.takeIf { it > 0f } ?: ctx.resources.displayMetrics.heightPixels.toFloat()
    }
    var topOnScreen by remember { mutableFloatStateOf(0f) }
    var boxW by remember { mutableFloatStateOf(0f) }
    var boxH by remember { mutableFloatStateOf(0f) }

    val hit = 72.dp
    val hitPx = with(density) { hit.toPx() }
    val inset = with(density) { 40.dp.toPx() } // dot centre distance from the edge
    val dotY = (frac * screenH - topOnScreen)
    val dotX = if (side == ScreenSide.LEFT) inset else boxW - inset
    val edgeX = if (side == ScreenSide.LEFT) 0f else boxW

    fun place(p: Offset) {
        if (boxW <= 0f) return
        side = if (p.x < boxW / 2f) ScreenSide.LEFT else ScreenSide.RIGHT
        frac = ((p.y + topOnScreen) / screenH).coerceIn(0.03f, 0.97f)
    }
    fun save() {
        Graph.settings.update { it.copy(summonOriginSide = side, summonOriginY = frac) }
        onClose()
    }
    SafeBackHandler { onClose() }

    val pulse = rememberInfiniteTransition(label = "pulse")
    val t by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "t")

    Box(
        Modifier.fillMaxSize()
            .background(c.ink)
            .onGloballyPositioned { co ->
                val loc = IntArray(2)
                view.getLocationOnScreen(loc)
                topOnScreen = loc[1] + co.positionInRoot().y
                boxW = co.size.width.toFloat(); boxH = co.size.height.toFloat()
            }
            // The whole surface tracks the finger with no touch slop: grab the dot (or anywhere) and it follows.
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    place(down.position); down.consume()
                    while (true) {
                        val e = awaitPointerEvent()
                        val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        place(ch.position); ch.consume()
                    }
                }
            },
    ) {
        // Edge band + live ripple preview at the true origin (the screen edge next to the key).
        Canvas(Modifier.fillMaxSize()) {
            if (boxW <= 0f) return@Canvas
            val band = 10.dp.toPx()
            drawRect(
                Brush.horizontalGradient(
                    if (side == ScreenSide.LEFT) listOf(Spectrum.Gold.copy(alpha = 0.22f), Color.Transparent) else listOf(Color.Transparent, Spectrum.Gold.copy(alpha = 0.22f)),
                    startX = if (side == ScreenSide.LEFT) 0f else size.width - band * 3, endX = if (side == ScreenSide.LEFT) band * 3 else size.width,
                ),
                topLeft = Offset(if (side == ScreenSide.LEFT) 0f else size.width - band * 3, 0f), size = Size(band * 3, size.height),
            )
            val origin = Offset(edgeX, dotY)
            val base = 30.dp.toPx()
            val reach = 150.dp.toPx()
            if (reduce) {
                drawCircle(Spectrum.Gold.copy(alpha = 0.35f), base + reach * 0.4f, origin, style = Stroke(2.dp.toPx()))
            } else for (k in 0 until 3) {
                val p = (t + k / 3f) % 1f
                val r = base + reach * p
                val a = (1f - p) * 0.55f
                drawCircle(
                    Brush.radialGradient(
                        listOf(Color.Transparent, Spectrum.GoldLight.copy(alpha = a), Spectrum.Cream.copy(alpha = a * 0.35f), Color.Transparent),
                        center = origin, radius = r + 10.dp.toPx(),
                    ),
                    r + 10.dp.toPx(), origin,
                )
            }
            // The key marker hugging the edge.
            val kw = 6.dp.toPx(); val kh = 56.dp.toPx()
            drawRoundRect(
                Spectrum.Gold, topLeft = Offset(if (side == ScreenSide.LEFT) 0f else size.width - kw, dotY - kh / 2), size = Size(kw, kh),
                cornerRadius = CornerRadius(kw / 2),
            )
            // Tether from the dot to the edge.
            drawLine(Spectrum.Gold.copy(alpha = 0.6f), Offset(dotX, dotY), Offset(edgeX, dotY), strokeWidth = 2.dp.toPx())
            // The dot itself.
            drawCircle(Color.White, 22.dp.toPx(), Offset(dotX, dotY))
            drawCircle(Spectrum.Gold, 22.dp.toPx(), Offset(dotX, dotY), style = Stroke(3.dp.toPx()))
            drawCircle(Spectrum.Gold, 8.dp.toPx(), Offset(dotX, dotY))
        }

        // 72 dp hit box on the dot: semantics + back-gesture exclusion so edge drags are never stolen.
        if (boxW > 0f) Box(
            Modifier
                .offset { IntOffset((dotX - hitPx / 2).roundToInt(), (dotY - hitPx / 2).roundToInt()) }
                .size(hit)
                .systemGestureExclusion()
                .semantics {
                    contentDescription = "Ripple origin. Drag next to your side key"
                    stateDescription = "${side.name.lowercase()} edge, ${(frac * 100).roundToInt()} percent from top"
                    customActions = listOf(
                        CustomAccessibilityAction("Move up") { frac = (frac - 0.02f).coerceIn(0.03f, 0.97f); true },
                        CustomAccessibilityAction("Move down") { frac = (frac + 0.02f).coerceIn(0.03f, 0.97f); true },
                        CustomAccessibilityAction("Switch edge") { side = if (side == ScreenSide.LEFT) ScreenSide.RIGHT else ScreenSide.LEFT; true },
                    )
                },
        )

        // Instructions and buttons stay inside the safe area (status/nav bars and the camera cutout), clear of the edges.
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 88.dp)) {
            Column(
                Modifier.align(Alignment.Center).widthIn(max = 360.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Drag the dot next to your side key", style = FitzType.headline, color = c.textPrimary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text("The summon ripple starts here.", style = FitzType.body, color = c.textSecondary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(
                    "${if (side == ScreenSide.LEFT) "Left" else "Right"} edge · ${(frac * 100).roundToInt()} %",
                    style = FitzType.mono, color = c.textMuted,
                )
            }
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FitzButton("Cancel", onClick = onClose, style = ButtonStyle.GHOST)
                FitzButton("Save", onClick = { save() })
            }
        }
    }
}
