@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.rulermaster1.fitz.ui.hub

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.SecretStore
import io.github.rulermaster1.fitz.data.now
import io.github.rulermaster1.fitz.llm.ProviderId
import io.github.rulermaster1.fitz.ui.components.FitzSpinner
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.FitzIconButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.FitzTextField
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.GummySwitch
import io.github.rulermaster1.fitz.ui.components.BowColors
import io.github.rulermaster1.fitz.ui.components.bowColors
import io.github.rulermaster1.fitz.ui.components.drawBow
import io.github.rulermaster1.fitz.ui.components.rememberBowPaths
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class OnbStep { HELLO, BRAIN, HANDS, BUTTON, LAND }

/**
 * F1 — one continuous scene: the arch draws itself, each completed step lights another spectrum segment and the
 * pill drops in at the end. [onDone] receives true when Fitz was summoned (the Hub can finish).
 */
@Composable
fun Onboarding(onDone: (summoned: Boolean) -> Unit) {
    val ctx = LocalContext.current
    val c = Fitz.colors
    var step by remember { mutableStateOf(OnbStep.HELLO) }
    val done = remember { mutableStateListOf<OnbStep>() }
    fun complete(s: OnbStep) { if (s !in done) done.add(s) }
    LaunchedEffect(Unit) {
        if (Health.providerOk()) complete(OnbStep.BRAIN)
        if (Health.accessibilityEnabled(ctx)) complete(OnbStep.HANDS)
        if (Health.assistantHeld(ctx)) complete(OnbStep.BUTTON)
    }
    SafeBackHandler(enabled = step != OnbStep.HELLO) { step = OnbStep.entries[step.ordinal - 1] }

    Column(Modifier.fillMaxSize().hubSafePadding().imePadding()) {
        Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
            OnboardBow(lit = done.count { it != OnbStep.LAND }, landed = step == OnbStep.LAND || step == OnbStep.HELLO, modifier = Modifier.size(width = if (step == OnbStep.HELLO) 168.dp else 112.dp, height = if (step == OnbStep.HELLO) 100.dp else 66.dp))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.Center) {
            if (step != OnbStep.HELLO && step != OnbStep.LAND) Text("${step.ordinal} of 3", style = FitzType.mono, color = c.textMuted)
        }
        val reduce = LocalReduceMotion.current
        AnimatedContent(
            step,
            transitionSpec = {
                if (reduce) fadeIn(tween(150)) togetherWith fadeOut(tween(150))
                else (slideInVertically(Motion.bounceOffset) { it / 6 } + fadeIn(tween(200))) togetherWith (slideOutVertically(Motion.snapOffset) { -it / 8 } + fadeOut(tween(140)))
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "onb",
        ) { s ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
                    when (s) {
                        OnbStep.HELLO -> HelloStep { complete(OnbStep.HELLO); step = OnbStep.BRAIN }
                        OnbStep.BRAIN -> BrainStep(alreadyOk = OnbStep.BRAIN in done, onNext = { complete(OnbStep.BRAIN); step = OnbStep.HANDS }, onSkip = { step = OnbStep.HANDS })
                        OnbStep.HANDS -> HandsStep(onNext = { complete(OnbStep.HANDS); step = OnbStep.BUTTON }, onSkip = { step = OnbStep.BUTTON })
                        OnbStep.BUTTON -> ButtonStep(onNext = { ok -> if (ok) complete(OnbStep.BUTTON); step = OnbStep.LAND })
                        OnbStep.LAND -> LandStep(onDone)
                    }
                }
            }
        }
    }
}

/**
 * The onboarding bow (§13): a faint line bow from the start; each finished step unfolds the wings a quarter
 * further (Bounce); when Fitz [landed] the knot pops in.
 */
