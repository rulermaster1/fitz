package io.github.rulermaster1.fitz.ui.hub

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.ui.HubActivity
import io.github.rulermaster1.fitz.ui.components.FitzIconButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.history.HistoryScreen
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum

/** Deep links into the Hub. Tabs: "actions" | "applets" | "mind" | "models" | "system" (+ "history"). */
object HubLinks {
    fun open(context: Context, tab: String? = null, routineId: String? = null, appletId: String? = null) {
        context.startActivity(intent(context, tab, routineId, appletId))
    }

    fun intent(context: Context, tab: String? = null, routineId: String? = null, appletId: String? = null): Intent =
        Intent(context, HubActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(HubActivity.EXTRA_OPEN_HUB, true)
            .apply {
                if (tab != null) putExtra(HubActivity.EXTRA_TAB, tab)
                if (routineId != null) putExtra(HubActivity.EXTRA_ROUTINE, routineId)
                if (appletId != null) putExtra(HubActivity.EXTRA_APPLET, appletId)
            }
}

sealed interface HubScreen {
    data class EditAction(val routineId: String?, val draft: Routine? = null) : HubScreen
    data class AppletDetail(val appletId: String) : HubScreen
    data object History : HubScreen
    /** "Your reports" list (bugs, change and feature requests with GitHub status). */
    data object Reports : HubScreen
    data class ReportEditor(val reportId: String) : HubScreen
}

enum class HubTab(val key: String, val label: String, val icon: ImageVector) {
    ACTIONS("actions", "Actions", FitzIcons.Actions),
    APPLETS("applets", "Applets", FitzIcons.Applets),
    MIND("mind", "Mind", FitzIcons.Memory),
    MODELS("models", "Models", FitzIcons.Key),
    SYSTEM("system", "System", FitzIcons.SettingsFull),
}

@Stable
class HubNav {
    var tab by mutableStateOf(HubTab.ACTIONS)
    val stack = mutableStateListOf<HubScreen>()
    /** Bumped whenever an ASSIST intent reaches the Hub (onboarding: "Now hold the side key"). */
    var assistPing by mutableStateOf(0)

    fun push(s: HubScreen) { stack.add(s) }
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }

    fun apply(i: Intent?) {
        if (i == null) return
        if (i.action == Intent.ACTION_ASSIST || i.action == HubActivity.ACTION_SUMMON) assistPing++
        val tabKey = i.getStringExtra(HubActivity.EXTRA_TAB)
        if (tabKey == "history") { stack.clear(); push(HubScreen.History) }
        else if (tabKey == io.github.rulermaster1.fitz.reports.ReportLinks.TAB) { tab = HubTab.SYSTEM; stack.clear(); push(HubScreen.Reports) }
        else HubTab.entries.firstOrNull { it.key == tabKey }?.let { tab = it; stack.clear() }
        i.getStringExtra(HubActivity.EXTRA_ROUTINE)?.let { tab = HubTab.ACTIONS; stack.clear(); push(HubScreen.EditAction(it)) }
        i.getStringExtra(HubActivity.EXTRA_APPLET)?.let { tab = HubTab.APPLETS; stack.clear(); push(HubScreen.AppletDetail(it)) }
        i.getStringExtra(io.github.rulermaster1.fitz.reports.ReportLinks.EXTRA_REPORT)?.let {
            i.removeExtra(io.github.rulermaster1.fitz.reports.ReportLinks.EXTRA_REPORT)
            tab = HubTab.SYSTEM; stack.clear(); push(HubScreen.Reports); push(HubScreen.ReportEditor(it))
        }
    }
}

val LocalHubNav = staticCompositionLocalOf { HubNav() }

/** Hub callbacks that need the Activity. */
class HubHost(val finish: () -> Unit)
val LocalHubHost = staticCompositionLocalOf { HubHost {} }

/** Opens a conversation in the overlay over the launcher (finishing the Hub), or explains why it can't. */
fun openConversationFromHub(ctx: Context, conversationId: String?, bubbles: BubbleState, host: HubHost) {
    if (Graph.overlay != null) {
        Graph.summon(ctx, RunSource.LAUNCHER, conversationId)
        host.finish()
    } else {
        bubbles.snackbar("Turn on Fitz in Accessibility to open chats", "Fix") {
            ctx.tryStart(Health.accessibilityIntent(ctx))
        }
    }
}

@Composable
fun HubRoot(nav: HubNav, onFinish: () -> Unit) {
    val c = Fitz.colors
    val settings by Graph.settings.state.collectAsState()
    val host = remember { HubHost(onFinish) }
    CompositionLocalProvider(LocalHubNav provides nav, LocalHubHost provides host) {
        Box(Modifier.fillMaxSize()) {
            BubbleHost(Modifier.fillMaxSize().background(c.ink)) {
                if (!settings.onboarded) {
                    Onboarding(onDone = { summoned -> if (summoned) onFinish() })
                } else HubMain(nav, host)
            }
            OriginCalibratorHost()
        }
    }
}

