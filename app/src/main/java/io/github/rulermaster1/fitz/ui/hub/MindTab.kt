@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.rulermaster1.fitz.ui.hub

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppPolicy
import io.github.rulermaster1.fitz.data.AppPolicyLevel
import io.github.rulermaster1.fitz.data.LearnMode
import io.github.rulermaster1.fitz.data.Memory
import io.github.rulermaster1.fitz.data.MemoryKind
import io.github.rulermaster1.fitz.data.MemoryScope
import io.github.rulermaster1.fitz.data.MemoryStatus
import io.github.rulermaster1.fitz.data.now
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
import io.github.rulermaster1.fitz.ui.theme.FitzType

private const val SUGGESTION_TTL = 14L * 86_400_000L

@Composable
fun MindTab() {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    val mems by Graph.memories.state.collectAsState()
    val settings by Graph.settings.state.collectAsState()
    var seg by rememberSaveable { mutableStateOf(0) }
    val t = now()
    val suggested = remember(mems) { mems.filter { it.status == MemoryStatus.SUGGESTED && t - it.createdAt < SUGGESTION_TTL } }
    val active = remember(mems) { mems.filter { it.status == MemoryStatus.ACTIVE } }
    val facts = active.filter { it.kind == MemoryKind.FACT || it.kind == MemoryKind.PREFERENCE }
    val rules = active.filter { it.kind == MemoryKind.RULE }
    val trails = active.filter { it.kind == MemoryKind.TRAIL }
    val summary = buildString {
        append("${facts.size} about you · ${rules.size} rules")
        if (suggested.isNotEmpty()) append(" · ${suggested.size} to review")
    }

    LazyColumn(Modifier.fillMaxSize().overscrollSquash(), contentPadding = tabPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "h") {
            TabHeader("Mind", summary) {
                FitzIconButton(FitzIcons.Add, if (seg == 4) "Add word" else "Add memory", size = 44.dp, onClick = {
                    if (seg == 4) { bubbles.show { close -> VocabEditor(null, null, close) }; return@FitzIconButton }
                    val kind = when (seg) { 1 -> MemoryKind.RULE; else -> MemoryKind.FACT }
                    bubbles.show { close -> MemoryEditor(null, kind, close) }
                })
                HubHeaderActions()
            }
        }
        if (suggested.isNotEmpty()) {
            item(key = "sugg_h") { Text("SUGGESTED", style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(start = 6.dp, top = 4.dp)) }
            items(suggested, key = { "s_" + it.id }) { m ->
                HubCard(Modifier.fillMaxWidth().animateItem(), raised = true) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TagChip(kindLabel(m), color = c.accent); HSpace(6.dp); TagChip(scopeLabel(ctx, m))
                        }
                        Gap(8.dp)
                        Text(m.text, style = FitzType.body, color = c.textPrimary)
                        Gap(10.dp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FitzButton("Keep", onClick = { Graph.memories.upsert(m.copy(status = MemoryStatus.ACTIVE, enabled = true, updatedAt = now())) })
                            FitzButton("Dismiss", style = ButtonStyle.GHOST, onClick = {
                                Graph.memories.remove(m.id)
                                bubbles.snackbar("Dismissed", "Undo") { Graph.memories.upsert(m) }
                            })
                        }
                    }
                }
            }
        }
        item(key = "seg") { Box(Modifier.padding(vertical = 6.dp)) { HubSegmented(listOf("About me", "Rules", "Trails", "Apps", "Vocabulary"), seg, { seg = it }) } }
        when (seg) {
            0 -> {
                if (facts.isEmpty()) item(key = "e0") { EmptyBow("Nothing yet", sub = "Say “remember that…” in any chat", modifier = Modifier.fillMaxWidth()) }
                items(facts.sortedWith(compareByDescending<Memory> { it.pinned }.thenByDescending { it.updatedAt }), key = { it.id }) { m -> MemoryRow(m, Modifier.animateItem()) }
            }
            1 -> {
                val global = rules.filter { it.scope == MemoryScope.GLOBAL }
                val byApp = rules.filter { it.scope == MemoryScope.APP }.groupBy { it.target }
                val byAction = rules.filter { it.scope == MemoryScope.ROUTINE }.groupBy { it.target }
                if (rules.isEmpty()) item(key = "e1") { EmptyBow("No rules", sub = "Rules are things Fitz must or should always do", modifier = Modifier.fillMaxWidth()) }
                if (global.isNotEmpty()) {
                    item(key = "g_h") { GroupLabel("Everywhere") }
                    items(global, key = { it.id }) { m -> MemoryRow(m, Modifier.animateItem()) }
                }
                byApp.forEach { (pkg, list) ->
                    item(key = "a_h_$pkg") { GroupLabel(pkg?.let { AppCatalog.label(ctx, it) } ?: "Unknown app", pkg) }
                    items(list, key = { it.id }) { m -> MemoryRow(m, Modifier.animateItem()) }
                }
                byAction.forEach { (rid, list) ->
                    item(key = "r_h_$rid") { GroupLabel(rid?.let { Graph.routines.get(it)?.let { r -> "${r.emoji} ${r.name}" } } ?: list.first().targetLabel ?: "Deleted Action") }
                    items(list, key = { it.id }) { m -> MemoryRow(m, Modifier.animateItem()) }
                }
            }
            2 -> {
                item(key = "trail_sw") {
                    SettingsGroup(null, footer = "After a screen task works, Fitz saves the path as a short hint — labels and order only, never names, amounts or message text. Unused trails fade after 60 days.") {
                        SwitchRow("Learn trails", settings.trailsEnabled, { v -> Graph.settings.update { it.copy(trailsEnabled = v) } })
                    }
                }
                if (trails.isEmpty()) item(key = "e2") { EmptyBow("No trails yet", sub = "They appear after Fitz finishes screen tasks", modifier = Modifier.fillMaxWidth()) }
                items(trails.sortedByDescending { it.lastUsedAt ?: it.updatedAt }, key = { it.id }) { m -> MemoryRow(m, Modifier.animateItem()) }
            }
            4 -> item(key = "vocab") { VocabularyPane() }
            else -> {
                val pkgs = run {
                    (settings.appPolicies.keys + active.filter { it.scope == MemoryScope.APP }.mapNotNull { it.target }).distinct()
                        .sortedBy { AppCatalog.cachedLabel(it) ?: settings.appPolicies[it]?.label ?: it }
                }
                item(key = "apps_add") {
                    FitzButton("Add app", icon = FitzIcons.Add, style = ButtonStyle.SOFT, onClick = {
                        bubbles.show { close ->
                            AppPicker(emptySet(), multi = false, onDone = { set ->
                                set.firstOrNull()?.let { pkg ->
                                    Graph.settings.update { s -> if (pkg in s.appPolicies) s else s.copy(appPolicies = s.appPolicies + (pkg to AppPolicy(label = AppCatalog.label(ctx, pkg)))) }
                                }
                            }, close = close, title = "Choose app")
                        }
                    })
                }
                if (pkgs.isEmpty()) item(key = "e3") { EmptyBow("No app settings", sub = "Set a policy or rules for a specific app", modifier = Modifier.fillMaxWidth()) }
                items(pkgs, key = { "app_$it" }) { pkg -> AppCard(pkg, Modifier.animateItem()) }
            }
        }
        item(key = "learn") {
            SettingsGroup("Learning", footer = when (settings.learning) {
                LearnMode.OFF -> "Fitz saves nothing on its own and makes no proposals."
                LearnMode.SUGGEST -> "Explicit “always / never” statements save at once with Undo; everything else waits in Suggested."
                LearnMode.AUTO_FACTS -> "Facts about you save automatically; rules still need a tap."
            }) {
                Box(Modifier.padding(16.dp)) {
                    HubSegmented(listOf("Off", "Suggest", "Auto-save facts"), settings.learning.ordinal, { i -> Graph.settings.update { it.copy(learning = LearnMode.entries[i]) } })
                }
            }
        }
    }
}

