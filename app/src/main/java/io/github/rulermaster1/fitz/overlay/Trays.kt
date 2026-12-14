package io.github.rulermaster1.fitz.overlay

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.agent.PromptKind
import io.github.rulermaster1.fitz.agent.RiskLevel
import io.github.rulermaster1.fitz.agent.TrayKind
import io.github.rulermaster1.fitz.agent.UserPrompt
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Memory
import io.github.rulermaster1.fitz.data.MemoryKind
import io.github.rulermaster1.fitz.data.ProposalStatus
import io.github.rulermaster1.fitz.data.RunOutcome
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.BubbleMenu
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.GlassSurface
import io.github.rulermaster1.fitz.ui.components.MenuItem
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Tray window content: Result / Your turn / Stuck, or the collapsed bar. */
@Composable
internal fun TrayWindow(ctl: OverlayController) {
    val m = ctl.model
    val kind = m.tray ?: return
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val s = m.engine
    val density = LocalDensity.current
    var touchedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val imeBusy by ctl.imeFocused.collectAsState()

    // Settle: rises with Bounce (top edge overshoots), rim flashes once; Your turn adds a ±3° double wobble.
    val settle = remember(kind) { Animatable(if (reduce) 1f else 0f) }
    val wobble = remember(kind) { Animatable(0f) }
    val flash = remember(kind) { Animatable(1f) }
    LaunchedEffect(kind) {
        launch { settle.animateTo(1f, if (reduce) Motion.reduced() else Motion.bounce()) }
        launch { flash.animateTo(0.55f, tween(600)) }
        if (kind == TrayKind.YOUR_TURN && !reduce) {
            delay(180)
            wobble.animateTo(3f, Motion.jelly()); wobble.animateTo(-3f, Motion.jelly()); wobble.animateTo(0f, Motion.jelly())
        }
    }
    // Result collapses to a Done bar after 20 s untouched; the bar fades after 2 min.
    LaunchedEffect(kind, touchedAt, m.trayCollapsed, imeBusy) {
        if (kind == TrayKind.RESULT && !m.trayCollapsed && !imeBusy) { delay(20_000); m.trayCollapsed = true }
    }
    LaunchedEffect(kind, m.trayCollapsed) {
        if (kind == TrayKind.RESULT && m.trayCollapsed && s.outcome != RunOutcome.HANDOFF) { delay(120_000); ctl.trayDismiss() }
    }
    // HANDOFF outcome: the run stopped for the user to finish (checkout, form): only a small Done bar.
    val handoff = kind == TrayKind.RESULT && s.outcome == RunOutcome.HANDOFF
    LaunchedEffect(handoff) { if (handoff) { delay(15 * 60_000L); ctl.trayDismiss() } }
    // HANDOFF: after 2 s shrink to the Done · Cancel bar so the whole screen is the user's.
    val prompt = s.prompt
    LaunchedEffect(prompt?.id) {
        if (kind == TrayKind.YOUR_TURN && prompt?.kind == PromptKind.HANDOFF) { delay(2000); m.trayCollapsed = true }
    }
    LaunchedEffect(m.trayCollapsed, handoff) { ctl.setTrayCompact(m.trayCollapsed || handoff) }

    val rim = when (kind) {
        TrayKind.RESULT -> listOf(c.good, c.good, c.good.copy(alpha = 0.5f), c.good)
        TrayKind.YOUR_TURN -> listOf(c.warn, c.warn.copy(alpha = 0.8f), c.warn.copy(alpha = 0.5f), c.warn)
        TrayKind.STUCK -> listOf(c.bad, c.bad, c.bad.copy(alpha = 0.5f), c.bad)
    }
    var drag by remember { mutableFloatStateOf(0f) }

    Box(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))).padding(start = 8.dp, end = 8.dp, bottom = 8.dp, top = 16.dp)
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); touchedAt = System.currentTimeMillis() } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (handoff) { HandoffBar(ctl); return@Box }
        if (m.trayCollapsed) { CollapsedBar(ctl, kind, prompt); return@Box }
        val checkpoint = kind == TrayKind.YOUR_TURN && prompt?.kind == PromptKind.CHECKPOINT
        val maxH = with(density) { (m.screenH * if (checkpoint) 0.6f else 0.45f).toDp() }
        Box(
            Modifier.fillMaxWidth()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    translationY = (1f - settle.value) * 260.dp.toPx() + drag.coerceAtLeast(-60.dp.toPx())
                    rotationZ = wobble.value
                    alpha = settle.value.coerceIn(0f, 1f)
                }
                .pointerInput(kind) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            val d = drag
                            drag = 0f
                            when {
                                d < -48.dp.toPx() && kind != TrayKind.YOUR_TURN -> ctl.returnToChat()
                                d > 80.dp.toPx() -> if (kind == TrayKind.YOUR_TURN) m.trayCollapsed = true else ctl.trayDismiss()
                            }
                        },
                        onDragCancel = { drag = 0f },
                    ) { ch, dy -> ch.consume(); drag += dy }
                },
        ) {
            GlassSurface(Modifier.fillMaxWidth().animateContentSize(Motion.snap()), shape = FitzShapes.sheet, raised = true, alive = true, rimColors = rim.map { it.copy(alpha = it.alpha * flash.value.coerceAtLeast(0.55f)) }) {
                Column(Modifier.heightIn(max = maxH).padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 16.dp)) {
                    Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(36.dp, 5.dp).clip(FitzShapes.pill).background(c.textMuted.copy(alpha = 0.45f)))
                    }
                    when (kind) {
                        TrayKind.RESULT -> ResultTray(ctl)
                        TrayKind.YOUR_TURN -> when {
                            prompt?.kind == PromptKind.CHECKPOINT -> CheckpointCard(ctl, prompt, inChat = false, scrollMax = maxH - 150.dp)
                            prompt != null -> YourTurnCard(ctl, prompt, inChat = false)
                            else -> Text("Your turn", style = FitzType.title, color = c.textPrimary)
                        }
                        TrayKind.STUCK -> StuckTray(ctl)
                    }
                }
            }
        }
    }
}

