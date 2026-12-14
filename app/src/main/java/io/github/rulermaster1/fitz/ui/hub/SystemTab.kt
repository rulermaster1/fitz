@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.rulermaster1.fitz.ui.hub

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.BuildConfig
import io.github.rulermaster1.fitz.R
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.BeadEdge
import io.github.rulermaster1.fitz.data.Leash
import io.github.rulermaster1.fitz.data.SearchEngine
import io.github.rulermaster1.fitz.data.SecretStore
import io.github.rulermaster1.fitz.data.SummonEffect
import io.github.rulermaster1.fitz.data.ThemeMode
import io.github.rulermaster1.fitz.ui.components.FitzSpinner
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.FitzTextField
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.fitzColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun leashSentence(l: Leash) = when (l) {
    Leash.FREE_REIN -> "Asking only before payments"
    Leash.ASK_RISKY -> "Asking before sends, payments and deletes"
    Leash.ASK_FIRST -> "Asking before most actions"
}

@Composable
fun SystemTab() {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    val nav = LocalHubNav.current
    val scope = rememberCoroutineScope()
    val settings by Graph.settings.state.collectAsState()
    val names by Graph.secrets.names.collectAsState()
    val tick = rememberResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    val checks = remember(tick, refresh, settings, names) { Health.checks(ctx) }
    val issues = checks.count { it.ok == false }
    val requestAssistant = rememberAssistantRequester { refresh++ }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val text = DataOps.exportAll()
                withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } }
            }.onSuccess { bubbles.snackbar("Exported") }.onFailure { bubbles.snackbar("Export failed: ${it.message}") }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val text = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } } ?: error("Empty file")
                DataOps.importAll(text)
            }.onSuccess { bubbles.snackbar(it) }.onFailure { bubbles.snackbar("Import failed: ${it.message}") }
        }
    }

    fun fix(item: HealthItem) {
        when (item) {
            HealthItem.ACCESSIBILITY -> ctx.tryStart(Health.accessibilityIntent(ctx))
            HealthItem.ASSISTANT -> requestAssistant()
            HealthItem.SIDE_KEY -> bubbles.show { BubbleCard("Side key") { SideKeyGuide() } }
            HealthItem.NOTIFICATIONS -> Health.requestNotifications(ctx) { refresh++ }
            HealthItem.MICROPHONE -> Health.requestMic(ctx) { refresh++ }
            HealthItem.BATTERY -> Health.requestBattery(ctx)
            HealthItem.PROVIDER -> nav.tab = HubTab.MODELS
        }
    }

    LazyColumn(Modifier.fillMaxSize().overscrollSquash(), contentPadding = tabPadding(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item(key = "h") {
            TabHeader("System", (if (issues == 0) "All good · " else "$issues to fix · ") + leashSentence(settings.leash)) { HubHeaderActions() }
        }
        item(key = "health") {
            SettingsGroup("Health") {
                checks.forEachIndexed { i, ch ->
                    if (i > 0) RowDivider()
                    HealthLine(ch) { fix(ch.item) }
                }
            }
        }
        item(key = "reports") { ReportsSection() }
        item(key = "summon") {
            SettingsGroup("Summon") {
                SettingRow("Quick settings tile", subtitle = "Summon from the notification shade", onClick = { requestTile(ctx, bubbles) }) {
                    FitzButton("Add", style = ButtonStyle.SOFT, onClick = { requestTile(ctx, bubbles) })
                }
                RowDivider()
                SwitchRow("Floating accessibility button", settings.accessibilityButton, { v -> Graph.settings.update { it.copy(accessibilityButton = v) } }, subtitle = "Show Android's on-screen button as another way to summon")
                RowDivider()
                SwitchRow("Listen on summon", settings.listenOnSummon, { v -> Graph.settings.update { it.copy(listenOnSummon = v) } }, subtitle = "Mic is live when Fitz appears")
                RowDivider()
                SwitchRow("Attach the screen", settings.attachScreenOnSummon, { v -> Graph.settings.update { it.copy(attachScreenOnSummon = v) } }, subtitle = "Screen chip on by default")
                RowDivider()
                SwitchRow("Suggestions", settings.suggestions, { v -> Graph.settings.update { it.copy(suggestions = v) } }, subtitle = "Context suggestions and AI proposals")
                RowDivider()
                Column(Modifier.padding(16.dp)) {
                    Text("Ripple", style = FitzType.bodyStrong, color = c.textPrimary)
                    Gap(8.dp)
                    HubSegmented(listOf("Full", "Subtle", "Off"), settings.summonEffect.ordinal, { i -> Graph.settings.update { it.copy(summonEffect = SummonEffect.entries[i]) } })
                }
                RowDivider()
                SettingRow("Ripple origin", subtitle = "${settings.summonOriginSide.name.lowercase().replaceFirstChar { it.uppercase() }} edge · ${(settings.summonOriginY * 100 + 0.5f).toInt()} %", onClick = {
                    OriginCalibration.open = true
                })
            }
        }
        item(key = "voice") { VoiceSection() }
        item(key = "leash") {
            SettingsGroup("Leash", footer = "Payments, purchases and sign-ins always ask, at every level. Per-app levels live in Mind › Apps.") {
                Column(Modifier.padding(16.dp)) {
                    HubSegmented(listOf("Free rein", "Ask risky", "Ask first"), settings.leash.ordinal, { i -> Graph.settings.update { it.copy(leash = Leash.entries[i]) } })
                    Gap(6.dp)
                    Text(leashSentence(settings.leash), style = FitzType.label, color = c.textSecondary)
                }
                RowDivider()
                SwitchRow("Pause when I touch", settings.pauseOnTouch, { v -> Graph.settings.update { it.copy(pauseOnTouch = v) } }, subtitle = "Touching the screen mid-run pauses Fitz")
                RowDivider()
                SettingRow("Max steps per run", subtitle = "Asks to keep going at 80 %") {
                    Stepper(settings.maxSteps, { v -> Graph.settings.update { it.copy(maxSteps = v) } }, 10..300, 10, label = "max steps")
                }
            }
        }
        item(key = "look") {
            SettingsGroup("Look & motion") {
                Column(Modifier.padding(16.dp)) {
                    Text("Theme", style = FitzType.bodyStrong, color = c.textPrimary)
                    Gap(8.dp)
                    HubSegmented(listOf("System", "Dark", "Light"), settings.themeMode.ordinal, { i -> Graph.settings.update { it.copy(themeMode = ThemeMode.entries[i]) } })
                    Gap(16.dp)
                    Text("Accent", style = FitzType.bodyStrong, color = c.textPrimary)
                    Gap(8.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        io.github.rulermaster1.fitz.ui.theme.AccentNames.forEach { name ->
                            val on = settings.accent == name || (name == "Gold" && settings.accent !in io.github.rulermaster1.fitz.ui.theme.AccentNames)
                            val col = fitzColors(true, name).accent // the palette's signature colour (light mode pairs it with navy)
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.semantics { selected = on }.pressable("$name accent") { Graph.settings.update { it.copy(accent = name) } }) {
                                Box(Modifier.size(40.dp).clip(CircleShape).background(col).border(if (on) 3.dp else 1.dp, if (on) c.textPrimary else c.hairline, CircleShape))
                                Gap(4.dp)
                                Text(name, style = FitzType.caption, color = if (on) c.textPrimary else c.textMuted)
                            }
                        }
                    }
                    Gap(16.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Glow intensity", style = FitzType.bodyStrong, color = c.textPrimary, modifier = Modifier.weight(1f))
                        Text("${(settings.glowIntensity * 100).toInt()} %", style = FitzType.mono, color = c.textSecondary)
                    }
                    var glow by remember(settings.glowIntensity) { mutableStateOf(settings.glowIntensity) }
                    HubSlider(glow, { glow = it }, label = "Glow intensity", onDone = { Graph.settings.update { it.copy(glowIntensity = glow) } })
                }
                RowDivider()
                SwitchRow("Show touches", settings.showTouches, { v -> Graph.settings.update { it.copy(showTouches = v) } }, subtitle = "Draw every tap Fitz makes")
                RowDivider()
                SwitchRow("Haptics", settings.haptics, { v -> Graph.settings.update { it.copy(haptics = v) } })
                RowDivider()
                SwitchRow("Reduce motion", settings.reduceMotion, { v -> Graph.settings.update { it.copy(reduceMotion = v) } }, subtitle = "Also on with battery saver")
                RowDivider()
                SettingRow("Reset Bead position", subtitle = "Back to top centre", onClick = {
                    Graph.settings.update { it.copy(beadEdge = BeadEdge.TOP, beadOffset = 0.5f) }
                    bubbles.snackbar("Bead reset")
                })
            }
        }
        item(key = "tools") { ToolsSection() }
        item(key = "data") {
            SettingsGroup("Data") {
                Column(Modifier.padding(16.dp)) {
                    Text("Keep history", style = FitzType.bodyStrong, color = c.textPrimary)
                    Gap(8.dp)
                    val opts = listOf<Int?>(null, 30, 90, 365)
                    HubSegmented(listOf("Forever", "30 days", "90 days", "1 year"), opts.indexOf(settings.historyRetentionDays).coerceAtLeast(0), { i ->
                        Graph.settings.update { it.copy(historyRetentionDays = opts[i]) }
                        scope.launch { DataOps.applyRetention() }
                    })
                    Gap(4.dp)
                    Text("Pinned chats are always kept.", style = FitzType.caption, color = c.textMuted)
                }
                RowDivider()
                SettingRow("Export everything", subtitle = "History, Actions, applets, memories and settings — never API keys", onClick = { exportLauncher.launch("fitz-export.json") })
                RowDivider()
                SettingRow("Import", subtitle = "Merge an Fitz export into this phone", onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) })
                RowDivider()
                SettingRow("Clear caches", subtitle = "Thumbnails, downloads and the tool WebView", onClick = {
                    scope.launch { val freed = DataOps.clearCaches(ctx); bubbles.snackbar("Cleared ${Fmt.bytes(freed)}") }
                })
                RowDivider()
                SettingRow("Erase everything", subtitle = "Back to a fresh install", icon = FitzIcons.Delete, onClick = {
                    bubbles.confirm("Erase everything?", "History, Actions, applets, memories, settings and API keys are deleted from this phone. This can't be undone.", "Erase", danger = true) {
                        scope.launch { DataOps.wipe(ctx) }
                    }
                })
            }
        }
        item(key = "custom") {
            SettingsGroup("Custom instructions", footer = "Sent with every run, before memories and rules.") {
                var text by remember { mutableStateOf(settings.customInstructions) }
                Box(Modifier.padding(12.dp)) {
                    FitzTextField(text, { text = it; Graph.settings.update { s -> s.copy(customInstructions = it) } }, Modifier.fillMaxWidth(), singleLine = false, minLines = 4,
                        placeholder = "e.g. Reply in British English. Prefer short answers. My work email is on Outlook.")
                }
            }
        }
        item(key = "updates") { UpdatesSection() }
        item(key = "about") {
            SettingsGroup("About") {
                SettingRow("fitz", subtitle = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})") {
                    Text(ctx.getString(R.string.tagline), style = FitzType.label, color = c.textMuted)
                }
                RowDivider()
                SettingRow("Licences", subtitle = "Fraunces, Figtree, Martian Mono (SIL OFL 1.1) and open-source libraries", onClick = { bubbles.show { LicencesBubble() } })
            }
        }
    }
}