@Composable
private fun OnboardBow(lit: Int, landed: Boolean, modifier: Modifier = Modifier) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val paths = rememberBowPaths()
    val colors = bowColors()
    val trace = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) { trace.animateTo(1f, tween(520, easing = LinearEasing)) }
    val unfold by animateFloatAsState(if (landed) 1f else (0.25f + 0.75f * lit / 4f), if (reduce) tween(150) else Motion.bounce(), label = "unfold")
    val knot = remember { Animatable(if (landed) 1f else 0f) }
    LaunchedEffect(landed, lit) {
        val target = if (landed) 1f else if (lit > 0) 0.55f else 0f
        knot.animateTo(target, if (reduce) tween(150) else Motion.jelly())
    }
    Canvas(modifier.semantics { contentDescription = "Fitz, $lit of 4 steps done" }) {
        drawBow(paths, BowColors.mono(c.textMuted.copy(alpha = 0.45f)), outline = Stroke(1.5.dp.toPx()), trace = trace.value)
        drawBow(paths, colors, unfold = unfold, knotScale = knot.value, alpha = if (lit == 0 && !landed) 0f else 1f)
    }
}

@Composable
private fun StepTitle(title: String, sub: String) {
    val c = Fitz.colors
    Text(title, style = FitzType.display, color = c.textPrimary)
    Spacer(Modifier.height(6.dp))
    Text(sub, style = FitzType.body, color = c.textSecondary)
    Spacer(Modifier.height(22.dp))
}

@Composable
private fun HelloStep(onStart: () -> Unit) {
    val c = Fitz.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(8.dp))
        Text("fitz", style = FitzType.hero.copy(fontSize = FitzType.hero.fontSize * 1.3f), color = c.textPrimary)
        Spacer(Modifier.height(10.dp))
        Text("Hold. Ask. Handled.", style = FitzType.display, color = c.textPrimary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text("An assistant that lives over your screen and uses your apps for you — visibly, and only when you ask.", style = FitzType.body, color = c.textSecondary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(40.dp))
        FitzButton("Start", onClick = onStart, style = ButtonStyle.SPECTRUM, modifier = Modifier.width(200.dp))
        Spacer(Modifier.height(12.dp))
        Text("Takes about a minute", style = FitzType.caption, color = c.textMuted)
    }
}

@Composable
private fun BrainStep(alreadyOk: Boolean, onNext: () -> Unit, onSkip: () -> Unit) {
    val c = Fitz.colors
    val bubbles = LocalBubbles.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf<ProviderId?>(null) }
    var baseUrl by remember { mutableStateOf(ProviderId.CUSTOM.defaultBaseUrl) }
    var testing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var connected by remember { mutableStateOf<ProviderId?>(if (alreadyOk) Graph.settings.value.provider else null) }
    var latency by remember { mutableStateOf<Long?>(null) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var chosen by remember { mutableStateOf(Graph.settings.value.model) }
    val detected = remember(key) { if (key.length >= 6) runCatching { Graph.llm.detectProvider(key.trim()) }.getOrNull() else null }
    val provider = manual ?: detected

    StepTitle("Give it a brain", "Paste an API key from any AI provider. Fitz talks only to the provider you choose; the key stays encrypted on this phone.")

    if (connected == null) {
        FitzTextField(key, { key = it; error = null }, Modifier.fillMaxWidth(), placeholder = "Paste your API key", secret = true, mono = true)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (provider != null) {
                StatusDot(c.good)
                HSpace(8.dp)
                Text(if (manual != null) provider.display else "Looks like ${provider.display}", style = FitzType.label, color = c.textPrimary, modifier = Modifier.weight(1f))
            } else Text(if (key.isBlank()) "We'll recognise the provider from the key" else "Couldn't tell the provider — pick it", style = FitzType.label, color = c.textMuted, modifier = Modifier.weight(1f))
            FitzChip("Other provider", onClick = {
                bubbles.show { close ->
                    BubbleCard("Choose provider") {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            ProviderId.entries.forEach { p ->
                                SettingRow(p.display, subtitle = if (p == ProviderId.CUSTOM) "Ollama, LM Studio, vLLM…" else null, onClick = { manual = p; close() })
                            }
                        }
                    }
                }
            })
        }
        if (provider == ProviderId.CUSTOM) {
            Spacer(Modifier.height(10.dp))
            FitzTextField(baseUrl, { baseUrl = it }, Modifier.fillMaxWidth(), placeholder = "Base URL (…/v1)", mono = true)
        }
        if (error != null) {
            Spacer(Modifier.height(10.dp))
            Text(error!!, style = FitzType.label, color = c.bad)
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            FitzButton(
                if (testing) "Checking" else "Connect",
                loading = testing,
                enabled = provider != null && (key.isNotBlank() || provider == ProviderId.CUSTOM),
                onClick = {
                    val p = provider ?: return@FitzButton
                    testing = true; error = null
                    scope.launch {
                        val url = if (p == ProviderId.CUSTOM) baseUrl.trim() else null
                        val res = runCatching { Graph.llm.test(p, key.trim(), url) }.getOrElse { Result.failure(it) }
                        res.onSuccess { ms ->
                            if (key.isNotBlank()) Graph.secrets.set(SecretStore.providerKey(p), key.trim())
                            Graph.settings.update { s ->
                                s.copy(provider = p, providers = s.providers + (p to s.configFor(p).copy(lastValidatedAt = now(), lastLatencyMs = ms, baseUrl = url ?: s.configFor(p).baseUrl)))
                            }
                            latency = ms
                            connected = p
                            models = runCatching { Graph.llm.models(p, refresh = true).map { it.id } }.getOrDefault(emptyList())
                            val def = p.defaultModel
                            chosen = when { def in models -> def; models.isNotEmpty() -> models.first(); else -> def }
                            Graph.settings.update { s -> s.copy(providers = s.providers + (p to s.configFor(p).copy(model = chosen))) }
                        }.onFailure { e -> error = "${e.message ?: "That key didn't work"}. Check it and try again." }
                        testing = false
                    }
                },
            )
            FitzButton("Skip", onClick = onSkip, style = ButtonStyle.GHOST)
        }
    } else {
        val p = connected!!
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(c.good, size = 10.dp); HSpace(10.dp)
            Text("Connected to ${p.display}", style = FitzType.title, color = c.textPrimary, modifier = Modifier.weight(1f))
            latency?.let { Text("$it ms", style = FitzType.mono, color = c.textMuted) }
        }
        Spacer(Modifier.height(18.dp))
        Text("Default model", style = FitzType.label, color = c.textMuted)
        Spacer(Modifier.height(8.dp))
        val shown = remember(models, chosen) { (listOf(chosen) + models).distinct().filter { it.isNotBlank() }.take(8) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shown.forEach { m ->
                FitzChip(m, selected = m == chosen, onClick = {
                    chosen = m
                    Graph.settings.update { s -> s.copy(providers = s.providers + (p to s.configFor(p).copy(model = m))) }
                })
            }
        }
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FitzButton("Continue", onClick = onNext)
            FitzButton("Use another key", onClick = { connected = null; key = "" }, style = ButtonStyle.GHOST)
        }
    }
}