@Composable
private fun CollapsedBar(ctl: OverlayController, kind: TrayKind, prompt: UserPrompt?) {
    val m = ctl.model
    val c = Fitz.colors
    val onPill = Color(0xFFF4F4F7)
    val dot = when (kind) { TrayKind.RESULT -> c.good; TrayKind.YOUR_TURN -> c.warn; TrayKind.STUCK -> c.bad }
    Row(
        Modifier.rotatingRim(m, listOf(dot, dot.copy(alpha = 0.4f), dot), corner = 24.dp, glow = false)
            .clip(FitzShapes.pill).background(c.pillSurface).heightIn(min = 48.dp)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(10.dp))
        if (kind == TrayKind.YOUR_TURN && prompt?.kind == PromptKind.HANDOFF) {
            Icon(FitzIcons.EyeOff, null, tint = Color(0xFFB5B7C4), modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Not watching", style = FitzType.label, color = Color(0xFFB5B7C4))
            Spacer(Modifier.width(10.dp))
            Text("Done", style = FitzType.button, color = c.good, modifier = Modifier.clip(FitzShapes.pill).squish { Graph.engine.answer(prompt.id, "done") }.padding(horizontal = 12.dp, vertical = 8.dp))
            Text("Cancel", style = FitzType.button, color = Color(0xFFB5B7C4), modifier = Modifier.clip(FitzShapes.pill).squish { Graph.engine.answer(prompt.id, null) }.padding(horizontal = 12.dp, vertical = 8.dp))
        } else {
            if (prompt?.kind == PromptKind.CHECKPOINT && prompt.appPackage != null) { AppIcon(prompt.appPackage, 20.dp); Spacer(Modifier.width(8.dp)) }
            val title = when (kind) {
                TrayKind.RESULT -> "Done · " + resultTitle(m.engine.result.orEmpty()).ifBlank { "Result" }
                TrayKind.YOUR_TURN -> if (prompt?.kind == PromptKind.CHECKPOINT) prompt.message else "Your turn"
                TrayKind.STUCK -> "Stuck"
            }
            Text(title, style = FitzType.label, color = onPill, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp).squish { m.trayCollapsed = false }.padding(end = 8.dp))
            Box(Modifier.size(34.dp).clip(CircleShape).squish { if (kind == TrayKind.YOUR_TURN) m.trayCollapsed = false else ctl.trayDismiss() }, contentAlignment = Alignment.Center) {
                Icon(if (kind == TrayKind.YOUR_TURN) FitzIcons.Add else FitzIcons.Close, null, tint = Color(0xFFB5B7C4), modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** HANDOFF outcome: "Your turn — review and pay" over the live screen; Done dismisses, the chat icon opens the answer. */
@Composable
private fun HandoffBar(ctl: OverlayController) {
    val m = ctl.model
    val c = Fitz.colors
    val s = m.engine
    val onPill = Color(0xFFF4F4F7)
    val text = resultTitle(s.result.orEmpty()).replace(Regex("^(your turn)\\s*[—–:-]+\\s*", RegexOption.IGNORE_CASE), "").ifBlank { "Finish here" }
    Row(
        Modifier.rotatingRim(m, listOf(c.warn, c.warn.copy(alpha = 0.8f), c.warn.copy(alpha = 0.4f), c.warn), corner = 24.dp)
            .clip(FitzShapes.pill).background(c.pillSurface).heightIn(min = 52.dp).widthIn(max = 420.dp)
            .padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (s.focusPackage != null) AppIcon(s.focusPackage, 28.dp) else Box(Modifier.padding(start = 6.dp).size(8.dp).clip(CircleShape).background(c.warn))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f, fill = false).squish { ctl.returnToChat() }) {
            Text("Your turn", style = FitzType.caption, color = c.warn)
            Text(text, style = FitzType.label, color = onPill, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Text("Done", style = FitzType.button, color = c.good, modifier = Modifier.clip(FitzShapes.pill).squish { ctl.trayDismiss() }.padding(horizontal = 12.dp, vertical = 8.dp))
        Box(Modifier.size(34.dp).clip(CircleShape).squish { ctl.returnToChat() }, contentAlignment = Alignment.Center) {
            Icon(androidx.compose.material.icons.Icons.Rounded.ChatBubbleOutline, "Open chat", tint = Color(0xFFB5B7C4), modifier = Modifier.size(16.dp))
        }
    }
}

internal fun resultTitle(result: String): String =
    result.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.trimStart('#', ' ', '*', '-', '>')?.replace("**", "")?.take(120).orEmpty()

private fun resultBody(result: String): String {
    val lines = result.lines()
    val first = lines.indexOfFirst { it.isNotBlank() }
    return if (first < 0) "" else lines.drop(first + 1).joinToString("\n").trim()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.ResultTray(ctl: OverlayController) {
    val m = ctl.model
    val c = Fitz.colors
    val s = m.engine
    val scope = rememberCoroutineScope()
    val result = s.result.orEmpty()
    val conv = s.conversationId
    Row(verticalAlignment = Alignment.Top) {
        Text(resultTitle(result).ifBlank { "Done" }, style = FitzType.headline, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        FitzButton("Keep", { m.trayKeepMenu = !m.trayKeepMenu }, style = ButtonStyle.SOFT, icon = Icons.Rounded.Bookmark)
    }
    val menu = buildList {
        add(MenuItem("Remember", FitzIcons.Memory) {
            Graph.memories.add(Memory(text = plainText(result).take(280), kind = MemoryKind.FACT, sourceConversationId = conv))
        })
        if (conv != null) add(MenuItem("Save as Action", FitzIcons.Actions) {
            scope.launch {
                val draft = runCatching { Graph.engine.draftActionFrom(conv) }.getOrNull()
                ctl.openTrayEditor(ChatBubble.Editor(null, draft))
            }
        })
        if (s.resultAppletIds.isNotEmpty()) add(MenuItem("Keep applet", FitzIcons.Applets) { s.resultAppletIds.forEach { runCatching { extKeepApplet(it) } } })
        add(MenuItem("Share", Icons.Rounded.Share) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, result)
            runCatching { ctl.context.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        })
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopEnd) {
        BubbleMenu(m.trayKeepMenu, menu, onDismiss = { m.trayKeepMenu = false })
    }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val body = resultBody(result)
        if (body.isNotBlank()) Markdown(body, Modifier.fillMaxWidth())
        s.resultAppletIds.forEach { id ->
            BloomIn(id) { ExtAppletCard(appletId = id, modifier = Modifier.fillMaxWidth(), onOpen = { m.fullApplet = id; ctl.returnToChat() }) }
        }
    }
    val proposal = s.proposals.firstOrNull { it.status == ProposalStatus.PENDING }
    if (proposal != null && conv != null && s.messageId != null) {
        Spacer(Modifier.height(10.dp))
        BloomIn(proposal.id) { ProposalChip(ctl, conv, s.messageId!!, proposal) { ed -> ctl.openTrayEditor(ed) } }
    }
    if (s.quickReplies.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        QuickReplies(s.quickReplies) { r -> ctl.send(r) ; ctl.returnToChat() }
    }
    Spacer(Modifier.height(10.dp))
    ReplyField(ctl)
    s.receipt?.let { Spacer(Modifier.height(8.dp)); ReceiptLine(it) }
}

@Composable
private fun ReplyField(ctl: OverlayController) {
    val c = Fitz.colors
    val m = ctl.model
    var text by remember { mutableStateOf("") }
    val fr = remember { FocusRequester() }
    fun submit() {
        val t = text.trim(); if (t.isEmpty()) return
        m.conversationId = m.engine.conversationId ?: m.conversationId
        ctl.send(t); text = ""
        ctl.returnToChat()
    }
    Row(
        Modifier.fillMaxWidth().clip(FitzShapes.pill).background(c.surfaceRaised.copy(alpha = 0.6f)).border(1.dp, c.hairline, FitzShapes.pill)
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text("Reply", style = FitzType.body, color = c.textMuted)
            BasicTextField(
                text, { text = it }, singleLine = true, textStyle = FitzType.body.copy(color = c.textPrimary), cursorBrush = Spectrum.linear(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(fr).imeField(ctl, Win.TRAY, "reply", fr),
            )
        }
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(if (text.isNotBlank()) Brush.sweepGradient(Spectrum.loop) else Brush.linearGradient(listOf(c.hairline, c.hairline))).squish { submit() },
            contentAlignment = Alignment.Center,
        ) { Icon(FitzIcons.Send, "Send", tint = if (text.isNotBlank()) Spectrum.Navy else c.textMuted, modifier = Modifier.size(16.dp)) }
    }
}

@Composable
private fun StuckTray(ctl: OverlayController) {
    val c = Fitz.colors
    val s = ctl.model.engine
    Text("Stuck", style = FitzType.headline, color = c.textPrimary)
    Spacer(Modifier.height(6.dp))
    Text(s.error ?: "Couldn't finish this one.", style = FitzType.body, color = c.textSecondary)
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FitzButton("Try again", {
            val conv = s.conversationId
            ctl.trayDismiss()
            if (conv != null) Graph.engine.resumeParked(conv)
        }, icon = FitzIcons.Play)
        FitzButton("Take over", { Graph.engine.stop(); ctl.trayDismiss() }, style = ButtonStyle.GHOST)
        FitzButton("Details", { ctl.returnToChat() }, style = ButtonStyle.GHOST)
    }
}

// ------------------------------------------------------------------------------------------------
// Your turn (CONFIRM / INPUT / HANDOFF) — shared by the tray and the chat transcript
// ------------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun YourTurnCard(ctl: OverlayController, prompt: UserPrompt, inChat: Boolean) {
    if (prompt.kind == PromptKind.CHECKPOINT) { CheckpointCard(ctl, prompt, inChat); return }
    val c = Fitz.colors
    val win = if (inChat) Win.CHAT else Win.TRAY
    fun answer(r: String?) = Graph.engine.answer(prompt.id, r)
    Column(
        if (inChat) Modifier.fillMaxWidth().clip(FitzShapes.card).background(c.glassRaised).border(1.5.dp, c.warn.copy(alpha = 0.7f), FitzShapes.card).padding(14.dp)
        else Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (prompt.appPackage != null && prompt.kind == PromptKind.CONFIRM) AppIcon(prompt.appPackage, 22.dp)
            else Canvas(Modifier.size(10.dp)) { drawCircle(c.warn) }
            Spacer(Modifier.width(10.dp))
            Text(prompt.message, style = FitzType.title, color = c.textPrimary)
        }
        Spacer(Modifier.height(12.dp))
        when (prompt.kind) {
            PromptKind.CONFIRM -> {
                var editing by remember(prompt.id) { mutableStateOf(false) }
                var edit by remember(prompt.id) { mutableStateOf(prompt.preview.orEmpty()) }
                var always by remember(prompt.id) { mutableStateOf(false) }
                val fr = remember { FocusRequester() }
                if (prompt.preview != null) {
                    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min).clip(RoundedCornerShape(14.dp)).background(c.surfaceRaised)) {
                        Box(Modifier.width(3.dp).fillMaxHeight().background(c.warn))
                        if (editing) BasicTextField(
                            edit, { edit = it }, textStyle = FitzType.body.copy(color = c.textPrimary), cursorBrush = Spectrum.linear(),
                            modifier = Modifier.weight(1f).padding(12.dp).focusRequester(fr).imeField(ctl, win, "edit", fr),
                        ) else Text("“${prompt.preview}”", style = FitzType.body, color = c.textPrimary, modifier = Modifier.weight(1f).padding(12.dp))
                    }
                    if (editing) LaunchedEffect(Unit) { delay(60); runCatching { fr.requestFocus() } }
                    Spacer(Modifier.height(10.dp))
                }
                if (prompt.rememberLabel != null && prompt.risk != RiskLevel.PAYMENT) {
                    Row(Modifier.squish { always = !always }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(20.dp).clip(RoundedCornerShape(6.dp)).background(if (always) c.accent else Color.Transparent).border(1.5.dp, if (always) c.accent else c.textMuted, RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center,
                        ) { if (always) Icon(Icons.Rounded.Check, null, tint = c.onAccent, modifier = Modifier.size(14.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Text(prompt.rememberLabel, style = FitzType.label, color = c.textSecondary)
                    }
                    Spacer(Modifier.height(6.dp))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (editing) FitzButton("Send edited", { answer("edit:$edit") }, icon = FitzIcons.Send)
                    else FitzButton(prompt.confirmLabel, { answer(if (always) "always" else "yes") })
                    if (prompt.editable && !editing) FitzButton("Edit", { editing = true }, style = ButtonStyle.GHOST, icon = FitzIcons.Edit)
                    FitzButton(prompt.declineLabel, { answer("no") }, style = ButtonStyle.GHOST)
                }
            }
            PromptKind.INPUT -> {
                var text by remember(prompt.id) { mutableStateOf("") }
                val fr = remember { FocusRequester() }
                if (prompt.options.isNotEmpty()) {
                    // Big one-tap option cards (a tap answers immediately).
                    var picked by remember(prompt.id) { mutableStateOf<String?>(null) }
                    val scope = rememberCoroutineScope()
                    OptionCards(prompt.options.map { io.github.rulermaster1.fitz.data.AskOption(it) }, setOfNotNull(picked), busy = picked != null) { o ->
                        picked = o.label
                        ctl.haptics.tick()
                        scope.launch { delay(240); answer(o.label) }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Row(
                    Modifier.fillMaxWidth().clip(FitzShapes.pill).background(c.surfaceRaised.copy(alpha = 0.6f)).border(1.dp, c.hairline, FitzShapes.pill)
                        .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        if (text.isEmpty()) Text(if (prompt.secret) "Type it here (hidden)" else "Type your answer", style = FitzType.body, color = c.textMuted)
                        BasicTextField(
                            text, { text = it }, singleLine = true, textStyle = FitzType.body.copy(color = c.textPrimary), cursorBrush = Spectrum.linear(),
                            visualTransformation = if (prompt.secret) PasswordVisualTransformation() else VisualTransformation.None,
                            keyboardOptions = KeyboardOptions(keyboardType = if (prompt.secret) KeyboardType.Password else KeyboardType.Text, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) answer(text) }),
                            modifier = Modifier.fillMaxWidth().focusRequester(fr).imeField(ctl, win, "input", fr),
                        )
                    }
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(if (text.isNotBlank()) Brush.sweepGradient(Spectrum.loop) else Brush.linearGradient(listOf(c.hairline, c.hairline)))
                            .squish { if (text.isNotBlank()) answer(text) },
                        contentAlignment = Alignment.Center,
                    ) { Icon(FitzIcons.Send, "Submit", tint = if (text.isNotBlank()) Spectrum.Navy else c.textMuted, modifier = Modifier.size(16.dp)) }
                }
                Spacer(Modifier.height(8.dp))
                FitzButton(prompt.declineLabel, { answer(null) }, style = ButtonStyle.GHOST)
            }
            PromptKind.CHECKPOINT -> Unit // rendered by CheckpointCard
            PromptKind.HANDOFF -> {
                if (prompt.preview != null) Text(prompt.preview, style = FitzType.body, color = c.textSecondary, modifier = Modifier.padding(bottom = 10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
                    Icon(FitzIcons.EyeOff, null, tint = c.textMuted, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Not watching while it's your turn", style = FitzType.label, color = c.textMuted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FitzButton("Done", { answer("done") }, icon = Icons.Rounded.Check)
                    FitzButton("Cancel", { answer(null) }, style = ButtonStyle.GHOST)
                }
            }
        }
    }
}


@Suppress("unused")
@Composable
private fun Unused(v: Boolean) { AnimatedVisibility(v) { } }