@Composable
private fun GroupLabel(text: String, pkg: String? = null) {
    val c = Fitz.colors
    Row(Modifier.padding(start = 6.dp, top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (pkg != null) { AppIcon(pkg, size = 18.dp); HSpace(8.dp) }
        Text(text.uppercase(), style = FitzType.caption, color = c.textMuted)
    }
}

private fun kindLabel(m: Memory) = when (m.kind) {
    MemoryKind.FACT -> "Fact"
    MemoryKind.PREFERENCE -> "Preference"
    MemoryKind.RULE -> if (m.hard) "Hard rule" else "Soft rule"
    MemoryKind.TRAIL -> "Trail"
}

private fun scopeLabel(ctx: android.content.Context, m: Memory) = when (m.scope) {
    MemoryScope.GLOBAL -> "Everywhere"
    MemoryScope.APP -> m.target?.let { AppCatalog.label(ctx, it) } ?: m.targetLabel ?: "App"
    MemoryScope.ROUTINE -> m.target?.let { Graph.routines.get(it)?.name } ?: m.targetLabel ?: "Action"
}

@Composable
private fun MemoryRow(m: Memory, modifier: Modifier = Modifier) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    val host = LocalHubHost.current
    HubCard(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().pressable(m.text) { bubbles.show { close -> MemoryEditor(m, m.kind, close) } }.padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(m.text, style = FitzType.body, color = if (m.enabled) c.textPrimary else c.textMuted, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Gap(6.dp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TagChip(kindLabel(m), color = if (m.kind == MemoryKind.RULE && m.hard) c.accent else c.textSecondary)
                    TagChip(scopeLabel(ctx, m))
                    if (m.pinned) TagChip("Always", color = c.good)
                    Text(
                        buildString {
                            append("used ${m.useCount}×")
                            m.lastUsedAt?.let { append(" · ${Fmt.ago(it)}") }
                        },
                        style = FitzType.monoSmall, color = c.textMuted, modifier = Modifier.padding(top = 2.dp),
                    )
                    if (m.sourceConversationId != null) TagChip("learned from chat", color = c.accent, onClick = {
                        openConversationFromHub(ctx, m.sourceConversationId, bubbles, host)
                    })
                }
            }
            HSpace(8.dp)
            GummySwitch(m.enabled, { v -> Graph.memories.upsert(m.copy(enabled = v, updatedAt = now())) })
        }
    }
}

