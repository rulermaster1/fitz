package io.github.rulermaster1.fitz.overlay

import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.rulermaster1.fitz.ui.Attachment
import io.github.rulermaster1.fitz.ui.PickerActivity
import io.github.rulermaster1.fitz.ui.motion.Motion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.wrapContentWidth
import kotlinx.coroutines.launch
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.ConversationStatus
import io.github.rulermaster1.fitz.ui.components.FitzIconButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.SectionHeader
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.sin

// ------------------------------------------------------------------------------------------------
// Composer pill: + attach · Screen chip · text (@ apps, / Actions) · send Dot / mic with voice arc
// ------------------------------------------------------------------------------------------------

@Composable
internal fun Composer(ctl: OverlayController) {
    val m = ctl.model
    val c = Fitz.colors
    val fr = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(m.focusComposer) { if (m.focusComposer != 0L) { runCatching { fr.requestFocus() }; keyboard?.show() } }
    // Every send (or nudge) from the composer goes through sendWithFlourish, which bumps sendPulse: the IME
    // drops away as the Dot pops, so the reply has the room.
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val seenSend = remember { m.sendPulse }
    LaunchedEffect(m.sendPulse) {
        if (m.sendPulse == 0L || m.sendPulse == seenSend) return@LaunchedEffect
        keyboard?.hide()
        focusManager.clearFocus(force = true)
    }
    val text = m.composer
    DictationWatcher(ctl)
    val cleaned = DictationUi.cleaned?.takeIf { it.field == text.text }
    val reduceMotion = LocalReduceMotion.current
    val shimmer = remember { Animatable(1f) }
    LaunchedEffect(DictationUi.cleaned?.at) {
        if (DictationUi.cleaned == null || reduceMotion) { shimmer.snapTo(1f); return@LaunchedEffect }
        shimmer.snapTo(0f)
        shimmer.animateTo(1f, androidx.compose.animation.core.tween(760, easing = androidx.compose.animation.core.FastOutSlowInEasing))
    }

    Column(
        Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 10.dp)
            .graphicsLayer {
                // Slip: the composer squashes into the Dot (it then hands off to the travelling Dot).
                val squash = m.slip
                val t = ((squash - 0.12f) / 0.33f).coerceIn(0f, 1f)
                scaleX = 1f - 0.82f * t
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f)
                alpha = if (squash >= 0.45f) 0f else 1f
            },
    ) {
        Suggestions(ctl)
        StagedAttachments(ctl)
        ToolRow(ctl)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(FitzShapes.pill).background(c.glassRaised)
                .drawBehind {
                    val w = if (focused) 1.5.dp.toPx() else 1.dp.toPx()
                    if (focused || m.listening) drawRoundRect(Brush.sweepGradient(Spectrum.loop, center), cornerRadius = CornerRadius(size.height / 2), style = Stroke(w))
                    else drawRoundRect(c.hairline, cornerRadius = CornerRadius(size.height / 2), style = Stroke(w))
                }
                .padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
                val placeholder = when {
                    m.listening && m.partial.isNotBlank() -> m.partial
                    m.listening -> "Listening…"
                    m.engine.running && m.engine.conversationId == m.conversationId && m.conversationId != null -> "Add a note for this run"
                    else -> editingApplet(m)?.let { "Describe a change to ${it.name}…" } ?: "Ask Fitz"
                }
                SendGhost(m)
                if (text.text.isEmpty() && m.sendGhost.isEmpty()) Text(placeholder, style = FitzType.body, color = if (m.listening) c.textPrimary else c.textMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
                BasicTextField(
                    value = text,
                    onValueChange = { m.composer = it },
                    textStyle = FitzType.body.copy(color = c.textPrimary),
                    cursorBrush = Spectrum.linear(),
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { sendWithFlourish(ctl) }),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp).focusRequester(fr)
                        .onFocusChanged { focused = it.isFocused }
                        .imeField(ctl, Win.CHAT, "composer", fr)
                        .cleanupShimmer { shimmer.value },
                )
            }
            DotCluster(ctl, hasText = text.text.isNotBlank(), hasAttachments = m.attachments.isNotEmpty())
        }
        AnimatedVisibility(cleaned != null) { CleanedChip() }
    }
}

