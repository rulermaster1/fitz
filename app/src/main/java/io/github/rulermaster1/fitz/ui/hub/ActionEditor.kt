@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.rulermaster1.fitz.ui.hub

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.agent.AgentPhase
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.background.RoutineScheduler
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.ConversationMeta
import io.github.rulermaster1.fitz.data.InstructionVersion
import io.github.rulermaster1.fitz.data.Leash
import io.github.rulermaster1.fitz.data.Memory
import io.github.rulermaster1.fitz.data.MemoryKind
import io.github.rulermaster1.fitz.data.MemoryScope
import io.github.rulermaster1.fitz.data.NotifyMode
import io.github.rulermaster1.fitz.data.Role
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.data.RoutineInput
import io.github.rulermaster1.fitz.data.RunMode
import io.github.rulermaster1.fitz.data.Schedule
import io.github.rulermaster1.fitz.data.ScheduleType
import io.github.rulermaster1.fitz.data.SecretStore
import io.github.rulermaster1.fitz.data.StepStatus
import io.github.rulermaster1.fitz.data.now
import io.github.rulermaster1.fitz.llm.ProviderId
import io.github.rulermaster1.fitz.llm.ThinkingLevel
import io.github.rulermaster1.fitz.ui.components.FitzSpinner
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.FitzIconButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.FitzTextField
import io.github.rulermaster1.fitz.ui.components.BeadRow
import io.github.rulermaster1.fitz.ui.components.BeadSlider
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.GummySwitch
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzFonts
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

private val TokenRegex = Regex("\\{([A-Za-z0-9_]+)\\}")
private val Emojis = listOf("⚡", "☀️", "📬", "📈", "🗞️", "🛒", "✈️", "🏃", "🍳", "💡", "📅", "🧾", "💬", "🎧", "📚", "🧠", "🔔", "🌦️", "🏠", "🚗", "💸", "🩺", "🎯", "🧹", "📦", "🔍", "🗂️", "✉️", "📝", "🌙")

/**
 * Action editor (F7). Full-height Instructions editor with `{input}` chips and a bottom bar (Test run,
 * Improve with AI, Versions), plus Setup (inputs, schedule, constraints, mode, notify, applets, rules, model,
 * apps) and Runs. Works in the Hub and inside an overlay bubble: no Activity-only APIs.
 */
@Composable
fun ActionEditor(routineId: String?, draft: Routine? = null, onClose: () -> Unit) {
    val c = Fitz.colors
    val overlay = LocalInOverlay.current
    val original = remember(routineId, draft) {
        draft ?: routineId?.let { Graph.routines.get(it) } ?: Routine(name = "", instructions = "")
    }
    var r by remember(original) { mutableStateOf(original) }
    var instr by remember(original) { mutableStateOf(TextFieldValue(original.instructions)) }
    var saved by remember(original) { mutableStateOf(if (Graph.routines.get(original.id) != null) original.copy() else null) }
    var savedByAi by remember(original) { mutableStateOf(original.createdByAi) }
    var currentByAi by remember(original) { mutableStateOf(false) }
    var page by remember { mutableStateOf(0) }
    var testConv by remember { mutableStateOf<String?>(null) }

    fun build(): Routine {
        var out = r.copy(instructions = instr.text, name = r.name.ifBlank { "Untitled Action" })
        val prev = saved
        if (prev != null && prev.instructions.isNotBlank() && prev.instructions != instr.text) {
            out = out.copy(versions = (out.versions + InstructionVersion(prev.instructions, byAi = savedByAi)).takeLast(20))
        }
        return out
    }
    val dirty = saved == null || saved != r.copy(instructions = instr.text)

    fun save(): Routine {
        val out = build()
        Graph.routines.upsert(out)
        r = out; saved = out; savedByAi = currentByAi
        // A draft distilled from a conversation: remember that the chat was saved as this Action.
        out.sourceConversationId?.let { cid -> Graph.conversations.updateMeta(cid) { it.copy(savedRoutineId = out.id) } }
        return out
    }

    BubbleHost(Modifier.fillMaxSize().background(if (overlay) c.glassRaised else c.ink).imePadding()) {
        val bubbles = LocalBubbles.current
        SafeBackHandler(enabled = !bubbles.isShowing) {
            if (dirty) bubbles.confirm("Discard changes?", "Your edits to this Action won't be saved.", "Discard", danger = true) { onClose() } else onClose()
        }
        Column(Modifier.fillMaxSize()) {
            // Top bar
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                FitzIconButton(FitzIcons.Close, "Close", size = 44.dp, onClick = {
                    if (dirty) bubbles.confirm("Discard changes?", "Your edits to this Action won't be saved.", "Discard", danger = true) { onClose() } else onClose()
                })
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(c.surfaceRaised).pressable("Choose emoji") {
                        bubbles.show { close -> EmojiPicker(r.emoji) { r = r.copy(emoji = it); close() } }
                    },
                    contentAlignment = Alignment.Center,
                ) { Text(r.emoji, style = FitzType.title) }
                HSpace(10.dp)
                BasicTextField(
                    r.name, { r = r.copy(name = it) }, singleLine = true,
                    textStyle = FitzType.headline.copy(color = c.textPrimary),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Action name" },
                    decorationBox = { inner -> Box { if (r.name.isEmpty()) Text("Name this Action", style = FitzType.headline, color = c.textMuted); inner() } },
                )
                FitzButton("Save", onClick = { save(); bubbles.snackbar("Saved") }, enabled = dirty && instr.text.isNotBlank())
            }
            Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                HubSegmented(listOf("Instructions", "Setup", "Runs"), page, { page = it })
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (page) {
                    0 -> InstructionsPage(
                        r, instr, { instr = it },
                        onTest = {
                            if (instr.text.isBlank()) { bubbles.snackbar("Write some instructions first"); return@InstructionsPage }
                            val out = save()
                            testConv = Graph.engine.runRoutine(out.id, RunSource.ROUTINE, out.inputs.associate { it.key to it.default })
                        },
                        onImproved = { text -> instr = TextFieldValue(text, TextRange(text.length)); currentByAi = true },
                        onRestore = { text -> instr = TextFieldValue(text, TextRange(text.length)); bubbles.snackbar("Restored. Save to keep it") },
                        onAddInput = { page = 1 },
                    )
                    1 -> SetupPage(r, { r = it }, onDelete = {
                        bubbles.confirm("Delete ${r.name.ifBlank { "this Action" }}?", "Its schedule stops. Past runs stay in History.", "Delete", danger = true) {
                            Graph.routines.remove(r.id); onClose()
                        }
                    })
                    else -> RunsPage(r)
                }
                val tc = testConv
                androidx.compose.animation.AnimatedVisibility(tc != null, enter = io.github.rulermaster1.fitz.ui.motion.Motion.settleIn, exit = io.github.rulermaster1.fitz.ui.motion.Motion.settleOut, modifier = Modifier.align(Alignment.BottomCenter)) {
                    if (tc != null) TestRunTray(tc, onClose = { testConv = null })
                }
            }
        }
    }
}

