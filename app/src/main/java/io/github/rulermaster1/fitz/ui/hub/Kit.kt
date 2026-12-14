package io.github.rulermaster1.fitz.ui.hub

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.GlassSurface
import io.github.rulermaster1.fitz.ui.components.GummySwitch
import io.github.rulermaster1.fitz.ui.components.MenuItem
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

// ---------------------------------------------------------------------------------------------
// Hosting context: Hub (opaque Activity) vs overlay (glass, no Activity-only APIs)
// ---------------------------------------------------------------------------------------------

/** True when composed inside an accessibility-overlay window (glass surfaces, no Dialogs). */
val LocalInOverlay = compositionLocalOf { true }

/** BackHandler that is a no-op where no OnBackPressedDispatcherOwner exists (overlay windows). */
@Composable
fun SafeBackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    if (LocalOnBackPressedDispatcherOwner.current != null) BackHandler(enabled, onBack)
}

/** Safe-area padding for full Hub screens: system bars ∪ display cutout (keeps headers clear of a punch-hole camera). */
@Composable
fun Modifier.hubSafePadding(): Modifier = this.windowInsetsPadding(
    androidx.compose.foundation.layout.WindowInsets.systemBars.union(androidx.compose.foundation.layout.WindowInsets.displayCutout),
)

/** Squish + accessibility semantics (role, click label). */
fun Modifier.pressable(label: String? = null, role: Role = Role.Button, onLongPress: (() -> Unit)? = null, onClick: () -> Unit): Modifier =
    this
        .semantics(mergeDescendants = true) {
            this.role = role
            onClick(label) { onClick(); true }
        }
        .squish(onLongPress = onLongPress, onClick = onClick)

// ---------------------------------------------------------------------------------------------
// Bubbles: in-composition modals / menus / snackbars (Bubble Pop). Work inside overlay windows.
// ---------------------------------------------------------------------------------------------

class BubbleLayer internal constructor(
    val id: Long,
    val anchor: Offset?,
    val dismissible: Boolean,
    val content: @Composable (dismiss: () -> Unit) -> Unit,
) {
    val vis = MutableTransitionState(false).apply { targetState = true }
}

data class Snack(val id: Long, val text: String, val action: String?, val onAction: (() -> Unit)?)

@Stable
class BubbleState {
    internal val layers = mutableStateListOf<BubbleLayer>()
    internal var snack by mutableStateOf<Snack?>(null)
    internal var hostOrigin: Offset = Offset.Zero
    internal var scope: CoroutineScope? = null
    private var seq = 0L
    private var snackJob: Job? = null

    val isShowing: Boolean get() = layers.any { it.vis.targetState }

    /** Show a bubble. [anchor] is a root-coordinate point (menus pop from it); null = centred modal. */
    fun show(anchor: Offset? = null, dismissible: Boolean = true, content: @Composable (dismiss: () -> Unit) -> Unit): Long {
        val l = BubbleLayer(++seq, anchor, dismissible, content)
        layers.add(l)
        return l.id
    }

    fun dismiss(id: Long? = null) {
        val l = (if (id == null) layers.lastOrNull { it.vis.targetState } else layers.firstOrNull { it.id == id }) ?: return
        l.vis.targetState = false
        scope?.launch { delay(180); layers.remove(l) } ?: layers.remove(l)
    }

    fun dismissAll() { layers.toList().forEach { dismiss(it.id) } }

    fun menu(anchor: Offset?, items: List<MenuItem>) = show(anchor) { close -> MenuCard(items, close) }