// ------------------------------------------------------------------------------------------------
// Tool row above the pill. Leading: Attach · Annotate · Screen chip. Trailing: @ app · / Action.
// ------------------------------------------------------------------------------------------------

@Composable
private fun ToolRow(ctl: OverlayController) {
    val m = ctl.model
    fun insert(prefix: String) {
        val t = m.composer.text
        val nt = if (t.isEmpty() || t.endsWith(" ")) t + prefix else "$t $prefix"
        m.composer = TextFieldValue(nt, TextRange(nt.length))
        m.focusComposer = System.nanoTime()
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            ToolButton(FitzIcons.Add, "Attach", active = m.bubble == ChatBubble.Attach) { m.bubble = if (m.bubble == ChatBubble.Attach) null else ChatBubble.Attach }
            // Annotate slot: draw on the current screen and attach it (implemented by OverlayController.openAnnotator).
            ToolButton(Icons.Rounded.Draw, "Annotate screen") { ctl.openAnnotator() }
            ScreenChip(ctl)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            ToolButton(Icons.Rounded.AlternateEmail, "Mention an app") { insert("@") }
            ToolButton(FitzIcons.Actions, "Run an Action") { m.composer = TextFieldValue("/", TextRange(1)); m.focusComposer = System.nanoTime() }
        }
    }
}

@Composable
private fun ToolButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    val c = Fitz.colors
    Box(
        Modifier.size(36.dp).squish(onClick = onClick).clip(CircleShape)
            .background(if (active) c.accentSoft else c.glassRaised)
            .border(1.dp, if (active) c.accent.copy(alpha = 0.6f) else c.hairline, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = if (active) c.accent else c.textSecondary, modifier = Modifier.size(18.dp)) }
}

// ------------------------------------------------------------------------------------------------
// Staged attachments: removable thumbnails (images) and chips (files) above the pill, jelly entrance
// ------------------------------------------------------------------------------------------------

@Composable
private fun StagedAttachments(ctl: OverlayController) {
    val m = ctl.model
    if (m.attachments.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        m.attachments.toList().forEach { a -> key(a.path) { AttachmentChip(a) { ctl.haptics.tick(); ctl.removeAttachment(a) } } }
    }
}

@Composable
private fun AttachmentChip(a: Attachment, onRemove: () -> Unit) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val pop = remember { Animatable(if (reduce) 1f else 0.4f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, if (reduce) Motion.reduced() else Motion.jelly()) }
    val thumb by produceState<ImageBitmap?>(null, a.thumbnailPath) {
        val p = a.thumbnailPath ?: return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(p, o)
                var sample = 1
                while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= 192) sample *= 2
                BitmapFactory.decodeFile(p, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value; alpha = pop.value.coerceIn(0f, 1f) }) {
        if (a.isImage) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(c.glassRaised).border(1.dp, c.hairline, RoundedCornerShape(14.dp))) {
                thumb?.let { Image(it, a.name, contentScale = ContentScale.Crop, modifier = Modifier.size(56.dp)) }
            }
        } else {
            Row(
                Modifier.height(44.dp).clip(FitzShapes.pill).background(c.glassRaised).border(1.dp, c.hairline, FitzShapes.pill)
                    .padding(start = 6.dp, end = 26.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                    val t = thumb
                    if (t != null) Image(t, null, contentScale = ContentScale.Crop, modifier = Modifier.size(32.dp))
                    else Icon(Icons.Rounded.Description, null, tint = c.accent, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(a.name, style = FitzType.label, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp))
                    Text(PickerActivity.humanSize(a.sizeBytes), style = FitzType.caption, color = c.textMuted, maxLines = 1)
                }
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(3.dp).size(20.dp).squish(onClick = onRemove).clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center,
        ) { Icon(FitzIcons.Close, "Remove ${a.name}", tint = Color.White, modifier = Modifier.size(13.dp)) }
    }
}

