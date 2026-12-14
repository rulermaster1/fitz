package io.github.rulermaster1.fitz.overlay

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.mutableFloatStateOf
import kotlin.math.ceil
import kotlin.math.abs
import kotlin.math.max
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.agent.AgentPhase
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.StepStatus
import io.github.rulermaster1.fitz.data.RunOutcome
import androidx.compose.material.icons.rounded.Done
import androidx.compose.foundation.layout.offset
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.BeadRow
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.GlassSurface
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val OnPill = Color(0xFFF4F4F7)
private val OnPillDim = Color(0xFFB5B7C4)

/** Bead window content (also the countdown Bead before scheduled screen runs). */
@Composable
internal fun BeadWindow(ctl: OverlayController) {
    val m = ctl.model
    val reduce = LocalReduceMotion.current
    val enter = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, if (reduce) Motion.reduced() else Motion.bounce()) }
    Box(
        // Room for the soft glow halo around the capsule (it is drawn outside the pill's bounds).
        Modifier.padding(GLOW_PAD).graphicsLayer {
            // Stretches out of the Dot (end of Slip).
            scaleX = 0.3f + 0.7f * enter.value
            scaleY = 0.85f + 0.15f * enter.value
            alpha = if (m.beadHidden) 0f else enter.value.coerceIn(0f, 1f)
        },
    ) {
        val cd = m.countdown
        val quiet = m.engine.phase == AgentPhase.DONE && m.engine.outcome == RunOutcome.QUIET && !m.engine.running
        when {
            cd != null -> CountdownBead(ctl, cd)
            quiet -> QuietPill(ctl)
            else -> Bead(ctl)
        }
    }
}