/** Add / edit a memory or rule, with scope picker (installed apps / Actions). */
@Composable
fun MemoryEditor(existing: Memory?, defaultKind: MemoryKind, close: () -> Unit, presetScope: MemoryScope? = null, presetTarget: String? = null) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    var text by remember { mutableStateOf(existing?.text ?: "") }
    var kind by remember { mutableStateOf(existing?.kind ?: defaultKind) }
    var hard by remember { mutableStateOf(existing?.hard ?: true) }
    var pinned by remember { mutableStateOf(existing?.pinned ?: false) }
    var scope by remember { mutableStateOf(existing?.scope ?: presetScope ?: MemoryScope.GLOBAL) }
    var target by remember { mutableStateOf(existing?.target ?: presetTarget) }
    val kinds = listOf(MemoryKind.FACT, MemoryKind.PREFERENCE, MemoryKind.RULE)
    BubbleCard(if (existing == null) (if (kind == MemoryKind.RULE) "New rule" else "Remember") else "Edit") {
        Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
            FitzTextField(text, { text = it }, Modifier.fillMaxWidth(), singleLine = false, minLines = 3,
                placeholder = if (kind == MemoryKind.RULE) "e.g. Never archive emails — label them instead" else "e.g. I work 9 to 5 in Lisbon")
            Gap(14.dp)
            if (kind != MemoryKind.TRAIL) {
                HubSegmented(listOf("Fact", "Preference", "Rule"), kinds.indexOf(kind).coerceAtLeast(0), { kind = kinds[it] })
                Gap(10.dp)
            }
            AnimatedVisibility(kind == MemoryKind.RULE) {
                Column {
                    HubSegmented(listOf("Hard — must", "Soft — prefer"), if (hard) 0 else 1, { hard = it == 0 })
                    Gap(10.dp)
                }
            }
            Text("Applies", style = FitzType.label, color = c.textMuted)
            Gap(6.dp)
            HubSegmented(listOf("Everywhere", "In an app", "In an Action"), scope.ordinal, { i ->
                scope = MemoryScope.entries[i]
                if (scope == MemoryScope.GLOBAL) target = null
                else if (scope == MemoryScope.APP) bubbles.show { cl -> AppPicker(setOfNotNull(target), multi = false, onDone = { target = it.firstOrNull() }, close = cl, title = "Which app?") }
                else bubbles.show { cl -> ActionPicker(onPick = { target = it; cl() }) }
            })
            if (scope != MemoryScope.GLOBAL) {
                Gap(8.dp)
                val label = target?.let { if (scope == MemoryScope.APP) AppCatalog.label(ctx, it) else Graph.routines.get(it)?.name } ?: "Choose…"
                FitzChip(label, onClick = {
                    if (scope == MemoryScope.APP) bubbles.show { cl -> AppPicker(setOfNotNull(target), multi = false, onDone = { target = it.firstOrNull() }, close = cl, title = "Which app?") }
                    else bubbles.show { cl -> ActionPicker(onPick = { target = it; cl() }) }
                })
            }
            if (kind != MemoryKind.RULE) {
                Gap(6.dp)
                SwitchRow("Always include", pinned, { pinned = it }, subtitle = "Sent with every request, not only when relevant")
            }
            Gap(16.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                if (existing != null) FitzButton("Delete", style = ButtonStyle.DANGER, onClick = {
                    Graph.memories.remove(existing.id); close()
                    bubbles.snackbar("Deleted", "Undo") { Graph.memories.upsert(existing) }
                })
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                FitzButton("Cancel", style = ButtonStyle.GHOST, onClick = close)
                FitzButton("Save", enabled = text.isNotBlank() && (scope == MemoryScope.GLOBAL || target != null), onClick = {
                    val label = target?.let { if (scope == MemoryScope.APP) AppCatalog.label(ctx, it) else Graph.routines.get(it)?.name }
                    val m = (existing ?: Memory(text = text.trim())).copy(
                        text = text.trim(), kind = kind, hard = kind == MemoryKind.RULE && hard, pinned = pinned,
                        scope = scope, target = if (scope == MemoryScope.GLOBAL) null else target, targetLabel = label,
                        status = MemoryStatus.ACTIVE, updatedAt = now(),
                    )
                    Graph.memories.upsert(m)
                    close()
                })
            }
        }
    }
}

