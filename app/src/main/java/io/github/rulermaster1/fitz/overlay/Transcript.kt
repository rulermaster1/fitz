package io.github.rulermaster1.fitz.overlay

import io.github.rulermaster1.fitz.agent.str
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.material.icons.rounded.Description
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.agent.AgentUiState
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.data.ChatMessage
import io.github.rulermaster1.fitz.data.Conversation
import io.github.rulermaster1.fitz.data.MemoryKind
import io.github.rulermaster1.fitz.data.MemoryScope
import io.github.rulermaster1.fitz.data.Proposal
import io.github.rulermaster1.fitz.data.ProposalStatus
import io.github.rulermaster1.fitz.data.ProposalType
import io.github.rulermaster1.fitz.data.Role
import io.github.rulermaster1.fitz.data.RunOutcome
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.data.RunReceipt
import io.github.rulermaster1.fitz.data.StepStatus
import io.github.rulermaster1.fitz.data.TaskStep
import io.github.rulermaster1.fitz.ui.components.FitzSpinner
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.BeadRow
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Transcript or empty state for the current conversation. */
@Composable
internal fun ChatBody(ctl: OverlayController) {
    val m = ctl.model
    val convId = m.conversationId
    val index by Graph.conversations.state.collectAsState()
    val exists = convId != null && index.conversations.any { it.id == convId }
    val flow: StateFlow<Conversation?> = remember(convId, exists) {
        @Suppress("UNCHECKED_CAST")
        (convId?.let { Graph.conversations.observe(it) } as StateFlow<Conversation?>?) ?: MutableStateFlow(null)
    }
    val conv by flow.collectAsState()
    val s = m.engine
    val live = s.conversationId != null && s.conversationId == convId
    val messages = remember(conv, s.messageId, live, s.running) {
        val list = conv?.messages.orEmpty()
        if (live && s.running && s.messageId != null && list.none { it.id == s.messageId }) list + ChatMessage(id = s.messageId!!, role = Role.ASSISTANT, text = "")
        else list
    }
    val editApplet = remember(index, convId) {
        index.conversations.firstOrNull { it.id == convId }?.takeIf { it.kind == io.github.rulermaster1.fitz.data.ConversationKind.APPLET_EDIT }?.appletId
    }
    if (messages.isEmpty() && !(live && s.running) && s.prompt == null) {
        if (editApplet != null) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 16.dp)) {
                AppletEditCard(ctl, editApplet, hasRuns = false)
            }
        } else EmptyState(ctl)
        return
    }
    Transcript(ctl, convId, messages, if (live) s else null, editApplet)
}

/** The applet an APPLET_EDIT chat edits (null for ordinary chats). */
internal fun editingApplet(m: OverlayModel): io.github.rulermaster1.fitz.data.Applet? {
    val meta = m.conversationId?.let { Graph.conversations.meta(it) } ?: return null
    if (meta.kind != io.github.rulermaster1.fitz.data.ConversationKind.APPLET_EDIT) return null
    return meta.appletId?.let { Graph.applets.get(it) }
}

private val EDIT_SUGGESTIONS = listOf("Change theme", "Add a chart range", "Make it compact", "Fix it")

/**
 * Pinned header for "Edit with AI" chats: which applet, a live preview, what talking here does, quick edit chips,
 * and after a run the version with Undo (restores the previous HTML).
 */
