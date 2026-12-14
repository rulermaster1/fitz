package io.github.rulermaster1.fitz.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppPolicyLevel
import io.github.rulermaster1.fitz.data.ConversationStatus
import io.github.rulermaster1.fitz.data.MemoryKind
import io.github.rulermaster1.fitz.data.MemoryScope
import io.github.rulermaster1.fitz.llm.ThinkingLevel
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.FitzIconButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.BeadRow
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Window content for the chat: a full-screen glass layer over the blurred backdrop (the window starts below the
 * status bar, so the real status bar stays sharp). Chrome is distributed around the edges: History / New chat
 * top-left, title + model top-centre, Settings / Close top-right, the context chip under them, the transcript in
 * the middle and the composer (with its tool row) at the bottom. Swipe down on the top edge or tap Close to dismiss.
 */
@Composable
internal fun ChatWindow(ctl: OverlayController) {
    val m = ctl.model
    val c = Fitz.colors
    val density = LocalDensity.current
    val view = LocalView.current
    val reduce = LocalReduceMotion.current
    var winTop by remember { mutableFloatStateOf(m.statusBarH) }
    val scope = rememberCoroutineScope()

    BoxWithConstraints(
        Modifier.fillMaxSize().onGloballyPositioned { val loc = IntArray(2); view.getLocationOnScreen(loc); winTop = loc[1].toFloat() },
    ) {
        val fullH = constraints.maxHeight.toFloat()
        val fullW = constraints.maxWidth.toFloat()
        val ime = WindowInsets.ime.getBottom(density).toFloat()
        val nav = WindowInsets.navigationBars.getBottom(density).toFloat()
        val bottom = max(ime, nav)

        // Bloom (Bounce) from the summon origin; Return (slip > 0) arrives already open.
        val returning = remember { Snapshot.withoutReadObservation { m.slip } > 0f }
        val origin = remember {
            val o = Snapshot.withoutReadObservation { m.burst?.origin } ?: Offset(m.screenW / 2f, m.screenH)
            TransformOrigin((o.x / fullW.coerceAtLeast(1f)).coerceIn(0f, 1f), ((o.y - m.statusBarH) / fullH.coerceAtLeast(1f)).coerceIn(0f, 1f))
        }
        val bloom = remember { Animatable(if (returning) 1f else 0f) }
        LaunchedEffect(Unit) { bloom.animateTo(1f, if (reduce) Motion.reduced() else Motion.bounce()) }

        // Swipe-down-from-the-top dismissal (rubber band; release past the threshold or with a fling dismisses).
        val pull = remember { Animatable(0f) }
        val pullThreshold = with(density) { 120.dp.toPx() }

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { if (m.bubble != null) m.bubble = null } }
                .graphicsLayer {
                    val b = bloom.value
                    val exit = m.panelExit
                    val glassOut = ((m.slip - 0.12f) / 0.33f).coerceIn(0f, 1f)
                    val p = pull.value
                    transformOrigin = origin
                    val s = if (reduce) 1f else (0.86f + 0.14f * b) * (1f - 0.05f * exit) * (1f - 0.06f * (p / size.height).coerceIn(0f, 1f))
                    scaleX = s
                    scaleY = s
                    translationY = p * 0.55f + exit * 40.dp.toPx()
                    alpha = (if (reduce) b else (b * 1.6f).coerceIn(0f, 1f)) * (1f - exit) * (1f - glassOut) * (1f - (p / (pullThreshold * 3f)).coerceIn(0f, 0.5f))
                },
        ) {
            FullGlass()
            Column(
                Modifier.fillMaxSize()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(bottom = with(density) { bottom.toDp() }),
            ) {
                // Top chrome: grabber + header + context, all drag-to-dismiss.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            alpha = 1f - (m.slip / 0.25f).coerceIn(0f, 1f)
                            translationY = (1f - bloom.value) * -16.dp.toPx()
                        }
                        .pullToDismiss(
                            onDrag = { dy -> scope.launch { pull.snapTo((pull.value + dy).coerceAtLeast(0f)) } },
                            onEnd = { v ->
                                if (pull.value > pullThreshold || (v > 2200f && pull.value > pullThreshold / 4)) ctl.dismiss()
                                else scope.launch { pull.animateTo(0f, if (reduce) Motion.reduced() else Motion.bounce()) }
                            },
                        ),
                ) {
                    Grabber()
                    ChatHeader(ctl)
                    ContextRow(ctl)
                }
                Box(
                    Modifier.weight(1f).fillMaxWidth().fadingEdges(top = 18.dp, bottom = 14.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(Modifier.fillMaxHeight().widthIn(max = 760.dp).fillMaxWidth()) { ChatBody(ctl) }
                }
                Box(Modifier.widthIn(max = 760.dp).align(Alignment.CenterHorizontally).graphicsLayer { translationY = (1f - bloom.value) * 24.dp.toPx() }) {
                    Composer(ctl)
                }
            }

            // Full-screen applet covers the whole layer (its own close).
            val full = m.fullApplet
            if (full != null) {
                Box(
                    Modifier.fillMaxSize().background(c.glassRaised).pointerInput(Unit) { detectTapGestures { } }
                        .padding(bottom = with(density) { nav.toDp() }),
                ) {
                    ExtAppletFull(
                        appletId = full,
                        onClose = { m.fullApplet = null },
                        onEditWithAi = {
                            m.fullApplet = null
                            // Same as the Hub's "Edit with AI": a dedicated APPLET_EDIT chat pinned to this applet.
                            val a = Graph.applets.get(full)
                            val conv = Graph.conversations.create(title = "Edit ${a?.name ?: "applet"}", kind = io.github.rulermaster1.fitz.data.ConversationKind.APPLET_EDIT)
                            Graph.conversations.updateMeta(conv.id) { it.copy(appletId = full, appletIds = listOf(full), originPackage = m.originPackage, originLabel = m.originLabel) }
                            ctl.setConversation(conv.id)
                            m.focusComposer = System.nanoTime()
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            HistoryDrawer(ctl, with(density) { nav.toDp() })
        }

        // Bubbles hosted in the chat window: header bubbles pop from the top, the attach menu from the composer.
        val bubble = m.bubble
        // Remember the last bubble so it keeps its placement and content while popping out.
        val last = remember { arrayOfNulls<ChatBubble>(1) }
        if (bubble != null) last[0] = bubble
        val place = last[0]
        val (align, from) = when (place) {
            ChatBubble.QuickSettings -> Alignment.TopEnd to TransformOrigin(0.92f, 0f)
            ChatBubble.Model, ChatBubble.AppCard -> Alignment.TopCenter to TransformOrigin(0.5f, 0f)
            is ChatBubble.Editor -> Alignment.Center to TransformOrigin.Center
            else -> Alignment.BottomStart to TransformOrigin(0.08f, 1f)
        }
        val top = align == Alignment.TopEnd || align == Alignment.TopCenter
        Box(Modifier.fillMaxSize().padding(bottom = with(density) { bottom.toDp() })) {
            BubbleHost(visible = bubble != null, onDismiss = { m.bubble = null }, align = align, origin = from) {
                Box(
                    Modifier.widthIn(max = 460.dp).padding(horizontal = 12.dp)
                        .padding(top = if (top) 64.dp else 12.dp, bottom = if (top) 12.dp else 112.dp),
                ) { if (place != null) ChatBubbleContent(ctl, place) }
            }
        }

        // Dictation cleanup: the original transcript pops from the composer's chip.
        Box(Modifier.fillMaxSize().padding(bottom = with(density) { bottom.toDp() })) {
            BubbleHost(
                visible = DictationUi.showOriginal && DictationUi.cleaned != null, onDismiss = { DictationUi.showOriginal = false },
                align = Alignment.BottomStart, origin = TransformOrigin(0.12f, 1f),
            ) {
                Box(Modifier.widthIn(max = 460.dp).padding(horizontal = 12.dp).padding(top = 12.dp, bottom = 96.dp)) { OriginalTranscriptBubble(ctl) }
            }
        }

        // Slip / Return: the composer's Dot travels to the Bead.
        SlipDot(m, winTop, bottom)
    }
}

/** Full-screen glass: denser where the chrome sits (top and bottom), clearer in the middle so the blur reads through. */
@Composable
private fun FullGlass() {
    val c = Fitz.colors
    Box(
        Modifier.fillMaxSize().drawBehind {
            val g = c.glass
            val a = g.alpha
            drawRect(
                Brush.verticalGradient(
                    0f to g.copy(alpha = (a * 1.18f).coerceAtMost(0.96f)),
                    0.14f to g.copy(alpha = a * 1.0f),
                    0.5f to g.copy(alpha = a * 0.9f),
                    0.84f to g.copy(alpha = a * 1.02f),
                    1f to g.copy(alpha = (a * 1.2f).coerceAtMost(0.97f)),
                ),
            )
            // A faint gold pool under the composer and a whisper of gold at the top-right (§13, no rainbow).
            drawRect(
                Brush.radialGradient(
                    listOf(Spectrum.Gold.copy(alpha = if (c.dark) 0.16f else 0.10f), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 1.02f), radius = size.width * 0.9f,
                ),
            )
            drawRect(
                Brush.radialGradient(
                    listOf(Spectrum.Gold.copy(alpha = if (c.dark) 0.08f else 0.06f), Color.Transparent),
                    center = Offset(size.width * 1.0f, 0f), radius = size.width * 0.7f,
                ),
            )
            // Top inner highlight.
            drawRect(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = if (c.dark) 0.10f else 0.4f), Color.Transparent), endY = 24.dp.toPx()),
                size = androidx.compose.ui.geometry.Size(size.width, 24.dp.toPx()),
            )
        },
    )
}