    fun confirm(title: String, message: String, confirmLabel: String, danger: Boolean = false, cancelLabel: String = "Not yet", onConfirm: () -> Unit) =
        show { close ->
            BubbleCard(title) {
                Text(message, style = FitzType.body, color = Fitz.colors.textSecondary)
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                    FitzButton(cancelLabel, onClick = close, style = ButtonStyle.GHOST)
                    FitzButton(confirmLabel, onClick = { close(); onConfirm() }, style = if (danger) ButtonStyle.DANGER else ButtonStyle.SOLID)
                }
            }
        }

    fun snackbar(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
        val s = Snack(++seq, text, action, onAction)
        snack = s
        snackJob?.cancel()
        snackJob = scope?.launch { delay(if (action != null) 5000 else 2600); if (snack?.id == s.id) snack = null }
    }
}

val LocalBubbles = staticCompositionLocalOf<BubbleState> { BubbleState() }

@Composable
fun rememberBubbleState(): BubbleState {
    val scope = rememberCoroutineScope()
    return remember { BubbleState() }.also { it.scope = scope }
}

/** Hosts bubbles over [content]. Provides [LocalBubbles]. */
@Composable
fun BubbleHost(modifier: Modifier = Modifier, state: BubbleState = rememberBubbleState(), content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalBubbles provides state) {
        Box(modifier.onGloballyPositioned { state.hostOrigin = it.positionInRoot() }) {
            content()
            val top = state.layers.lastOrNull { it.vis.targetState }
            SafeBackHandler(enabled = top != null) { if (top?.dismissible == true) state.dismiss(top.id) }
            state.layers.forEach { layer ->
                androidx.compose.runtime.key(layer.id) {
                    val scrimA by animateFloatAsState(if (layer.vis.targetState) 1f else 0f, tween(160), label = "scrim")
                    Box(
                        Modifier.fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.22f * scrimA))
                            .pointerInput(layer.id) { detectTapGestures { if (layer.dismissible) state.dismiss(layer.id) } },
                    )
                    val dismiss = { state.dismiss(layer.id) }
                    if (layer.anchor == null) {
                        Box(Modifier.fillMaxSize().imePadding().padding(12.dp), contentAlignment = Alignment.Center) {
                            AnimatedVisibility(layer.vis, enter = Motion.bubblePopIn(), exit = Motion.bubblePopOut()) {
                                Box(Modifier.widthIn(max = 460.dp).pointerInput(Unit) { detectTapGestures { } }) { layer.content(dismiss) }
                            }
                        }
                    } else {
                        AnchoredBubble(layer.anchor - state.hostOrigin) { origin ->
                            AnimatedVisibility(layer.vis, enter = Motion.bubblePopIn(origin), exit = Motion.bubblePopOut(origin)) {
                                Box(Modifier.pointerInput(Unit) { detectTapGestures { } }) { layer.content(dismiss) }
                            }
                        }
                    }
                }
            }
            val snack = state.snack
            AnimatedVisibility(
                snack != null,
                enter = slideInVertically(Motion.bounceOffset) { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp).padding(bottom = 64.dp),
            ) {
                val s = remember { mutableStateOf(snack) }.apply { if (snack != null) value = snack }.value
                if (s != null) SnackBar(s) { state.snack = null }
            }
        }
    }
}