@Composable
private fun Bead(ctl: OverlayController) {
    val m = ctl.model
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val s = m.engine
    val amber by remember { derivedStateOf { val e = m.engine; e.running && e.maxSteps > 0 && e.stepCount >= e.maxSteps * 0.8f } }
    val pausedNow = s.paused || s.phase == AgentPhase.PAUSED
    // Paused: lead with the reason ("you touched the screen") for a moment, then settle on the resume hint.
    var showReason by remember { mutableStateOf(false) }
    LaunchedEffect(s.paused, s.pausedReason) { showReason = s.paused && s.pausedReason != null; if (showReason) { delay(2600); showReason = false } }
    val sentence by remember {
        derivedStateOf {
            val e = m.engine
            when {
                e.paused || e.phase == AgentPhase.PAUSED -> pauseSentence(e.pausedReason, e.paused, showReason)
                amber -> "Keep going?"
                else -> e.beadText
            }
        }
    }
    val glow = when {
        pausedNow -> GlowStyle(PausedGlow, PausedGlow.copy(alpha = 0.6f))
        amber || s.phase == AgentPhase.WAITING_USER -> GlowStyle(c.warn, c.warn.copy(alpha = 0.7f))
        s.phase == AgentPhase.ERROR -> GlowStyle(c.bad, Spectrum.Brass)
        s.phase == AgentPhase.DONE -> GlowStyle(c.good, c.good)
        else -> GlowStyle(Spectrum.Gold, Spectrum.Brass)
    }
    val acting = s.phase == AgentPhase.ACTING && !s.paused && !reduce
    val ring = remember { Animatable(0f) }
    var stopped by remember { mutableStateOf(false) }
    var pressJob by remember { mutableStateOf<Job?>(null) }

    // ---- Stable width: debounce text, measure once, spring the text box to a quantised target ----------------
    var shown by remember { mutableStateOf(sentence) }
    LaunchedEffect(sentence) { if (sentence != shown) { delay(150); shown = sentence } }
    val style = FitzType.label.copy(fontSize = FitzType.body.fontSize)
    val measurer = rememberTextMeasurer(cacheSize = 8)
    val fullW = remember(shown, style) { measurer.measure(shown, style, softWrap = false, maxLines = 1).size.width.toFloat() }
    var otherW by remember { mutableFloatStateOf(0f) }   // everything in the pill except the text box (px)
    val quantum = with(density) { 6.dp.toPx() }
    val minText = with(density) { 48.dp.toPx() }
    val maxText = (m.screenW * 0.7f - otherW).coerceAtLeast(minText)
    val target = (ceil(fullW / quantum) * quantum).coerceIn(minText, maxText)
    val textW = remember { Animatable(target) }
    // Window width: grows before the spring starts (with room for its overshoot) and shrinks only once it settled,
    // so the window is resized at most twice per text change — never per frame.
    val slack = with(density) { 12.dp.toPx() }
    var boxW by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(target) {
        val from = textW.value
        if (from != target) {
            boxW = max(boxW, otherW + max(from, target) + slack + 0.15f * abs(target - from))
            if (reduce) textW.snapTo(target) else textW.animateTo(target, Motion.bounce())
        }
        boxW = otherW + target + slack
    }
    LaunchedEffect(otherW) { if (!textW.isRunning) boxW = otherW + textW.value + slack }

    Box(
        Modifier.then(if (otherW > 0f && boxW > 0f) Modifier.width(with(density) { boxW.toDp() }) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Row(
                Modifier
                    .softGlow(m, glow, animated = acting)
                    .clip(FitzShapes.pill)
                    .background(if (amber) Color(0xFF2A1E05).copy(alpha = 0.92f) else c.pillSurface)
                    .heightIn(min = 48.dp)
                    .widthIn(min = 120.dp)
                    .onSizeChanged { otherW = it.width - textW.value }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                stopped = false
                                pressJob = scope.launch {
                                    delay(120)
                                    ring.animateTo(1f, tween(480, easing = LinearEasing))
                                    stopped = true
                                    ctl.haptics.tick()
                                    Graph.engine.stop()
                                }
                                tryAwaitRelease()
                                pressJob?.cancel()
                                if (!stopped) scope.launch { ring.animateTo(0f, tween(140)) }
                            },
                            onTap = {
                                if (stopped) return@detectTapGestures
                                val e = m.engine
                                if (e.paused) Graph.engine.resume() else ctl.toggleTaskList()
                            },
                            onDoubleTap = { if (!stopped) ctl.returnToChat() },
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { pressJob?.cancel(); scope.launch { ring.snapTo(0f) } },
                            onDragEnd = { ctl.endBeadDrag() },
                            onDragCancel = { ctl.endBeadDrag() },
                        ) { change, d -> change.consume(); ctl.moveBeadBy(d.x, d.y) }
                    }
                    .padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (pausedNow) { PauseGlyph(Modifier.size(26.dp)); Spacer(Modifier.width(8.dp)) }
                else if (s.focusPackage != null) { AppIcon(s.focusPackage, 26.dp); Spacer(Modifier.width(8.dp)) }
                else { io.github.rulermaster1.fitz.ui.components.FitzSpinner(26.dp, colors = io.github.rulermaster1.fitz.ui.components.BowColors.OnNavy); Spacer(Modifier.width(8.dp)) }
                if (s.tasks.isNotEmpty()) {
                    BudgetCounter(m, "${s.currentTaskNumber.coerceAtLeast(1)} of ${s.tasks.size}", amber)
                    Spacer(Modifier.width(10.dp))
                }
                Column {
                    TickerText(shown, style, reduce, textW, fullW)
                    if (s.tasks.isNotEmpty()) BeadRow(s.tasks.map { it.status }, Modifier.padding(top = 3.dp), dot = 4.dp)
                }
                if (s.queued > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text("+${s.queued}", style = FitzType.monoSmall, color = OnPillDim)
                }
            }
            // Long-press ring (Stop) charging around the Bead.
            if (ring.value > 0f) Canvas(Modifier.matchParentSize()) {
                val path = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.height / 2))) }
                val pm = PathMeasure().apply { setPath(path, false) }
                val seg = Path()
                pm.getSegment(0f, pm.length * ring.value, seg, true)
                drawPath(seg, c.bad, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}