/** Fades the content into the glass at the top and bottom edges (no hard cut under the header / composer). */
private fun Modifier.fadingEdges(top: Dp, bottom: Dp): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val t = top.toPx()
            val b = bottom.toPx()
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = 0f, endY = t), size = androidx.compose.ui.geometry.Size(size.width, t), blendMode = BlendMode.DstIn)
            drawRect(
                Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - b, endY = size.height),
                topLeft = Offset(0f, size.height - b), size = androidx.compose.ui.geometry.Size(size.width, b), blendMode = BlendMode.DstIn,
            )
        }

private fun Modifier.pullToDismiss(onDrag: (Float) -> Unit, onEnd: (Float) -> Unit): Modifier = pointerInput(Unit) {
    val tracker = VelocityTracker()
    detectVerticalDragGestures(
        onDragStart = { tracker.resetTracking() },
        onDragEnd = { onEnd(tracker.calculateVelocity().y) },
        onDragCancel = { onEnd(0f) },
    ) { change, dy ->
        tracker.addPosition(change.uptimeMillis, change.position)
        change.consume()
        onDrag(dy)
    }
}

@Composable
private fun Grabber() {
    val c = Fitz.colors
    Box(Modifier.fillMaxWidth().height(14.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = 36.dp, height = 4.dp).clip(FitzShapes.pill).background(c.textMuted.copy(alpha = 0.45f)))
    }
}