@Composable
private fun EmojiPicker(current: String, onPick: (String) -> Unit) {
    var custom by remember { mutableStateOf("") }
    BubbleCard("Emoji") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Emojis.forEach { e ->
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(if (e == current) Fitz.colors.accentSoft else Color.Transparent).pressable(e) { onPick(e) },
                    contentAlignment = Alignment.Center,
                ) { Text(e, style = FitzType.title) }
            }
        }
        Gap()
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitzTextField(custom, { custom = it.take(8) }, Modifier.weight(1f), placeholder = "Or type one")
            HSpace(8.dp)
            FitzButton("Use", onClick = { if (custom.isNotBlank()) onPick(custom.trim()) }, enabled = custom.isNotBlank())
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Instructions page
// ---------------------------------------------------------------------------------------------

private class TokenTransformation(val known: Set<String>, val accent: Color, val warn: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val s = text.text
        val out = buildAnnotatedString {
            append(s)
            TokenRegex.findAll(s).forEach { m ->
                val ok = m.groupValues[1] in known
                addStyle(SpanStyle(color = if (ok) accent else warn, fontFamily = FitzFonts.Mono, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
            }
        }
        return TransformedText(out, OffsetMapping.Identity)
    }
}

@Composable
private fun InstructionsPage(
    r: Routine,
    value: TextFieldValue,
    onChange: (TextFieldValue) -> Unit,
    onTest: () -> Unit,
    onImproved: (String) -> Unit,
    onRestore: (String) -> Unit,
    onAddInput: () -> Unit,
) {
    val c = Fitz.colors
    val bubbles = LocalBubbles.current
    val scope = rememberCoroutineScope()
    var improving by remember { mutableStateOf(false) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val known = remember(r.inputs) { r.inputs.map { it.key }.toSet() }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
            BasicTextField(
                value, onChange,
                textStyle = FitzType.body.copy(color = c.textPrimary),
                cursorBrush = Spectrum.linear(),
                visualTransformation = remember(known, c.accent) { TokenTransformation(known, c.accent, c.warn) },
                onTextLayout = { layout = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 320.dp).semantics { contentDescription = "Instructions" },
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth().drawBehind {
                        val l = layout ?: return@drawBehind
                        val txt = value.text
                        TokenRegex.findAll(txt).forEach { m ->
                            if (m.range.last >= l.layoutInput.text.length) return@forEach
                            val b = l.getPathForRange(m.range.first, m.range.last + 1).getBounds()
                            val ok = m.groupValues[1] in known
                            val pad = 3.dp.toPx()
                            drawRoundRect(
                                (if (ok) c.accent else c.warn).copy(alpha = 0.16f),
                                topLeft = Offset(b.left - pad, b.top + 1.dp.toPx()),
                                size = Size(b.width + pad * 2, b.height - 2.dp.toPx()),
                                cornerRadius = CornerRadius(b.height / 2),
                            )
                        }
                    }) {
                        if (value.text.isEmpty()) Text(
                            "Describe what Fitz should do, step by step. Use {name} for inputs — for example: Check the weather in {city} and tell me if I need an umbrella.",
                            style = FitzType.body, color = c.textMuted,
                        )
                        inner()
                    }
                },
            )
        }
        // Input tokens
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            r.inputs.forEach { inp ->
                FitzChip("{${inp.key}}", onClick = {
                    val token = "{${inp.key}}"
                    val sel = value.selection
                    val t = value.text.replaceRange(sel.min, sel.max, token)
                    onChange(TextFieldValue(t, TextRange(sel.min + token.length)))
                })
            }
            FitzChip(if (r.inputs.isEmpty()) "Add an input" else "Inputs", icon = FitzIcons.Add, onClick = onAddInput)
        }
        // Bottom bar
        Row(
            Modifier.fillMaxWidth().background(if (LocalInOverlay.current) Color.Transparent else c.surface).padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            FitzButton("Test run", onClick = onTest, icon = FitzIcons.Play, style = ButtonStyle.SOLID)
            FitzButton(if (improving) "Improving" else "Improve", loading = improving, icon = FitzIcons.Sparkle, style = ButtonStyle.SOFT, enabled = value.text.isNotBlank(), onClick = {
                improving = true
                scope.launch {
                    val res = runCatching { Graph.engine.improveInstructions(value.text) }
                    improving = false
                    res.onSuccess { better ->
                        if (better.isBlank() || better.trim() == value.text.trim()) bubbles.snackbar("Already reads well")
                        else bubbles.show { close -> DiffBubble(value.text, better, onAccept = { onImproved(better); close() }, onDiscard = close) }
                    }.onFailure { bubbles.snackbar("Couldn't improve: ${it.message ?: "error"}") }
                }
            })
            Spacer(Modifier.weight(1f))
            FitzButton("Versions", style = ButtonStyle.GHOST, enabled = r.versions.isNotEmpty(), onClick = {
                bubbles.show { close -> VersionsBubble(r.versions, onRestore = { onRestore(it); close() }) }
            })
        }
    }
}