/** Bead sentence while paused (§3.4): the reason first, then how to continue. */
internal fun pauseSentence(reason: String?, userPaused: Boolean, showReason: Boolean): String = when {
    !userPaused && reason == "typing" -> "Paused while you type"
    !userPaused && reason != null -> reason.replaceFirstChar { it.uppercase() }
    showReason && reason == "touch" -> "Paused — you touched the screen"
    showReason && reason == "chat open" -> "Paused — chat is open"
    else -> "Paused · tap to resume"
}

/** Two calm bars in a soft grey-gold disc: the paused state at a glance. */
@Composable
private fun PauseGlyph(modifier: Modifier) {
    Canvas(modifier) {
        drawCircle(PausedGlow.copy(alpha = 0.28f))
        val bw = size.width * 0.12f
        val bh = size.height * 0.4f
        val gap = size.width * 0.1f
        val top = (size.height - bh) / 2f
        val cr = CornerRadius(bw / 2f)
        drawRoundRect(OnPill, Offset(size.width / 2f - gap / 2f - bw, top), Size(bw, bh), cr)
        drawRoundRect(OnPill, Offset(size.width / 2f + gap / 2f, top), Size(bw, bh), cr)
    }
}

/** Space around the pill for its glow (window padding). */
private val GLOW_PAD = 14.dp

/** Two-tone glow colours (start → end of the duotone). */
internal data class GlowStyle(val a: Color, val b: Color)

/**
 * Soft coloured shadow behind a capsule: a blurred duotone (gold → brass by default) rounded rect, like a diffuse
 * drop shadow — no hard rim. Static unless [animated] (acting), when the duotone slowly turns with the Halo angle.
 * Drawn with a BlurMaskFilter (hardware-accelerated since API 28); paint and shader objects are reused.
 */
internal fun Modifier.softGlow(m: OverlayModel, style: GlowStyle, animated: Boolean, spread: Dp = 3.dp, blur: Dp = 9.dp, alpha: Float = 0.55f): Modifier =
    drawWithCache {
        val sp = spread.toPx()
        val bl = blur.toPx()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            maskFilter = android.graphics.BlurMaskFilter(bl, android.graphics.BlurMaskFilter.Blur.NORMAL)
        }
        val ca = style.a.copy(alpha = style.a.alpha * alpha).toArgb()
        val cb = style.b.copy(alpha = style.b.alpha * alpha * 0.9f).toArgb()
        val cx = size.width / 2f
        val cy = size.height / 2f
        val half = size.width / 2f + sp
        val shader = android.graphics.LinearGradient(cx - half, cy, cx + half, cy, intArrayOf(ca, cb), null, android.graphics.Shader.TileMode.CLAMP)
        val mx = android.graphics.Matrix()
        paint.shader = shader
        val r = size.height / 2f + sp
        onDrawBehind {
            if (animated) {
                // Slow drift: the brass end swings around the capsule (reads the shared angle in the draw pass).
                mx.setRotate(m.haloAngle * 57.29578f * 0.5f, cx, cy)
                shader.setLocalMatrix(mx)
            }
            drawIntoCanvas {
                // Nudged down 1.5 dp so it reads as a lit shadow rather than an outline.
                it.nativeCanvas.drawRoundRect(-sp, -sp + 1.5f * density, size.width + sp, size.height + sp + 1.5f * density, r, r, paint)
            }
        }
    }

/**
 * QUIET outcome: the Bead morphs into a short confirmation pill ("Calling Mom", app icon, Undo, Open chat) for ~3 s,
 * then fades; the controller removes it and the Halo finishes its done-sweep.
 */
