package io.github.rulermaster1.fitz.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Rule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.llm.ThinkingLevel
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum

/** Icon set (2 dp round style). Brand-critical glyphs can later be redrawn from arcs and dots (§2.5). */
object FitzIcons {
    val History: ImageVector = Icons.Rounded.History
    val Settings: ImageVector = Icons.Rounded.Tune
    val SettingsFull: ImageVector = Icons.Rounded.Settings
    val Actions: ImageVector = Icons.Rounded.Bolt
    val Applets: ImageVector = Icons.Rounded.GridView
    val Memory: ImageVector = Icons.Rounded.Psychology
    val Mic: ImageVector = Icons.Rounded.Mic
    val Send: ImageVector = Icons.AutoMirrored.Rounded.Send
    val Stop: ImageVector = Icons.Rounded.Stop
    val Pause: ImageVector = Icons.Rounded.Pause
    val Play: ImageVector = Icons.Rounded.PlayArrow
    val Rule: ImageVector = Icons.Rounded.Rule
    val Key: ImageVector = Icons.Rounded.Key
    val Eye: ImageVector = Icons.Rounded.Visibility
    val EyeOff: ImageVector = Icons.Rounded.VisibilityOff
    val NewChat: ImageVector = Icons.Rounded.EditNote
    val Close: ImageVector = Icons.Rounded.Close
    val Back: ImageVector = Icons.AutoMirrored.Rounded.ArrowBack
    val Add: ImageVector = Icons.Rounded.Add
    val More: ImageVector = Icons.Rounded.MoreHoriz
    val Search: ImageVector = Icons.Rounded.Search
    val Pin: ImageVector = Icons.Rounded.PushPin
    val Folder: ImageVector = Icons.Rounded.Folder
    val Delete: ImageVector = Icons.Rounded.Delete
    val Edit: ImageVector = Icons.Rounded.Edit
    val Sparkle: ImageVector = Icons.Rounded.AutoAwesome
    val Bug: ImageVector = Icons.Rounded.BugReport
    val Lightbulb: ImageVector = Icons.Rounded.Lightbulb
    val Change: ImageVector = Icons.Rounded.SwapHoriz
}

/**
 * Glass panel (overlay surfaces only: over the blurred backdrop). Top inner highlight + hairline.
 * [alive] adds the static spectrum rim + soft outer glow (§2.5 "Alive rim").
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = FitzShapes.sheet,
    raised: Boolean = false,
    alive: Boolean = false,
    rimColors: List<Color> = Spectrum.loop,
    content: @Composable () -> Unit,
) {
    val c = Fitz.colors
    Box(
        modifier
            .then(if (alive) Modifier.drawBehind {
                val glow = 12.dp.toPx()
                drawRoundRect(
                    brush = Brush.sweepGradient(rimColors.map { it.copy(alpha = 0.25f) }),
                    topLeft = Offset(-glow / 2, -glow / 2),
                    size = Size(size.width + glow, size.height + glow),
                    cornerRadius = CornerRadius(32.dp.toPx() + glow / 2),
                    style = Stroke(glow),
                )
            } else Modifier)
            .clip(shape)
            .background(if (raised) c.glassRaised else c.glass)
            .drawBehind {
                drawRect(
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = if (c.dark) 0.14f else 0.5f), Color.Transparent), endY = 24.dp.toPx()),
                    size = Size(size.width, 24.dp.toPx()),
                )
            }
            .border(
                if (alive) BorderStroke(1.5.dp, Brush.sweepGradient(rimColors)) else BorderStroke(1.dp, c.hairline),
                shape,
            ),
    ) { content() }
}

/** Opaque Hub card. */
@Composable
fun HubCard(modifier: Modifier = Modifier, raised: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val c = Fitz.colors
    Box(
        modifier
            .then(if (onClick != null) Modifier.squish(shape = FitzShapes.card, onClick = onClick) else Modifier)
            .clip(FitzShapes.card)
            .background(if (raised) c.surfaceRaised else c.surface)
            .border(1.dp, c.hairline, FitzShapes.card),
    ) { content() }
}

enum class ButtonStyle { SOLID, SOFT, GHOST, DANGER, SPECTRUM }

