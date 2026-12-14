package io.github.rulermaster1.fitz.ui.history

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.ConversationKind
import io.github.rulermaster1.fitz.data.ConversationMeta
import io.github.rulermaster1.fitz.data.ConversationStatus
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.BeadRow
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.hub.AppIcon
import io.github.rulermaster1.fitz.ui.hub.Fmt
import io.github.rulermaster1.fitz.ui.hub.Gap
import io.github.rulermaster1.fitz.ui.hub.HSpace
import io.github.rulermaster1.fitz.ui.hub.LocalInOverlay
import io.github.rulermaster1.fitz.ui.hub.TagChip
import io.github.rulermaster1.fitz.ui.hub.anchor
import io.github.rulermaster1.fitz.ui.hub.fold
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal class RowActions(
    val onTap: (ConversationMeta) -> Unit,
    val onSelect: (ConversationMeta) -> Unit,
    val onMenu: (ConversationMeta, Offset?) -> Unit,
    val onPin: (ConversationMeta) -> Unit,
    val onArchive: (ConversationMeta) -> Unit,
    val onResume: (ConversationMeta) -> Unit,
    val onDragStart: (ConversationMeta, Offset) -> Unit,
    val onDrag: (Offset) -> Unit,
    val onDragEnd: () -> Unit,
)

/** Highlights every case-insensitive occurrence of the query's words (≥ 2 chars). */
@Composable
internal fun highlight(text: String, query: String): AnnotatedString {
    val c = Fitz.colors
    val words = remember(query) { query.split(Regex("\\s+")).filter { it.length >= 2 } }
    if (words.isEmpty()) return AnnotatedString(text)
    return remember(text, words, c.accent) {
        buildAnnotatedString {
            append(text)
            val lower = text.lowercase()
            words.forEach { w ->
                var i = lower.indexOf(w.lowercase())
                while (i >= 0) {
                    addStyle(SpanStyle(background = c.accent.copy(alpha = 0.3f)), i, i + w.length)
                    i = lower.indexOf(w.lowercase(), i + w.length)
                }
            }
        }
    }
}