@Composable
internal fun AppletEditCard(ctl: OverlayController, appletId: String, hasRuns: Boolean, showPreview: Boolean = true) {
    val c = Fitz.colors
    val m = ctl.model
    val applets by Graph.applets.state.collectAsState()
    val applet = applets.firstOrNull { it.id == appletId }
    Column(
        Modifier.fillMaxWidth().clip(FitzShapes.card).background(c.glassRaised).border(1.dp, c.accent.copy(alpha = 0.35f), FitzShapes.card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(applet?.emoji ?: "▦", style = FitzType.headline)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(applet?.name ?: "Applet removed", style = FitzType.title, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Editing this applet — describe what to change", style = FitzType.label, color = c.textSecondary)
            }
        }
        if (applet != null) {
            // Re-key on updatedAt so the preview reloads to the new version after each run.
            if (showPreview) key(applet.updatedAt) {
                BloomIn(applet.updatedAt) { ChatAppletCard(ctl, appletId) }
            }
            if (hasRuns && applet.versions.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                FitzChip(
                    "Version ${applet.versions.size + 1} · Undo",
                    onClick = { runCatching { io.github.rulermaster1.fitz.applet.AppletKit.restoreVersion(appletId, applet.versions.lastIndex) } },
                    icon = Icons.Rounded.Replay,
                )
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EDIT_SUGGESTIONS.forEach { sgg -> FitzChip(sgg, onClick = { ctl.send(sgg) }) }
        }
    }
}

@Composable
private fun Transcript(ctl: OverlayController, convId: String?, messages: List<ChatMessage>, live: AgentUiState?, editApplet: String? = null) {
    val m = ctl.model
    val state = rememberLazyListState()
    val reduce = LocalReduceMotion.current
    val reversed = remember(messages) { messages.asReversed() }
    val lastAssistant = remember(messages) { messages.lastOrNull { it.role == Role.ASSISTANT }?.id }
    val scope = rememberCoroutineScope()
    // Each applet renders as a live card only on the NEWEST message that references it; earlier ones get a chip.
    val liveApplets = live?.resultAppletIds.orEmpty()
    val appletOwner = remember(messages, liveApplets, live?.messageId) {
        val owner = HashMap<String, String>()
        messages.forEach { msg ->
            val ids = msg.appletIds + (if (msg.id == live?.messageId) liveApplets else emptyList())
            ids.forEach { owner[it] = msg.id }
        }
        owner as Map<String, String>
    }
    // A background run's checkpoint (from its notification) is answerable here too.
    val bgPrompts by Graph.engine.backgroundPrompts.collectAsState()
    val livePrompt = live?.prompt ?: bgPrompts.firstOrNull { it.conversationId == convId }?.prompt
    // A new checkpoint: bring the card into view.
    LaunchedEffect(livePrompt?.id) {
        if (livePrompt == null) return@LaunchedEffect
        state.animateScrollToItem(0)
    }
    LaunchedEffect(messages.size) { if (state.firstVisibleItemIndex <= 2) state.animateScrollToItem(0) }
    LazyColumn(
        state = state,
        reverseLayout = true,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Bottom),
    ) {
        val prompt = livePrompt
        if (prompt != null) item(key = "prompt:${prompt.id}") {
            Box(Modifier.slipFall(m, 0)) { YourTurnCard(ctl, prompt, inChat = true) }
        }
        itemsIndexed(reversed, key = { _, it -> it.id }) { i, msg ->
            val isLive = live != null && live.messageId == msg.id
            Box(
                Modifier.animateItem(fadeInSpec = null, placementSpec = if (reduce) null else Motion.bounceOffset, fadeOutSpec = tween(140))
                    .slipFall(m, i + if (prompt != null) 1 else 0)
                    .rowEntrance(msg),
            ) {
                when (msg.role) {
                    Role.USER -> UserMessage(msg)
                    Role.NOTE -> NoteMessage(msg)
                    Role.ASSISTANT -> AssistantMessage(
                        ctl, convId, msg, if (isLive) live else null, msg.id == lastAssistant && live?.running != true,
                        appletOwner = appletOwner,
                        onJumpTo = { ownerId ->
                            val idx = reversed.indexOfFirst { it.id == ownerId }
                            if (idx >= 0) scope.launch { state.animateScrollToItem(idx + if (livePrompt != null) 1 else 0) }
                        },
                    )
                }
            }
        }
        // reverseLayout: the last item sits at the top — the pinned applet-edit header.
        if (editApplet != null) item(key = "appletEdit:$editApplet") {
            AppletEditCard(ctl, editApplet, hasRuns = messages.any { it.role == Role.ASSISTANT }, showPreview = editApplet !in appletOwner)
        }
    }
}

/**
 * New rows animate in instead of popping (only messages created in the last moments; scrolling old rows back in
 * doesn't replay). User bubbles lift up out of the composer (translate + Jelly, scale from the bottom-right);
 * assistant rows Bloom gently (scale 0.96 → 1, fade, slight rise).
 */