@Composable
private fun QuietPill(ctl: OverlayController) {
    val m = ctl.model
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val s = m.engine
    val morph = remember { Animatable(if (reduce) 1f else 0f) }
    val fade = remember { Animatable(1f) }
    val drain = remember { Animatable(1f) }
    LaunchedEffect(s.runId) {
        launch { morph.animateTo(1f, if (reduce) Motion.reduced() else Motion.jelly()) }
        launch { drain.animateTo(0f, tween(QUIET_PILL_MS.toInt(), easing = LinearEasing)) }
        delay(QUIET_PILL_MS - 400)
        fade.animateTo(0f, tween(400))
    }
    val text = resultTitle(s.result.orEmpty()).ifBlank { "Done" }
    Row(
        Modifier
            .graphicsLayer {
                // Squash-and-stretch out of the working Bead.
                scaleX = 0.88f + 0.12f * morph.value
                scaleY = 1.12f - 0.12f * morph.value
                alpha = fade.value
            }
            .softGlow(m, GlowStyle(c.good, c.good), animated = false)
            .clip(FitzShapes.pill)
            .background(c.pillSurface)
            .drawBehind {
                // Thin mint line along the bottom drains over the pill's lifetime.
                val w = size.width * drain.value
                drawLine(c.good.copy(alpha = 0.6f), Offset((size.width - w) / 2f, size.height - 1.5.dp.toPx()), Offset((size.width + w) / 2f, size.height - 1.5.dp.toPx()), 1.5.dp.toPx(), StrokeCap.Round)
            }
            .heightIn(min = 48.dp)
            .widthIn(min = 120.dp, max = 320.dp)
            .squish { ctl.returnToChat() }
            .padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            if (s.focusPackage != null) AppIcon(s.focusPackage, 26.dp) else Box(Modifier.size(26.dp))
            Box(
                Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp).size(13.dp).clip(CircleShape).background(c.good),
                contentAlignment = Alignment.Center,
            ) { Icon(androidx.compose.material.icons.Icons.Rounded.Done, null, tint = Color.Black.copy(alpha = 0.75f), modifier = Modifier.size(9.dp)) }
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = FitzType.label.copy(fontSize = FitzType.body.fontSize), color = OnPill, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        val undo = s.undo
        if (undo != null) {
            Spacer(Modifier.width(6.dp))
            Text("Undo", style = FitzType.label, color = c.accent, modifier = Modifier.clip(FitzShapes.pill).squish { ctl.quietUndo(undo) }.padding(horizontal = 10.dp, vertical = 6.dp))
        } else Spacer(Modifier.width(6.dp))
        Box(Modifier.size(32.dp).clip(CircleShape).squish { ctl.returnToChat() }, contentAlignment = Alignment.Center) {
            Icon(androidx.compose.material.icons.Icons.Rounded.ChatBubbleOutline, "Open chat", tint = OnPillDim, modifier = Modifier.size(16.dp))
        }
    }
}

/** How long the QUIET pill stays before everything fades. */
internal const val QUIET_PILL_MS = 3200L

/** Counter `3 of 8` (mono) inside a thin step-budget arc that fills as stepCount approaches maxSteps. */
@Composable
private fun BudgetCounter(m: OverlayModel, text: String, amber: Boolean) {
    val c = Fitz.colors
    val s = m.engine
    val frac = if (s.maxSteps > 0) (s.stepCount.toFloat() / s.maxSteps).coerceIn(0f, 1f) else 0f
    val anim = remember { Animatable(frac) }
    LaunchedEffect(frac) { anim.animateTo(frac, Motion.snap()) }
    Box(
        Modifier
            .drawBehind {
                val path = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.height / 2))) }
                drawPath(path, OnPill.copy(alpha = 0.12f), style = Stroke(1.5.dp.toPx()))
                val pm = PathMeasure().apply { setPath(path, false) }
                val seg = Path()
                pm.getSegment(0f, pm.length * anim.value, seg, true)
                drawPath(seg, if (amber) Brush.linearGradient(listOf(c.warn, c.warn.copy(alpha = 0.7f))) else Brush.linearGradient(Spectrum.stops), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Row {
            text.forEachIndexed { i, ch ->
                AnimatedContent(
                    targetState = ch,
                    transitionSpec = { (slideInVertically(tween(180)) { it } + fadeIn(tween(180))) togetherWith (slideOutVertically(tween(180)) { -it } + fadeOut(tween(120))) },
                    label = "digit$i",
                ) { d -> Text(d.toString(), style = FitzType.mono.copy(fontSize = FitzType.monoSmall.fontSize), color = if (amber) c.warn else OnPill) }
            }
        }
    }
}