@Composable
private fun HubMain(nav: HubNav, host: HubHost) {
    val c = Fitz.colors
            LaunchedEffect(Unit) { DataOps.applyRetention() }
            CrashPrompt()
            WhatsNewEffect()
            Box(Modifier.fillMaxSize()) {
                val reduce = LocalReduceMotion.current
                AnimatedContent(
                    nav.tab,
                    transitionSpec = {
                        val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                        if (reduce) fadeIn(tween(150)) togetherWith fadeOut(tween(150))
                        else (slideInHorizontally(Motion.snapOffset) { it / 8 * dir } + fadeIn(tween(160))) togetherWith
                            (slideOutHorizontally(Motion.snapOffset) { -it / 8 * dir } + fadeOut(tween(120)))
                    },
                    label = "tab",
                    modifier = Modifier.imePadding(),
                ) { tab ->
                    when (tab) {
                        HubTab.ACTIONS -> ActionsTab()
                        HubTab.APPLETS -> AppletsTab()
                        HubTab.MIND -> MindTab()
                        HubTab.MODELS -> ModelsTab()
                        HubTab.SYSTEM -> SystemTab()
                    }
                }
                Dock(nav.tab, { nav.tab = it }, Modifier.align(Alignment.BottomCenter))

                val top = nav.stack.lastOrNull()
                SafeBackHandler(enabled = top != null) { nav.pop() }
                AnimatedContent(
                    top,
                    transitionSpec = {
                        if (reduce) fadeIn(tween(150)) togetherWith fadeOut(tween(150))
                        else if (targetState != null && (initialState == null || nav.stack.size > 0))
                            (slideInHorizontally(Motion.bounceOffset) { it } + fadeIn(tween(120))) togetherWith fadeOut(tween(160))
                        else fadeIn(tween(120)) togetherWith (slideOutHorizontally(Motion.snapOffset) { it } + fadeOut(tween(160)))
                    },
                    label = "stack",
                ) { screen ->
                    if (screen != null) Box(Modifier.fillMaxSize().background(c.ink)) {
                        when (screen) {
                            is HubScreen.EditAction -> Box(Modifier.hubSafePadding()) {
                                ActionEditor(screen.routineId, screen.draft, onClose = { nav.pop() })
                            }
                            is HubScreen.AppletDetail -> AppletDetail(screen.appletId, onClose = { nav.pop() })
                            HubScreen.Reports -> Box(Modifier.hubSafePadding()) { ReportsScreen(onClose = { nav.pop() }) }
                            is HubScreen.ReportEditor -> Box(Modifier.hubSafePadding()) { ReportEditorScreen(screen.reportId, onClose = { nav.pop() }) }
                            HubScreen.History -> {
                                val ctx = LocalContext.current
                                val bubbles = LocalBubbles.current
                                Box(Modifier.hubSafePadding()) {
                                    HistoryScreen(
                                        currentConversationId = null, originPackage = null,
                                        onOpen = { openConversationFromHub(ctx, it, bubbles, host) },
                                        onNewChat = { openConversationFromHub(ctx, null, bubbles, host) },
                                        onClose = { nav.pop() }, inOverlay = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
}

/** Common top-right header actions (History). */
@Composable
fun RowScope.HubHeaderActions() {
    val nav = LocalHubNav.current
    FitzIconButton(FitzIcons.History, "History", onClick = { nav.push(HubScreen.History) }, size = 44.dp)
}

/** Content padding for tab lists: status bar on top, dock + nav bar at the bottom. */
@Composable
fun tabPadding(): PaddingValues {
    // System bars ∪ display cutout, so headers never sit under a punch-hole camera (either orientation).
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
    return PaddingValues(
        start = safe.calculateStartPadding(dir) + 20.dp, end = safe.calculateEndPadding(dir) + 20.dp,
        top = safe.calculateTopPadding() + 12.dp, bottom = safe.calculateBottomPadding() + 112.dp,
    )
}

/** Floating dock: selected icon stretches 1.25× vertically then Jelly; a spectrum dot slides under (Bounce). */
@Composable
private fun Dock(selected: HubTab, onSelect: (HubTab) -> Unit, modifier: Modifier = Modifier) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val dotPos by animateFloatAsState(selected.ordinal.toFloat(), if (reduce) Motion.reduced() else Motion.bounce(), label = "dot")
    Box(modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(bottom = 12.dp, start = 16.dp, end = 16.dp)) {
        BoxWithConstraints(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().height(68.dp)
                .clip(FitzShapes.pill)
                .background(c.surfaceRaised)
                .border(1.dp, c.hairline, FitzShapes.pill)
                .padding(horizontal = 6.dp),
        ) {
            val w = maxWidth / HubTab.entries.size
            Box(
                Modifier.offset(x = w * dotPos + w / 2 - 3.dp, y = 56.dp).size(6.dp).clip(CircleShape)
                    .background(Brush.linearGradient(Spectrum.stops)),
            )
            Row(Modifier.fillMaxSize()) {
                HubTab.entries.forEach { t ->
                    val on = t == selected
                    val stretch = remember { Animatable(1f) }
                    LaunchedEffect(on) {
                        if (on && !reduce) { stretch.snapTo(1.25f); stretch.animateTo(1f, Motion.jelly()) }
                    }
                    Column(
                        Modifier.weight(1f).fillMaxSize().clip(FitzShapes.pill)
                            .semantics { this.selected = on }
                            .pressable(t.label, role = Role.Tab) { onSelect(t) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            t.icon, null,
                            tint = if (on) c.textPrimary else c.textMuted,
                            modifier = Modifier.size(24.dp).graphicsLayer { scaleY = stretch.value; transformOrigin = TransformOrigin(0.5f, 1f) },
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(t.label, style = FitzType.caption, color = if (on) c.textPrimary else c.textMuted)
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}