@Composable
private fun Modifier.rowEntrance(msg: ChatMessage): Modifier {
    val reduce = LocalReduceMotion.current
    val fresh = remember(msg.id) { System.currentTimeMillis() - msg.createdAt < 2500 }
    val p = remember(msg.id) { Animatable(if (fresh) 0f else 1f) }
    val f = remember(msg.id) { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(msg.id) {
        if (p.value >= 1f) return@LaunchedEffect
        if (reduce) { p.snapTo(1f); f.animateTo(1f, tween(150)); return@LaunchedEffect }
        launch { f.animateTo(1f, tween(if (msg.role == Role.USER) 120 else 260)) }
        p.animateTo(1f, if (msg.role == Role.USER) Motion.jelly() else Motion.bounce())
    }
    val user = msg.role == Role.USER
    return this.graphicsLayer {
        val v = p.value
        alpha = f.value
        if (user) {
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 1f)
            translationY = (1f - v) * 72.dp.toPx()
            val sc = 0.9f + 0.1f * v
            scaleX = sc; scaleY = sc
        } else {
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 1f)
            translationY = (1f - v) * 10.dp.toPx()
            val sc = 0.96f + 0.04f * v
            scaleX = sc; scaleY = sc
        }
    }
}

/** Live applet card + an Edit (pencil) affordance in its header that opens the Applet Studio. */
@Composable
internal fun ChatAppletCard(ctl: OverlayController, appletId: String) {
    val c = Fitz.colors
    Box(Modifier.fillMaxWidth()) {
        ExtAppletCard(appletId = appletId, modifier = Modifier.fillMaxWidth(), onOpen = { ctl.model.fullApplet = appletId })
        io.github.rulermaster1.fitz.ui.components.FitzIconButton(
            io.github.rulermaster1.fitz.ui.components.FitzIcons.Edit, "Edit applet", { ctl.openAppletStudio(appletId) },
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 42.dp), tint = c.textMuted, size = 36.dp,
        )
    }
}

/** Earlier mention of an applet that is shown live further down: "📈 Portfolio · updated below" (tap scrolls there). */
@Composable
private fun UpdatedBelowChip(appletId: String, onClick: () -> Unit) {
    val c = Fitz.colors
    val applets by Graph.applets.state.collectAsState()
    val a = applets.firstOrNull { it.id == appletId }
    Row(
        Modifier.squish(shape = FitzShapes.pill, onClick = onClick).clip(FitzShapes.pill).background(c.glassRaised)
            .border(1.dp, c.hairline, FitzShapes.pill).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${a?.emoji ?: "▦"} ${a?.name ?: "Applet"}", style = FitzType.label, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
        Text(" · updated below", style = FitzType.label, color = c.textMuted, maxLines = 1)
        Icon(Icons.Rounded.ExpandMore, null, tint = c.textMuted, modifier = Modifier.size(16.dp))
    }
}

/** Slip: messages fall with a 20 ms stagger (Snap-ish), reading the shared progress in the layer block only. */
private fun Modifier.slipFall(m: OverlayModel, i: Int): Modifier = graphicsLayer {
    val t = ((m.slip - i * 0.035f) / 0.32f).coerceIn(0f, 1f)
    translationY = t * t * 420.dp.toPx()
    alpha = 1f - t
}

/** "[Attached file: keep/… (mime, size) — …]" lines (+ an optional fenced content block) appended by the composer. */
private val FILE_LINE = Regex("""^\[Attached file: (\S+) \(([^,()]+), ([^()]+)\) — [^\n]*\]$""")

private data class FileRef(val path: String, val mime: String, val size: String)

/** Splits a user message into its display text and the attached-file references. */
private fun splitAttachments(text: String): Pair<String, List<FileRef>> {
    if (!text.contains("[Attached file: ")) return text to emptyList()
    val refs = ArrayList<FileRef>()
    val keep = ArrayList<String>()
    val lines = text.lines()
    var i = 0
    while (i < lines.size) {
        val match = FILE_LINE.find(lines[i])
        if (match == null) { keep += lines[i]; i++; continue }
        refs += FileRef(match.groupValues[1], match.groupValues[2], match.groupValues[3])
        i++
        if (i < lines.size && lines[i] == "```") {
            i++
            while (i < lines.size && lines[i] != "```") i++
            i++
            if (i < lines.size && lines[i].startsWith("(first 8 KB shown")) i++
        }
    }
    val body = keep.joinToString("\n").trim().let { if (it.matches(Regex("""\(see attached (image|file)s?\)"""))) "" else it }
    return body to refs
}