@Composable
private fun AnchoredBubble(anchor: Offset, content: @Composable (TransformOrigin) -> Unit) {
    val margin = with(androidx.compose.ui.platform.LocalDensity.current) { 12.dp.roundToPx() }
    var origin by remember { mutableStateOf(TransformOrigin(1f, 0f)) }
    Layout(content = { content(origin) }, modifier = Modifier.fillMaxSize()) { measurables, constraints ->
        val loose = Constraints(maxWidth = (constraints.maxWidth - 2 * margin).coerceAtLeast(0), maxHeight = (constraints.maxHeight - 2 * margin).coerceAtLeast(0))
        val p = measurables.map { it.measure(loose) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            p.forEach { pl ->
                val right = anchor.x > constraints.maxWidth / 2
                val below = anchor.y < constraints.maxHeight * 0.6f
                val x = (if (right) anchor.x - pl.width else anchor.x).roundToInt().coerceIn(margin, (constraints.maxWidth - pl.width - margin).coerceAtLeast(margin))
                val y = (if (below) anchor.y else anchor.y - pl.height).roundToInt().coerceIn(margin, (constraints.maxHeight - pl.height - margin).coerceAtLeast(margin))
                val o = TransformOrigin(
                    ((anchor.x - x) / pl.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                    ((anchor.y - y) / pl.height.coerceAtLeast(1)).coerceIn(0f, 1f),
                )
                if (o != origin) origin = o
                pl.place(x, y)
            }
        }
    }
}

@Composable
private fun SnackBar(s: Snack, onClose: () -> Unit) {
    val c = Fitz.colors
    Row(
        Modifier.widthIn(max = 460.dp).fillMaxWidth().clip(FitzShapes.pill).background(c.pillSurface)
            .border(1.dp, c.hairline, FitzShapes.pill).padding(start = 20.dp, end = 6.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(s.text, style = FitzType.label, color = Color.White, modifier = Modifier.weight(1f).padding(vertical = 12.dp), maxLines = 2)
        if (s.action != null) {
            Box(
                Modifier.heightIn(min = 44.dp).clip(FitzShapes.pill).pressable(s.action) { s.onAction?.invoke(); onClose() }.padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(s.action, style = FitzType.button, color = Spectrum.Gold) }
        }
    }
}

/** Card used for bubble modals / editors. Glass in the overlay, opaque in the Hub. */
@Composable
fun BubbleCard(title: String? = null, modifier: Modifier = Modifier, padding: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    val c = Fitz.colors
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(padding)) {
            if (title != null) {
                Text(title, style = if (title.length <= 28) FitzType.headline else FitzType.title, color = c.textPrimary)
                Spacer(Modifier.height(12.dp))
            }
            content()
        }
    }
    if (LocalInOverlay.current) GlassSurface(modifier, shape = FitzShapes.card, raised = true) { body() }
    else Box(modifier.clip(FitzShapes.card).background(c.surfaceRaised).border(1.dp, c.hairline, FitzShapes.card)) { body() }
}

@Composable
fun MenuCard(items: List<MenuItem>, close: () -> Unit) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    BubbleCard(padding = 6.dp, modifier = Modifier.width(232.dp)) {
        items.forEachIndexed { i, item ->
            val a = remember { Animatable(if (reduce) 1f else 0f) }
            LaunchedEffect(Unit) { if (!reduce) { delay(30L * i); a.animateTo(1f, Motion.jelly()) } }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 46.dp)
                    .graphicsLayer { alpha = a.value.coerceIn(0f, 1f); translationY = (1f - a.value) * 12f }
                    .clip(FitzShapes.input)
                    .pressable(item.label) { close(); item.onClick() }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tint = if (item.danger) c.bad else c.textPrimary
                if (item.icon != null) { Icon(item.icon, null, tint = tint, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(12.dp)) }
                Text(item.label, style = FitzType.body, color = tint)
            }
        }
    }
}

/** Records the centre of the element in root coordinates (for anchoring menus). */
fun Modifier.anchor(into: (Offset) -> Unit): Modifier = onGloballyPositioned { co ->
    val p = co.positionInRoot()
    into(Offset(p.x + co.size.width / 2f, p.y + co.size.height / 2f))
}

// ---------------------------------------------------------------------------------------------
// Rows, headers, controls
// ---------------------------------------------------------------------------------------------

