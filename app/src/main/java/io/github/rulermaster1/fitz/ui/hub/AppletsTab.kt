@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.rulermaster1.fitz.ui.hub

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.applet.AppletFull
import io.github.rulermaster1.fitz.applet.AppletKit
import io.github.rulermaster1.fitz.applet.AppletThumbnail
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Applet
import io.github.rulermaster1.fitz.data.ConversationKind
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.FitzIconButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.FitzTextField
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.EmptyBow
import io.github.rulermaster1.fitz.ui.components.GummySwitch
import io.github.rulermaster1.fitz.ui.components.HubCard
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType

@Composable
fun AppletsTab() {
    val c = Fitz.colors
    val nav = LocalHubNav.current
    val applets by Graph.applets.state.collectAsState()
    val settings by Graph.settings.state.collectAsState()
    val kept = remember(applets) { applets.filter { !it.draft }.sortedWith(compareByDescending<Applet> { it.pinned }.thenByDescending { it.lastOpenedAt ?: it.updatedAt }) }
    val drafts = remember(applets) { applets.filter { it.draft }.sortedByDescending { it.updatedAt } }
    val summary = when {
        applets.isEmpty() -> "Ask for a chart, tracker or dashboard in any chat"
        else -> "${kept.size} kept" + if (drafts.isNotEmpty()) " · ${drafts.size} drafts" else ""
    }
    LazyVerticalGrid(
        GridCells.Adaptive(160.dp),
        Modifier.fillMaxSize().overscrollSquash(),
        contentPadding = tabPadding(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header", span = { GridItemSpan(maxLineSpan) }) { TabHeader("Applets", summary) { HubHeaderActions() } }
        if (kept.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
            EmptyBow("No applets yet", sub = "Try “track NVDA with a chart” in Chat, then Keep it", modifier = Modifier.fillMaxWidth())
        }
        items(kept, key = { it.id }) { a -> AppletTile(a, Modifier.animateItem()) { nav.push(HubScreen.AppletDetail(a.id)) } }
        if (drafts.isNotEmpty()) {
            item(key = "drafts", span = { GridItemSpan(maxLineSpan) }) {
                SectionHeaderRow("Drafts", "Unkept applets from chats. They disappear with their chat.")
            }
            items(drafts, key = { "d_" + it.id }) { a -> AppletTile(a, Modifier.animateItem(), draft = true) { nav.push(HubScreen.AppletDetail(a.id)) } }
        }
        item(key = "footer", span = { GridItemSpan(maxLineSpan) }) {
            SettingsGroup("Default applet theme", footer = "New applets use this unless the content suits another theme.") {
                Box(Modifier.padding(16.dp)) {
                    val themes = AppletKit.themes
                    HubSegmented(themes.map { it.replaceFirstChar { ch -> ch.uppercase() } }, themes.indexOf(settings.appletTheme).coerceAtLeast(0), { i ->
                        Graph.settings.update { it.copy(appletTheme = themes[i]) }
                    })
                }
            }
        }
    }
}

@Composable
private fun SectionHeaderRow(title: String, sub: String) {
    val c = Fitz.colors
    Column(Modifier.padding(top = 16.dp, bottom = 4.dp)) {
        Text(title, style = FitzType.headline, color = c.textPrimary)
        Text(sub, style = FitzType.label, color = c.textSecondary)
    }
}

@Composable
private fun AppletTile(a: Applet, modifier: Modifier, draft: Boolean = false, onOpen: () -> Unit) {
    val c = Fitz.colors
    HubCard(modifier) {
        Column(Modifier.pressable(a.name, onClick = onOpen)) {
            Box(Modifier.fillMaxWidth().aspectRatio(0.9f).clip(FitzShapes.card)) { AppletThumbnail(a.id, Modifier.fillMaxSize()) }
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(a.emoji, style = FitzType.title)
                HSpace(8.dp)
                Column(Modifier.weight(1f)) {
                    Text(a.name, style = FitzType.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (draft) "Draft" else a.theme.ifBlank { "film" }.replaceFirstChar { it.uppercase() }, style = FitzType.caption, color = if (draft) c.warn else c.textMuted)
                }
                if (a.lastError != null) StatusDot(c.bad)
            }
        }
    }
}

