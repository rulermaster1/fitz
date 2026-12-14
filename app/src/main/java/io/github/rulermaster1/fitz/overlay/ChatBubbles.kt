package io.github.rulermaster1.fitz.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppPolicy
import io.github.rulermaster1.fitz.data.AppPolicyLevel
import io.github.rulermaster1.fitz.data.ConversationMeta
import io.github.rulermaster1.fitz.data.Leash
import io.github.rulermaster1.fitz.data.Memory
import io.github.rulermaster1.fitz.data.MemoryKind
import io.github.rulermaster1.fitz.data.MemoryScope
import io.github.rulermaster1.fitz.data.MemoryStatus
import io.github.rulermaster1.fitz.llm.ModelInfo
import io.github.rulermaster1.fitz.llm.ProviderId
import io.github.rulermaster1.fitz.llm.ThinkingLevel
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.BeadSlider
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.GlassSurface
import io.github.rulermaster1.fitz.ui.components.GummySwitch
import io.github.rulermaster1.fitz.ui.components.SectionHeader
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum

@Composable
internal fun ChatBubbleContent(ctl: OverlayController, bubble: ChatBubble) {
    when (bubble) {
        ChatBubble.Model -> BubbleCard { ModelPicker(ctl) }
        ChatBubble.QuickSettings -> BubbleCard { QuickSettings(ctl) }
        ChatBubble.AppCard -> BubbleCard { AppCardContent(ctl) }
        ChatBubble.Attach -> BubbleCard { AttachMenu(ctl) }
        is ChatBubble.Editor -> GlassSurface(Modifier.fillMaxWidth().fillMaxHeight(0.88f), shape = FitzShapes.card, raised = true) {
            io.github.rulermaster1.fitz.ui.hub.ActionEditor(routineId = bubble.routineId, draft = bubble.draft, onClose = { ctl.model.bubble = null })
        }
    }
}

@Composable
private fun BubbleCard(content: @Composable () -> Unit) {
    GlassSurface(Modifier.fillMaxWidth().heightIn(max = 560.dp), shape = FitzShapes.card, raised = true) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { content() }
    }
}

