@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.rulermaster1.fitz.ui.hub

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.CachedModel
import io.github.rulermaster1.fitz.data.ProviderConfig
import io.github.rulermaster1.fitz.data.SecretStore
import io.github.rulermaster1.fitz.data.now
import io.github.rulermaster1.fitz.llm.ProviderId
import io.github.rulermaster1.fitz.llm.ThinkingLevel
import io.github.rulermaster1.fitz.ui.components.FitzSpinner
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.FitzIconButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.FitzTextField
import io.github.rulermaster1.fitz.ui.components.BeadSlider
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.HubCard
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun updateCfg(p: ProviderId, fn: (ProviderConfig) -> ProviderConfig) =
    Graph.settings.update { s -> s.copy(providers = s.providers + (p to fn(s.configFor(p)))) }

/** Tests and stores a key; returns latency or throws. */
private suspend fun connect(p: ProviderId, key: String, baseUrl: String?): Long {
    val ms = Graph.llm.test(p, key, baseUrl).getOrThrow()
    if (key.isNotBlank()) Graph.secrets.set(SecretStore.providerKey(p), key)
    updateCfg(p) { it.copy(lastValidatedAt = now(), lastLatencyMs = ms, baseUrl = baseUrl ?: it.baseUrl) }
    return ms
}

@Composable
fun ModelsTab() {
    val c = Fitz.colors
    val bubbles = LocalBubbles.current
    val scope = rememberCoroutineScope()
    val settings by Graph.settings.state.collectAsState()
    val names by Graph.secrets.names.collectAsState()
    var open by remember { mutableStateOf<ProviderId?>(null) }
    val hasKey: (ProviderId) -> Boolean = { !it.needsKey || SecretStore.providerKey(it) in names }
    val summary = "${settings.provider.display} · ${settings.model.ifBlank { "no model" }} · ${settings.thinking.label} thinking"

    LazyColumn(Modifier.fillMaxSize().overscrollSquash(), contentPadding = tabPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "h") { TabHeader("Models", summary) { HubHeaderActions() } }
        item(key = "paste") { PasteKeyCard(onConnected = { open = it }) }
        item(key = "default") {
            SettingsGroup("Default") {
                Column(Modifier.padding(16.dp)) {
                    Text("Provider", style = FitzType.label, color = c.textMuted)
                    Gap(6.dp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProviderId.entries.filter(hasKey).forEach { p ->
                            FitzChip(p.display, selected = p == settings.provider, onClick = { Graph.settings.update { it.copy(provider = p) } })
                        }
                    }
                    Gap(14.dp)
                    Text("Model", style = FitzType.label, color = c.textMuted)
                    Gap(6.dp)
                    ModelChooser(settings.provider, settings.model) { m -> updateCfg(settings.provider) { it.copy(model = m) } }
                    Gap(14.dp)
                    Text("Thinking", style = FitzType.label, color = c.textMuted)
                    Gap(6.dp)
                    val supported = remember(settings.provider, settings.model) { runCatching { Graph.llm.thinkingLevels(settings.provider, settings.model) }.getOrDefault(ThinkingLevel.entries) }
                    BeadSlider(settings.thinking, { t -> Graph.settings.update { it.copy(thinking = t) } }, supported = supported.ifEmpty { listOf(ThinkingLevel.OFF) })
                    if (settings.thinking !in supported && supported.isNotEmpty()) {
                        Gap(4.dp)
                        Text("This model doesn't offer ${settings.thinking.label}; it uses the nearest level.", style = FitzType.caption, color = c.textMuted)
                    }
                }
            }
        }
        item(key = "bg") {
            SettingsGroup("Background model", footer = "Used for scheduled runs, chat titles and applets' Fitz.ask. Pick something fast and cheap.") {
                Column(Modifier.padding(16.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FitzChip("Same as default", selected = settings.backgroundProvider == null, onClick = { Graph.settings.update { it.copy(backgroundProvider = null, backgroundModel = null) } })
                        ProviderId.entries.filter(hasKey).forEach { p ->
                            FitzChip(p.display, selected = p == settings.backgroundProvider, onClick = {
                                Graph.settings.update { it.copy(backgroundProvider = p, backgroundModel = it.configFor(p).model ?: p.defaultModel) }
                            })
                        }
                    }
                    val bp = settings.backgroundProvider
                    if (bp != null) {
                        Gap(12.dp)
                        ModelChooser(bp, settings.backgroundModel ?: bp.defaultModel) { m -> Graph.settings.update { it.copy(backgroundModel = m) } }
                    }
                }
            }
        }
        item(key = "vision") {
            SettingsGroup(null) {
                SwitchRow("Send screenshots", settings.vision, { v -> Graph.settings.update { it.copy(vision = v) } }, subtitle = "Lets vision models see the screen when the accessibility tree isn't enough")
            }
        }
        item(key = "prov_h") { Text("PROVIDERS", style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(start = 6.dp, top = 10.dp)) }
        items(ProviderId.entries.sortedByDescending { hasKey(it) }, key = { it.name }) { p ->
            ProviderCard(p, expanded = open == p, onToggle = { open = if (open == p) null else p }, modifier = Modifier.animateItem())
        }
    }
}