/**
 * Ticker Roll inside a fixed-width box: old line rolls up and out, new rolls in (180 ms; cross-fade under reduce
 * motion). The text is laid out at its full width (never re-ellipsised while the box springs) and clipped with a
 * soft fade-out edge when it does not fit.
 */
@Composable
private fun TickerText(text: String, style: androidx.compose.ui.text.TextStyle, reduce: Boolean, width: Animatable<Float, *>, fullW: Float) {
    val density = LocalDensity.current
    val fade = with(density) { 18.dp.toPx() }
    Box(
        Modifier
            .layout { measurable, constraints ->
                val w = width.value.toInt().coerceAtLeast(0)
                val p = measurable.measure(Constraints(minWidth = 0, maxWidth = Constraints.Infinity, minHeight = constraints.minHeight, maxHeight = constraints.maxHeight))
                layout(w, p.height) { p.placeRelative(0, 0) }
            }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; clip = true }
            .drawWithContent {
                drawContent()
                if (fullW > width.value + 1f) drawRect(
                    Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - fade, endX = size.width),
                    topLeft = Offset(size.width - fade, 0f), size = Size(fade, size.height), blendMode = BlendMode.DstIn,
                )
            },
    ) {
        AnimatedContent(
            targetState = text,
            transitionSpec = {
                if (reduce) fadeIn(tween(150)) togetherWith fadeOut(tween(150))
                else (slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(180))) togetherWith (slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(120)))
            },
            label = "ticker",
        ) { t ->
            Text(t, style = style, color = OnPill, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
        }
    }
}