@Composable
private fun VersionsBubble(versions: List<InstructionVersion>, onRestore: (String) -> Unit) {
    val c = Fitz.colors
    BubbleCard("Versions") {
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
            versions.reversed().forEachIndexed { i, v ->
                if (i > 0) RowDivider()
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(Fmt.ago(v.at), style = FitzType.mono, color = c.textSecondary, modifier = Modifier.weight(1f))
                        if (v.byAi) TagChip("AI", color = c.accent)
                        HSpace(8.dp)
                        FitzButton("Restore", onClick = { onRestore(v.instructions) }, style = ButtonStyle.SOFT)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(v.instructions, style = FitzType.label, color = c.textPrimary, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Word-level diff: removed struck through in bad, added highlighted in good. */
@Composable
private fun DiffBubble(old: String, new: String, onAccept: () -> Unit, onDiscard: () -> Unit) {
    val c = Fitz.colors
    val diff by produceState<AnnotatedString?>(null, old, new) {
        value = withContext(Dispatchers.Default) { buildDiff(old, new, c.good, c.bad) }
    }
    BubbleCard("Improved instructions") {
        Box(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 460.dp)) {
            val d = diff
            if (d == null) Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { FitzSpinner(36.dp) }
            else Text(d, style = FitzType.body, color = c.textPrimary, modifier = Modifier.verticalScroll(rememberScrollState()))
        }
        Gap(16.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            FitzButton("Keep mine", onClick = onDiscard, style = ButtonStyle.GHOST)
            FitzButton("Use this", onClick = onAccept)
        }
    }
}

private fun tokens(s: String): List<String> = Regex("\\s+|[^\\s]+").findAll(s).map { it.value }.toList()

internal fun buildDiff(old: String, new: String, good: Color, bad: Color): AnnotatedString {
    var a = tokens(old); var b = tokens(new)
    if (a.size.toLong() * b.size > 2_500_000L) { a = old.lines().map { it + "\n" }; b = new.lines().map { it + "\n" } }
    val n = a.size; val m = b.size
    val dp = Array(n + 1) { IntArray(m + 1) }
    for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
    val del = SpanStyle(color = bad, background = bad.copy(alpha = 0.12f), textDecoration = TextDecoration.LineThrough)
    val ins = SpanStyle(color = good, background = good.copy(alpha = 0.14f), fontWeight = FontWeight.SemiBold)
    return buildAnnotatedString {
        var i = 0; var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> { append(a[i]); i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> { withStyle(del) { append(a[i]) }; i++ }
                else -> { withStyle(ins) { append(b[j]) }; j++ }
            }
        }
        while (i < n) { withStyle(del) { append(a[i]) }; i++ }
        while (j < m) { withStyle(ins) { append(b[j]) }; j++ }
    }
}

// ---------------------------------------------------------------------------------------------
// Test run tray
// ---------------------------------------------------------------------------------------------

@Composable
private fun TestRunTray(conversationId: String, onClose: () -> Unit) {
    val c = Fitz.colors
    val st by Graph.engine.state.collectAsState()
    val conv by remember(conversationId) { Graph.conversations.observe(conversationId) ?: kotlinx.coroutines.flow.MutableStateFlow(null) }.collectAsState()
    val live = st.conversationId == conversationId
    val lastAssistant = conv?.messages?.lastOrNull { it.role == Role.ASSISTANT }
    val tasks = if (live && st.tasks.isNotEmpty()) st.tasks else lastAssistant?.steps ?: emptyList()
    val running = live && st.running
    val result = when {
        live && st.result != null -> st.result
        live && st.error != null -> st.error
        !running -> lastAssistant?.text
        else -> null
    }
    val failed = (live && st.phase == AgentPhase.ERROR) || lastAssistant?.error == true
    val surface = if (LocalInOverlay.current) c.glassRaised else c.surfaceRaised
    Column(
        Modifier.fillMaxWidth().heightIn(max = 460.dp).clip(FitzShapes.sheetFlush).background(surface)
            .border(1.5.dp, if (running) androidx.compose.ui.graphics.Brush.sweepGradient(Spectrum.loop) else androidx.compose.ui.graphics.SolidColor(if (failed) c.bad else c.good), FitzShapes.sheetFlush)
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (running) "Test run" else if (failed) "Test failed" else "Test done", style = FitzType.headline, color = c.textPrimary, modifier = Modifier.weight(1f))
            if (running) {
                Text("${st.currentTaskNumber.coerceAtLeast(1)} of ${st.tasks.size.coerceAtLeast(1)}", style = FitzType.mono, color = c.textSecondary)
                HSpace(8.dp)
                FitzButton("Stop", onClick = { Graph.engine.stop() }, style = ButtonStyle.DANGER, icon = FitzIcons.Stop)
            } else FitzIconButton(FitzIcons.Close, "Close test run", onClick = onClose, size = 44.dp)
        }
        if (running) Text(st.beadText, style = FitzType.label, color = c.textSecondary)
        Gap(10.dp)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            tasks.forEach { t ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    BeadRow(listOf(t.status), dot = 8.dp)
                    HSpace(10.dp)
                    Text(t.title, style = FitzType.body, color = if (t.status == StepStatus.PENDING) c.textMuted else c.textPrimary, modifier = Modifier.weight(1f))
                    if (t.status == StepStatus.RUNNING && live && st.currentAction != null) Text(st.currentAction ?: "", style = FitzType.monoSmall, color = c.textMuted, maxLines = 1)
                }
            }
            if (running && tasks.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { FitzSpinner(24.dp); HSpace(10.dp); Text("Thinking…", style = FitzType.body, color = c.textSecondary) }
            if (result != null && !running) {
                Gap(8.dp)
                Text(result, style = FitzType.body, color = if (failed) c.bad else c.textPrimary)
                val rc = if (live) st.receipt else lastAssistant?.receipt
                if (rc != null) {
                    Gap(8.dp)
                    Text("${Fmt.duration(rc.durationMs)} · ${rc.stepCount} steps · ${rc.appsTouched.size} apps", style = FitzType.monoSmall, color = c.textMuted)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Setup page
// ---------------------------------------------------------------------------------------------

@Composable
private fun SetupPage(r: Routine, onChange: (Routine) -> Unit, onDelete: () -> Unit) {
    val c = Fitz.colors
    val bubbles = LocalBubbles.current
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        SettingsGroup("Description") {
            Box(Modifier.padding(12.dp)) {
                FitzTextField(r.description, { onChange(r.copy(description = it)) }, Modifier.fillMaxWidth(), placeholder = "One line shown in lists and to the model", singleLine = false)
            }
        }
        InputsEditor(r.inputs) { onChange(r.copy(inputs = it)) }
        ScheduleEditor(r.schedule) { onChange(r.copy(schedule = it)) }
        SettingsGroup("Constraints", footer = "Scheduled runs wait until these hold. Screen Actions also wait for you to unlock, up to the grace window.") {
            SwitchRow("Wi-Fi only", r.schedule.wifiOnly, { onChange(r.copy(schedule = r.schedule.copy(wifiOnly = it))) })
            RowDivider()
            SwitchRow("Charging only", r.schedule.chargingOnly, { onChange(r.copy(schedule = r.schedule.copy(chargingOnly = it))) })
            RowDivider()
            Column(Modifier.padding(16.dp)) {
                Text("Minimum battery", style = FitzType.bodyStrong, color = c.textPrimary)
                Gap(8.dp)
                val opts = listOf(0, 15, 30, 50)
                HubSegmented(listOf("Any", "15 %", "30 %", "50 %"), opts.indexOf(r.schedule.minBattery).coerceAtLeast(0), { onChange(r.copy(schedule = r.schedule.copy(minBattery = opts[it]))) })
                Gap(14.dp)
                Text("Grace window", style = FitzType.bodyStrong, color = c.textPrimary)
                Gap(8.dp)
                val g = listOf(15, 60, 120, 240)
                HubSegmented(listOf("15 min", "1 h", "2 h", "4 h"), g.indexOfFirst { it >= r.schedule.graceMinutes }.let { if (it < 0) 3 else it }, { onChange(r.copy(schedule = r.schedule.copy(graceMinutes = g[it]))) })
            }
        }
        SettingsGroup("Runs as") {
            Column(Modifier.padding(16.dp)) {
                HubSegmented(listOf("Background", "Uses screen", "Auto"), r.mode.ordinal, { onChange(r.copy(mode = RunMode.entries[it])) })
                Gap(8.dp)
                Text(
                    when (r.mode) {
                        RunMode.BACKGROUND -> "Tools only: web, data and code. Runs even with the screen off, on the background model."
                        RunMode.SCREEN -> "Opens apps and taps for you. Scheduled runs start with a 5-second countdown, or wait for you to unlock."
                        RunMode.AUTO -> "Fitz decides. If it needs the screen while the phone is locked, it waits for unlock."
                    },
                    style = FitzType.label, color = c.textSecondary,
                )
            }
        }
        SettingsGroup("Notify") {
            Column(Modifier.padding(16.dp)) {
                HubSegmented(listOf("Always", "When changed", "Silent"), r.notifyMode.ordinal, { onChange(r.copy(notifyMode = NotifyMode.entries[it])) })
            }
        }
        SettingsGroup("Leash") {
            Column(Modifier.padding(16.dp)) {
                val idx = when (r.leash) { null -> 0; Leash.FREE_REIN -> 1; Leash.ASK_RISKY -> 2; Leash.ASK_FIRST -> 3 }
                HubSegmented(listOf("Default", "Free rein", "Ask risky", "Ask first"), idx, { i -> onChange(r.copy(leash = if (i == 0) null else Leash.entries[i - 1])) })
            }
        }
        LinkedApplets(r, onChange)
        ActionRules(r)
        ModelOverride(r, onChange)
        SettingsGroup("Suggest in apps", footer = "Shown as a suggestion when you summon Fitz over these apps.") {
            Column(Modifier.padding(12.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    r.contextApps.forEach { pkg ->
                        FitzChip(AppCatalog.label(ctx, pkg), onClick = { onChange(r.copy(contextApps = r.contextApps - pkg)) }, trailing = { Icon(FitzIcons.Close, "Remove", tint = c.textMuted, modifier = Modifier.size(14.dp)) })
                    }
                    FitzChip("Add apps", icon = FitzIcons.Add, onClick = {
                        bubbles.show { close -> AppPicker(r.contextApps.toSet(), multi = true, onDone = { onChange(r.copy(contextApps = it.toList())) }, close = close) }
                    })
                }
            }
        }
        SettingsGroup("Placement") {
            SwitchRow("Pin to top", r.pinned, { onChange(r.copy(pinned = it)) })
            RowDivider()
            SwitchRow("Show on the Shelf", r.shelfOrder != null, { on ->
                val maxOrder = Graph.routines.all.mapNotNull { it.shelfOrder }.maxOrNull() ?: -1
                onChange(r.copy(shelfOrder = if (on) maxOrder + 1 else null))
            }, subtitle = "Tap to run from Chat's empty state")
            RowDivider()
            SwitchRow("Enabled", r.enabled, { onChange(r.copy(enabled = it)) }, subtitle = "Off pauses the schedule")
        }
        if (Graph.routines.get(r.id) != null) {
            Gap(8.dp)
            FitzButton("Delete Action", onClick = onDelete, style = ButtonStyle.DANGER, icon = FitzIcons.Delete, modifier = Modifier.fillMaxWidth())
        }
        Gap(40.dp)
    }
}

@Composable
private fun InputsEditor(inputs: List<RoutineInput>, onChange: (List<RoutineInput>) -> Unit) {
    val c = Fitz.colors
    SettingsGroup("Inputs", footer = "Use {key} in the instructions. Inputs marked Ask each run are asked when you run the Action by hand.") {
        inputs.forEachIndexed { i, inp ->
            if (i > 0) RowDivider()
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FitzTextField(inp.key, { k -> onChange(inputs.mapIndexed { j, x -> if (j == i) x.copy(key = k.filter { ch -> ch.isLetterOrDigit() || ch == '_' }) else x }) }, Modifier.weight(1f), placeholder = "key", mono = true)
                    HSpace(8.dp)
                    FitzTextField(inp.label, { l -> onChange(inputs.mapIndexed { j, x -> if (j == i) x.copy(label = l) else x }) }, Modifier.weight(1.4f), placeholder = "Label")
                    FitzIconButton(FitzIcons.Delete, "Remove input ${inp.key}", onClick = { onChange(inputs.filterIndexed { j, _ -> j != i }) }, size = 44.dp)
                }
                Gap(8.dp)
                FitzTextField(inp.default, { d -> onChange(inputs.mapIndexed { j, x -> if (j == i) x.copy(default = d) else x }) }, Modifier.fillMaxWidth(), placeholder = "Default value")
                Gap(8.dp)
                FitzTextField(inp.options.joinToString(", "), { o -> onChange(inputs.mapIndexed { j, x -> if (j == i) x.copy(options = o.split(',').map { it.trim() }.filter { it.isNotEmpty() }) else x }) }, Modifier.fillMaxWidth(), placeholder = "Options, comma separated (optional)")
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Text("Ask each run", style = FitzType.label, color = c.textSecondary, modifier = Modifier.weight(1f))
                    GummySwitch(inp.askEachRun, { v -> onChange(inputs.mapIndexed { j, x -> if (j == i) x.copy(askEachRun = v) else x }) })
                }
            }
        }
        SettingRow("Add input", icon = FitzIcons.Add, onClick = {
            var k = "input${inputs.size + 1}"
            while (inputs.any { it.key == k }) k += "_"
            onChange(inputs + RoutineInput(key = k, label = ""))
        })
    }
}