/** Hub tab header: large Fraunces word + one-line plain summary. */
@Composable
fun TabHeader(word: String, summary: String, modifier: Modifier = Modifier, actions: (@Composable RowScope.() -> Unit)? = null) {
    val c = Fitz.colors
    Row(modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(word, style = FitzType.hero, color = c.textPrimary, modifier = Modifier.semantics { this.contentDescription = word })
            Text(summary, style = FitzType.body, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (actions != null) Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** Titled group of rows in one opaque card. */
@Composable
fun SettingsGroup(title: String?, modifier: Modifier = Modifier, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = Fitz.colors
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        if (title != null) Text(title.uppercase(), style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp, top = 6.dp))
        val surface = if (LocalInOverlay.current) c.glassRaised else c.surface
        Column(Modifier.fillMaxWidth().clip(FitzShapes.card).background(surface).border(1.dp, c.hairline, FitzShapes.card).padding(vertical = 4.dp), content = content)
        if (footer != null) Text(footer, style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(start = 6.dp, top = 6.dp, end = 6.dp))
    }
}

@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    leading: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = Fitz.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp)
            .then(if (onClick != null) Modifier.pressable(title, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) { leading(); Spacer(Modifier.width(14.dp)) }
        else if (icon != null) { Icon(icon, null, tint = c.textSecondary, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = FitzType.bodyStrong, color = c.textPrimary)
            if (subtitle != null) Text(subtitle, style = FitzType.label, color = c.textSecondary)
        }
        if (trailing != null) { Spacer(Modifier.width(10.dp)); trailing() }
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, subtitle: String? = null, icon: ImageVector? = null) {
    SettingRow(
        title, subtitle = subtitle, icon = icon,
        modifier = Modifier.semantics { stateDescription = if (checked) "On" else "Off"; role = Role.Switch },
        onClick = { onChange(!checked) },
    ) { GummySwitch(checked, onChange) }
}

@Composable
fun RowDivider() = Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(Fitz.colors.hairline))