/** Countdown Bead: "Starting <Action> · Cancel · Later" with a ring that drains over [CountdownUi.seconds]. */
@Composable
private fun CountdownBead(ctl: OverlayController, cd: CountdownUi) {
    val c = Fitz.colors
    val ring = remember(cd) { Animatable(1f) }
    LaunchedEffect(cd) { ring.animateTo(0f, tween(cd.seconds * 1000, easing = LinearEasing)) }
    val left by produceState(cd.seconds, cd) { while (value > 0) { delay(1000); value -= 1 } }
    Row(
        Modifier.softGlow(ctl.model, GlowStyle(Spectrum.Gold, Spectrum.Brass), animated = false).clip(FitzShapes.pill).background(c.pillSurface)
            .heightIn(min = 48.dp).padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(30.dp)) {
                drawCircle(OnPill.copy(alpha = 0.12f), style = Stroke(2.dp.toPx()))
                drawArc(Brush.sweepGradient(Spectrum.loop, center), -90f, 360f * ring.value, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
            Text("$left", style = FitzType.mono.copy(fontSize = FitzType.monoSmall.fontSize), color = OnPill)
        }
        Spacer(Modifier.width(8.dp))
        Text("Starting ${cd.emoji} ${cd.name}", style = FitzType.label, color = OnPill, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
        Spacer(Modifier.width(6.dp))
        Text("Cancel", style = FitzType.label, color = c.bad, modifier = Modifier.clip(FitzShapes.pill).squish { ctl.countdownAnswer(false) }.padding(horizontal = 8.dp, vertical = 6.dp))
        Text("Later", style = FitzType.label, color = OnPillDim, modifier = Modifier.clip(FitzShapes.pill).squish { ctl.countdownAnswer(false) }.padding(horizontal = 8.dp, vertical = 6.dp))
    }
}

// ------------------------------------------------------------------------------------------------
// Task list (Unfurl from the Bead)
// ------------------------------------------------------------------------------------------------

@Composable
internal fun TaskListContent(ctl: OverlayController) {
    val m = ctl.model
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current
    val s = m.engine
    val open = m.taskListOpen
    // Settle (§6.4): the sheet rises with Bounce, the top edge overshooting a little; leaves with Snap.
    val settle = remember { Animatable(0f) }
    LaunchedEffect(open) { settle.animateTo(if (open) 1f else 0f, if (reduce) Motion.reduced() else if (open) Motion.bounce() else Motion.snap()) }
    var touchedAt by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var nudgeFocused by remember { mutableStateOf(false) }
    var ruleOpen by remember { mutableStateOf(false) }
    val imeBusy by ctl.imeFocused.collectAsState()
    // Auto-collapse after 4 s untouched — suspended while any field here is focused (§11.2).
    LaunchedEffect(touchedAt, nudgeFocused, ruleOpen, imeBusy) {
        if (!nudgeFocused && !ruleOpen && !imeBusy) { delay(4000); ctl.closeTaskList() }
    }
    val maxH = with(density) { (m.screenH * 0.6f).toDp() }
    var drag by remember { mutableFloatStateOf(0f) }

    Box(Modifier.fillMaxSize()) {
        // Scrim: catches every touch outside the sheet; a tap anywhere closes it.
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = settle.value.coerceIn(0f, 1f) }
                .background(Color.Black.copy(alpha = 0.18f))
                .pointerInput(Unit) { detectTapGestures { ctl.closeTaskList() } },
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).union(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)))
                .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                .widthIn(max = 560.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    translationY = (1f - settle.value) * 320.dp.toPx() + drag.coerceAtLeast(-40.dp.toPx())
                    alpha = (settle.value * 1.4f).coerceIn(0f, 1f)
                }
                .pointerInput(Unit) {
                    awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); touchedAt = SystemClock.uptimeMillis() }
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = { val d = drag; drag = 0f; if (d > 72.dp.toPx()) ctl.closeTaskList() },
                        onDragCancel = { drag = 0f },
                    ) { ch, dy -> ch.consume(); drag += dy }
                },
        ) {
            GlassSurface(Modifier.fillMaxWidth(), shape = FitzShapes.sheet, raised = true) {
                Column(Modifier.heightIn(max = maxH).verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 16.dp)) {
                    Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(36.dp, 5.dp).clip(FitzShapes.pill).background(c.textMuted.copy(alpha = 0.45f)))
                    }
                    val elapsed by produceState(0L, s.startedAt) { while (true) { value = if (s.startedAt > 0) System.currentTimeMillis() - s.startedAt else 0L; delay(1000) } }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val title = s.routineId?.let { Graph.routines.get(it)?.name } ?: s.focusLabel ?: "Working"
                        Text(title, style = FitzType.title, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(formatClock(elapsed), style = FitzType.mono, color = c.textMuted)
                    }
                    if ((s.paused || s.phase == AgentPhase.PAUSED) && s.tasks.isNotEmpty()) {
                        Text(pauseSentence(s.pausedReason, s.paused, showReason = true), style = FitzType.caption, color = PausedGlow, modifier = Modifier.padding(top = 2.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    if (s.tasks.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                        io.github.rulermaster1.fitz.ui.components.FitzSpinner(18.dp, colors = io.github.rulermaster1.fitz.ui.components.BowColors.OnNavy); Spacer(Modifier.width(8.dp))
                        Text(s.beadText, style = FitzType.body, color = c.textSecondary)
                    }
                    s.tasks.forEachIndexed { i, t ->
                        TaskRow(
                            t, if (t.status == StepStatus.RUNNING) s.currentAction else null,
                            Modifier.padding(vertical = 5.dp).graphicsLayer {
                                val k = ((settle.value - i * 0.06f) / 0.7f).coerceIn(0f, 1f)
                                translationY = (1f - k) * 18f * density.density
                                alpha = k
                            },
                        )
                    }
                    if (s.appliedMemoryIds.isNotEmpty()) AppliedChip(s.appliedMemoryIds)
                    Spacer(Modifier.height(10.dp))
                    NudgeField(ctl) { nudgeFocused = it }
                    if (s.pendingNudges > 0) Text("${s.pendingNudges} note${if (s.pendingNudges == 1) "" else "s"} waiting for the next step", style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(top = 4.dp))
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (s.paused || s.phase == AgentPhase.PAUSED) FitzButton("Resume", { Graph.engine.resume(); ctl.closeTaskList() }, style = ButtonStyle.SOFT, icon = FitzIcons.Play)
                        else FitzButton("Pause", { Graph.engine.pause(null) }, style = ButtonStyle.SOFT, icon = FitzIcons.Pause)
                        FitzButton("Stop", { Graph.engine.stop(); ctl.closeTaskList() }, style = ButtonStyle.DANGER, icon = FitzIcons.Stop)
                        FitzButton("Chat", { ctl.closeTaskList(); ctl.returnToChat() }, style = ButtonStyle.GHOST)
                    }
                    val pkg = s.focusPackage
                    if (pkg != null) {
                        Spacer(Modifier.height(8.dp))
                        val label = s.focusLabel ?: AppIcons.label(ctl.context, pkg)
                        if (!ruleOpen) FitzChip("Add rule for $label", { ruleOpen = true }, icon = FitzIcons.Rule)
                        else AddRuleField(ctl, pkg, label, Win.TASKS)
                    }
                }
            }
        }
    }
}