@Composable
private fun ActionPicker(onPick: (String) -> Unit) {
    val routines by Graph.routines.state.collectAsState()
    BubbleCard("Which Action?") {
        if (routines.isEmpty()) Text("No Actions yet", style = FitzType.body, color = Fitz.colors.textSecondary)
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            routines.forEach { r -> SettingRow("${r.emoji} ${r.name}", subtitle = r.description.ifBlank { null }, onClick = { onPick(r.id) }) }
        }
    }
}

/** App Card (same as chat's Context chip card): policy, pre-approved verbs, rules and trails, Add rule. */
@Composable
fun AppCard(pkg: String, modifier: Modifier = Modifier) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    val settings by Graph.settings.state.collectAsState()
    val mems by Graph.memories.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    val policy = settings.appPolicies[pkg] ?: AppPolicy(label = AppCatalog.label(ctx, pkg))
    val appMems = mems.filter { it.scope == MemoryScope.APP && it.target == pkg && it.status == MemoryStatus.ACTIVE }
    fun setPolicy(p: AppPolicy) = Graph.settings.update { it.copy(appPolicies = it.appPolicies + (pkg to p)) }
    HubCard(modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth().pressable(AppCatalog.label(ctx, pkg)) { open = !open }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(pkg, size = 32.dp)
                HSpace(12.dp)
                Column(Modifier.weight(1f)) {
                    Text(AppCatalog.label(ctx, pkg), style = FitzType.title, color = c.textPrimary)
                    Text("${policyLabel(policy.policy)} · ${appMems.count { it.kind == MemoryKind.RULE }} rules · ${appMems.count { it.kind == MemoryKind.TRAIL }} trails", style = FitzType.label, color = c.textSecondary)
                }
                if (policy.policy == AppPolicyLevel.HANDS_OFF) TagChip("Hands off", color = c.bad)
            }
            AnimatedVisibility(open) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                    Text("Leash in this app", style = FitzType.label, color = c.textMuted)
                    Gap(6.dp)
                    HubSegmented(listOf("Default", "Free", "Risky", "First", "Off"), policy.policy.ordinal, { i -> setPolicy(policy.copy(policy = AppPolicyLevel.entries[i])) })
                    Gap(4.dp)
                    Text(policyHelp(policy.policy), style = FitzType.caption, color = c.textSecondary)
                    if (policy.preApprovedVerbs.isNotEmpty()) {
                        Gap(12.dp)
                        Text("Always allowed", style = FitzType.label, color = c.textMuted)
                        Gap(6.dp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            policy.preApprovedVerbs.forEach { v ->
                                FitzChip(v, onClick = { setPolicy(policy.copy(preApprovedVerbs = policy.preApprovedVerbs - v)) },
                                    trailing = { androidx.compose.material3.Icon(FitzIcons.Close, "Revoke $v", tint = c.textMuted, modifier = Modifier.padding(0.dp)) })
                            }
                        }
                    }
                    Gap(12.dp)
                    appMems.forEach { m ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            TagChip(kindLabel(m))
                            HSpace(8.dp)
                            Text(m.text, style = FitzType.body, color = if (m.enabled) c.textPrimary else c.textMuted, modifier = Modifier.weight(1f).pressable(m.text) { bubbles.show { cl -> MemoryEditor(m, m.kind, cl) } })
                            GummySwitch(m.enabled, { v -> Graph.memories.upsert(m.copy(enabled = v, updatedAt = now())) })
                        }
                    }
                    Gap(8.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FitzButton("Add rule", icon = FitzIcons.Add, style = ButtonStyle.SOFT, onClick = {
                            bubbles.show { cl -> MemoryEditor(null, MemoryKind.RULE, cl, MemoryScope.APP, pkg) }
                        })
                        if (pkg in settings.appPolicies) FitzButton("Reset", style = ButtonStyle.GHOST, onClick = {
                            Graph.settings.update { it.copy(appPolicies = it.appPolicies - pkg) }
                        })
                    }
                }
            }
        }
    }
}

fun policyLabel(p: AppPolicyLevel) = when (p) {
    AppPolicyLevel.INHERIT -> "Default leash"
    AppPolicyLevel.FREE_REIN -> "Free rein"
    AppPolicyLevel.ASK_RISKY -> "Ask risky"
    AppPolicyLevel.ASK_FIRST -> "Ask first"
    AppPolicyLevel.HANDS_OFF -> "Hands off"
}

private fun policyHelp(p: AppPolicyLevel) = when (p) {
    AppPolicyLevel.INHERIT -> "Uses the global leash from System."
    AppPolicyLevel.FREE_REIN -> "Asks only before payments."
    AppPolicyLevel.ASK_RISKY -> "Asks before sends, posts, deletes and payments."
    AppPolicyLevel.ASK_FIRST -> "Also asks before the first action here and before typing."
    AppPolicyLevel.HANDS_OFF -> "Fitz may not open or read this app."
}