@Composable
private fun UserMessage(msg: ChatMessage) {
    val c = Fitz.colors
    val (body, files) = remember(msg.text) { splitAttachments(msg.text) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        // Screen thumbnail (or the summon snapshot) first, then the user's own photos.
        val thumbs = remember(msg.screenThumbPath, msg.imagePaths) {
            val own = msg.imagePaths.filter { !it.contains("/summon/") }
            (listOfNotNull(msg.screenThumbPath ?: msg.imagePaths.firstOrNull { it.contains("/summon/") }) + own).distinct().take(6)
        }
        if (thumbs.isNotEmpty()) Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            thumbs.forEach { path -> key(path) { MessageThumb(path) } }
        }
        files.forEach { f ->
            Row(
                Modifier.padding(bottom = 6.dp).widthIn(max = 300.dp).clip(FitzShapes.pill).background(c.glassRaised).border(1.dp, c.hairline, FitzShapes.pill)
                    .padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(androidx.compose.material.icons.Icons.Rounded.Description, null, tint = c.accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(f.path.substringAfterLast('/'), style = FitzType.label, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp))
                Text(f.size, style = FitzType.caption, color = c.textMuted, maxLines = 1)
            }
        }
        if (body.isNotEmpty()) Box(Modifier.widthIn(max = 300.dp).clip(FitzShapes.bubbleUser).background(c.userBubble).padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(body, style = FitzType.body, color = c.onUserBubble)
        }
        if (msg.nudge) Text("Nudge", style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(top = 3.dp, end = 6.dp))
    }
}

@Composable
private fun MessageThumb(path: String) {
    val c = Fitz.colors
    val img by produceState<ImageBitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap() }.getOrNull()
        }
    }
    img?.let {
        val portrait = it.height >= it.width
        Image(
            it, null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(if (portrait) 48.dp else 84.dp, if (portrait) 84.dp else 56.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, c.hairline, RoundedCornerShape(10.dp)),
        )
    }
}

@Composable
private fun NoteMessage(msg: ChatMessage) {
    Text(msg.text, style = FitzType.caption, color = Fitz.colors.textMuted, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

@Composable
private fun AssistantMessage(
    ctl: OverlayController, convId: String?, msg: ChatMessage, live: AgentUiState?, isLast: Boolean,
    appletOwner: Map<String, String> = emptyMap(), onJumpTo: (String) -> Unit = {},
) {
    val c = Fitz.colors
    val m = ctl.model
    val text = if (live != null && live.streamingText.isNotBlank()) live.streamingText else msg.text
    val thinking = if (live != null && live.thinkingText.isNotBlank()) live.thinkingText else msg.thinking
    val steps = if (live != null && live.tasks.isNotEmpty()) live.tasks else msg.steps
    // QUIET runs (call, music, alarm…) read as one compact line; tap to see the run.
    if (msg.outcome == RunOutcome.QUIET && live?.running != true && text.isNotBlank()) { QuietLine(msg, steps, live); return }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!thinking.isNullOrBlank()) ThinkingSummary(thinking, streaming = live?.running == true && text.isBlank())
        if (steps.isNotEmpty() || msg.actions.isNotEmpty()) RunStrip(steps, msg, live)
        msg.checkpoints.forEach { CheckpointRecordCard(it) }
        if (msg.outcome == RunOutcome.HANDOFF && live?.running != true) Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(c.warn))
            Spacer(Modifier.width(8.dp))
            Text("Your turn", style = FitzType.caption, color = c.warn)
        }
        when {
            text.isBlank() && live?.running == true -> Row(verticalAlignment = Alignment.CenterVertically) {
                FitzSpinner(22.dp)
                Spacer(Modifier.width(8.dp))
                Text(live.beadText, style = FitzType.label, color = c.textSecondary)
            }
            // One call site for streaming and final text: same composition, same layout, no jump at completion.
            text.isNotBlank() -> Markdown(text, Modifier.fillMaxWidth(), color = if (msg.error) c.bad else c.textPrimary, streaming = live?.running == true)
        }
        val applets = (msg.appletIds + (live?.resultAppletIds ?: emptyList())).distinct()
        applets.forEach { id ->
            val owner = appletOwner[id]
            if (owner != null && owner != msg.id) UpdatedBelowChip(id) { onJumpTo(owner) }
            else BloomIn(id) { ChatAppletCard(ctl, id) }
        }
        val proposals = (if (live != null && live.proposals.isNotEmpty()) live.proposals else msg.proposals).filter { it.status == ProposalStatus.PENDING }
        if (convId != null) proposals.take(1).forEach { p -> BloomIn(p.id) { ProposalChip(ctl, convId, msg.id, p) } }
        val learned = (msg.learnedIds + (live?.learnedIds ?: emptyList())).distinct()
        learned.forEach { LearnedChip(it) }
        val replies = if (live != null && live.quickReplies.isNotEmpty()) live.quickReplies else msg.quickReplies
        if (isLast && replies.isNotEmpty()) QuickReplies(replies) { ctl.send(it) }
    }
}