// ------------------------------------------------------------------------------------------------
// Header: [History · New chat]   title / model chip   [Settings · Close]
// ------------------------------------------------------------------------------------------------

/** Two icon buttons sharing one glass pill (the corner clusters). */
@Composable
private fun Cluster(content: @Composable () -> Unit) {
    val c = Fitz.colors
    Row(
        Modifier.clip(FitzShapes.pill).background(c.glassRaised).border(1.dp, c.hairline, FitzShapes.pill).padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun ChatHeader(ctl: OverlayController) {
    val m = ctl.model
    val c = Fitz.colors
    val index by Graph.conversations.state.collectAsState()
    val meta = remember(index, m.conversationId) { m.conversationId?.let { id -> index.conversations.firstOrNull { it.id == id } } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Cluster {
            FitzIconButton(FitzIcons.History, "History", { m.bubble = null; m.drawerOpen = true }, tint = c.textPrimary)
            FitzIconButton(FitzIcons.NewChat, "New chat", { ctl.newChat() }, tint = c.textPrimary)
        }
        Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (m.renaming && meta != null) {
                var text by remember(meta.id) { mutableStateOf(meta.title) }
                val fr = remember { FocusRequester() }
                LaunchedEffect(Unit) { fr.requestFocus() }
                BasicTextField(
                    text, { text = it }, singleLine = true,
                    textStyle = FitzType.title.copy(color = c.textPrimary, textAlign = TextAlign.Center),
                    cursorBrush = Spectrum.linear(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) Graph.conversations.rename(meta.id, text.trim()); m.renaming = false }),
                    modifier = Modifier.fillMaxWidth().focusRequester(fr).clip(FitzShapes.pill).background(c.glassRaised)
                        .border(1.dp, c.accent, FitzShapes.pill).padding(horizontal = 12.dp, vertical = 6.dp)
                        .imeField(ctl, Win.CHAT, "rename", fr),
                )
            } else {
                val editing = meta?.takeIf { it.kind == io.github.rulermaster1.fitz.data.ConversationKind.APPLET_EDIT }?.appletId?.let { id ->
                    Graph.applets.state.collectAsState().value.firstOrNull { it.id == id }?.name
                }
                Text(
                    if (editing != null) "Editing $editing" else meta?.title ?: "New chat", style = FitzType.title, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.squish { if (meta != null) m.renaming = true }.padding(horizontal = 8.dp, vertical = 1.dp),
                )
            }
            Spacer(Modifier.height(3.dp))
            ModelChip(ctl, meta)
        }
        Cluster {
            FitzIconButton(FitzIcons.Settings, "Quick settings", { m.bubble = if (m.bubble == ChatBubble.QuickSettings) null else ChatBubble.QuickSettings }, tint = c.textPrimary)
            FitzIconButton(FitzIcons.Close, "Close", { ctl.dismiss() }, tint = c.textPrimary)
        }
    }
}