@Composable
private fun ScheduleEditor(s: Schedule, onChange: (Schedule) -> Unit) {
    val c = Fitz.colors
    SettingsGroup("Schedule") {
        Column(Modifier.padding(16.dp)) {
            HubSegmented(listOf("None", "Once", "Daily", "Weekly", "Every"), s.type.ordinal, { i ->
                val t = ScheduleType.entries[i]
                var n = s.copy(type = t, nextRunAt = null)
                if (t == ScheduleType.WEEKLY && n.daysOfWeek.isEmpty()) n = n.copy(daysOfWeek = listOf(1, 2, 3, 4, 5))
                if (t == ScheduleType.ONCE && n.atEpochMs < now()) n = n.copy(atEpochMs = atTime(0, n.hour, n.minute))
                if (t == ScheduleType.INTERVAL) n = n.copy(intervalMinutes = n.intervalMinutes.coerceAtLeast(15))
                onChange(n)
            })
            when (s.type) {
                ScheduleType.NONE -> { Gap(8.dp); Text("Runs only when you start it.", style = FitzType.label, color = c.textSecondary) }
                ScheduleType.INTERVAL -> {
                    Gap(14.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Every", style = FitzType.bodyStrong, color = c.textPrimary, modifier = Modifier.weight(1f))
                        Stepper(s.intervalMinutes.coerceAtLeast(15), { onChange(s.copy(intervalMinutes = it, nextRunAt = null)) }, 15..1440, 15, { Fmt.minutes(it) }, "interval")
                    }
                }
                else -> {
                    if (s.type == ScheduleType.WEEKLY) { Gap(14.dp); BeadDayPicker(s.daysOfWeek) { onChange(s.copy(daysOfWeek = it, nextRunAt = null)) } }
                    if (s.type == ScheduleType.ONCE) {
                        Gap(14.dp)
                        val offset = dayOffset(s.atEpochMs)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Day", style = FitzType.bodyStrong, color = c.textPrimary, modifier = Modifier.weight(1f))
                            Stepper(offset, { onChange(s.copy(atEpochMs = atTime(it, s.hour, s.minute), nextRunAt = null)) }, 0..365, 1, { when (it) { 0 -> "Today"; 1 -> "Tomorrow"; else -> "In $it d" } }, "day")
                        }
                    }
                    Gap(12.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Time", style = FitzType.bodyStrong, color = c.textPrimary, modifier = Modifier.weight(1f))
                        Stepper(s.hour, { h -> onChange(s.copy(hour = h, atEpochMs = if (s.type == ScheduleType.ONCE) atTime(dayOffset(s.atEpochMs), h, s.minute) else s.atEpochMs, nextRunAt = null)) }, 0..23, 1, { "%02d".format(it) }, "hour")
                        Text(":", style = FitzType.mono, color = c.textMuted, modifier = Modifier.padding(horizontal = 4.dp))
                        Stepper(s.minute, { m -> onChange(s.copy(minute = m, atEpochMs = if (s.type == ScheduleType.ONCE) atTime(dayOffset(s.atEpochMs), s.hour, m) else s.atEpochMs, nextRunAt = null)) }, 0..55, 5, { "%02d".format(it) }, "minute")
                    }
                }
            }
            if (s.type != ScheduleType.NONE) {
                Gap(12.dp)
                val next = RoutineScheduler.computeNext(s, now())
                Text(if (next != null) "Next run ${Fmt.whenNext(next)}" else "No upcoming run", style = FitzType.mono, color = c.textMuted)
            }
        }
    }
}