@Composable
private fun HandsStep(onNext: () -> Unit, onSkip: () -> Unit) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val tick = rememberResumeTick()
    var on by remember { mutableStateOf(Health.accessibilityEnabled(ctx)) }
    LaunchedEffect(tick) {
        while (!on) { on = Health.accessibilityEnabled(ctx); if (!on) delay(1000) }
        delay(700); onNext()
    }
    val provider = Graph.settings.value.provider.display
    StepTitle("Give it hands", "Fitz uses Android's accessibility service to see the screen and tap for you.")
    Bullet("It reads what's on screen and taps, types and swipes — only while doing something you asked, and every touch is drawn so you can see it.")
    Bullet("What it reads goes only to $provider, your chosen provider. Password fields are never read.")
    Spacer(Modifier.height(24.dp))
    if (on) {
        Row(verticalAlignment = Alignment.CenterVertically) { StatusDot(c.good, size = 10.dp); HSpace(10.dp); Text("Hands on", style = FitzType.title, color = c.textPrimary) }
    } else {
        FitzButton("Open Accessibility settings", onClick = { ctx.tryStart(Health.accessibilityIntent(ctx)) }, style = ButtonStyle.SOLID)
        Spacer(Modifier.height(10.dp))
        Text("Find Fitz under Installed apps or Downloaded apps, turn it on, then come back.", style = FitzType.label, color = c.textMuted)
        Spacer(Modifier.height(16.dp))
        FitzButton("Skip for now", onClick = onSkip, style = ButtonStyle.GHOST)
    }
}

@Composable
private fun Bullet(text: String) {
    val c = Fitz.colors
    Row(Modifier.padding(vertical = 6.dp)) {
        Box(Modifier.padding(top = 8.dp)) { StatusDot(c.accent, size = 7.dp) }
        HSpace(12.dp)
        Text(text, style = FitzType.body, color = c.textPrimary)
    }
}