/** Applet detail: live preview + every setting from DESIGN §3.7. */
@Composable
fun AppletDetail(appletId: String, onClose: () -> Unit) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    val host = LocalHubHost.current
    val nav = LocalHubNav.current
    val applets by Graph.applets.state.collectAsState()
    val routines by Graph.routines.state.collectAsState()
    val a = applets.firstOrNull { it.id == appletId }
    if (a == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { EmptyBow("Applet deleted") }
        return
    }
    fun edit(fn: (Applet) -> Applet) = Graph.applets.update(a.id, fn)
    val studioFor by io.github.rulermaster1.fitz.overlay.studio.AppletStudioLauncher.hubPending
    if (studioFor == a.id) {
        // No overlay (accessibility off): Applet Studio runs inside the Hub, same composable.
        androidx.activity.compose.BackHandler { io.github.rulermaster1.fitz.overlay.studio.AppletStudioLauncher.hubPending.value = null }
        io.github.rulermaster1.fitz.overlay.studio.AppletStudioScreen(a.id, onClose = { io.github.rulermaster1.fitz.overlay.studio.AppletStudioLauncher.hubPending.value = null })
        return
    }
    Column(Modifier.fillMaxSize().hubSafePadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            FitzIconButton(FitzIcons.Back, "Back", onClick = onClose, size = 44.dp)
            Text("${a.emoji} ${a.name}", style = FitzType.headline, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (a.draft) FitzButton("Keep", onClick = { AppletKit.keep(a.id); bubbles.snackbar("Kept ${a.name}") }, style = ButtonStyle.SOFT)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Box(Modifier.fillMaxWidth().height(a.heightDp.coerceIn(280, 520).dp).clip(FitzShapes.card)) {
                AppletFull(a.id, onClose = onClose, onEditWithAi = { editWithAi(ctx, a, bubbles, host) }, modifier = Modifier.fillMaxSize())
            }
            Gap(12.dp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FitzButton("Edit with AI", icon = FitzIcons.Sparkle, onClick = { io.github.rulermaster1.fitz.overlay.studio.AppletStudioLauncher.open(ctx, a.id) })
                FitzButton("View source", style = ButtonStyle.GHOST, onClick = { bubbles.show { SourceBubble(a.html) } })
                FitzButton("Duplicate", style = ButtonStyle.GHOST, onClick = {
                    runCatching {
                        val copy = AppletKit.create(a.html, null, name = "${a.name} copy", description = a.description, theme = a.theme.ifBlank { null }, params = a.paramsJson)
                        if (!a.draft) AppletKit.keep(copy.id)
                        nav.pop(); nav.push(HubScreen.AppletDetail(copy.id))
                    }.onFailure { bubbles.snackbar("Couldn't duplicate: ${it.message}") }
                })
            }
            SettingsGroup("Theme") {
                Box(Modifier.padding(16.dp)) {
                    val themes = listOf("") + AppletKit.themes
                    HubSegmented(themes.map { if (it.isEmpty()) "Default" else it.replaceFirstChar { ch -> ch.uppercase() } }, themes.indexOf(a.theme).coerceAtLeast(0), { i -> edit { it.copy(theme = themes[i]) } })
                }
            }
            SettingsGroup("Use") {
                SwitchRow("Available to AI", a.availableToAi, { v -> edit { it.copy(availableToAi = v) } }, subtitle = "Fitz may show or reuse it in chats")
                RowDivider()
                SwitchRow("Pinned to the Shelf", a.shelfOrder != null, { v ->
                    val max = Graph.applets.all.mapNotNull { it.shelfOrder }.maxOrNull() ?: -1
                    edit { it.copy(shelfOrder = if (v) max + 1 else null, pinned = v) }
                })
            }
            val linked = routines.filter { a.id in it.appletIds }
            SettingsGroup("Linked Actions", footer = "Linked Actions push fresh data into this applet on every run.") {
                if (linked.isEmpty()) SettingRow("Not linked", subtitle = "Link it from an Action's Setup")
                linked.forEachIndexed { i, r ->
                    if (i > 0) RowDivider()
                    SettingRow("${r.emoji} ${r.name}", subtitle = if (a.refreshRoutineId == r.id) "Refresh runs this Action" else scheduleLabel(r), onClick = { nav.push(HubScreen.EditAction(r.id)) }) {
                        FitzChip(if (a.refreshRoutineId == r.id) "Refresh ✓" else "Use for refresh", selected = a.refreshRoutineId == r.id, onClick = {
                            edit { it.copy(refreshRoutineId = if (it.refreshRoutineId == r.id) null else r.id) }
                        })
                    }
                }
            }
            SettingsGroup("Permissions") {
                HostsEditor(a.allowedHosts) { hosts -> edit { it.copy(allowedHosts = hosts) } }
                RowDivider()
                SwitchRow("May ask AI", a.canAsk, { v -> edit { it.copy(canAsk = v) } }, subtitle = "One-shot questions on the background model")
                if (a.canAsk) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Daily limit", style = FitzType.body, color = c.textSecondary, modifier = Modifier.weight(1f))
                    Stepper(a.askDailyLimit, { v -> edit { it.copy(askDailyLimit = v) } }, 1..200, 5, label = "daily limit")
                }
                RowDivider()
                SwitchRow("May start runs", a.canRun, { v -> edit { it.copy(canRun = v) } }, subtitle = "Always confirmed by you first")
                RowDivider()
                SwitchRow("May notify", a.canNotify, { v -> edit { it.copy(canNotify = v) } })
            }
            SettingsGroup("Data") {
                SettingRow("Saved state", subtitle = Fmt.bytes(a.stateJson.toByteArray().size.toLong()) + " of 256 KB") {
                    FitzButton("Clear", style = ButtonStyle.GHOST, enabled = a.stateJson != "{}", onClick = {
                        bubbles.confirm("Clear saved state?", "The applet starts fresh next time it opens.", "Clear", danger = true) { edit { it.copy(stateJson = "{}") } }
                    })
                }
                RowDivider()
                SettingRow("Last data push", subtitle = a.inputUpdatedAt?.let { Fmt.ago(it) } ?: "Never")
                if (a.lastError != null) {
                    RowDivider()
                    SettingRow("Last error", subtitle = a.lastError)
                }
            }
            if (a.versions.isNotEmpty()) SettingsGroup("Versions") {
                a.versions.withIndex().reversed().forEachIndexed { i, (idx, v) ->
                    if (i > 0) RowDivider()
                    SettingRow(Fmt.ago(v.at), subtitle = v.note.ifBlank { null }) {
                        FitzButton("Restore", style = ButtonStyle.SOFT, onClick = {
                            bubbles.confirm("Restore this version?", "The current version is kept in history.", "Restore") {
                                runCatching { AppletKit.restoreVersion(a.id, idx) }.onFailure { bubbles.snackbar("Couldn't restore") }
                            }
                        })
                    }
                }
            }
            Gap(8.dp)
            FitzButton("Delete applet", icon = FitzIcons.Delete, style = ButtonStyle.DANGER, modifier = Modifier.fillMaxWidth(), onClick = {
                bubbles.confirm("Delete ${a.name}?", "Linked Actions stop pushing data to it. This can't be undone.", "Delete", danger = true) {
                    Graph.routines.all.filter { a.id in it.appletIds }.forEach { r -> Graph.routines.update(r.id) { it.copy(appletIds = it.appletIds - a.id) } }
                    Graph.applets.remove(a.id)
                    onClose()
                }
            })
            Gap(40.dp)
        }
    }
}