@Composable
private fun ScreenChip(ctl: OverlayController) {
    val m = ctl.model
    val c = Fitz.colors
    if (m.originPackage == null && m.thumb == null) return
    val locked = ctl.handsOff
    val on = m.attachScreen && !locked
    Row(
        Modifier.squish { if (!locked) m.attachScreen = !m.attachScreen }
            .height(36.dp)
            .clip(FitzShapes.pill)
            .background(if (on) c.accentSoft else Color.Transparent)
            .border(1.dp, if (on) c.accent.copy(alpha = 0.6f) else c.hairline, FitzShapes.pill)
            .padding(start = 10.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (locked) Icons.Rounded.Lock else if (on) FitzIcons.Eye else FitzIcons.EyeOff, if (on) "Screen attached" else "Screen not attached", tint = if (on) c.accent else c.textMuted, modifier = Modifier.size(15.dp))
        m.thumb?.let {
            Spacer(Modifier.width(5.dp))
            Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.size(14.dp, 24.dp).clip(RoundedCornerShape(3.dp)).graphicsLayer { alpha = if (on) 1f else 0.4f })
        }
        Spacer(Modifier.width(5.dp))
        Text(m.originLabel ?: "Screen", style = FitzType.caption, color = if (on) c.textPrimary else c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 96.dp))
    }
}

/** Sends the composer with the Dot's flourish: the text lifts/fades out of the field as the bubble rises in. */
internal fun sendWithFlourish(ctl: OverlayController) {
    val m = ctl.model
    val t = m.composer.text
    if (t.isBlank() && m.attachments.isEmpty()) return
    m.sendGhost = t
    m.sendPulse = System.nanoTime()
    ctl.send(t)
}

/** The leaving text: lifts 18 dp and fades out (160 ms), then clears itself. */
@Composable
private fun SendGhost(m: OverlayModel) {
    val ghost = m.sendGhost
    if (ghost.isEmpty()) return
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val a = remember(m.sendPulse) { Animatable(0f) }
    LaunchedEffect(m.sendPulse) {
        a.animateTo(1f, tween(if (reduce) 100 else 220))
        m.sendGhost = ""
    }
    Text(
        ghost, style = FitzType.body, color = c.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.graphicsLayer { alpha = 1f - a.value; if (!reduce) translationY = -18.dp.toPx() * a.value },
    )
}

/**
 * Trailing Dot(s). Text → the send Dot. No text → the mic. Staged attachments never hide the mic: with
 * attachments and no text, the mic sits beside the send Dot. Swaps crossfade + scale (Bounce).
 */
@Composable
private fun DotCluster(ctl: OverlayController, hasText: Boolean, hasAttachments: Boolean) {
    val m = ctl.model
    val reduce = LocalReduceMotion.current
    // Keep the send Dot up for its pop + spin after the text has cleared.
    var holdSend by remember { mutableStateOf(false) }
    val seenPulse = remember { m.sendPulse }
    LaunchedEffect(m.sendPulse) { if (m.sendPulse != 0L && m.sendPulse != seenPulse) { holdSend = true; kotlinx.coroutines.delay(if (reduce) 120 else 420); holdSend = false } }
    val showSend = hasText || hasAttachments || holdSend
    val showMic = !hasText && !(holdSend && !hasAttachments)
    Row(verticalAlignment = Alignment.CenterVertically) {
        AnimatedVisibility(
            visible = showMic && showSend,
            enter = if (reduce) fadeIn(tween(120)) else fadeIn(tween(120)) + scaleIn(Motion.bounce(), initialScale = 0.4f) + expandHorizontally(Motion.snap()),
            exit = if (reduce) fadeOut(tween(100)) else fadeOut(tween(120)) + scaleOut(Motion.snap(), targetScale = 0.4f) + shrinkHorizontally(Motion.snap()),
        ) { Box(Modifier.padding(end = 6.dp)) { VoiceDot(ctl, small = true) } }
        androidx.compose.animation.AnimatedContent(
            targetState = showSend,
            transitionSpec = {
                if (reduce) fadeIn(tween(120)) togetherWith fadeOut(tween(100))
                else (fadeIn(tween(140)) + scaleIn(Motion.bounce(), initialScale = 0.5f)) togetherWith (fadeOut(tween(120)) + scaleOut(Motion.snap(), targetScale = 0.5f))
            },
            label = "dot",
        ) { send ->
            if (send) SendDot(ctl) else VoiceDot(ctl, small = false)
        }
    }
}