@Composable
private fun AppliedChip(ids: List<String>) {
    val c = Fitz.colors
    var open by remember { mutableStateOf(false) }
    val memories by Graph.memories.state.collectAsState()
    Column(Modifier.padding(top = 8.dp).animateContentSize(Motion.snap())) {
        FitzChip("Applied: ${ids.size} rule${if (ids.size == 1) "" else "s"}", { open = !open }, icon = FitzIcons.Rule, selected = open)
        if (open) ids.mapNotNull { id -> memories.firstOrNull { it.id == id } }.forEach {
            Text("• ${it.text}", style = FitzType.label, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp, start = 4.dp))
        }
    }
}

@Composable
private fun NudgeField(ctl: OverlayController, onFocus: (Boolean) -> Unit) {
    val c = Fitz.colors
    var text by remember { mutableStateOf("") }
    val fr = remember { FocusRequester() }
    fun submit() { val t = text.trim(); if (t.isNotEmpty()) { Graph.engine.nudge(t); text = "" } }
    Row(
        Modifier.fillMaxWidth().clip(FitzShapes.pill).background(c.surfaceRaised.copy(alpha = 0.6f)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text("Nudge: also cc Sam", style = FitzType.body, color = c.textMuted)
            BasicTextField(
                text, { text = it }, singleLine = true,
                textStyle = FitzType.body.copy(color = c.textPrimary), cursorBrush = Spectrum.linear(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(fr).onFocusChanged { onFocus(it.isFocused) }.imeField(ctl, Win.TASKS, "nudge", fr),
            )
        }
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(if (text.isNotBlank()) Brush.sweepGradient(Spectrum.loop) else Brush.linearGradient(listOf(c.hairline, c.hairline)))
                .squish { submit() },
            contentAlignment = Alignment.Center,
        ) { Icon(FitzIcons.Send, "Send nudge", tint = if (text.isNotBlank()) Spectrum.Navy else c.textMuted, modifier = Modifier.size(16.dp)) }
    }
}

internal fun formatClock(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

@Suppress("unused")
private fun unusedRow(): Modifier = Modifier.fillMaxWidth()