private fun editWithAi(ctx: android.content.Context, a: Applet, bubbles: BubbleState, host: HubHost) {
    val m = Graph.conversations.create(title = "Edit ${a.name}", kind = ConversationKind.APPLET_EDIT)
    Graph.conversations.updateMeta(m.id) { it.copy(appletId = a.id, appletIds = listOf(a.id), source = RunSource.LAUNCHER) }
    openConversationFromHub(ctx, m.id, bubbles, host)
}

@Composable
private fun HostsEditor(hosts: List<String>, onChange: (List<String>) -> Unit) {
    val c = Fitz.colors
    var add by remember { mutableStateOf("") }
    Column(Modifier.padding(16.dp)) {
        Text("Allowed hosts", style = FitzType.bodyStrong, color = c.textPrimary)
        Text("Network access goes through Fitz and only to these hosts.", style = FitzType.label, color = c.textSecondary)
        Gap(8.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            hosts.forEach { h ->
                FitzChip(h, onClick = { onChange(hosts - h) }, trailing = { androidx.compose.material3.Icon(FitzIcons.Close, "Remove $h", tint = c.textMuted, modifier = Modifier.size(14.dp)) })
            }
        }
        Gap(8.dp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitzTextField(add, { add = it.trim() }, Modifier.weight(1f), placeholder = "api.example.com", mono = true)
            HSpace(8.dp)
            FitzButton("Add", enabled = add.isNotBlank(), onClick = {
                val h = add.removePrefix("https://").removePrefix("http://").substringBefore('/').lowercase()
                if (h.isNotBlank() && h !in hosts) onChange(hosts + h)
                add = ""
            })
        }
    }
}

@Composable
private fun SourceBubble(html: String) {
    val c = Fitz.colors
    BubbleCard("Source") {
        Text("${html.lines().size} lines · ${Fmt.bytes(html.length.toLong())}", style = FitzType.monoSmall, color = c.textMuted)
        Gap(8.dp)
        Box(Modifier.fillMaxWidth().heightIn(max = 480.dp).clip(FitzShapes.input).background(c.ink).padding(12.dp)) {
            SelectionContainer {
                Text(html, style = FitzType.code, color = c.textPrimary, modifier = Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()))
            }
        }
    }
}