@Composable
fun FitzButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: ButtonStyle = ButtonStyle.SOLID,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val c = Fitz.colors
    val (bg, fg) = when (style) {
        ButtonStyle.SOLID -> c.accent to c.onAccent
        ButtonStyle.SOFT -> c.accentSoft to c.accent
        ButtonStyle.GHOST -> Color.Transparent to c.textPrimary
        ButtonStyle.DANGER -> c.bad.copy(alpha = 0.16f) to c.bad
        ButtonStyle.SPECTRUM -> Color.Transparent to Spectrum.Navy
    }
    Row(
        modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .then(if (enabled && !loading) Modifier.squish(shape = FitzShapes.pill, onClick = onClick) else Modifier)
            .clip(FitzShapes.pill)
            .then(if (style == ButtonStyle.SPECTRUM) Modifier.background(Spectrum.linear()) else Modifier.background(bg))
            .then(if (style == ButtonStyle.GHOST) Modifier.border(1.dp, c.hairline, FitzShapes.pill) else Modifier)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (loading) {
            FitzSpinner(18.dp, colors = BowColors.mono(fg))
            Spacer(Modifier.width(8.dp))
        } else if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = FitzType.button, color = fg, maxLines = 1)
    }
}

@Composable
fun FitzIconButton(icon: ImageVector, contentDescription: String?, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = Fitz.colors.textSecondary, size: Dp = 40.dp) {
    Box(modifier.size(size).squish(shape = CircleShape, onClick = onClick).clip(CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
fun FitzChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    icon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = Fitz.colors
    Row(
        modifier
            .squish(shape = FitzShapes.pill, onClick = onClick)
            .clip(FitzShapes.pill)
            .background(if (selected) c.accent else c.glassRaised)
            .border(1.dp, if (selected) c.accent else c.hairline, FitzShapes.pill)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (selected) c.onAccent else c.textSecondary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = FitzType.label, color = if (selected) c.onAccent else c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing != null) { Spacer(Modifier.width(6.dp)); trailing() }
    }
}

/** Gummy Switch (§6.4): thumb stretches 1.3× in travel direction, settles with Jelly. */
@Composable
fun GummySwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val pos by animateFloatAsState(if (checked) 1f else 0f, if (reduce) Motion.reduced() else Motion.jelly(), label = "gummy")
    val stretch = 1f + 0.3f * (1f - kotlin.math.abs(pos - 0.5f) * 2f).coerceIn(0f, 1f)
    Box(
        modifier
            .size(48.dp, 28.dp)
            .clip(FitzShapes.pill)
            .background(if (checked) c.accent else c.surfaceRaised)
            .border(1.dp, c.hairline, FitzShapes.pill)
            .squish { onCheckedChange(!checked) },
    ) {
        Box(
            Modifier
                .offset(x = 3.dp + 20.dp * pos, y = 3.dp)
                .size(22.dp)
                .graphicsLayer { scaleX = stretch; scaleY = 1f / kotlin.math.sqrt(stretch) }
                .clip(CircleShape)
                .background(if (checked) c.onAccent else if (c.dark) c.textSecondary else Color.White),
        )
    }
}

/**
 * Thinking-level bead slider (§3.3): 5 stops Off · Low · Medium · High · Max. Unsupported stops are hollow;
 * selecting one snaps to the nearest supported.
 */