/** The send Dot: gold disc (light gold → brass). Tap = send with a scale-pop and a spin of the arrow. */
@Composable
private fun SendDot(ctl: OverlayController) {
    val m = ctl.model
    val reduce = LocalReduceMotion.current
    val pop = remember { Animatable(1f) }
    val spin = remember { Animatable(0f) }
    val seenPulse = remember { m.sendPulse }
    LaunchedEffect(m.sendPulse) {
        if (m.sendPulse == 0L || m.sendPulse == seenPulse || reduce) return@LaunchedEffect
        kotlinx.coroutines.coroutineScope {
            launch { spin.snapTo(0f); spin.animateTo(360f, tween(420, easing = Motion.SineInOut)) }
            pop.snapTo(0.82f); pop.animateTo(1.18f, Motion.snap()); pop.animateTo(1f, Motion.jelly())
        }
    }
    Box(
        Modifier.size(46.dp)
            .graphicsLayer { scaleX = pop.value; scaleY = pop.value }
            .squish(shape = CircleShape) { ctl.haptics.tick(); sendWithFlourish(ctl) },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(46.dp)) {
            drawCircle(Brush.linearGradient(listOf(Spectrum.Gold, Spectrum.Brass), start = Offset.Zero, end = Offset(size.width, size.height)), size.minDimension / 2)
        }
        Icon(FitzIcons.Send, "Send", tint = Spectrum.Navy, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = spin.value })
    }
}

/**
 * The mic: tap toggles listening, hold to talk (release sends), swipe left cancels. A voice arc bends with
 * amplitude above it while live.
 */