/** Segmented control with a Gummy thumb (stretches 1.3× in travel, settles Jelly). */
@Composable
fun HubSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val pos by animateFloatAsState(selected.toFloat(), if (reduce) Motion.reduced() else Motion.jelly(), label = "seg")
    val frac = pos - pos.toInt()
    val stretch = 1f + 0.3f * (1f - abs(frac - 0.5f) * 2f).coerceIn(0f, 1f).let { if (frac == 0f) 0f else it }
    BoxWithConstraints(modifier.fillMaxWidth().height(44.dp).clip(FitzShapes.pill).background(c.surfaceRaised).border(1.dp, c.hairline, FitzShapes.pill).padding(3.dp)) {
        val w = maxWidth / options.size.coerceAtLeast(1)
        Box(
            Modifier.offset(x = w * pos).width(w).height(38.dp)
                .graphicsLayer { scaleX = stretch; scaleY = 1f / kotlin.math.sqrt(stretch) }
                .clip(FitzShapes.pill).background(c.accentSoft).border(1.dp, c.accent.copy(alpha = 0.6f), FitzShapes.pill),
        )
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, o ->
                Box(
                    Modifier.weight(1f).fillMaxSize().clip(FitzShapes.pill)
                        .semantics { this.selected = i == selected }
                        .pressable(o, role = Role.Tab) { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) { Text(o, style = FitzType.label, color = if (i == selected) c.textPrimary else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** Continuous slider (0..1) drawn as an arc-and-dot track. */
@Composable
fun HubSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, label: String = "", steps: Int = 0, onDone: (() -> Unit)? = null) {
    val c = Fitz.colors
    var width by remember { mutableStateOf(1f) }
    fun quant(v: Float): Float = if (steps > 0) (v * steps).roundToInt() / steps.toFloat() else v
    Box(
        modifier.fillMaxWidth().height(44.dp)
            .onGloballyPositioned { width = it.size.width.toFloat().coerceAtLeast(1f) }
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f, steps)
                setProgress { onChange(it.coerceIn(0f, 1f)); onDone?.invoke(); true }
            }
            .pointerInput(Unit) { detectTapGestures { onChange(quant((it.x / width).coerceIn(0f, 1f))); onDone?.invoke() } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragEnd = { onDone?.invoke() }) { ch, _ -> onChange(quant((ch.position.x / width).coerceIn(0f, 1f))) }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cy = size.height / 2
            val r = 11.dp.toPx()
            val x = r + (size.width - 2 * r) * value
            drawLine(c.hairline, Offset(r, cy), Offset(size.width - r, cy), 4.dp.toPx(), StrokeCap.Round)
            drawLine(c.accent, Offset(r, cy), Offset(x, cy), 4.dp.toPx(), StrokeCap.Round)
            drawCircle(Color.White, r, Offset(x, cy))
            drawCircle(c.accent, r, Offset(x, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        }
    }
}

/** − value + stepper. Counter in mono. */
@Composable
fun Stepper(value: Int, onChange: (Int) -> Unit, range: IntRange, step: Int = 1, format: (Int) -> String = { it.toString() }, label: String = "") {
    val c = Fitz.colors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clip(FitzShapes.pill).background(c.surfaceRaised).border(1.dp, c.hairline, FitzShapes.pill)) {
        Box(Modifier.size(44.dp).clip(CircleShape).pressable("Decrease $label") { onChange((value - step).coerceIn(range)) }, contentAlignment = Alignment.Center) {
            Text("−", style = FitzType.title, color = if (value > range.first) c.textPrimary else c.textMuted)
        }
        Text(format(value), style = FitzType.mono, color = c.textPrimary, modifier = Modifier.widthIn(min = 44.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Box(Modifier.size(44.dp).clip(CircleShape).pressable("Increase $label") { onChange((value + step).coerceIn(range)) }, contentAlignment = Alignment.Center) {
            Text("+", style = FitzType.title, color = if (value < range.last) c.textPrimary else c.textMuted)
        }
    }
}

/** Small status dot. */
@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier, size: Dp = 8.dp) = Box(modifier.size(size).clip(CircleShape).background(color))

/** Tiny pill tag (scope chip etc.). */
@Composable
fun TagChip(text: String, modifier: Modifier = Modifier, color: Color = Fitz.colors.textSecondary, onClick: (() -> Unit)? = null) {
    val c = Fitz.colors
    Box(
        modifier.clip(FitzShapes.pill).background(color.copy(alpha = 0.12f))
            .then(if (onClick != null) Modifier.pressable(text, onClick = onClick) else Modifier)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) { Text(text, style = FitzType.caption, color = color, maxLines = 1) }
}

// ---------------------------------------------------------------------------------------------
// Motion helpers: Overscroll squash, Fold, cascade
// ---------------------------------------------------------------------------------------------

/**
 * Overscroll squash (§6.4): at list edges the whole list compresses up to 4 %, Jelly release.
 * [onPullDown] fires once per gesture when the user pulls down past the top (History: focus search).
 */
@Composable
fun Modifier.overscrollSquash(onPullDown: (() -> Unit)? = null): Modifier {
    val reduce = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val squash = remember { Animatable(0f) }
    val pull = remember { floatArrayOf(0f, 0f) } // [accumulated pull px, fired flag]
    val latestPull = androidx.compose.runtime.rememberUpdatedState(onPullDown)
    val conn = remember(reduce) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y == 0f || source != NestedScrollSource.UserInput) return Offset.Zero
                if (available.y > 0f) {
                    pull[0] += available.y
                    if (pull[0] > 160f && pull[1] == 0f) { pull[1] = 1f; latestPull.value?.invoke() }
                }
                if (reduce) return Offset.Zero
                val next = (squash.value + available.y / 3000f).coerceIn(-0.04f, 0.04f)
                scope.launch { squash.snapTo(next) }
                return Offset(0f, available.y)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                pull[0] = 0f; pull[1] = 0f
                if (squash.value != 0f) scope.launch { squash.animateTo(0f, Motion.jelly()) }
                return Velocity.Zero
            }
        }
    }
    return this.nestedScroll(conn).graphicsLayer {
        val s = squash.value
        scaleY = 1f - abs(s)
        transformOrigin = TransformOrigin(0.5f, if (s > 0f) 0f else 1f)
    }
}