@Composable
private fun PasteKeyCard(onConnected: (ProviderId) -> Unit) {
    val c = Fitz.colors
    val bubbles = LocalBubbles.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val detected = remember(key) { if (key.length >= 6) runCatching { Graph.llm.detectProvider(key.trim()) }.getOrNull() else null }
    HubCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Add a key", style = FitzType.title, color = c.textPrimary)
            Text("Paste any provider's API key; Fitz recognises it.", style = FitzType.label, color = c.textSecondary)
            Gap(10.dp)
            FitzTextField(key, { key = it }, Modifier.fillMaxWidth(), placeholder = "sk-…", secret = true, mono = true)
            AnimatedVisibility(key.isNotBlank()) {
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (detected != null) { StatusDot(c.good); HSpace(8.dp) }
                    Text(detected?.display ?: "Unknown provider — open its card below", style = FitzType.label, color = if (detected != null) c.textPrimary else c.textMuted, modifier = Modifier.weight(1f))
                    if (detected != null) FitzButton(if (busy) "Testing" else "Connect", loading = busy, onClick = {
                        busy = true
                        scope.launch {
                            runCatching { connect(detected, key.trim(), null) }
                                .onSuccess { ms -> bubbles.snackbar("${detected.display} connected · $ms ms"); key = ""; onConnected(detected); runCatching { Graph.llm.models(detected, true) } }
                                .onFailure { bubbles.snackbar("Key rejected: ${it.message ?: "error"}") }
                            busy = false
                        }
                    })
                }
            }
        }
    }
}

@Composable
private fun ModelChooser(p: ProviderId, current: String, onPick: (String) -> Unit) {
    val settings by Graph.settings.state.collectAsState()
    val cfg = settings.configFor(p)
    val options = remember(cfg, current) { (listOf(current) + cfg.favorites + cfg.cachedModels.map { it.id }.take(6)).filter { it.isNotBlank() }.distinct().take(10) }
    var custom by remember(p) { mutableStateOf("") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { m -> FitzChip(m, selected = m == current, onClick = { onPick(m) }) }
    }
    Gap(8.dp)
    Row(verticalAlignment = Alignment.CenterVertically) {
        FitzTextField(custom, { custom = it.trim() }, Modifier.weight(1f), placeholder = "Other model id", mono = true)
        HSpace(8.dp)
        FitzButton("Use", enabled = custom.isNotBlank(), style = ButtonStyle.SOFT, onClick = { onPick(custom); custom = "" })
    }
}