@Composable
private fun QuietLine(msg: ChatMessage, steps: List<TaskStep>, live: AgentUiState?) {
    val c = Fitz.colors
    var open by remember { mutableStateOf(false) }
    val app = remember(msg.actions) { msg.actions.lastOrNull { it.appPackage != null }?.appPackage }
    Column(Modifier.fillMaxWidth().animateContentSize(Motion.snap()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.clip(FitzShapes.pill).squish { open = !open }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusBead(StepStatus.DONE)
            Spacer(Modifier.width(8.dp))
            if (app != null) { AppIcon(app, 16.dp); Spacer(Modifier.width(6.dp)) }
            Text(resultTitle(msg.text), style = FitzType.label, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            val n = msg.receipt?.stepCount ?: msg.actions.size
            if (n > 0) Text("  $n step${if (n == 1) "" else "s"}", style = FitzType.monoSmall, color = c.textMuted)
        }
        if (open && (steps.isNotEmpty() || msg.actions.isNotEmpty())) RunStrip(steps, msg, live)
    }
}

@Composable
private fun ThinkingSummary(text: String, streaming: Boolean) {
    val c = Fitz.colors
    var open by remember { mutableStateOf(false) }
    Column(Modifier.clip(FitzShapes.card).squish { open = !open }.animateContentSize(Motion.snap())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (streaming) FitzSpinner(18.dp)
            else Box(Modifier.size(6.dp).clip(CircleShape).background(Brush.linearGradient(Spectrum.thinking)))
            Spacer(Modifier.width(8.dp))
            Text(if (streaming) "Thinking…" else "Thought it through", style = FitzType.label, color = c.textMuted)
            Icon(Icons.Rounded.ExpandMore, null, tint = c.textMuted, modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = if (open) 180f else 0f })
        }
        if (open) Text(text.takeLast(2000), style = FitzType.label, color = c.textSecondary, modifier = Modifier.padding(start = 14.dp, top = 4.dp))
    }
}

/** Collapsed run strip: app icons, bead row, step count → expands to the task list and receipt. */
@Composable
private fun RunStrip(steps: List<TaskStep>, msg: ChatMessage, live: AgentUiState?) {
    val c = Fitz.colors
    var open by remember { mutableStateOf(false) }
    val apps = remember(steps, msg.actions) { (msg.actions.mapNotNull { it.appPackage } + steps.mapNotNull { it.appPackage }).distinct().take(4) }
    val stepCount = live?.stepCount ?: msg.receipt?.stepCount ?: msg.actions.size
    val running = live?.running == true
    Column(
        Modifier.fillMaxWidth().clip(FitzShapes.card).background(c.glassRaised)
            .then(if (running) Modifier.aliveBorder() else Modifier.border(1.dp, c.hairline, FitzShapes.card))
            .animateContentSize(Motion.snap()),
    ) {
        Row(Modifier.fillMaxWidth().squish { open = !open }.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (apps.isNotEmpty()) {
                Box(Modifier.width((18 + (apps.size - 1) * 12).dp)) {
                    apps.forEachIndexed { i, p -> AppIcon(p, 18.dp, Modifier.offset(x = (i * 12).dp)) }
                }
                Spacer(Modifier.width(8.dp))
            }
            BeadRow(steps.map { it.status })
            Spacer(Modifier.weight(1f))
            Text("$stepCount step${if (stepCount == 1) "" else "s"}", style = FitzType.monoSmall, color = c.textMuted)
            Icon(Icons.Rounded.ExpandMore, null, tint = c.textMuted, modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = if (open) 180f else 0f })
        }
        if (open) RunDetails(steps, msg, live)
    }
}