/** Fold (§6.4): row compresses vertically to 0 with a slight horizontal bulge. [progress] 0..1. */
fun Modifier.fold(progress: Float): Modifier = if (progress <= 0f) this else this
    .layout { m, cons ->
        val p = m.measure(cons)
        val h = (p.height * (1f - progress)).roundToInt()
        layout(p.width, h) { p.placeRelativeWithLayer(0, 0) { scaleY = 1f - progress; scaleX = 1f + 0.04f * sin(PI.toFloat() * progress); transformOrigin = TransformOrigin(0.5f, 0f); alpha = 1f - progress * 0.6f } }
    }

/** Rows cascade in (20 ms stagger) on first appearance. */
@Composable
fun Modifier.cascade(index: Int, enabled: Boolean = true): Modifier {
    val reduce = LocalReduceMotion.current
    if (reduce || !enabled || index > 14) return this
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(20L * index); a.animateTo(1f, Motion.bounce()) }
    return this.graphicsLayer { alpha = a.value.coerceIn(0f, 1f); translationY = (1f - a.value) * 24f }
}

// ---------------------------------------------------------------------------------------------
// Installed apps: labels + icons (off the main thread, cached)
// ---------------------------------------------------------------------------------------------

data class AppEntry(val pkg: String, val label: String)

object AppCatalog {
    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps
    private val icons = LruCache<String, ImageBitmap>(96)
    private val labels = HashMap<String, String>()
    @Volatile private var loaded = false

    suspend fun load(ctx: Context, force: Boolean = false): List<AppEntry> = withContext(Dispatchers.IO) {
        if (loaded && !force) return@withContext _apps.value
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            .distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName != ctx.packageName }
            .map { AppEntry(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .sortedBy { it.label.lowercase() }
        synchronized(labels) { list.forEach { labels[it.pkg] = it.label } }
        _apps.value = list
        loaded = true
        list
    }

    fun label(ctx: Context, pkg: String): String {
        synchronized(labels) { labels[pkg]?.let { return it } }
        val l = runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull() ?: pkg.substringAfterLast('.')
        synchronized(labels) { labels[pkg] = l }
        return l
    }

    fun cachedLabel(pkg: String): String? = synchronized(labels) { labels[pkg] }

    suspend fun icon(ctx: Context, pkg: String, px: Int): ImageBitmap? {
        icons.get(pkg)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(px, px).asImageBitmap() }.getOrNull()?.also { icons.put(pkg, it) }
        }
    }
}

@Composable
fun AppIcon(pkg: String?, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    val ctx = LocalContext.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
    val bmp by produceState<ImageBitmap?>(null, pkg) { value = pkg?.let { AppCatalog.icon(ctx, it, px) } }
    val b = bmp
    if (b != null) Image(b, contentDescription = null, modifier = modifier.size(size).clip(CircleShape))
    else Box(modifier.size(size).clip(CircleShape).background(Fitz.colors.surfaceRaised))
}

/** App picker bubble content (multi- or single-select). */
@Composable
fun AppPicker(selected: Set<String>, multi: Boolean, onDone: (Set<String>) -> Unit, close: () -> Unit, title: String = "Choose apps") {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val apps by AppCatalog.apps.collectAsStateCompat()
    LaunchedEffect(Unit) { AppCatalog.load(ctx) }
    var q by remember { mutableStateOf("") }
    var sel by remember { mutableStateOf(selected) }
    BubbleCard(title) {
        io.github.rulermaster1.fitz.ui.components.FitzTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = "Search apps")
        Spacer(Modifier.height(10.dp))
        val shown = remember(apps, q) { apps.filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) } }
        if (apps.isEmpty()) Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { io.github.rulermaster1.fitz.ui.components.FitzSpinner(40.dp) }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
            items(shown, key = { it.pkg }) { a ->
                val on = a.pkg in sel
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(FitzShapes.input)
                        .semantics { this.selected = on }
                        .pressable(a.label) {
                            if (multi) sel = if (on) sel - a.pkg else sel + a.pkg
                            else { onDone(setOf(a.pkg)); close() }
                        }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(a.pkg, size = 28.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(a.label, style = FitzType.body, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (multi) StatusDot(if (on) c.accent else c.hairline, size = 14.dp)
                }
            }
        }
        if (multi) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                FitzButton("Cancel", onClick = close, style = ButtonStyle.GHOST)
                FitzButton("Done", onClick = { onDone(sel); close() })
            }
        }
    }
}