private fun dayOffset(at: Long): Int {
    if (at <= 0) return 0
    val a = Calendar.getInstance().apply { timeInMillis = at; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
    val t = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
    return ((a.timeInMillis - t.timeInMillis) / 86_400_000L).toInt().coerceAtLeast(0)
}

private fun atTime(dayOffset: Int, h: Int, m: Int): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, dayOffset); set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

/** Bead day-picker: seven dots, filled when the day is on. */
@Composable
fun BeadDayPicker(days: List<Int>, onChange: (List<Int>) -> Unit) {
    val c = Fitz.colors
    val names = listOf("M", "T", "W", "T", "F", "S", "S")
    val full = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        (1..7).forEach { d ->
            val on = d in days
            val scale = remember { androidx.compose.animation.core.Animatable(1f) }
            LaunchedEffect(on) { scale.snapTo(1.25f); scale.animateTo(1f, io.github.rulermaster1.fitz.ui.motion.Motion.jelly()) }
            Column(
                Modifier.size(44.dp, 60.dp).semantics { selected = on }.pressable(full[d - 1]) { onChange(if (on) days - d else (days + d).sorted()) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier.size(22.dp).graphicsLayer { scaleX = scale.value; scaleY = scale.value }.clip(CircleShape)
                        .background(if (on) c.accent else Color.Transparent)
                        .border(1.5.dp, if (on) c.accent else c.textMuted, CircleShape),
                )
                Gap(4.dp)
                Text(names[d - 1], style = FitzType.caption, color = if (on) c.textPrimary else c.textMuted)
            }
        }
    }
}