/**
 * Expanded run strip: each plan task with its status bead and, under it, the tool steps it took (ActionLog:
 * summary, app icon, ok / fail, risk); steps without a task are listed on their own; then the receipt.
 */
@Composable
private fun RunDetails(steps: List<TaskStep>, msg: ChatMessage, live: AgentUiState?) {
    val c = Fitz.colors
    val actions = msg.actions
    val taskIds = remember(steps) { steps.map { it.id }.toSet() }
    val byTask = remember(actions) { actions.filter { it.taskId != null }.groupBy { it.taskId!! } }
    val loose = remember(actions, taskIds) { actions.filter { it.taskId == null || it.taskId !in taskIds } }
    var showAll by remember { mutableStateOf(false) }
    val cap = if (showAll) Int.MAX_VALUE else 24
    var shown = 0
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(1.dp)) { drawRect(c.hairline) }
        steps.forEach { t ->
            TaskRow(t, live?.currentAction.takeIf { t.status == StepStatus.RUNNING })
            byTask[t.id].orEmpty().forEach { a ->
                if (shown < cap) { ActionRow(a, Modifier.padding(start = 24.dp)); shown++ }
            }
        }
        if (loose.isNotEmpty()) {
            if (steps.isNotEmpty()) Text("Other steps", style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(top = 4.dp))
            loose.forEach { a -> if (shown < cap) { ActionRow(a); shown++ } }
        }
        if (steps.isEmpty() && actions.isEmpty()) Text("No steps recorded", style = FitzType.label, color = c.textMuted)
        if (actions.size > cap) Text(
            "Show all ${actions.size} steps", style = FitzType.label, color = c.accent,
            modifier = Modifier.clip(FitzShapes.pill).squish { showAll = true }.padding(vertical = 4.dp),
        )
        val r = msg.receipt ?: live?.receipt
        r?.let { ReceiptLine(it, expanded = false) }
    }
}