@Composable
fun BeadSlider(
    value: ThinkingLevel,
    onChange: (ThinkingLevel) -> Unit,
    modifier: Modifier = Modifier,
    supported: List<ThinkingLevel> = ThinkingLevel.entries,
) {
    val c = Fitz.colors
    val levels = ThinkingLevel.entries
    val idx by animateFloatAsState(levels.indexOf(value).toFloat(), Motion.jelly(), label = "bead")
    Column(modifier) {
        Box(Modifier.fillMaxWidth().height(28.dp)) {
            Canvas(Modifier.fillMaxWidth().height(28.dp)) {
                val step = size.width / (levels.size - 1).coerceAtLeast(1)
                val cy = size.height / 2
                drawLine(c.hairline, Offset(0f, cy), Offset(size.width, cy), 2.dp.toPx(), StrokeCap.Round)
                drawLine(Brush.horizontalGradient(Spectrum.thinking), Offset(0f, cy), Offset(step * idx, cy), 3.dp.toPx(), StrokeCap.Round)
                levels.forEachIndexed { i, l ->
                    val center = Offset(step * i, cy)
                    if (l in supported) drawCircle(if (i <= idx + 0.01f) c.accent else c.textMuted, 5.dp.toPx(), center)
                    else drawCircle(c.textMuted, 5.dp.toPx(), center, style = Stroke(1.5.dp.toPx()))
                }
                drawCircle(c.accent, 10.dp.toPx(), Offset(step * idx, cy))
                drawCircle(c.onAccent, 4.dp.toPx(), Offset(step * idx, cy))
            }
            Row(Modifier.fillMaxWidth().height(28.dp)) {
                levels.forEach { l ->
                    Box(Modifier.weight(1f).height(28.dp).squish {
                        val target = if (l in supported) l else supported.minByOrNull { kotlin.math.abs(it.ordinal - l.ordinal) } ?: l
                        onChange(target)
                    })
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            levels.forEach { l ->
                Text(l.label, style = FitzType.caption, color = if (l == value) c.textPrimary else c.textMuted)
            }
        }
    }
}

@Composable
fun FitzTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    secret: Boolean = false,
    mono: Boolean = false,
    minLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
    textStyle: TextStyle = if (mono) FitzType.code else FitzType.body,
) {
    val c = Fitz.colors
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        minLines = minLines,
        textStyle = textStyle.copy(color = c.textPrimary),
        cursorBrush = Spectrum.linear(),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboardType),
        modifier = modifier
            .clip(FitzShapes.input)
            .background(c.surfaceRaised)
            .border(1.dp, c.hairline, FitzShapes.input)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Text(placeholder, style = textStyle, color = c.textMuted)
                inner()
            }
        },
    )
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: (@Composable RowScope.() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), style = FitzType.caption, color = Fitz.colors.textMuted, modifier = Modifier.weight(1f))
        action?.invoke(this)
    }
}

data class MenuItem(val label: String, val icon: ImageVector? = null, val danger: Boolean = false, val onClick: () -> Unit)

/** Bubble menu content (Bubble Pop): staggered items. Host it in a Popup/overlay box of your own. */
@Composable
fun BubbleMenu(visible: Boolean, items: List<MenuItem>, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible, enter = Motion.bubblePopIn(), exit = Motion.bubblePopOut(), modifier = modifier) {
        GlassSurface(shape = FitzShapes.card, raised = true) {
            Column(Modifier.padding(vertical = 6.dp).width(220.dp)) {
                items.forEachIndexed { i, item ->
                    Row(
                        Modifier.fillMaxWidth().squish { onDismiss(); item.onClick() }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val tint = if (item.danger) Fitz.colors.bad else Fitz.colors.textPrimary
                        if (item.icon != null) { Icon(item.icon, null, tint = tint, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(12.dp)) }
                        Text(item.label, style = FitzType.body, color = tint)
                    }
                }
            }
        }
    }
}

/** Bead row: one dot per task, filled in its status colour (§3.4). */
@Composable
fun BeadRow(statuses: List<io.github.rulermaster1.fitz.data.StepStatus>, modifier: Modifier = Modifier, dot: Dp = 5.dp) {
    val c = Fitz.colors
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        statuses.forEach { s ->
            val size by animateDpAsState(if (s == io.github.rulermaster1.fitz.data.StepStatus.RUNNING) dot * 1.4f else dot, Motion.jelly(), label = "bead")
            Canvas(Modifier.size(size)) {
                when (s) {
                    io.github.rulermaster1.fitz.data.StepStatus.PENDING -> drawCircle(c.textMuted, style = Stroke(1.dp.toPx()))
                    io.github.rulermaster1.fitz.data.StepStatus.RUNNING -> drawCircle(Brush.sweepGradient(Spectrum.loop))
                    io.github.rulermaster1.fitz.data.StepStatus.DONE -> drawCircle(c.good)
                    io.github.rulermaster1.fitz.data.StepStatus.FAILED -> drawCircle(c.bad)
                    io.github.rulermaster1.fitz.data.StepStatus.SKIPPED -> drawCircle(c.textMuted.copy(alpha = 0.5f))
                }
            }
        }
    }
}