@Composable
private fun LinkedApplets(r: Routine, onChange: (Routine) -> Unit) {
    val c = Fitz.colors
    val applets by Graph.applets.state.collectAsState()
    val kept = applets.filter { !it.draft || it.id in r.appletIds }
    SettingsGroup("Linked applets", footer = "Each run pushes its data into linked applets. The first is primary.") {
        if (kept.isEmpty()) SettingRow("No applets yet", subtitle = "Ask Fitz to build one in a chat")
        kept.forEachIndexed { i, a ->
            if (i > 0) RowDivider()
            val on = a.id in r.appletIds
            SettingRow(a.name, subtitle = if (on && r.appletIds.firstOrNull() == a.id) "Primary" else null,
                leading = { Text(a.emoji, style = FitzType.title) },
                onClick = { onChange(r.copy(appletIds = if (on) r.appletIds - a.id else r.appletIds + a.id)) },
            ) { GummySwitch(on, { v -> onChange(r.copy(appletIds = if (!v) r.appletIds - a.id else r.appletIds + a.id)) }) }
        }
    }
}

@Composable
private fun ActionRules(r: Routine) {
    val c = Fitz.colors
    val mems by Graph.memories.state.collectAsState()
    val rules = mems.filter { it.scope == MemoryScope.ROUTINE && it.target == r.id }
    var text by remember { mutableStateOf("") }
    var hard by remember { mutableStateOf(true) }
    SettingsGroup("Rules for this action") {
        rules.forEachIndexed { i, m ->
            if (i > 0) RowDivider()
            SettingRow(m.text, subtitle = "${if (m.hard) "Hard" else "Soft"} rule · used ${m.useCount}×") {
                GummySwitch(m.enabled, { v -> Graph.memories.upsert(m.copy(enabled = v, updatedAt = now())) })
                FitzIconButton(FitzIcons.Delete, "Delete rule", onClick = { Graph.memories.remove(m.id) }, size = 44.dp)
            }
        }
        if (rules.isNotEmpty()) RowDivider()
        Column(Modifier.padding(12.dp)) {
            FitzTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = "e.g. Never include promotional emails", singleLine = false)
            Gap(8.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                HubSegmented(listOf("Hard", "Soft"), if (hard) 0 else 1, { hard = it == 0 }, Modifier.weight(1f))
                HSpace(10.dp)
                FitzButton("Add", enabled = text.isNotBlank(), onClick = {
                    Graph.memories.add(Memory(text = text.trim(), kind = MemoryKind.RULE, scope = MemoryScope.ROUTINE, target = r.id, targetLabel = r.name, hard = hard))
                    text = ""
                })
            }
        }
    }
}