/** Tray-side editor (Save as Action from the Result tray), hosted in its own focusable window. */
@Composable
internal fun EditorModal(ctl: OverlayController) {
    val ed = ctl.model.trayEditor
    BubbleHost(visible = ed != null, onDismiss = { ctl.closeTrayEditor() }, align = Alignment.Center, origin = androidx.compose.ui.graphics.TransformOrigin.Center) {
        if (ed != null) Box(Modifier.padding(12.dp)) {
            GlassSurface(Modifier.fillMaxWidth().fillMaxHeight(0.9f), shape = FitzShapes.card, raised = true) {
                io.github.rulermaster1.fitz.ui.hub.ActionEditor(routineId = ed.routineId, draft = ed.draft, onClose = { ctl.closeTrayEditor() })
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Model bubble: providers with keys (+ Add key), models with favourites, thinking bead slider
// ------------------------------------------------------------------------------------------------

private fun currentMeta(ctl: OverlayController): ConversationMeta? = ctl.model.conversationId?.let { Graph.conversations.meta(it) }

/** Ensures a conversation exists to hold the per-conversation model choice. */
private fun ensureConversation(ctl: OverlayController): String {
    ctl.model.conversationId?.let { if (Graph.conversations.meta(it) != null) return it }
    val m = Graph.conversations.create()
    val pkg = ctl.model.originPackage
    Graph.conversations.updateMeta(m.id) { it.copy(originPackage = pkg, originLabel = ctl.model.originLabel) }
    ctl.model.conversationId = m.id
    return m.id
}

@Composable
private fun ModelPicker(ctl: OverlayController) {
    val c = Fitz.colors
    val settings = ctl.model.settings
    val index by Graph.conversations.state.collectAsState()
    val meta = remember(index, ctl.model.conversationId) { currentMeta(ctl) }
    val target = remember(meta, settings) { runCatching { Graph.llm.mainTarget(meta) }.getOrNull() }
    val keyed = remember(settings) { ProviderId.entries.filter { runCatching { Graph.llm.hasKey(it) }.getOrDefault(false) } }
    var provider by remember(target) { mutableStateOf(target?.provider ?: settings.provider) }
    val models by produceState<List<ModelInfo>?>(null, provider) {
        value = runCatching { Graph.llm.models(provider) }.getOrNull() ?: emptyList()
    }
    val favorites = settings.configFor(provider).favorites
    val selectedModel = if (target?.provider == provider) target.model else settings.configFor(provider).model ?: provider.defaultModel

    Text("Model", style = FitzType.title, color = c.textPrimary)
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        keyed.forEach { p -> FitzChip(p.display.substringBefore(' '), { provider = p }, selected = p == provider) }
        FitzChip("Add key", { ctl.openHub("models") }, icon = FitzIcons.Key)
    }
    Spacer(Modifier.height(10.dp))
    val list = models
    if (list == null) Text("Loading models…", style = FitzType.label, color = c.textMuted, modifier = Modifier.padding(vertical = 8.dp))
    else {
        val sorted = list.sortedByDescending { it.id in favorites }.ifEmpty { listOf(ModelInfo(selectedModel)) }
        Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
            sorted.take(40).forEach { info ->
                val sel = info.id == selectedModel && target?.provider == provider
                Row(
                    Modifier.fillMaxWidth().clip(FitzShapes.input).squish {
                        val id = ensureConversation(ctl)
                        Graph.conversations.updateMeta(id) { it.copy(provider = provider, model = info.id) }
                    }.background(if (sel) c.accentSoft else androidx.compose.ui.graphics.Color.Transparent).padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(prettyModel(info.displayName.ifBlank { info.id }), style = FitzType.label, color = c.textPrimary, maxLines = 1)
                        Text(info.id, style = FitzType.monoSmall, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (sel) Icon(Icons.Rounded.Check, null, tint = c.accent, modifier = Modifier.size(18.dp))
                    val fav = info.id in favorites
                    Box(Modifier.size(34.dp).clip(CircleShape).squish {
                        Graph.settings.update { s ->
                            val cfg = s.configFor(provider)
                            val f = if (fav) cfg.favorites - info.id else cfg.favorites + info.id
                            s.copy(providers = s.providers + (provider to cfg.copy(favorites = f)))
                        }
                    }, contentAlignment = Alignment.Center) {
                        Icon(if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (fav) "Unfavourite" else "Favourite", tint = if (fav) c.highlight else c.textMuted, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    ThinkingSlider(ctl, meta, target)
}

@Composable
private fun ThinkingSlider(ctl: OverlayController, meta: ConversationMeta?, target: io.github.rulermaster1.fitz.llm.LlmRouter.Target?) {
    val c = Fitz.colors
    val supported = remember(target) {
        target?.let { runCatching { Graph.llm.thinkingLevels(it.provider, it.model) }.getOrNull() }?.ifEmpty { null } ?: ThinkingLevel.entries
    }
    val value = meta?.thinking ?: target?.thinking ?: ctl.model.settings.thinking
    Text("Thinking", style = FitzType.label, color = c.textSecondary)
    Spacer(Modifier.height(6.dp))
    BeadSlider(value, { lvl ->
        val id = ensureConversation(ctl)
        Graph.conversations.updateMeta(id) { it.copy(thinking = lvl) }
    }, supported = supported)
    if (supported.size < ThinkingLevel.entries.size) {
        Text("This model offers ${supported.joinToString(" · ") { it.label }}", style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(top = 4.dp))
    }
    Text("Applies from the next turn", style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(top = 2.dp))
}

// ------------------------------------------------------------------------------------------------
// Quick Settings bubble
// ------------------------------------------------------------------------------------------------

@Composable
private fun QuickSettings(ctl: OverlayController) {
    val c = Fitz.colors
    val s = ctl.model.settings
    val index by Graph.conversations.state.collectAsState()
    val meta = remember(index, ctl.model.conversationId) { currentMeta(ctl) }
    val target = remember(meta, s) { runCatching { Graph.llm.mainTarget(meta) }.getOrNull() }

    Text("Quick settings", style = FitzType.title, color = c.textPrimary)
    Spacer(Modifier.height(12.dp))
    Row(
        Modifier.fillMaxWidth().clip(FitzShapes.input).background(c.surfaceRaised.copy(alpha = 0.5f)).squish { ctl.model.bubble = ChatBubble.Model }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(Brush.sweepGradient(Spectrum.loop)))
        Spacer(Modifier.width(10.dp))
        Text(target?.let { prettyModel(it.model) } ?: "Model", style = FitzType.label, color = c.textPrimary, modifier = Modifier.weight(1f))
        Text(target?.model ?: "", style = FitzType.monoSmall, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(12.dp))
    ThinkingSlider(ctl, meta, target)
    Spacer(Modifier.height(14.dp))
    Text("Leash", style = FitzType.label, color = c.textSecondary)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(Leash.FREE_REIN to "Free rein", Leash.ASK_RISKY to "Ask risky", Leash.ASK_FIRST to "Ask first").forEach { (l, label) ->
            FitzChip(label, { Graph.settings.update { it.copy(leash = l) } }, selected = s.leash == l)
        }
    }
    Spacer(Modifier.height(8.dp))
    ToggleRow("Listen on summon", s.listenOnSummon) { v -> Graph.settings.update { it.copy(listenOnSummon = v) } }
    ToggleRow("Voice replies", s.voiceReplies) { v -> Graph.settings.update { it.copy(voiceReplies = v) } }
    ToggleRow("Show touches", s.showTouches) { v -> Graph.settings.update { it.copy(showTouches = v) } }
    Spacer(Modifier.height(10.dp))
    FitzButton("All settings", { ctl.openHub() }, Modifier.fillMaxWidth(), style = ButtonStyle.GHOST, icon = FitzIcons.SettingsFull)
    Spacer(Modifier.height(8.dp))
    FitzButton("Report a bug", {
        val r = io.github.rulermaster1.fitz.reports.ReportDrafts.fromConversation(ctl.model.conversationId, ctl.model.originPackage)
        ctl.openReport(r.id)
    }, Modifier.fillMaxWidth(), style = ButtonStyle.GHOST, icon = io.github.rulermaster1.fitz.ui.components.FitzIcons.Bug)
}

@Composable
private fun ToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = FitzType.body, color = Fitz.colors.textPrimary, modifier = Modifier.weight(1f))
        GummySwitch(value, onChange)
    }
}

// ------------------------------------------------------------------------------------------------
// App Card: policy (incl. Hands off), rules, Trails, Add rule
// ------------------------------------------------------------------------------------------------

@Composable
internal fun AppCardContent(ctl: OverlayController, pkgOverride: String? = null, win: Win = Win.CHAT) {
    val c = Fitz.colors
    val pkg = pkgOverride ?: ctl.model.originPackage ?: return
    val label = if (pkgOverride != null) io.github.rulermaster1.fitz.overlay.AppIcons.label(ctl.context, pkg) else ctl.model.originLabel ?: pkg
    val s = ctl.model.settings
    val policy = s.appPolicies[pkg]?.policy ?: AppPolicyLevel.INHERIT
    val memories by Graph.memories.state.collectAsState()
    val rules = memories.filter { it.scope == MemoryScope.APP && it.target == pkg && it.kind == MemoryKind.RULE && it.status == MemoryStatus.ACTIVE }
    val trails = memories.filter { it.scope == MemoryScope.APP && it.target == pkg && it.kind == MemoryKind.TRAIL }

    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIcon(pkg, 32.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = FitzType.title, color = c.textPrimary)
            Text(pkg, style = FitzType.monoSmall, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (policy == AppPolicyLevel.HANDS_OFF) Icon(Icons.Rounded.Lock, "Hands off", tint = c.warn)
    }
    SectionHeader("Leash in this app", Modifier.padding(top = 8.dp))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            AppPolicyLevel.INHERIT to "Default", AppPolicyLevel.FREE_REIN to "Free rein", AppPolicyLevel.ASK_RISKY to "Ask risky",
            AppPolicyLevel.ASK_FIRST to "Ask first", AppPolicyLevel.HANDS_OFF to "Hands off",
        ).forEach { (lvl, text) ->
            FitzChip(text, {
                Graph.settings.update { st ->
                    val cur = st.appPolicies[pkg] ?: AppPolicy(label = label)
                    st.copy(appPolicies = st.appPolicies + (pkg to cur.copy(label = label, policy = lvl)))
                }
                if (lvl == AppPolicyLevel.HANDS_OFF && pkg == ctl.model.originPackage) ctl.model.attachScreen = false
            }, selected = policy == lvl, icon = if (lvl == AppPolicyLevel.HANDS_OFF) Icons.Rounded.Lock else null)
        }
    }
    if (policy == AppPolicyLevel.HANDS_OFF) Text("Fitz won't open or read $label.", style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(top = 6.dp))

    SectionHeader("Rules", Modifier.padding(top = 10.dp))
    if (rules.isEmpty()) Text("No rules for $label yet.", style = FitzType.label, color = c.textMuted)
    rules.forEach { r ->
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(r.text, style = FitzType.body, color = if (r.enabled) c.textPrimary else c.textMuted)
                Text(if (r.hard) "Hard rule" else "Preference", style = FitzType.caption, color = c.textMuted)
            }
            GummySwitch(r.enabled, { v -> Graph.memories.upsert(r.copy(enabled = v, updatedAt = System.currentTimeMillis())) })
        }
    }
    if (trails.isNotEmpty()) {
        SectionHeader("Trails", Modifier.padding(top = 10.dp))
        trails.forEach { t ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t.text, style = FitzType.label, color = c.textSecondary, modifier = Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                Box(Modifier.size(32.dp).clip(CircleShape).squish { Graph.memories.remove(t.id) }, contentAlignment = Alignment.Center) {
                    Icon(FitzIcons.Delete, "Forget trail", tint = c.textMuted, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
    AddRuleField(ctl, pkg, label, win)
}

@Composable
internal fun AddRuleField(ctl: OverlayController, pkg: String, label: String, win: Win) {
    val c = Fitz.colors
    var text by remember { mutableStateOf("") }
    var hard by remember { mutableStateOf(true) }
    val fr = remember { FocusRequester() }
    SectionHeader("Add rule for $label", Modifier.padding(top = 10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.text.BasicTextField(
            text, { text = it }, singleLine = false, maxLines = 3,
            textStyle = FitzType.body.copy(color = c.textPrimary), cursorBrush = Spectrum.linear(),
            modifier = Modifier.weight(1f).focusRequester(fr).clip(FitzShapes.input).background(c.surfaceRaised.copy(alpha = 0.6f))
                .border(1.dp, c.hairline, FitzShapes.input).padding(horizontal = 12.dp, vertical = 10.dp)
                .imeField(ctl, win, "rule:$pkg", fr),
            decorationBox = { inner -> Box { if (text.isEmpty()) Text("Never archive — label instead", style = FitzType.body, color = c.textMuted); inner() } },
        )
        Spacer(Modifier.width(8.dp))
        FitzButton("Add", {
            val t = text.trim()
            if (t.isNotEmpty()) {
                Graph.memories.add(Memory(text = t, kind = MemoryKind.RULE, scope = MemoryScope.APP, target = pkg, targetLabel = label, hard = hard))
                text = ""
            }
        }, enabled = text.isNotBlank())
    }
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FitzChip("Hard rule", { hard = true }, selected = hard)
        FitzChip("Preference", { hard = false }, selected = !hard)
    }
}

// ------------------------------------------------------------------------------------------------
// Attach menu (+)
// ------------------------------------------------------------------------------------------------

@Composable
private fun AttachMenu(ctl: OverlayController) {
    val c = Fitz.colors
    val m = ctl.model
    val applets by Graph.applets.state.collectAsState()
    val kept = applets.filter { !it.draft }.sortedByDescending { it.lastOpenedAt ?: it.updatedAt }.take(8)
    var showApplets by remember { mutableStateOf(false) }
    fun insert(prefix: String) {
        val t = m.composer.text
        val nt = if (t.isEmpty() || t.endsWith(" ")) t + prefix else "$t $prefix"
        m.composer = TextFieldValue(nt, androidx.compose.ui.text.TextRange(nt.length))
        m.bubble = null
        m.focusComposer = System.nanoTime()
    }
    val tiles = listOf(
        AttachTile("Photos", Icons.Rounded.PhotoLibrary) { ctl.pickAttachments(io.github.rulermaster1.fitz.ui.PickerActivity.Kind.PHOTOS) },
        AttachTile("Camera", Icons.Rounded.PhotoCamera) { ctl.pickAttachments(io.github.rulermaster1.fitz.ui.PickerActivity.Kind.CAMERA) },
        AttachTile("Files", Icons.Rounded.Description) { ctl.pickAttachments(io.github.rulermaster1.fitz.ui.PickerActivity.Kind.FILES) },
        AttachTile("Applet", FitzIcons.Applets, enabled = kept.isNotEmpty()) { showApplets = !showApplets },
        AttachTile("App", Icons.Rounded.AlternateEmail) { insert("@") },
        AttachTile("Action", FitzIcons.Actions) { m.composer = TextFieldValue("/", androidx.compose.ui.text.TextRange(1)); m.bubble = null; m.focusComposer = System.nanoTime() },
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.chunked(3).forEachIndexed { row, items ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items.forEachIndexed { col, t -> AttachTileView(t, row * 3 + col, t.label == "Applet" && showApplets, Modifier.weight(1f)) }
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            showApplets && kept.isNotEmpty(),
            enter = androidx.compose.animation.expandVertically(io.github.rulermaster1.fitz.ui.motion.Motion.snap()) + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.shrinkVertically(io.github.rulermaster1.fitz.ui.motion.Motion.snap()) + androidx.compose.animation.fadeOut(),
        ) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                kept.forEach { a -> FitzChip("${a.emoji} ${a.name}", onClick = { insert("(applet “${a.name}”) ") }) }
            }
        }
    }
}

private class AttachTile(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val enabled: Boolean = true, val onClick: () -> Unit)

/** One big icon button of the attach grid: Bubble Pop entrance with a 30 ms stagger. */
@Composable
private fun AttachTileView(t: AttachTile, index: Int, active: Boolean, modifier: Modifier) {
    val c = Fitz.colors
    val reduce = io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion.current
    val pop = remember { androidx.compose.animation.core.Animatable(if (reduce) 1f else 0.6f) }
    val fade = remember { androidx.compose.animation.core.Animatable(if (reduce) 1f else 0f) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (reduce) return@LaunchedEffect
        kotlinx.coroutines.delay(30L * index)
        kotlinx.coroutines.coroutineScope {
            launch { fade.animateTo(1f, androidx.compose.animation.core.tween(120)) }
            pop.animateTo(1f, io.github.rulermaster1.fitz.ui.motion.Motion.jelly())
        }
    }
    Column(
        modifier
            .graphicsLayer { scaleX = pop.value; scaleY = pop.value; alpha = fade.value * (if (t.enabled) 1f else 0.45f) }
            .squish(shape = FitzShapes.card, enabled = t.enabled, onClick = t.onClick)
            .clip(FitzShapes.card)
            .background(if (active) c.accentSoft else c.glass)
            .border(1.dp, if (active) c.accent.copy(alpha = 0.6f) else c.hairline, FitzShapes.card)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
            Icon(t.icon, null, tint = c.accent, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(t.label, style = FitzType.label, color = c.textPrimary, maxLines = 1)
    }
}

@Suppress("unused")
private val unusedFill = Modifier.fillMaxSize()