@Composable
private fun ButtonStep(onNext: (Boolean) -> Unit) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val nav = LocalHubNav.current
    val tick = rememberResumeTick()
    var held by remember { mutableStateOf(Health.assistantHeld(ctx)) }
    LaunchedEffect(tick) { held = Health.assistantHeld(ctx) }
    val request = rememberAssistantRequester { held = it }
    val overlayVisible by Graph.overlayVisible.collectAsState()
    val startPing = remember { nav.assistPing }
    var summoned by remember { mutableStateOf(false) }
    LaunchedEffect(overlayVisible, nav.assistPing) { if (overlayVisible || nav.assistPing > startPing) summoned = true }

    StepTitle("Give it a button", "Make Fitz your phone's assistant, so holding the side key brings it up over any app.")
    SettingsGroup(null) {
        SettingRow("Default assistant", subtitle = if (held) "Fitz is your digital assistant" else "Choose Fitz as the digital assistant app",
            leading = { StatusDot(if (held) c.good else c.warn, size = 10.dp) }) {
            if (!held) FitzButton("Set", onClick = request, style = ButtonStyle.SOFT)
        }
    }
    Spacer(Modifier.height(16.dp))
    SideKeyGuide()
    Spacer(Modifier.height(22.dp))
    AnimatedContent(summoned, label = "summoned") { ok ->
        if (!ok) Row(verticalAlignment = Alignment.CenterVertically) {
            FitzSpinner(28.dp); HSpace(12.dp)
            Text("Now hold the side key", style = FitzType.headline, color = c.textPrimary)
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(c.good, size = 10.dp); HSpace(10.dp)
            Text("That's the one. Where is the key?", style = FitzType.title, color = c.textPrimary)
        }
    }
    Spacer(Modifier.height(16.dp))
    val s by Graph.settings.state.collectAsState()
    SettingsGroup(null) {
        SettingRow(
            "Side key position",
            subtitle = "${if (s.summonOriginSide == io.github.rulermaster1.fitz.data.ScreenSide.LEFT) "Left" else "Right"} edge · ${(s.summonOriginY * 100 + 0.5f).toInt()} % · the ripple starts here",
            onClick = { OriginCalibration.open = true },
        ) { FitzButton("Set", onClick = { OriginCalibration.open = true }, style = ButtonStyle.SOFT) }
    }
    Spacer(Modifier.height(22.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FitzButton("Continue", onClick = { onNext(held || summoned) })
        if (!held && !summoned) FitzButton("Skip", onClick = { onNext(false) }, style = ButtonStyle.GHOST)
    }
}

@Composable
private fun LandStep(onDone: (Boolean) -> Unit) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val picked = remember { mutableStateListOf(Starters.morningBrief.id) }
    StepTitle("Hold. Ask. Handled.", "Pick a few Actions to start with. You can change their instructions and times later.")
    SettingsGroup(null) {
        Starters.all.forEachIndexed { i, r ->
            if (i > 0) RowDivider()
            val on = r.id in picked
            SettingRow(
                r.name, subtitle = r.description,
                leading = { Text(r.emoji, style = FitzType.headline) },
                onClick = { if (on) picked.remove(r.id) else picked.add(r.id) },
            ) { GummySwitch(on, { v -> if (v) picked.add(r.id) else picked.remove(r.id) }) }
        }
    }
    Spacer(Modifier.height(10.dp))
    Text("Skipped steps wait for you under System › Health.", style = FitzType.caption, color = c.textMuted)
    Spacer(Modifier.height(26.dp))
    FitzButton("Start using Fitz", style = ButtonStyle.SPECTRUM, modifier = Modifier.fillMaxWidth(), onClick = {
        Starters.all.filter { it.id in picked }.forEach { r -> if (Graph.routines.get(r.id) == null) Graph.routines.upsert(r) }
        Graph.settings.update { it.copy(onboarded = true) }
        if (Graph.overlay != null) {
            Graph.summon(ctx, RunSource.LAUNCHER)
            onDone(true)
        } else onDone(false)
    })
    Spacer(Modifier.height(8.dp))
    AnimatedVisibility(Graph.overlay == null) {
        Text("Fitz will open the Hub until its accessibility service is on.", style = FitzType.caption, color = c.textMuted)
    }
}