@Composable
private fun ModelOverride(r: Routine, onChange: (Routine) -> Unit) {
    val c = Fitz.colors
    val settings by Graph.settings.state.collectAsState()
    val names by Graph.secrets.names.collectAsState()
    val on = r.provider != null
    SettingsGroup("Model", footer = if (!on) "Uses ${if (r.mode == RunMode.BACKGROUND) "the background model" else "your default model"}." else null) {
        SwitchRow("Use a specific model", on, { v ->
            onChange(if (v) r.copy(provider = settings.provider, model = settings.model, thinking = settings.thinking) else r.copy(provider = null, model = null, thinking = null))
        })
        if (on) {
            val p = r.provider!!
            Column(Modifier.padding(16.dp)) {
                val available = ProviderId.entries.filter { !it.needsKey || SecretStore.providerKey(it) in names }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    available.forEach { pp -> FitzChip(pp.display, selected = pp == p, onClick = { onChange(r.copy(provider = pp, model = settings.configFor(pp).model ?: pp.defaultModel)) }) }
                }
                Gap(12.dp)
                val models = settings.configFor(p).let { cfg -> (cfg.favorites + cfg.cachedModels.map { it.id }).distinct() }
                if (models.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        models.take(10).forEach { m -> FitzChip(m, selected = m == r.model, onClick = { onChange(r.copy(model = m)) }) }
                    }
                    Gap(8.dp)
                }
                FitzTextField(r.model ?: "", { onChange(r.copy(model = it.trim())) }, Modifier.fillMaxWidth(), placeholder = "Model id", mono = true)
                Gap(14.dp)
                Text("Thinking", style = FitzType.label, color = c.textMuted)
                Gap(6.dp)
                val supported = remember(p, r.model) { runCatching { Graph.llm.thinkingLevels(p, r.model ?: p.defaultModel) }.getOrDefault(ThinkingLevel.entries) }
                BeadSlider(r.thinking ?: settings.thinking, { onChange(r.copy(thinking = it)) }, supported = supported.ifEmpty { listOf(ThinkingLevel.OFF) })
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Runs page
// ---------------------------------------------------------------------------------------------

@Composable
private fun RunsPage(r: Routine) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    val host = LocalHubHost.current
    val overlay = LocalInOverlay.current
    val idx by Graph.conversations.state.collectAsState()
    val runs = remember(idx, r.id) { idx.conversations.filter { it.routineId == r.id }.sortedByDescending { it.updatedAt } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Stat("Runs", r.runCount.toString())
            Stat("Last", r.lastRunAt?.let { Fmt.ago(it) } ?: "—")
            Stat("Took", r.lastDurationMs?.let { Fmt.duration(it) } ?: "—")
        }
        Gap(16.dp)
        if (runs.isEmpty()) io.github.rulermaster1.fitz.ui.components.EmptyBow("No runs yet", Modifier.fillMaxWidth(), sub = "Test run it from Instructions")
        SettingsGroup(if (runs.isEmpty()) null else "Run history") {
            runs.take(30).forEachIndexed { i, m ->
                if (i > 0) RowDivider()
                RunRow(m) { openConversationAnywhere(ctx, m.id, overlay, bubbles, host) }
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    val c = Fitz.colors
    Column {
        Text(value, style = FitzType.mono.copy(fontSize = FitzType.title.fontSize), color = c.textPrimary)
        Text(label, style = FitzType.caption, color = c.textMuted)
    }
}

@Composable
private fun RunRow(m: ConversationMeta, onOpen: () -> Unit) {
    val c = Fitz.colors
    SettingRow(Fmt.rowTime(m.updatedAt) + " · " + m.title, subtitle = m.preview.ifBlank { null }, onClick = onOpen) {
        if (m.lastBeads.isNotEmpty()) BeadRow(m.lastBeads)
    }
}

/** Opens a conversation: in the overlay directly; from the Hub by summoning over the launcher. */
fun openConversationAnywhere(ctx: android.content.Context, id: String, inOverlay: Boolean, bubbles: BubbleState, host: HubHost) {
    if (inOverlay) Graph.overlay?.openConversation(id) else openConversationFromHub(ctx, id, bubbles, host)
}