@Composable
private fun VoiceDot(ctl: OverlayController, small: Boolean) {
    val m = ctl.model
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    var cancelArmed by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf(0f) }
    val d = if (small) 40.dp else 46.dp
    Box(
        Modifier.size(d)
            .graphicsLayer { translationX = drag.coerceAtMost(0f) * 0.4f }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
                    if (up != null) {
                        // Tap toggles.
                        if (m.listening) ctl.voice.stop() else ctl.startVoice(autoStop = true)
                        return@awaitEachGesture
                    }
                    // Hold to talk.
                    ctl.haptics.tick()
                    ctl.startVoice(autoStop = false)
                    cancelArmed = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        drag = ch.position.x - down.position.x
                        cancelArmed = drag < -80.dp.toPx()
                        if (!ch.pressed) break
                    }
                    if (cancelArmed) ctl.voice.cancel() else ctl.voice.stop()
                    cancelArmed = false
                    drag = 0f
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val live = m.listening
        Canvas(Modifier.size(d)) {
            val r = size.minDimension / 2
            if (live) drawCircle(Brush.linearGradient(listOf(Spectrum.Gold, Spectrum.Brass), start = Offset.Zero, end = Offset(size.width, size.height)), r)
            else drawCircle(c.surfaceRaised, r)
            if (live) {
                // Voice arc: bends with amplitude (or breathes when quiet).
                val amp = m.rms
                val breathe = if (reduce) 0f else 0.15f * sin(m.haloTime * PI.toFloat() / 1.2f)
                val bend = (0.25f + amp * 0.9f + breathe).coerceIn(0.15f, 1.2f)
                val sweep = 70f + 110f * bend
                val rr = r + 5.dp.toPx() + amp * 6.dp.toPx()
                drawArc(
                    Brush.sweepGradient(Spectrum.loop, center), 270f - sweep / 2, sweep, false,
                    topLeft = Offset(center.x - rr, center.y - rr), size = androidx.compose.ui.geometry.Size(rr * 2, rr * 2),
                    style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        Icon(
            if (live) FitzIcons.Stop else FitzIcons.Mic,
            if (live) "Stop listening" else "Talk",
            tint = if (live) Color.White else c.textSecondary, modifier = Modifier.size(if (small) 18.dp else 20.dp),
        )
        if (cancelArmed) Text("Release to cancel", style = FitzType.caption, color = c.bad, maxLines = 1, softWrap = false, modifier = Modifier.wrapContentWidth(unbounded = true).graphicsLayer { translationY = -36.dp.toPx() })
    }
}

// ------------------------------------------------------------------------------------------------
// @ apps / / Actions suggestions above the composer
// ------------------------------------------------------------------------------------------------

@Composable
private fun Suggestions(ctl: OverlayController) {
    val m = ctl.model
    val c = Fitz.colors
    val ctx = LocalContext.current
    val tv = m.composer
    val before = tv.text.take(tv.selection.start)
    val at = Regex("(^|\\s)@([\\w .-]{0,24})$").find(before)
    val slash = Regex("^/(\\S*)$").find(tv.text.trim())
    val apps by produceState(emptyList<LaunchableApp>(), at != null) { if (at != null) value = AppIcons.launchables(ctx) }
    val routines by Graph.routines.state.collectAsState()
    val items: List<Pair<String, () -> Unit>> = when {
        at != null -> {
            val q = at.groupValues[2].trim().lowercase()
            apps.filter { q.isEmpty() || it.label.lowercase().contains(q) }.take(5).map { app ->
                "@${app.label}" to {
                    val start = before.length - at.groupValues[2].length - 1
                    val newText = tv.text.substring(0, start) + "@${app.label} " + tv.text.substring(tv.selection.start)
                    m.composer = TextFieldValue(newText, TextRange(start + app.label.length + 2))
                }
            }
        }
        slash != null -> {
            val q = slash.groupValues[1].lowercase()
            routines.filter { it.enabled && (q.isEmpty() || it.name.lowercase().contains(q)) }.take(5).map { r ->
                "${r.emoji} ${r.name}" to { m.composer = TextFieldValue(""); Graph.engine.runRoutine(r.id, RunSource.ROUTINE) }
            }
        }
        else -> emptyList()
    }
    AnimatedVisibility(items.isNotEmpty(), enter = fadeIn(tween(120)), exit = fadeOut(tween(100))) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach { (label, act) ->
                Text(
                    label, style = FitzType.label, color = c.textPrimary, maxLines = 1,
                    modifier = Modifier.squish(onClick = act).clip(FitzShapes.pill).background(c.glassRaised).border(1.dp, c.hairline, FitzShapes.pill)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Empty state: context suggestions (local, no model call) + Shelf
// ------------------------------------------------------------------------------------------------

private val BROWSERS = listOf("chrome", "firefox", "browser", "brave", "duckduckgo", "opera", "edge", "vivaldi", "sbrowser", "kiwi")
private val MESSAGING = listOf("gm", "mail", "whatsapp", "messaging", "mms", "telegram", "signal", "slack", "outlook", "discord", "messenger", "teams")
private val DOCS = listOf("docs", "sheets", "notion", "keep", "office", "drive", "pdf", "reader")

internal data class Suggestion(val label: String, val leading: String?, val action: () -> Unit)

@Composable
internal fun EmptyState(ctl: OverlayController) {
    val m = ctl.model
    val c = Fitz.colors
    val routines by Graph.routines.state.collectAsState()
    val applets by Graph.applets.state.collectAsState()
    val index by Graph.conversations.state.collectAsState()
    val pkg = m.originPackage
    val label = m.originLabel
    val suggestions = remember(pkg, routines, index, m.settings.suggestions) {
        if (!m.settings.suggestions) return@remember emptyList()
        buildList {
            routines.filter { it.enabled && pkg != null && pkg in it.contextApps }.take(2).forEach { r ->
                add(Suggestion(r.name, r.emoji) { Graph.engine.runRoutine(r.id, RunSource.ROUTINE) })
            }
            val p = pkg?.lowercase().orEmpty()
            val verbs = when {
                pkg == null -> listOf("What can you do here?", "Plan my day")
                BROWSERS.any { p.contains(it) } -> listOf("Summarise this page", "Extract to table", "Explain this")
                MESSAGING.any { p.contains(it) } -> listOf("Reply to this", "Summarise this thread", "Explain this")
                DOCS.any { p.contains(it) } -> listOf("Summarise this", "Extract to table", "Explain this")
                else -> listOf("Explain this", "Summarise this screen")
            }
            verbs.forEach { v -> add(Suggestion(v, null) { ctl.send(v) }) }
            index.conversations.filter { !it.archived && (it.status == ConversationStatus.NEEDS_USER || it.status == ConversationStatus.STOPPED) }
                .maxByOrNull { it.updatedAt }?.let { u ->
                    add(minOf(size, 2), Suggestion("Continue: ${u.title}", "↺") { ctl.setConversation(u.id) })
                }
        }.take(4)
    }
    val shelfActions = remember(routines) { routines.filter { it.shelfOrder != null }.sortedBy { it.shelfOrder } }
    val shelfApplets = remember(applets) { applets.filter { it.shelfOrder != null && !it.draft }.sortedBy { it.shelfOrder } }

    // Rolled once per summon (the chat window is created fresh each summon) and per foreground app.
    val greeting = remember(pkg) { Greetings.roll(pkg, label, m.settings.userName) }

    // Full canvas: greeting floats in the open space, suggestions and the Shelf sit as cards near the thumb.
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - (m.slip / 0.3f).coerceIn(0f, 1f) }) {
        val minH = maxHeight
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = minH).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Spacer(Modifier.height(0.dp))
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                io.github.rulermaster1.fitz.ui.components.FitzMark(Modifier.size(52.dp), animate = !LocalReduceMotion.current)
                Spacer(Modifier.height(14.dp))
                GreetingBlock(greeting, Modifier.fillMaxWidth())
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (suggestions.isNotEmpty()) {
                    SectionHeader("Suggested")
                    CardGrid(suggestions) { s -> SuggestionCard(s, Modifier.fillMaxSize()) }
                }
                if (shelfActions.isNotEmpty() || shelfApplets.isNotEmpty()) {
                    SectionHeader("Shelf", Modifier.padding(top = 6.dp))
                    val items: List<Any> = shelfActions + shelfApplets
                    CardGrid(items, columns = 3) { item ->
                        when (item) {
                            is io.github.rulermaster1.fitz.data.Routine -> ShelfCard(
                                Modifier.fillMaxSize().squish(onLongPress = { m.bubble = ChatBubble.Editor(item.id, null) }) { Graph.engine.runRoutine(item.id, RunSource.ROUTINE) },
                            ) {
                                Box(Modifier.fillMaxWidth().height(52.dp).background(c.accent.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                                    Text(item.emoji, style = FitzType.headline)
                                }
                                Text(item.name, style = FitzType.label, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp))
                            }
                            is io.github.rulermaster1.fitz.data.Applet -> ShelfCard(Modifier.fillMaxSize().squish { m.fullApplet = item.id }) {
                                ExtAppletThumbnail(item.id, Modifier.fillMaxWidth().height(52.dp))
                                Text("${item.emoji} ${item.name}", style = FitzType.label, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Rows of equal-height cards ([columns] across), filling the width. */
@Composable
private fun <T> CardGrid(items: List<T>, columns: Int = 2, cell: @Composable (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // A short last row stretches to fill the width (no holes in the grid).
                row.forEach { item -> Box(Modifier.weight(1f).fillMaxHeight()) { cell(item) } }
            }
        }
    }
}

@Composable
private fun SuggestionCard(s: Suggestion, modifier: Modifier) {
    val c = Fitz.colors
    val icon = suggestionIcon(s.label)
    Column(
        modifier.squish(onClick = s.action).clip(FitzShapes.card).background(c.glassRaised).border(1.dp, c.hairline, FitzShapes.card)
            .heightIn(min = 84.dp).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
            when {
                s.leading != null && s.leading != "↺" -> Text(s.leading, style = FitzType.label)
                icon != null -> Icon(icon, null, tint = c.accent, modifier = Modifier.size(17.dp))
                else -> Box(Modifier.size(8.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Spectrum.Gold, Spectrum.Brass))))
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(s.label, style = FitzType.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private fun suggestionIcon(label: String): androidx.compose.ui.graphics.vector.ImageVector? {
    val l = label.lowercase()
    return when {
        l.startsWith("continue") -> Icons.Rounded.Replay
        l.startsWith("summar") -> Icons.Rounded.Summarize
        l.contains("table") -> Icons.Rounded.TableChart
        l.startsWith("explain") -> Icons.Rounded.Lightbulb
        l.startsWith("reply") -> Icons.AutoMirrored.Rounded.Reply
        l.contains("plan") -> Icons.Rounded.CalendarToday
        l.contains("what can you do") -> FitzIcons.Sparkle
        else -> null
    }
}

@Composable
private fun ShelfCard(modifier: Modifier, content: @Composable () -> Unit) {
    val c = Fitz.colors
    Column(modifier.clip(FitzShapes.card).background(c.glassRaised).border(1.dp, c.hairline, FitzShapes.card)) { content() }
}


// ------------------------------------------------------------------------------------------------
// Dictation cleanup: when the cleaned transcript replaces the raw one in the field, a gold shimmer sweeps
// the text and a small "AI-cleaned" chip offers the original (Bubble Pop popover hosted by ChatPanel).
// ------------------------------------------------------------------------------------------------

internal class CleanedDictation(val raw: String, val cleaned: String, val prefix: String, val field: String, val at: Long)

/** Shared between the composer (chip, shimmer) and the chat window's bubble host (the popover). */
internal object DictationUi {
    var cleaned by mutableStateOf<CleanedDictation?>(null)
    var showOriginal by mutableStateOf(false)

    fun useOriginal(m: OverlayModel) {
        val d = cleaned ?: return
        val t = d.prefix + d.raw
        m.composer = TextFieldValue(t, TextRange(t.length))
        cleaned = null
        showOriginal = false
    }
}

/** Watches dictation results; records one only when cleanup changed the words and the cleaned text landed in the field. */
@Composable
private fun DictationWatcher(ctl: OverlayController) {
    val m = ctl.model
    val heard by ctl.voice.last.collectAsState()
    val seen = remember { arrayOf(heard) } // a result from before this composition is not news
    LaunchedEffect(heard) {
        val h = heard ?: return@LaunchedEffect
        if (h === seen[0]) return@LaunchedEffect
        seen[0] = h
        DictationUi.showOriginal = false
        if (h.raw.trim() == h.text.trim() || h.cleanedBy == null) { DictationUi.cleaned = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(48) // let the field swap land
        val f = m.composer.text
        DictationUi.cleaned = if (f.endsWith(h.text)) CleanedDictation(h.raw, h.text, f.removeSuffix(h.text), f, System.nanoTime()) else null
    }
    // Any edit away from the cleaned text retires the offer.
    LaunchedEffect(m.composer.text) {
        val d = DictationUi.cleaned ?: return@LaunchedEffect
        if (m.composer.text != d.field) { DictationUi.cleaned = null; DictationUi.showOriginal = false }
    }
}

/** A gold band sweeps across the glyphs only (SrcAtop on an offscreen layer). [progress] 1 = idle. */
private fun Modifier.cleanupShimmer(progress: () -> Float): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .then(Modifier.drawWithContent {
        drawContent()
        val p = progress()
        if (p >= 1f) return@drawWithContent
        val band = size.width * 0.35f
        val x = -band + (size.width + 2 * band) * p
        drawRect(
            Brush.horizontalGradient(
                listOf(Color.Transparent, Spectrum.GoldLight.copy(alpha = 0.9f), Spectrum.Gold, Color.Transparent),
                startX = x - band, endX = x + band,
            ),
            blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop,
        )
    })

@Composable
private fun CleanedChip() {
    val c = Fitz.colors
    Row(
        Modifier.padding(start = 18.dp, top = 6.dp).clip(FitzShapes.pill)
            .squish { DictationUi.showOriginal = true }
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(Spectrum.Gold))
        Spacer(Modifier.width(6.dp))
        Text("AI-cleaned · tap for original", style = FitzType.caption, color = c.textMuted)
    }
}

/** Popover content: the raw transcript, with Use original / Keep. */
@Composable
internal fun OriginalTranscriptBubble(ctl: OverlayController) {
    val c = Fitz.colors
    val d = DictationUi.cleaned
    io.github.rulermaster1.fitz.ui.components.GlassSurface(Modifier.fillMaxWidth(), shape = FitzShapes.card, raised = true) {
        Column(Modifier.padding(16.dp)) {
            Text("Original transcript", style = FitzType.label, color = c.textMuted)
            Spacer(Modifier.height(8.dp))
            Text(d?.raw.orEmpty(), style = FitzType.body, color = c.textPrimary)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                io.github.rulermaster1.fitz.ui.components.FitzButton("Keep", { DictationUi.showOriginal = false }, style = io.github.rulermaster1.fitz.ui.components.ButtonStyle.GHOST)
                io.github.rulermaster1.fitz.ui.components.FitzButton("Use original", { DictationUi.useOriginal(ctl.model) }, style = io.github.rulermaster1.fitz.ui.components.ButtonStyle.SOFT)
            }
        }
    }
}