@Composable
internal fun HistoryRow(
    m: ConversationMeta,
    highlight: String,
    current: Boolean,
    selecting: Boolean,
    selected: Boolean,
    folding: (() -> Unit)?,
    onFolded: () -> Unit,
    actions: RowActions,
    modifier: Modifier = Modifier,
) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val swipe = remember { Animatable(0f) }
    val fold = remember { Animatable(0f) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var width by remember { mutableStateOf(1) }
    var anchorPt by remember { mutableStateOf<Offset?>(null) }
    val longPressed = remember { BooleanArray(1) }
    val latest by androidx.compose.runtime.rememberUpdatedState(m)
    val act by androidx.compose.runtime.rememberUpdatedState(actions)

    LaunchedEffect(folding) {
        if (folding != null) {
            fold.animateTo(1f, tween(if (reduce) 150 else 220))
            folding()
            onFolded()
        }
    }

    val unfinished = HistoryOps.isUnfinished(m)
    val statusText = when (m.status) {
        ConversationStatus.RUNNING -> "Running"
        ConversationStatus.NEEDS_USER -> "Needs you"
        ConversationStatus.FAILED -> "Failed"
        ConversationStatus.STOPPED -> m.resumeTaskIndex?.let { "Stopped at task ${it + 1}" } ?: "Stopped"
        ConversationStatus.IDLE -> null
    }

    Box(
        modifier.fold(fold.value).fillMaxWidth().padding(vertical = 2.dp)
            .onGloballyPositioned { origin = it.positionInRoot(); width = it.size.width.coerceAtLeast(1) }
            .anchor { anchorPt = it },
    ) {
        // Swipe backgrounds: right = pin (accent), left = archive (amber).
        val sv = swipe.value
        if (sv != 0f) {
            Row(
                Modifier.matchParentSize().clip(FitzShapes.card).background((if (sv > 0) c.accent else c.warn).copy(alpha = 0.22f)).padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (sv > 0) Arrangement.Start else Arrangement.End,
            ) {
                Icon(if (sv > 0) FitzIcons.Pin else Icons.Rounded.Archive, null, tint = if (sv > 0) c.accent else c.warn, modifier = Modifier.size(22.dp))
                HSpace(8.dp)
                Text(if (sv > 0) (if (m.pinned) "Unpin" else "Pin") else if (m.archived) "Unarchive" else "Archive", style = FitzType.label, color = if (sv > 0) c.accent else c.warn)
            }
        }
        val rowBg = when {
            selected -> c.accentSoft
            current -> c.accent.copy(alpha = 0.07f)
            LocalInOverlay.current -> Color.Transparent
            else -> c.surface
        }
        Row(
            Modifier.fillMaxWidth()
                .offset { IntOffset(swipe.value.roundToInt(), 0) }
                .semantics(mergeDescendants = true) {
                    stateDescription = listOfNotNull(statusText, if (selected) "selected" else null, if (m.pinned) "pinned" else null).joinToString(", ")
                    customActions = listOf(
                        CustomAccessibilityAction(if (m.pinned) "Unpin" else "Pin") { actions.onPin(m); true },
                        CustomAccessibilityAction(if (m.archived) "Unarchive" else "Archive") { actions.onArchive(m); true },
                        CustomAccessibilityAction("Select") { actions.onSelect(m); true },
                        CustomAccessibilityAction("More options") { actions.onMenu(m, anchorPt); true },
                    )
                }
                .squish(onClick = { if (longPressed[0]) longPressed[0] = false else actions.onTap(m) })
                .pointerInput(selecting, m.id) {
                    if (selecting) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val t = width * 0.28f
                            val v = swipe.value
                            when {
                                v > t -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); act.onPin(latest) }
                                v < -t -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); act.onArchive(latest) }
                            }
                            scope.launch { swipe.animateTo(0f, if (reduce) Motion.reduced() else Motion.bounce()) }
                        },
                        onDragCancel = { scope.launch { swipe.animateTo(0f, Motion.snap()) } },
                    ) { ch, dx ->
                        ch.consume()
                        val damped = if (abs(swipe.value) > width * 0.4f) dx * 0.35f else dx
                        scope.launch { swipe.snapTo(swipe.value + damped) }
                    }
                }
                .pointerInput(m.id) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { p ->
                            longPressed[0] = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            act.onDragStart(latest, origin + p)
                        },
                        onDrag = { ch, _ -> ch.consume(); act.onDrag(origin + ch.position) },
                        onDragEnd = { act.onDragEnd() },
                        onDragCancel = { act.onDragEnd() },
                    )
                }
                .clip(FitzShapes.card)
                .background(rowBg)
                .padding(start = 6.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // Status thread on the left edge
            val thread: Brush? = when (m.status) {
                ConversationStatus.RUNNING -> Brush.verticalGradient(Spectrum.stops)
                ConversationStatus.NEEDS_USER -> Brush.verticalGradient(listOf(c.warn, c.warn))
                ConversationStatus.FAILED -> Brush.verticalGradient(listOf(c.bad, c.bad))
                else -> null
            }
            Box(Modifier.padding(top = 4.dp).width(3.dp).height(40.dp).clip(CircleShape).then(if (thread != null) Modifier.background(thread) else Modifier))
            HSpace(9.dp)
            Box(Modifier.padding(top = 2.dp)) {
                if (selecting) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(if (selected) c.accent else Color.Transparent)
                            .then(if (!selected) Modifier.background(c.surfaceRaised) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) { if (selected) Icon(Icons.Rounded.Check, null, tint = c.onAccent, modifier = Modifier.size(18.dp)) }
                } else {
                    AppIcon(m.originPackage ?: m.appsTouched.firstOrNull(), size = 32.dp)
                    if (m.unread) Box(Modifier.align(Alignment.TopEnd).size(10.dp).clip(CircleShape).background(c.accent))
                }
            }
            HSpace(12.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(highlight(m.title, highlight), style = FitzType.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (m.kind == ConversationKind.ROUTINE_RUN || m.savedRoutineId != null) { HSpace(6.dp); Icon(FitzIcons.Actions, "Action", tint = c.textMuted, modifier = Modifier.size(14.dp)) }
                    if (m.appletIds.isNotEmpty()) { HSpace(4.dp); Icon(FitzIcons.Applets, "Has applet", tint = c.textMuted, modifier = Modifier.size(14.dp)) }
                    if (m.pinned) { HSpace(4.dp); Icon(FitzIcons.Pin, null, tint = c.textMuted, modifier = Modifier.size(13.dp)) }
                    HSpace(8.dp)
                    Text(Fmt.rowTime(m.updatedAt), style = FitzType.monoSmall, color = c.textMuted)
                }
                if (m.preview.isNotBlank()) {
                    Text(highlight(m.preview.replace('\n', ' '), highlight), style = FitzType.label, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (m.lastBeads.isNotEmpty() || statusText != null || current) {
                    Gap(6.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (m.lastBeads.isNotEmpty()) { BeadRow(m.lastBeads.take(12)); HSpace(8.dp) }
                        if (statusText != null) TagChip(statusText, color = when (m.status) {
                            ConversationStatus.RUNNING -> c.accent
                            ConversationStatus.NEEDS_USER -> c.warn
                            ConversationStatus.FAILED -> c.bad
                            else -> c.textSecondary
                        })
                        if (current) { HSpace(6.dp); TagChip("Open now", color = c.accent) }
                    }
                }
                if (unfinished && !selecting) {
                    Gap(8.dp)
                    FitzButton(
                        m.resumeTaskIndex?.let { "Resume from task ${it + 1}" } ?: "Resume",
                        onClick = { actions.onResume(m) },
                        style = ButtonStyle.SOFT, icon = FitzIcons.Play,
                    )
                }
            }
        }
    }
}