internal fun thinkingShort(t: ThinkingLevel) = when (t) {
    ThinkingLevel.OFF -> "Off"; ThinkingLevel.LOW -> "Low"; ThinkingLevel.MEDIUM -> "Med"; ThinkingLevel.HIGH -> "High"; ThinkingLevel.MAX -> "Max"
}

/** "claude-opus-5-5" → "Opus 5.5", "gpt-5" → "GPT 5", "openai/gpt-4o" → "GPT 4o". */
internal fun prettyModel(id: String): String {
    val base = id.substringAfterLast('/').removePrefix("claude-").removePrefix("models/")
    val parts = base.split('-', '_').filter { it.isNotBlank() && !it.matches(Regex("\\d{8}")) && it != "latest" && it != "preview" }
    val out = ArrayList<String>()
    for (p in parts) {
        val prev = out.lastOrNull()
        if (p.all { it.isDigit() } && prev != null && prev.last().isDigit() && p.length <= 2) out[out.size - 1] = "$prev.$p"
        else out += when {
            p.equals("gpt", true) -> "GPT"
            p.length <= 3 && p.any { it.isDigit() } -> p
            else -> p.replaceFirstChar { it.uppercase() }
        }
    }
    return out.take(3).joinToString(" ").ifBlank { id }
}

@Composable
private fun ModelChip(ctl: OverlayController, meta: io.github.rulermaster1.fitz.data.ConversationMeta?) {
    val m = ctl.model
    val c = Fitz.colors
    val target = remember(meta, m.settings) { runCatching { Graph.llm.mainTarget(meta) }.getOrNull() }
    val label = if (target != null) "${prettyModel(target.model)} · ${thinkingShort(target.thinking)}" else "Model"
    Row(
        Modifier.squish { m.bubble = if (m.bubble == ChatBubble.Model) null else ChatBubble.Model }
            .clip(FitzShapes.pill).background(c.accentSoft).border(1.dp, c.accent.copy(alpha = 0.28f), FitzShapes.pill)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Spectrum.Gold, Spectrum.Brass))))
        Spacer(Modifier.width(6.dp))
        Text(label, style = FitzType.monoSmall, color = c.textSecondary, maxLines = 1, modifier = Modifier.widthIn(max = 170.dp), overflow = TextOverflow.Ellipsis)
    }
}

// ------------------------------------------------------------------------------------------------
// Context row: app chip (+ rule count / hands-off lock), running chip, Unfinished banner
// ------------------------------------------------------------------------------------------------