private fun requestTile(ctx: android.content.Context, bubbles: BubbleState) {
    if (Build.VERSION.SDK_INT >= 33) {
        val sbm = ctx.getSystemService(StatusBarManager::class.java)
        runCatching {
            sbm.requestAddTileService(
                ComponentName(ctx, io.github.rulermaster1.fitz.background.SummonTileService::class.java),
                ctx.getString(R.string.app_name),
                Icon.createWithResource(ctx, R.drawable.ic_stat_fitz),
                ctx.mainExecutor,
            ) { result ->
                bubbles.snackbar(
                    when (result) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Tile added"
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Tile already added"
                        else -> "Tile not added"
                    },
                )
            }
        }.onFailure { bubbles.snackbar("Edit Quick Settings and drag in the Fitz tile") }
    } else bubbles.snackbar("Open Quick Settings, tap Edit and drag in the Fitz tile")
}

@Composable
private fun ToolsSection() {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    val settings by Graph.settings.state.collectAsState()
    val py by Graph.sandbox.pythonReady.collectAsState()
    val wsSize by produceState<Long?>(null) { value = DataOps.dirSize(DataOps.workspaceRoot(ctx)) }
    SettingsGroup("Tools") {
        Column(Modifier.padding(16.dp)) {
            Text("Web search", style = FitzType.bodyStrong, color = c.textPrimary)
            Gap(8.dp)
            HubSegmented(listOf("DuckDuckGo", "Brave", "Tavily"), settings.searchEngine.ordinal, { i -> Graph.settings.update { it.copy(searchEngine = SearchEngine.entries[i]) } })
            if (settings.searchEngine != SearchEngine.DUCKDUCKGO) {
                Gap(10.dp)
                val name = SecretStore.searchKey(settings.searchEngine)
                var key by remember(settings.searchEngine) { mutableStateOf("") }
                val has = Graph.secrets.has(name)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FitzTextField(key, { key = it }, Modifier.weight(1f), placeholder = if (has) "Key saved · paste to replace" else "${settings.searchEngine.name.lowercase().replaceFirstChar { it.uppercase() }} API key", secret = true, mono = true)
                    HSpace(8.dp)
                    FitzButton("Save", style = ButtonStyle.SOFT, enabled = key.isNotBlank(), onClick = { Graph.secrets.set(name, key.trim()); key = ""; bubbles.snackbar("Key saved") })
                }
            }
        }
        RowDivider()
        val pyName = py.toString()
        SwitchRow("Python", settings.pythonEnabled, { v -> Graph.settings.update { it.copy(pythonEnabled = v) } }, subtitle = when (pyName) {
            "READY" -> "Downloaded and ready"
            "DOWNLOADING" -> "Downloading…"
            "ERROR" -> "Download failed — retries on next use"
            else -> "Downloads about 30 MB on first use"
        })
        RowDivider()
        SettingRow("Workspace", subtitle = wsSize?.let { "Files Fitz made · ${Fmt.bytes(it)}" } ?: "Measuring…", onClick = { bubbles.show { WorkspaceBubble() } })
    }
}