@Composable
private fun ProviderCard(p: ProviderId, expanded: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    val scope = rememberCoroutineScope()
    val settings by Graph.settings.state.collectAsState()
    val names by Graph.secrets.names.collectAsState()
    val cfg = settings.configFor(p)
    val keySet = SecretStore.providerKey(p) in names
    val masked = remember(keySet, expanded) { if (keySet) Graph.secrets.get(SecretStore.providerKey(p))?.let { "•••• " + it.takeLast(4) } else null }
    val ready = !p.needsKey || keySet
    var key by remember(p) { mutableStateOf("") }
    var baseUrl by remember(p, cfg.baseUrl) { mutableStateOf(cfg.baseUrl ?: if (p == ProviderId.CUSTOM) p.defaultBaseUrl else "") }
    var testing by remember { mutableStateOf(false) }
    var testError by remember { mutableStateOf<String?>(null) }
    var loadingModels by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf("") }

    HubCard(modifier.fillMaxWidth(), raised = expanded) {
        Column {
            Row(Modifier.fillMaxWidth().pressable(p.display, onClick = onToggle).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusDot(
                    when { cfg.lastValidatedAt != null && ready -> c.good; ready -> c.warn; else -> c.hairline },
                    size = 10.dp,
                )
                HSpace(12.dp)
                Column(Modifier.weight(1f)) {
                    Text(cfg.label ?: p.display, style = FitzType.title, color = c.textPrimary)
                    Text(
                        when {
                            p == ProviderId.CUSTOM -> cfg.baseUrl ?: "Ollama, LM Studio, vLLM…"
                            masked != null -> masked + (cfg.lastLatencyMs?.let { " · $it ms" } ?: "")
                            else -> "No key"
                        },
                        style = FitzType.monoSmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (p == settings.provider) TagChip("Default", color = c.accent)
            }
            AnimatedVisibility(expanded) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                    if (p.needsKey || p == ProviderId.CUSTOM) {
                        FitzTextField(key, { key = it; testError = null }, Modifier.fillMaxWidth(), placeholder = if (keySet) "Replace key" else if (p.needsKey) "Paste key" else "Key (optional)", secret = true, mono = true)
                        Gap(8.dp)
                    }
                    Text(if (p == ProviderId.CUSTOM) "Base URL" else "Base URL (proxy, optional)", style = FitzType.label, color = c.textMuted)
                    Gap(4.dp)
                    FitzTextField(baseUrl, { baseUrl = it.trim() }, Modifier.fillMaxWidth(), placeholder = p.defaultBaseUrl, mono = true)
                    if (p == ProviderId.CUSTOM) {
                        Gap(8.dp)
                        FitzTextField(cfg.label ?: "", { l -> updateCfg(p) { it.copy(label = l.ifBlank { null }) } }, Modifier.fillMaxWidth(), placeholder = "Name (e.g. Ollama on desktop)")
                    }
                    Gap(10.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FitzButton(if (testing) "Testing" else "Test", loading = testing, enabled = key.isNotBlank() || keySet || !p.needsKey, onClick = {
                            testing = true; testError = null
                            scope.launch {
                                val k = key.trim().ifBlank { withContext(Dispatchers.IO) { Graph.secrets.get(SecretStore.providerKey(p)) } ?: "" }
                                val url = baseUrl.trim().ifBlank { null }
                                runCatching { connect(p, k, url) }
                                    .onSuccess { key = "" }
                                    .onFailure { testError = it.message ?: "Test failed" }
                                testing = false
                            }
                        })
                        if (cfg.lastValidatedAt != null && testError == null) {
                            StatusDot(c.good); HSpace(4.dp)
                            Text("${cfg.lastLatencyMs ?: "?"} ms", style = FitzType.mono, color = c.textSecondary)
                        }
                        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                        if (keySet) FitzButton("Remove", style = ButtonStyle.GHOST, onClick = {
                            bubbles.confirm("Remove ${p.display} key?", "Fitz can't use ${p.display} until you add a key again.", "Remove", danger = true) {
                                Graph.secrets.set(SecretStore.providerKey(p), null)
                                updateCfg(p) { it.copy(lastValidatedAt = null, lastLatencyMs = null) }
                            }
                        })
                    }
                    if (testError != null) { Gap(6.dp); Text(testError!!, style = FitzType.label, color = c.bad) }
                    if (p.keyUrl.isNotBlank()) {
                        Gap(4.dp)
                        Text("Get a key", style = FitzType.label, color = c.accent, modifier = Modifier.pressable("Get a ${p.display} key") {
                            ctx.tryStart(Intent(Intent.ACTION_VIEW, Uri.parse(p.keyUrl)))
                        }.padding(vertical = 10.dp))
                    }
                    if (baseUrl != (cfg.baseUrl ?: "") && baseUrl.isNotBlank() && baseUrl != p.defaultBaseUrl) {
                        FitzButton("Save base URL", style = ButtonStyle.SOFT, onClick = { updateCfg(p) { it.copy(baseUrl = baseUrl) } })
                    }
                    Gap(14.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Models", style = FitzType.bodyStrong, color = c.textPrimary, modifier = Modifier.weight(1f))
                        if (loadingModels) FitzSpinner(22.dp)
                        else FitzButton("Refresh", style = ButtonStyle.GHOST, enabled = ready, onClick = {
                            loadingModels = true
                            scope.launch {
                                runCatching { Graph.llm.models(p, refresh = true) }.onFailure { bubbles.snackbar("Couldn't load models: ${it.message}") }
                                loadingModels = false
                            }
                        })
                    }
                    LaunchedEffect(expanded, ready) {
                        if (expanded && ready && cfg.cachedModels.isEmpty() && !loadingModels) {
                            loadingModels = true
                            runCatching { Graph.llm.models(p, refresh = false) }
                            loadingModels = false
                        }
                    }
                    val models = remember(cfg) {
                        val listed = cfg.cachedModels
                        val extra = cfg.favorites.filter { f -> listed.none { it.id == f } }.map { CachedModel(it) }
                        (extra + listed).sortedByDescending { it.id in cfg.favorites }
                    }
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                        models.forEach { m ->
                            val fav = m.id in cfg.favorites
                            val current = settings.provider == p && settings.model == m.id
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(44.dp).pressable(if (fav) "Unfavourite ${m.id}" else "Favourite ${m.id}") {
                                    updateCfg(p) { it.copy(favorites = if (fav) it.favorites - m.id else it.favorites + m.id) }
                                }, contentAlignment = Alignment.Center) {
                                    Icon(if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, null, tint = if (fav) c.warn else c.textMuted, modifier = Modifier.size(20.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(m.id, style = FitzType.code, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (m.label != m.id) Text(m.label, style = FitzType.caption, color = c.textMuted, maxLines = 1)
                                }
                                if (m.vision) TagChip("vision")
                                HSpace(6.dp)
                                FitzChip(if (current) "Default" else "Use", selected = current, onClick = {
                                    Graph.settings.update { s -> s.copy(provider = p, providers = s.providers + (p to s.configFor(p).copy(model = m.id))) }
                                })
                            }
                        }
                    }
                    Gap(8.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FitzTextField(manual, { manual = it.trim() }, Modifier.weight(1f), placeholder = "Add model id", mono = true)
                        HSpace(8.dp)
                        FitzButton("Add", style = ButtonStyle.SOFT, enabled = manual.isNotBlank(), onClick = {
                            val id = manual
                            updateCfg(p) { it.copy(favorites = (it.favorites + id).distinct()) }
                            manual = ""
                        })
                    }
                }
            }
        }
    }
}