/** One tool call: ok / fail dot, app icon, the tool's own summary (mono tool name when there is none), risk tag. */
@Composable
private fun ActionRow(a: io.github.rulermaster1.fitz.data.ActionLog, modifier: Modifier = Modifier) {
    val c = Fitz.colors
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(if (a.ok) c.good else c.bad))
        Spacer(Modifier.width(8.dp))
        if (a.appPackage != null) { AppIcon(a.appPackage, 16.dp); Spacer(Modifier.width(6.dp)) }
        Text(
            a.summary.ifBlank { a.tool }, style = FitzType.label, color = if (a.ok) c.textSecondary else c.bad,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        val risk = a.risk
        if (risk != io.github.rulermaster1.fitz.agent.RiskLevel.SAFE || a.irreversible) {
            val col = if (risk == io.github.rulermaster1.fitz.agent.RiskLevel.CAUTION && !a.irreversible) c.warn else c.bad
            Spacer(Modifier.width(6.dp))
            Text(
                when { risk == io.github.rulermaster1.fitz.agent.RiskLevel.PAYMENT -> "payment"; a.irreversible || risk == io.github.rulermaster1.fitz.agent.RiskLevel.IRREVERSIBLE -> "irreversible"; else -> "caution" },
                style = FitzType.monoSmall, color = col,
                modifier = Modifier.clip(FitzShapes.pill).background(col.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}

internal fun Modifier.aliveBorder(colors: List<androidx.compose.ui.graphics.Color> = Spectrum.loop): Modifier = drawWithContent {
    drawContent()
    drawRoundRect(Brush.sweepGradient(colors), cornerRadius = CornerRadius(20.dp.toPx()), style = Stroke(1.5.dp.toPx()))
}

/** One task row with its status bead; [stepLine] (mono) under the running task. */
@Composable
internal fun TaskRow(t: TaskStep, stepLine: String?, modifier: Modifier = Modifier) {
    val c = Fitz.colors
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        StatusBead(t.status, Modifier.padding(top = 4.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                t.title, style = FitzType.body, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = when (t.status) { StepStatus.DONE, StepStatus.SKIPPED -> c.textSecondary; StepStatus.FAILED -> c.bad; else -> c.textPrimary },
                textDecoration = if (t.status == StepStatus.SKIPPED) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
            )
            val line = stepLine ?: t.detail?.takeIf { t.status == StepStatus.RUNNING || t.status == StepStatus.FAILED }
            if (!line.isNullOrBlank()) Text(line, style = FitzType.monoSmall, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (t.appPackage != null) AppIcon(t.appPackage, 18.dp, Modifier.padding(start = 8.dp, top = 2.dp))
    }
}

/** Status bead: pending ring, running pulse, done fill, failed cross, skipped dash. */
@Composable
internal fun StatusBead(status: StepStatus, modifier: Modifier = Modifier) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(status) {
        if (status == StepStatus.RUNNING && !reduce) while (true) { pulse.animateTo(1f, tween(700)); pulse.animateTo(0f, tween(700)) }
        else if (status == StepStatus.DONE && !reduce) { pulse.snapTo(1f); pulse.animateTo(0f, Motion.jelly()) }
    }
    androidx.compose.foundation.Canvas(modifier.size(14.dp)) {
        val r = size.minDimension / 2
        when (status) {
            StepStatus.PENDING -> drawCircle(c.textMuted, r - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
            StepStatus.RUNNING -> {
                drawCircle(Brush.sweepGradient(Spectrum.loop, center), r * (0.75f + 0.25f * pulse.value))
                drawCircle(Brush.sweepGradient(Spectrum.loop, center), r * (1f + 0.6f * pulse.value), alpha = 0.25f * (1f - pulse.value))
            }
            StepStatus.DONE -> {
                drawCircle(c.good, r * (1f - 0.15f * pulse.value))
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo(size.width * 0.3f, size.height * 0.52f); lineTo(size.width * 0.45f, size.height * 0.67f); lineTo(size.width * 0.72f, size.height * 0.36f)
                }
                drawPath(p, androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.7f), style = Stroke(1.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            StepStatus.FAILED -> {
                drawCircle(c.bad, r)
                val a = size.width * 0.33f; val b = size.width * 0.67f
                drawLine(androidx.compose.ui.graphics.Color.White, androidx.compose.ui.geometry.Offset(a, a), androidx.compose.ui.geometry.Offset(b, b), 1.6.dp.toPx())
                drawLine(androidx.compose.ui.graphics.Color.White, androidx.compose.ui.geometry.Offset(b, a), androidx.compose.ui.geometry.Offset(a, b), 1.6.dp.toPx())
            }
            StepStatus.SKIPPED -> drawLine(c.textMuted, androidx.compose.ui.geometry.Offset(size.width * 0.25f, r), androidx.compose.ui.geometry.Offset(size.width * 0.75f, r), 2.dp.toPx())
        }
    }
}

/** `42 s · 11 steps · 3 apps`, expandable to the full receipt. */
@Composable
internal fun ReceiptLine(r: RunReceipt, expanded: Boolean = false) {
    val c = Fitz.colors
    var open by remember { mutableStateOf(expanded) }
    Column(Modifier.squish { open = !open }.animateContentSize(Motion.snap())) {
        Text(
            "${formatDuration(r.durationMs)} · ${r.stepCount} step${if (r.stepCount == 1) "" else "s"} · ${r.appsTouched.size} app${if (r.appsTouched.size == 1) "" else "s"}",
            style = FitzType.monoSmall, color = c.textMuted,
        )
        if (open) {
            val lines = buildList {
                add("tokens  ${r.tokensIn} in · ${r.tokensOut} out")
                r.costEstimate?.let { add("cost    ≈ $" + String.format(java.util.Locale.US, "%.3f", it)) }
                if (r.ruleIds.isNotEmpty()) add("rules   ${r.ruleIds.size} applied")
                r.irreversibleActions.forEach { add("✓ $it") }
            }
            lines.forEach { Text(it, style = FitzType.monoSmall, color = c.textSecondary) }
        }
    }
}

internal fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s < 60) "$s s" else "${s / 60} min ${s % 60} s"
}

/** Bloom (§6.4): circular clip expands from centre + scale 0.9 → 1, 380 ms. */
@Composable
internal fun BloomIn(key: Any, content: @Composable () -> Unit) {
    val reduce = LocalReduceMotion.current
    val a = remember(key) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(key) { a.animateTo(1f, tween(380, easing = Motion.SineInOut)) }
    Box(
        Modifier.graphicsLayer {
            val v = a.value
            scaleX = 0.9f + 0.1f * v; scaleY = 0.9f + 0.1f * v
            alpha = v
            clip = v < 1f
            shape = androidx.compose.foundation.shape.GenericShape { size, _ ->
                val r = kotlin.math.hypot(size.width, size.height) / 2f * v
                addOval(androidx.compose.ui.geometry.Rect(androidx.compose.ui.geometry.Offset(size.width / 2, size.height / 2), r))
            }
        },
    ) { content() }
}

@Composable
internal fun ProposalChip(ctl: OverlayController, convId: String, messageId: String, p: Proposal, onOpenEditor: ((ChatBubble.Editor) -> Unit)? = null) {
    val c = Fitz.colors
    val scope = rememberCoroutineScope()
    Row(
        Modifier.fillMaxWidth().clip(FitzShapes.card).background(c.glassRaised).aliveBorder(listOf(c.accent, c.highlight, c.accent))
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(io.github.rulermaster1.fitz.ui.components.FitzIcons.Sparkle, null, tint = c.accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(p.title, style = FitzType.label, color = c.textPrimary, modifier = Modifier.weight(1f))
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(c.accent).squish {
                if (p.type == ProposalType.BUG_REPORT) {
                    Graph.engine.acceptProposal(convId, messageId, p.id)
                    io.github.rulermaster1.fitz.agent.tools.Payloads.parse(p.payloadJson).str("reportId")?.let { ctl.openReport(it) }
                } else if (p.type == ProposalType.ACTION) scope.launch {
                    val draft = runCatching { AppJson.decodeFromString(Routine.serializer(), p.payloadJson) }.getOrNull()
                        ?: runCatching { Graph.engine.draftActionFrom(convId) }.getOrNull()
                    val ed = ChatBubble.Editor(null, draft)
                    if (onOpenEditor != null) onOpenEditor(ed) else ctl.model.bubble = ed
                    Graph.engine.acceptProposal(convId, messageId, p.id)
                } else Graph.engine.acceptProposal(convId, messageId, p.id)
            },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Check, "Accept", tint = c.onAccent, modifier = Modifier.size(18.dp)) }
        Spacer(Modifier.width(4.dp))
        Box(Modifier.size(34.dp).clip(CircleShape).squish { Graph.engine.dismissProposal(convId, messageId, p.id) }, contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Close, "Dismiss", tint = c.textMuted, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun LearnedChip(memoryId: String) {
    val c = Fitz.colors
    val memories by Graph.memories.state.collectAsState()
    val mem = memories.firstOrNull { it.id == memoryId }
    AnimatedVisibility(mem != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        if (mem == null) return@AnimatedVisibility
        val label = when {
            mem.kind == MemoryKind.TRAIL -> "Learned a faster path in ${mem.targetLabel ?: "this app"}"
            mem.kind == MemoryKind.RULE && mem.scope == MemoryScope.APP -> "Rule for ${mem.targetLabel ?: "this app"}: ${mem.text}"
            mem.kind == MemoryKind.RULE -> "Rule: ${mem.text}"
            else -> "Remembered: ${mem.text}"
        }
        Row(
            Modifier.clip(FitzShapes.pill).background(c.good.copy(alpha = 0.12f)).border(1.dp, c.good.copy(alpha = 0.35f), FitzShapes.pill)
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = FitzType.label, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(6.dp))
            Text("Undo", style = FitzType.label, color = c.accent, modifier = Modifier.clip(FitzShapes.pill).squish { Graph.engine.undoLearned(memoryId) }.padding(horizontal = 10.dp, vertical = 5.dp))
        }
    }
}

@Composable
internal fun QuickReplies(replies: List<String>, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        replies.take(3).forEach { r -> FitzChip(r, { onPick(r) }) }
    }
}

@Suppress("unused")
private val unusedHeight = Modifier.height(0.dp)