@Composable
private fun WorkspaceBubble() {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    var version by remember { mutableIntStateOf(0) }
    val entries by produceState<List<DataOps.Entry>?>(null, version) { value = DataOps.workspaceEntries(ctx) }
    val scope = rememberCoroutineScope()
    BubbleCard("Workspace") {
        val list = entries
        if (list == null) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { FitzSpinner(36.dp) }
        else {
            val total = list.sumOf { it.bytes }
            // Size meter: one bar, coloured segments per entry.
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(CircleShape).background(c.surfaceRaised)) {
                list.take(6).forEach { e -> if (total > 0 && e.bytes > 0) Box(Modifier.weight(e.bytes.toFloat() / total).padding(vertical = 4.dp).background(c.accent.copy(alpha = 0.4f + 0.1f * (list.indexOf(e) % 4)))) }
            }
            Text("${list.size} items · ${Fmt.bytes(total)}", style = FitzType.mono, color = c.textSecondary)
            Gap(8.dp)
            if (list.isEmpty()) Text("Empty. Files Fitz writes during runs appear here.", style = FitzType.body, color = c.textSecondary)
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                list.forEach { e ->
                    SettingRow(e.file.name, subtitle = (if (e.file.isDirectory) "Folder · " else "") + Fmt.bytes(e.bytes)) {
                        FitzButton("Delete", style = ButtonStyle.GHOST, onClick = {
                            bubbles.confirm("Delete ${e.file.name}?", "It can't be recovered.", "Delete", danger = true) {
                                scope.launch { withContext(Dispatchers.IO) { e.file.deleteRecursively() }; version++ }
                            }
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun VoicePicker(close: () -> Unit) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val settings by Graph.settings.state.collectAsState()
    var voices by remember { mutableStateOf<List<String>?>(null) }
    DisposableEffect(Unit) {
        var tts: TextToSpeech? = null
        tts = TextToSpeech(ctx) { status ->
            voices = if (status == TextToSpeech.SUCCESS) runCatching {
                val lang = java.util.Locale.getDefault().language
                tts?.voices?.filter { it.locale.language == lang && !it.isNetworkConnectionRequired }?.map { it.name }?.sorted()
            }.getOrNull() ?: emptyList() else emptyList()
        }
        onDispose { runCatching { tts?.shutdown() } }
    }
    BubbleCard("Voice") {
        val list = voices
        SettingRow("System default", onClick = { Graph.settings.update { it.copy(ttsVoice = null) }; close() }) { if (settings.ttsVoice == null) Text("✓", color = c.good) }
        if (list == null) Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { FitzSpinner(32.dp) }
        else Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
            list.forEach { v ->
                SettingRow(v, onClick = { Graph.settings.update { it.copy(ttsVoice = v) }; close() }) { if (settings.ttsVoice == v) Text("✓", color = c.good) }
            }
        }
    }
}

@Composable
private fun LicencesBubble() {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val text by produceState<String?>(null) {
        value = withContext(Dispatchers.IO) {
            listOf("Fraunces" to "fonts/OFL-fraunces.txt", "Figtree" to "fonts/OFL-figtree.txt", "Martian Mono" to "fonts/OFL-martianmono.txt").joinToString("\n\n") { (n, f) ->
                "— $n —\n" + runCatching { ctx.assets.open(f).bufferedReader().readText() }.getOrDefault("SIL Open Font License 1.1")
            }
        }
    }
    BubbleCard("Licences") {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            Text(
                "Open-source software: AndroidX & Jetpack Compose, Kotlin, kotlinx.coroutines and kotlinx.serialization (Apache 2.0); OkHttp (Apache 2.0); jsoup (MIT); Material icons (Apache 2.0).",
                style = FitzType.label, color = c.textSecondary,
            )
            Gap(12.dp)
            val t = text
            if (t == null) FitzSpinner(32.dp) else Text(t, style = FitzType.code, color = c.textPrimary)
        }
    }
}


// ---- Voice (speech to text) ------------------------------------------------------------------------------

private fun engineName(e: io.github.rulermaster1.fitz.data.SttEngine) = when (e) {
    io.github.rulermaster1.fitz.data.SttEngine.AUTO -> "Auto"
    io.github.rulermaster1.fitz.data.SttEngine.ANDROID -> "Phone recogniser"
    io.github.rulermaster1.fitz.data.SttEngine.OPENAI -> "OpenAI"
    io.github.rulermaster1.fitz.data.SttEngine.GROQ -> "Groq Whisper"
    io.github.rulermaster1.fitz.data.SttEngine.GEMINI -> "Gemini"
}

private val ENGLISH_VARIANTS = listOf(
    "en-US" to "English (US)", "en-GB" to "English (UK)", "en-IN" to "English (India)", "en-PK" to "English (Pakistan)",
    "en-BD" to "English (Bangladesh)", "en-AU" to "English (Australia)", "en-CA" to "English (Canada)", "en-IE" to "English (Ireland)",
    "en-NZ" to "English (New Zealand)", "en-ZA" to "English (South Africa)", "en-NG" to "English (Nigeria)", "en-KE" to "English (Kenya)",
    "en-SG" to "English (Singapore)", "en-PH" to "English (Philippines)", "en-AE" to "English (UAE)",
)

private fun localeName(tag: String) = ENGLISH_VARIANTS.firstOrNull { it.first.equals(tag, true) }?.second ?: tag

@Composable
private fun VoiceSection() {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val bubbles = LocalBubbles.current
    val settings by Graph.settings.state.collectAsState()
    val names by Graph.secrets.names.collectAsState()
    val vocab by io.github.rulermaster1.fitz.voice.NounDictionary.store.state.collectAsState()
    val choice = remember(settings, names) { io.github.rulermaster1.fitz.voice.Transcriber.choose(settings) }
    val cleanup = remember(settings, names) { io.github.rulermaster1.fitz.voice.Cleanup.target(settings) }
    SettingsGroup("Voice", footer = "Speak naturally: names and words from your language are fine inside English. Teach spellings in Mind › Vocabulary.") {
        SettingRow("Speech engine", subtitle = engineName(settings.sttEngine) + " · " + choice.label +
            if (!choice.cloud && settings.sttEngine == io.github.rulermaster1.fitz.data.SttEngine.AUTO) " (add an OpenAI, Groq or Gemini key for cloud)" else "",
            onClick = { bubbles.show { close -> EnginePicker(close) } })
        RowDivider()
        SettingRow("Accent", subtitle = localeName(settings.sttLocale), onClick = { bubbles.show { close -> LocalePicker(close) } })
        RowDivider()
        SwitchRow("Clean up dictation with AI", settings.sttCleanup, { v -> Graph.settings.update { it.copy(sttCleanup = v) } },
            subtitle = if (cleanup == null) "Needs a model key in Models" else "Fixes misheard names, casing and punctuation · ${cleanup.second}")
        if (settings.sttCleanup) {
            RowDivider()
            SettingRow("Cleanup model", subtitle = (if (settings.sttCleanupProvider == null) "Fastest available · " else "") + (cleanup?.let { "${it.first.display} · ${it.second}" } ?: "None"),
                onClick = { bubbles.show { close -> CleanupModelPicker(close) } })
        }
        RowDivider()
        SettingRow("Vocabulary", subtitle = "${vocab.entries.size} ${if (vocab.entries.size == 1) "word" else "words"} of yours, plus apps, contacts and memories", onClick = { bubbles.snackbar("Open Mind › Vocabulary") })
        RowDivider()
        SwitchRow("Contact names", settings.sttUseContacts, { v ->
            if (!v) Graph.settings.update { it.copy(sttUseContacts = false) }
            else io.github.rulermaster1.fitz.ui.PermissionActivity.request(ctx, arrayOf(android.Manifest.permission.READ_CONTACTS)) { ok ->
                if (ok) { Graph.settings.update { it.copy(sttUseContacts = true) }; Graph.scope.launch { io.github.rulermaster1.fitz.voice.NounDictionary.refresh(force = true) } }
                else bubbles.snackbar("Contacts not allowed")
            }
        }, subtitle = "Names only, never numbers; stays on this phone except as recognition hints")
        RowDivider()
        SwitchRow("Learn words from my chats", settings.sttLearnFromChats, { v -> Graph.settings.update { it.copy(sttLearnFromChats = v) } }, subtitle = "Keeps names you type often, not the messages")
        RowDivider()
        SwitchRow("Review before sending", settings.sttReviewBeforeSend, { v -> Graph.settings.update { it.copy(sttReviewBeforeSend = v) } }, subtitle = "Dictation waits in the composer; your fixes teach Fitz")
        if (!choice.cloud) {
            RowDivider()
            SwitchRow("Prefer on-device", settings.sttPreferOffline, { v -> Graph.settings.update { it.copy(sttPreferOffline = v) } }, subtitle = "Phone recogniser works offline when it can")
        }
        RowDivider()
        val available = remember { SpeechRecognizer.isRecognitionAvailable(ctx) }
        SettingRow("Phone recogniser", subtitle = if (available) "Fallback when offline · system settings" else "None installed", onClick = {
            ctx.tryStart(Intent(AndroidSettings.ACTION_VOICE_INPUT_SETTINGS), Intent(AndroidSettings.ACTION_SETTINGS))
        })
        RowDivider()
        SwitchRow("Voice replies", settings.voiceReplies, { v -> Graph.settings.update { it.copy(voiceReplies = v) } }, subtitle = "Speak short answers aloud")
        RowDivider()
        SettingRow("Voice", subtitle = settings.ttsVoice ?: "System default", onClick = { bubbles.show { close -> VoicePicker(close) } })
    }
}

@Composable
private fun EnginePicker(close: () -> Unit) {
    val c = Fitz.colors
    val settings by Graph.settings.state.collectAsState()
    val names by Graph.secrets.names.collectAsState()
    var model by remember { mutableStateOf(settings.sttModel ?: "") }
    BubbleCard("Speech engine") {
        io.github.rulermaster1.fitz.data.SttEngine.entries.forEach { e ->
            val hasKey = remember(names) { io.github.rulermaster1.fitz.voice.Transcriber.hasKey(e) }
            val sub = when (e) {
                io.github.rulermaster1.fitz.data.SttEngine.AUTO -> "Best cloud engine with a key, else the phone"
                io.github.rulermaster1.fitz.data.SttEngine.ANDROID -> "Free, works offline, weakest with names"
                else -> (io.github.rulermaster1.fitz.voice.Transcriber.defaultModel(e) ?: "") + if (hasKey) " · key set" else " · needs a key in Models"
            }
            SettingRow(engineName(e), subtitle = sub, onClick = { Graph.settings.update { it.copy(sttEngine = e, sttModel = if (e != it.sttEngine) null else it.sttModel) }; close() }) {
                if (settings.sttEngine == e) Text("✓", color = c.good)
            }
        }
        if (settings.sttEngine in setOf(io.github.rulermaster1.fitz.data.SttEngine.OPENAI, io.github.rulermaster1.fitz.data.SttEngine.GROQ, io.github.rulermaster1.fitz.data.SttEngine.GEMINI)) {
            Gap(8.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                FitzTextField(model, { model = it }, Modifier.weight(1f), placeholder = io.github.rulermaster1.fitz.voice.Transcriber.defaultModel(settings.sttEngine) ?: "Model", mono = true)
                HSpace(8.dp)
                FitzButton("Save", style = ButtonStyle.SOFT, onClick = { Graph.settings.update { it.copy(sttModel = model.trim().ifEmpty { null }) }; close() })
            }
        }
    }
}

@Composable
private fun LocalePicker(close: () -> Unit) {
    val c = Fitz.colors
    val settings by Graph.settings.state.collectAsState()
    var custom by remember { mutableStateOf("") }
    BubbleCard("Accent") {
        Text("Recognition is English; pick the closest accent. Words from your language go in Vocabulary.", style = FitzType.label, color = c.textSecondary)
        Gap(8.dp)
        Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
            ENGLISH_VARIANTS.forEach { (tag, name) ->
                SettingRow(name, subtitle = tag, onClick = { Graph.settings.update { it.copy(sttLocale = tag) }; close() }) {
                    if (settings.sttLocale.equals(tag, true)) Text("✓", color = c.good)
                }
            }
        }
        Gap(8.dp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitzTextField(custom, { custom = it }, Modifier.weight(1f), placeholder = "Other tag, e.g. en-MY", mono = true)
            HSpace(8.dp)
            FitzButton("Use", style = ButtonStyle.SOFT, enabled = Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*$").matches(custom.trim()), onClick = {
                Graph.settings.update { it.copy(sttLocale = custom.trim()) }; close()
            })
        }
    }
}

@Composable
private fun CleanupModelPicker(close: () -> Unit) {
    val c = Fitz.colors
    val settings by Graph.settings.state.collectAsState()
    val names by Graph.secrets.names.collectAsState()
    val providers = remember(names) { io.github.rulermaster1.fitz.llm.ProviderId.entries.filter { it.needsKey && Graph.llm.hasKey(it) } }
    var model by remember { mutableStateOf(settings.sttCleanupModel ?: "") }
    BubbleCard("Cleanup model") {
        Text("A small fast model works best: it runs after every dictation with a 3 s budget.", style = FitzType.label, color = c.textSecondary)
        Gap(8.dp)
        SettingRow("Fastest available", subtitle = io.github.rulermaster1.fitz.voice.Cleanup.target(settings.copy(sttCleanupProvider = null))?.let { "${it.first.display} · ${it.second}" } ?: "No keys",
            onClick = { Graph.settings.update { it.copy(sttCleanupProvider = null, sttCleanupModel = null) }; close() }) {
            if (settings.sttCleanupProvider == null) Text("✓", color = c.good)
        }
        providers.forEach { p ->
            SettingRow(p.display, subtitle = io.github.rulermaster1.fitz.voice.Cleanup.fastModel(p), onClick = {
                Graph.settings.update { it.copy(sttCleanupProvider = p, sttCleanupModel = null) }; model = ""
            }) { if (settings.sttCleanupProvider == p) Text("✓", color = c.good) }
        }
        settings.sttCleanupProvider?.let { p ->
            Gap(8.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                FitzTextField(model, { model = it }, Modifier.weight(1f), placeholder = io.github.rulermaster1.fitz.voice.Cleanup.fastModel(p), mono = true)
                HSpace(8.dp)
                FitzButton("Save", style = ButtonStyle.SOFT, onClick = { Graph.settings.update { it.copy(sttCleanupModel = model.trim().ifEmpty { null }) }; close() })
            }
        }
    }
}
