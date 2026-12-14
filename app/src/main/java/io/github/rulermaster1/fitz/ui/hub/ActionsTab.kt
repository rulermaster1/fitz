@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.rulermaster1.fitz.ui.hub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.background.RoutineScheduler
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.data.RunMode
import io.github.rulermaster1.fitz.data.ScheduleType
import io.github.rulermaster1.fitz.data.StepStatus
import io.github.rulermaster1.fitz.data.newId
import io.github.rulermaster1.fitz.data.now
import io.github.rulermaster1.fitz.ui.components.FitzSpinner
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzIconButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.FitzTextField
import io.github.rulermaster1.fitz.ui.components.BeadRow
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.EmptyBow
import io.github.rulermaster1.fitz.ui.components.GummySwitch
import io.github.rulermaster1.fitz.ui.components.HubCard
import io.github.rulermaster1.fitz.ui.components.MenuItem
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzType

@Composable
fun ActionsTab() {
    val c = Fitz.colors
    val nav = LocalHubNav.current
    val bubbles = LocalBubbles.current
    val routines by Graph.routines.state.collectAsState()
    val engine by Graph.engine.state.collectAsState()
    val sorted = remember(routines) { routines.sortedWith(compareByDescending<Routine> { it.pinned }.thenBy { it.shelfOrder ?: Int.MAX_VALUE }.thenByDescending { it.createdAt }) }
    val next = remember(routines) {
        routines.filter { it.enabled && it.schedule.type != ScheduleType.NONE }
            .mapNotNull { r -> (r.schedule.nextRunAt ?: RoutineScheduler.computeNext(r.schedule, now()))?.let { r to it } }
            .minByOrNull { it.second }
    }
    val summary = when {
        routines.isEmpty() -> "Nothing saved yet"
        next != null -> "${routines.size} saved · next: ${next.first.name} ${Fmt.whenNext(next.second)}"
        else -> "${routines.size} saved · none scheduled"
    }
    LazyColumn(Modifier.fillMaxSize().overscrollSquash(), contentPadding = tabPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "header") {
            TabHeader("Actions", summary) {
                FitzIconButton(FitzIcons.Add, "New Action", onClick = { nav.push(HubScreen.EditAction(null)) }, size = 44.dp)
                HubHeaderActions()
            }
        }
        if (sorted.isEmpty()) item(key = "empty") {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                EmptyBow("No Actions yet", sub = "Save any chat as an Action, or write one here")
                FitzButton("New Action", onClick = { nav.push(HubScreen.EditAction(null)) }, icon = FitzIcons.Add)
            }
        }
        items(sorted, key = { it.id }) { r ->
            ActionRow(
                r,
                running = engine.running && engine.routineId == r.id,
                modifier = Modifier.animateItem(),
                onOpen = { nav.push(HubScreen.EditAction(r.id)) },
                onMenu = { anchor -> bubbles.menu(anchor, actionMenu(r, nav, bubbles)) },
            )
        }
    }
}

internal fun actionMenu(r: Routine, nav: HubNav, bubbles: BubbleState): List<MenuItem> = listOf(
    MenuItem("Edit", FitzIcons.Edit) { nav.push(HubScreen.EditAction(r.id)) },
    MenuItem(if (r.pinned) "Unpin" else "Pin to top", FitzIcons.Pin) { Graph.routines.update(r.id) { it.copy(pinned = !it.pinned) } },
    MenuItem(if (r.shelfOrder != null) "Remove from Shelf" else "Add to Shelf", FitzIcons.Sparkle) {
        val maxOrder = Graph.routines.all.mapNotNull { it.shelfOrder }.maxOrNull() ?: -1
        Graph.routines.update(r.id) { it.copy(shelfOrder = if (it.shelfOrder != null) null else maxOrder + 1) }
    },
    MenuItem("Duplicate", FitzIcons.Add) {
        Graph.routines.upsert(r.copy(id = newId(), name = "${r.name} copy", createdAt = now(), runCount = 0, lastRunAt = null, lastStatus = null, lastConversationId = null, shelfOrder = null, pinned = false))
    },
    MenuItem("Delete", FitzIcons.Delete, danger = true) {
        bubbles.confirm("Delete ${r.name}?", "Its schedule stops. Past runs stay in History.", "Delete", danger = true) {
            Graph.routines.remove(r.id)
            bubbles.snackbar("Deleted ${r.name}", "Undo") { Graph.routines.upsert(r) }
        }
    },
)