@Composable
private fun ContextRow(ctl: OverlayController) {
    val m = ctl.model
    val c = Fitz.colors
    val pkg = m.originPackage
    val memories by Graph.memories.state.collectAsState()
    val rules by remember(pkg) { derivedStateOf { memories.count { it.kind == MemoryKind.RULE && it.scope == MemoryScope.APP && it.target == pkg && it.enabled } } }
    val s = m.engine
    val handsOff = m.settings.policyFor(pkg) == AppPolicyLevel.HANDS_OFF
    val otherRun = s.running && s.conversationId != null && s.conversationId != m.conversationId
    val index by Graph.conversations.state.collectAsState()
    val meta = remember(index, m.conversationId) { m.conversationId?.let { id -> index.conversations.firstOrNull { it.id == id } } }
    val unfinished = meta != null && !(s.running && s.conversationId == meta.id) &&
        (meta.status == ConversationStatus.NEEDS_USER || meta.status == ConversationStatus.STOPPED)

    if (pkg == null && !otherRun && !unfinished) return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            if (pkg != null) {
                Row(
                    Modifier.squish { m.bubble = ChatBubble.AppCard }.clip(FitzShapes.pill).background(c.glassRaised)
                        .border(1.dp, c.hairline, FitzShapes.pill).padding(start = 5.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(pkg, 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        buildString { append(m.originLabel ?: pkg); append(if (rules > 0) " · $rules rule${if (rules == 1) "" else "s"}" else " · no rules") },
                        style = FitzType.caption.copy(fontSize = FitzType.label.fontSize), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 200.dp),
                    )
                    if (handsOff) { Spacer(Modifier.width(4.dp)); Icon(Icons.Rounded.Lock, "Hands off", tint = c.warn, modifier = Modifier.size(14.dp)) }
                }
            }
            if (otherRun) {
                Row(
                    Modifier.squish { ctl.setConversation(s.conversationId) }.clip(FitzShapes.pill).background(c.glassRaised)
                        .drawBehind {
                            drawRoundRect(Brush.sweepGradient(Spectrum.loop), cornerRadius = CornerRadius(size.height / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BeadRow(s.tasks.map { it.status }.take(8), dot = 4.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (s.tasks.isNotEmpty()) "${s.beadText} · ${s.currentTaskNumber} of ${s.tasks.size}" else s.beadText,
                        style = FitzType.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp),
                    )
                }
            }
        }
        if (unfinished && meta != null) {
            val total = meta.lastBeads.size
            val at = (meta.resumeTaskIndex ?: meta.lastBeads.indexOfFirst { it != io.github.rulermaster1.fitz.data.StepStatus.DONE }.coerceAtLeast(0)) + 1
            Row(
                Modifier.fillMaxWidth().widthIn(max = 560.dp).clip(FitzShapes.card).background(c.warn.copy(alpha = 0.12f)).border(1.dp, c.warn.copy(alpha = 0.4f), FitzShapes.card)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (total > 0) "Stopped at task $at of $total" else (meta.resumeHint ?: "Stopped before finishing"),
                    style = FitzType.label, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                FitzChip("Resume", { Graph.engine.resumeParked(meta.id) }, selected = true, icon = FitzIcons.Play)
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// History drawer (Drawer Peel from the left, full height of the layer, scrim on the right)
// ------------------------------------------------------------------------------------------------

@Composable
private fun HistoryDrawer(ctl: OverlayController, navPad: Dp) {
    val m = ctl.model
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val peel = remember { Animatable(0f) }
    LaunchedEffect(m.drawerOpen) {
        peel.animateTo(if (m.drawerOpen) 1f else 0f, if (reduce) Motion.reduced() else if (m.drawerOpen) Motion.bounce() else Motion.snap())
    }
    if (peel.value <= 0.001f && !m.drawerOpen) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = minOf(maxWidth * 0.88f, 440.dp)
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = peel.value.coerceIn(0f, 1f) }
                .background(Color.Black.copy(alpha = 0.28f))
                .pointerInput(Unit) { detectTapGestures { m.drawerOpen = false } },
        )
        val shape = RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp)
        Box(
            Modifier.fillMaxHeight().width(w).graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0.5f)
                val p = peel.value
                translationX = -(1f - p) * size.width
                rotationY = if (reduce) 0f else (1f - p) * 6f
                cameraDistance = 12f * density
                alpha = p.coerceIn(0f, 1f)
            }
                .clip(shape).background(c.glassRaised).border(1.dp, c.hairline, shape)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(bottom = navPad),
        ) {
            ExtHistory(
                currentConversationId = m.conversationId,
                originPackage = m.originPackage,
                onOpen = { id -> ctl.setConversation(id); m.drawerOpen = false },
                onNewChat = { ctl.newChat(); m.drawerOpen = false },
                onClose = { m.drawerOpen = false },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Slip / Return Dot (§6.4): composer → Dot → travels to the Bead → stretches into it.
// ------------------------------------------------------------------------------------------------

@Composable
private fun SlipDot(m: OverlayModel, winTop: Float, bottomInset: Float) {
    val p = m.slip
    if (p <= 0.4f || p >= 0.999f) return
    val density = LocalDensity.current
    val dot = with(density) { 46.dp.toPx() }
    val startX = m.screenW - with(density) { 37.dp.toPx() }
    val startY = m.screenH - winTop - max(bottomInset, m.navBarH) - with(density) { 35.dp.toPx() }
    val end = Offset(m.slipTarget.x, m.slipTarget.y - winTop)
    val t = ((p - 0.45f) / 0.45f).coerceIn(0f, 1f)
    val e = Motion.SineInOut.transform(t)
    val lift = with(density) { 120.dp.toPx() }
    val cx = startX + (end.x - startX) * e
    val cy = startY + (end.y - startY) * e - lift * 4f * e * (1f - e) * 0.3f
    val stretch = ((p - 0.9f) / 0.1f).coerceIn(0f, 1f)
    Box(
        Modifier
            .offset { androidx.compose.ui.unit.IntOffset((cx - dot / 2).roundToInt(), (cy - dot / 2).roundToInt()) }
            .size(with(density) { dot.toDp() })
            .graphicsLayer {
                scaleX = 1f + stretch * 3.2f
                scaleY = 1f - stretch * 0.1f
                alpha = 1f - stretch * 0.6f
            }
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(Spectrum.Gold, Spectrum.Brass))),
    )
}