@Composable
fun <T> StateFlow<T>.collectAsStateCompat() = this.collectAsState()

// ---------------------------------------------------------------------------------------------
// Formatting
// ---------------------------------------------------------------------------------------------

object Fmt {
    private fun cal(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }
    fun clock(h: Int, m: Int): String = "%02d:%02d".format(h, m)
    fun time(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

    fun sameDay(a: Long, b: Long): Boolean { val x = cal(a); val y = cal(b); return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR) }

    /** History row time: 14:32 today, Tue this week, 12 Mar otherwise. */
    fun rowTime(ms: Long, now: Long = System.currentTimeMillis()): String = when {
        sameDay(ms, now) -> time(ms)
        now - ms < 6L * 86_400_000 -> SimpleDateFormat("EEE", Locale.getDefault()).format(Date(ms))
        cal(ms).get(Calendar.YEAR) == cal(now).get(Calendar.YEAR) -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(ms))
        else -> SimpleDateFormat("d MMM yy", Locale.getDefault()).format(Date(ms))
    }

    /** Future time: "today 07:30", "tomorrow 07:30", "Tue 07:30", "12 Mar 07:30". */
    fun whenNext(ms: Long, now: Long = System.currentTimeMillis()): String = when {
        sameDay(ms, now) -> "today ${time(ms)}"
        sameDay(ms, now + 86_400_000) -> "tomorrow ${time(ms)}"
        ms - now < 6L * 86_400_000 -> SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(ms))
        else -> SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(ms))
    }

    fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
        val d = (now - ms).coerceAtLeast(0) / 1000
        return when {
            d < 60 -> "just now"
            d < 3600 -> "${d / 60} min ago"
            d < 86_400 -> "${d / 3600} h ago"
            d < 86_400 * 30 -> "${d / 86_400} d ago"
            else -> rowTime(ms, now)
        }
    }

    fun duration(ms: Long): String = when {
        ms < 1000 -> "${ms} ms"
        ms < 60_000 -> "${ms / 1000} s"
        else -> "${ms / 60_000} min ${(ms / 1000) % 60} s"
    }

    fun bytes(b: Long): String = when {
        b < 1024 -> "$b B"
        b < 1024 * 1024 -> "%.1f KB".format(b / 1024.0)
        b < 1024L * 1024 * 1024 -> "%.1f MB".format(b / 1048576.0)
        else -> "%.2f GB".format(b / 1073741824.0)
    }

    fun minutes(m: Int): String = when {
        m < 60 -> "$m min"
        m % 60 == 0 -> "${m / 60} h"
        else -> "${m / 60} h ${m % 60} min"
    }
}

/** Calls [action] on dismiss-capable intents safely (activities may be missing on some OEMs). */
fun Context.tryStart(vararg intents: Intent): Boolean {
    for (i in intents) {
        val ok = runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
        if (ok) return true
    }
    return false
}

@Composable
fun Gap(h: Dp = 12.dp) = Spacer(Modifier.height(h))

@Composable
fun HSpace(w: Dp = 12.dp) = Spacer(Modifier.width(w))

/** Ensures a minimum 44 dp touch target around small things. */
fun Modifier.minTouch(): Modifier = sizeIn(minWidth = 44.dp, minHeight = 44.dp)