/** Starts an Action now; asks for inputs marked "ask each run" first. */
fun runActionNow(r: Routine, bubbles: BubbleState, source: RunSource = RunSource.ROUTINE) {
    val ask = r.inputs.filter { it.askEachRun }
    if (ask.isEmpty()) {
        Graph.engine.runRoutine(r.id, source, r.inputs.associate { it.key to it.default })
        bubbles.snackbar("Running ${r.name}")
        return
    }
    bubbles.show { close ->
        val values = remember { mutableStateMapOf<String, String>().apply { r.inputs.forEach { put(it.key, it.default) } } }
        BubbleCard("Run ${r.name}") {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ask.forEach { inp ->
                    Text(inp.label.ifBlank { inp.key }, style = FitzType.label, color = Fitz.colors.textMuted)
                    Spacer(Modifier.height(6.dp))
                    if (inp.options.isNotEmpty()) {
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            inp.options.forEach { o -> io.github.rulermaster1.fitz.ui.components.FitzChip(o, selected = values[inp.key] == o, onClick = { values[inp.key] = o }) }
                        }
                    } else FitzTextField(values[inp.key] ?: "", { values[inp.key] = it }, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(14.dp))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                    FitzButton("Cancel", onClick = close, style = ButtonStyle.GHOST)
                    FitzButton("Run", icon = FitzIcons.Play, onClick = {
                        close(); Graph.engine.runRoutine(r.id, source, values.toMap()); bubbles.snackbar("Running ${r.name}")
                    })
                }
            }
        }
    }
}

fun scheduleLabel(r: Routine): String {
    val s = r.schedule
    val base = when (s.type) {
        ScheduleType.NONE -> "Manual"
        ScheduleType.ONCE -> "Once"
        ScheduleType.DAILY -> "Daily ${Fmt.clock(s.hour, s.minute)}"
        ScheduleType.WEEKLY -> "${dayNames(s.daysOfWeek)} ${Fmt.clock(s.hour, s.minute)}"
        ScheduleType.INTERVAL -> "Every ${Fmt.minutes(s.intervalMinutes.coerceAtLeast(15))}"
    }
    if (!r.enabled || s.type == ScheduleType.NONE) return base
    val next = s.nextRunAt ?: RoutineScheduler.computeNext(s, now())
    return if (next != null) "$base · next ${Fmt.whenNext(next)}" else base
}

fun dayNames(days: List<Int>): String {
    val sorted = days.sorted()
    return when {
        sorted.isEmpty() -> "Never"
        sorted == listOf(1, 2, 3, 4, 5) -> "Weekdays"
        sorted == listOf(6, 7) -> "Weekends"
        sorted.size == 7 -> "Every day"
        else -> sorted.joinToString(" ") { listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")[(it - 1).coerceIn(0, 6)] }
    }
}

fun modeLabel(m: RunMode) = when (m) { RunMode.BACKGROUND -> "Background"; RunMode.SCREEN -> "Uses screen"; RunMode.AUTO -> "Auto" }

@Composable
private fun ActionRow(r: Routine, running: Boolean, modifier: Modifier, onOpen: () -> Unit, onMenu: (Offset?) -> Unit) {
    val c = Fitz.colors
    val bubbles = LocalBubbles.current
    val anchor = remember { arrayOf<Offset?>(null) }
    val beads = remember(r.lastConversationId, r.lastRunAt) { r.lastConversationId?.let { Graph.conversations.meta(it)?.lastBeads } ?: emptyList() }
    HubCard(modifier.fillMaxWidth().anchor { anchor[0] = it }) {
        Box(Modifier.fillMaxWidth().pressable(r.name, onLongPress = { onMenu(anchor[0]) }, onClick = onOpen)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(r.emoji, style = FitzType.headline, modifier = Modifier.width(36.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.name.ifBlank { "Untitled" }, style = FitzType.title, color = if (r.enabled) c.textPrimary else c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (r.pinned) { HSpace(6.dp); androidx.compose.material3.Icon(FitzIcons.Pin, "Pinned", tint = c.textMuted, modifier = Modifier.size(14.dp)) }
                    }
                    Text(scheduleLabel(r), style = FitzType.label, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (beads.isNotEmpty()) { BeadRow(beads); HSpace(8.dp) }
                        val (txt, col) = when {
                            running -> "Running" to c.accent
                            r.lastStatus == StepStatus.DONE -> "Done ${r.lastRunAt?.let { Fmt.ago(it) } ?: ""}" to c.good
                            r.lastStatus == StepStatus.FAILED -> "Failed ${r.lastRunAt?.let { Fmt.ago(it) } ?: ""}" to c.bad
                            r.lastRunAt != null -> "Ran ${Fmt.ago(r.lastRunAt)}" to c.textMuted
                            else -> "Never run" to c.textMuted
                        }
                        Text(txt.trim(), style = FitzType.caption, color = col)
                        HSpace(8.dp)
                        TagChip(modeLabel(r.mode))
                    }
                }
                if (running) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { FitzSpinner(26.dp) }
                else FitzIconButton(FitzIcons.Play, "Run ${r.name} now", onClick = { runActionNow(r, bubbles) }, tint = c.accent, size = 44.dp)
                Box(Modifier.padding(horizontal = 4.dp)) {
                    GummySwitch(r.enabled, { v -> Graph.routines.update(r.id) { it.copy(enabled = v) } })
                }
            }
        }
    }
}
