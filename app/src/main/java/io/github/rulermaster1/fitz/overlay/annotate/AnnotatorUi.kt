package io.github.rulermaster1.fitz.overlay.annotate

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.overlay.BubbleHost
import io.github.rulermaster1.fitz.ui.components.FitzChip
import io.github.rulermaster1.fitz.ui.components.GlassSurface
import io.github.rulermaster1.fitz.ui.components.GummySwitch
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Full-screen annotation surface over the frozen screenshot. [modelPerPx] = screenshot px per screen px.
 * [onDone] receives the Done button's centre on screen (where the Return Dot starts).
 */
@Composable
internal fun AnnotatorScreen(st: AnnState, renderer: AnnRenderer, modelPerPx: Float, onDone: (Offset) -> Unit, onCancel: () -> Unit) {
    val reduce = LocalReduceMotion.current
    var winOff by remember { mutableStateOf(Offset.Zero) }
    val off by rememberUpdatedState(winOff)
    val k = modelPerPx

    // Bloom (§6.4): circular reveal from the centre + scale 0.9 → 1, quick.
    val bloom = remember { Animatable(if (reduce) 1f else 0f) }
    val fade = remember { Animatable(if (reduce) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (reduce) fade.animateTo(1f, tween(150)) else bloom.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
    }

    // Caret blink only while editing (no idle animation otherwise).
    var caretOn by remember { mutableStateOf(true) }
    LaunchedEffect(st.editingId) {
        caretOn = true
        while (st.editingId != null) { delay(530); caretOn = !caretOn }
    }

    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { winOff = it.positionOnScreen() }
            .graphicsLayer {
                alpha = fade.value
                val s = 0.9f + 0.1f * bloom.value
                scaleX = s; scaleY = s
            }
            .drawWithContent {
                val b = bloom.value
                if (b >= 1f) drawContent()
                else {
                    val r = hypot(size.width, size.height) / 2f * b
                    val p = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, r)) }
                    clipPath(p) { this@drawWithContent.drawContent() }
                }
            },
    ) {
        // ---- canvas: screenshot + items + selection chrome ----
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = "Annotation canvas. Draw with one finger." }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        fun mx(p: Offset) = (p.x + off.x) * k
                        fun my(p: Offset) = (p.y + off.y) * k
                        st.onDown(mx(down.position), my(down.position))
                        down.consume()
                        val slop = viewConfiguration.touchSlop
                        var moved = false
                        val raw = st.dropper != null || st.tool == Tool.PEN
                        while (true) {
                            val e = awaitPointerEvent()
                            val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) { st.onUp(mx(ch.position), my(ch.position), tap = !moved); break }
                            if (!moved && (ch.position - down.position).getDistance() > slop) moved = true
                            if (moved || raw) st.onMove(mx(ch.position), my(ch.position))
                            ch.consume()
                        }
                    }
                },
        ) {
            @Suppress("UNUSED_VARIABLE") val v = st.version
            val caret = caretOn
            drawIntoCanvas { cc ->
                val nc = cc.nativeCanvas
                val save = nc.save()
                nc.translate(-off.x, -off.y)
                if (k != 1f) nc.scale(1f / k, 1f / k)
                renderer.drawShot(nc, st.shot)
                renderer.drawItems(nc, st.items, st.editingId, caret, st.editValue.selection.end)
                st.selected?.let { if (st.dropper == null) renderer.drawSelection(nc, st, it) }
                nc.restoreToCount(save)
            }
        }

        // Hidden field that owns the IME while a text box is being edited.
        TextEditor(st)

        Toolbar(st, onDone, onCancel)

        // Eyedropper hint + loupe (above the toolbar; never takes touches).
        val dropping = st.dropper != null
        AnimatedVisibility(dropping, modifier = Modifier.align(Alignment.Center), enter = fadeIn(tween(120)), exit = fadeOut(tween(120))) {
            if (st.dropX < 0f) {
                Text(
                    "Drag to pick a colour",
                    style = FitzType.label, color = Color.White,
                    modifier = Modifier.clip(FitzShapes.pill).background(Color(0xE00B0C10)).padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
        if (dropping) Canvas(Modifier.fillMaxSize()) {
            @Suppress("UNUSED_VARIABLE") val v = st.version
            if (st.dropX < 0f) return@Canvas
            drawIntoCanvas { cc ->
                val nc = cc.nativeCanvas
                val save = nc.save()
                nc.translate(-off.x, -off.y)
                if (k != 1f) nc.scale(1f / k, 1f / k)
                renderer.drawLoupe(nc, st.composite ?: st.shot, st.dropX, st.dropY, st.dropColor)
                nc.restoreToCount(save)
            }
        }

        // Full colour picker (Bubble Pop).
        BubbleHost(st.picker != null, { st.picker = null }, align = Alignment.Center, origin = TransformOrigin.Center) {
            st.picker?.let { FullColorPicker(st, it) }
        }
    }
}

@Composable
private fun TextEditor(st: AnnState) {
    val fr = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(st.imeRequest) {
        if (st.imeRequest != 0L) { delay(60); runCatching { fr.requestFocus() }; keyboard?.show() }
    }
    LaunchedEffect(st.editingId) {
        if (st.editingId == null) { focus.clearFocus(); keyboard?.hide() }
    }
    BasicTextField(
        st.editValue,
        { st.onEditValue(it) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.size(1.dp).alpha(0f).focusRequester(fr).semantics { contentDescription = "Text box" },
    )
}

// ------------------------------------------------------------------------------------------------
// Toolbar (glass, draggable between top and bottom, collapsible) + contextual options panel
// ------------------------------------------------------------------------------------------------

@Composable
private fun androidx.compose.foundation.layout.BoxScope.Toolbar(st: AnnState, onDone: (Offset) -> Unit, onCancel: () -> Unit) {
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current
    var atTop by remember { mutableStateOf(false) }
    var collapsed by remember { mutableStateOf(false) }
    val drag = remember { Animatable(0f) }
    var containerH by remember { mutableFloatStateOf(0f) }
    var barH by remember { mutableFloatStateOf(0f) }
    var doneAt by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    // Keep the bar clear of the status bar, punch-hole camera and gesture bar.
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val safeTop = with(density) { maxOf(36.dp.toPx(), safe.getTop(this) + 8.dp.toPx()) }
    val safeBottom = with(density) { maxOf(52.dp.toPx(), safe.getBottom(this) + 8.dp.toPx()) }
    val insetTop = safeTop
    val insetBottom = safeBottom

    val dragMod = Modifier.pointerInput(Unit) {
        detectDragGestures(
            onDrag = { ch, d -> ch.consume(); scope.launch { drag.snapTo(drag.value + d.y) } },
            onDragEnd = {
                scope.launch {
                    // Visual top of the bar now; snap to the nearer edge and settle (Bounce).
                    val baseTop = if (atTop) insetTop else containerH - insetBottom - barH
                    val y = baseTop + drag.value
                    val toTop = y + barH / 2 < containerH / 2
                    if (toTop != atTop) {
                        atTop = toTop
                        val nb = if (toTop) insetTop else containerH - insetBottom - barH
                        drag.snapTo(y - nb)
                    }
                    drag.animateTo(0f, if (reduce) Motion.reduced() else Motion.bounce())
                }
            },
        )
    }

    Column(
        Modifier.align(if (atTop) Alignment.TopCenter else Alignment.BottomCenter)
            .fillMaxWidth()
            .onGloballyPositioned { containerH = (it.parentLayoutCoordinates?.size?.height ?: 0).toFloat() }
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(top = with(density) { if (atTop) safeTop.toDp() else 0.dp }, bottom = with(density) { if (atTop) 0.dp else safeBottom.toDp() })
            .offset { IntOffset(0, drag.value.roundToInt()) },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val panel: @Composable () -> Unit = {
            AnimatedVisibility(
                st.panelOpen && !collapsed,
                enter = if (reduce) fadeIn(tween(150)) else Motion.bubblePopIn(TransformOrigin(0.5f, if (atTop) 0f else 1f)),
                exit = if (reduce) fadeOut(tween(140)) else Motion.bubblePopOut(TransformOrigin(0.5f, if (atTop) 0f else 1f)),
            ) { OptionsPanel(st) }
        }
        if (!atTop) { panel(); Spacer(Modifier.height(8.dp)) }
        Box(Modifier.onGloballyPositioned { barH = it.size.height.toFloat() }) {
            if (collapsed) {
                GlassSurface(dragMod, shape = CircleShape, raised = true) {
                    Box(
                        Modifier.size(52.dp).semantics { contentDescription = "Show annotation tools" }.squish { collapsed = false },
                        contentAlignment = Alignment.Center,
                    ) { Icon(toolIcon(st.tool), null, tint = Fitz.colors.accent, modifier = Modifier.size(24.dp)) }
                }
            } else {
                GlassSurface(dragMod, shape = FitzShapes.pill, raised = true) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (!atTop) Grip { collapsed = true }
                        Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            ToolButton(Icons.Rounded.Close, "Cancel annotation", false) { onCancel() }
                            Divider()
                            for (t in Tool.entries) ToolButton(toolIcon(t), t.label, st.tool == t && st.dropper == null) { st.dropper = null; st.chooseTool(t) }
                            Divider()
                            ToolButton(Icons.AutoMirrored.Rounded.Undo, "Undo", false, enabled = st.canUndo) { st.undo() }
                            ToolButton(Icons.AutoMirrored.Rounded.Redo, "Redo", false, enabled = st.canRedo) { st.redo() }
                            Box(
                                Modifier.size(44.dp)
                                    .onGloballyPositioned { val p = it.positionOnScreen(); doneAt = Offset(p.x + it.size.width / 2f, p.y + it.size.height / 2f) }
                                    .semantics { contentDescription = "Done: attach the annotated screen" }
                                    .squish { onDone(doneAt) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.size(38.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Spectrum.Gold, Spectrum.Brass))), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Check, null, tint = Spectrum.Navy, modifier = Modifier.size(22.dp))
                                }
                            }
                        }
                        if (atTop) Grip { collapsed = true }
                    }
                }
            }
        }
        if (atTop) { Spacer(Modifier.height(8.dp)); panel() }
    }
}

@Composable
private fun Grip(onClick: () -> Unit) {
    Box(
        Modifier.width(64.dp).height(14.dp).semantics { contentDescription = "Hide annotation tools" }.squish(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.width(28.dp).height(4.dp).clip(FitzShapes.pill).background(Fitz.colors.textMuted.copy(alpha = 0.6f))) }
}

@Composable
private fun Divider() {
    Box(Modifier.padding(horizontal = 1.dp).width(1.dp).height(22.dp).background(Fitz.colors.hairline))
}

private fun toolIcon(t: Tool): ImageVector = when (t) {
    Tool.SELECT -> Icons.Rounded.NearMe
    Tool.PEN -> Icons.Rounded.Draw
    Tool.SHAPE -> Icons.Rounded.Category
    Tool.TEXT -> Icons.Rounded.TextFields
}

@Composable
private fun ToolButton(icon: ImageVector, label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Fitz.colors
    Box(
        Modifier.size(44.dp)
            .semantics { contentDescription = label; this.selected = selected }
            .then(if (enabled) Modifier.squish(onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else 0.35f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(if (selected) c.accentSoft else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = if (selected) c.accent else c.textPrimary, modifier = Modifier.size(21.dp)) }
    }
}

// ------------------------------------------------------------------------------------------------
// Options panel
// ------------------------------------------------------------------------------------------------

@Composable
private fun OptionsPanel(st: AnnState) {
    val c = Fitz.colors
    val sel = st.selected
    // Panel follows the selection's kind, else the tool.
    val kind = when (sel) {
        is StrokeItem -> Tool.PEN
        is ShapeItem -> Tool.SHAPE
        is TextItem -> Tool.TEXT
        null -> st.tool
    }
    GlassSurface(Modifier.widthIn(max = 420.dp).padding(horizontal = 12.dp), shape = FitzShapes.card, raised = true) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (kind) { Tool.SELECT -> "Select"; Tool.PEN -> if (sel != null) "Drawing" else "Pen"; Tool.SHAPE -> if (sel != null) "Shape" else "Shapes"; Tool.TEXT -> "Text" },
                    style = FitzType.label, color = c.textSecondary, modifier = Modifier.weight(1f),
                )
                // Always laid out (disabled without a selection) so the panel never jumps under the finger.
                Box(
                    Modifier.size(44.dp).semantics { contentDescription = "Delete selected" }
                        .then(if (sel != null) Modifier.squish { st.deleteSelected() } else Modifier)
                        .alpha(if (sel != null) 1f else 0.3f),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Delete, null, tint = if (sel != null) c.bad else c.textMuted, modifier = Modifier.size(20.dp)) }
                FitzChip("Clear all", { st.clearAll() })
            }
            when (kind) {
                Tool.SELECT -> Text(
                    "Tap a drawing, shape or text to move, resize, rotate or delete it.",
                    style = FitzType.body, color = c.textMuted, modifier = Modifier.padding(vertical = 6.dp),
                )
                Tool.PEN -> PenOptions(st)
                Tool.SHAPE -> ShapeOptions(st)
                Tool.TEXT -> TextOptions(st)
            }
        }
    }
}

@Composable
private fun PenOptions(st: AnnState) {
    val c = Fitz.colors
    LabeledSlider("Width", st.penWidthDp, 1f, 48f, "dp", preview = {
        val d = st.penWidthDp.coerceIn(2f, 40f)
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(d.dp).clip(if (st.highlighter) FitzShapes.input else CircleShape).background(Color(st.penColor).copy(alpha = if (st.highlighter) 0.4f else 1f)).border(1.dp, c.hairline, CircleShape))
        }
    }) { v -> st.penWidthDp = v; st.edit("pw") { (it as? StrokeItem)?.apply { width = v * st.dp } != null } }
    ColorRow(st, ColorAttr.PEN)
    ToggleRow("Highlighter", st.highlighter) { v -> st.highlighter = v; st.edit("hl") { (it as? StrokeItem)?.apply { highlighter = v } != null } }
}

@Composable
private fun ShapeOptions(st: AnnState) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        for (k in ShapeKind.entries) ShapeButton(k, st.shapeKind == k) {
            st.shapeKind = k
            st.edit("sk") { (it as? ShapeItem)?.apply { kind = k } != null }
        }
    }
    LabeledSlider("Border", st.shapeStrokeDp, 0f, 32f, "dp") { v -> st.shapeStrokeDp = v; st.edit("sw") { (it as? ShapeItem)?.apply { strokeWidth = v * st.dp } != null } }
    ColorRow(st, ColorAttr.STROKE)
    ToggleRow("Fill", st.shapeFilled) { v -> st.shapeFilled = v; st.edit("sf") { (it as? ShapeItem)?.apply { filled = v } != null } }
    if (st.shapeFilled) ColorRow(st, ColorAttr.FILL)
}

@Composable
private fun TextOptions(st: AnnState) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (f in AnnFont.entries) FitzChip(f.label, {
            st.textFont = f
            st.edit("tf") { (it as? TextItem)?.apply { font = f } != null }
        }, selected = st.textFont == f, modifier = Modifier.height(44.dp).padding(vertical = 4.dp))
    }
    LabeledSlider("Size", st.textSizeSp, 10f, 96f, "sp") { v -> st.textSizeSp = v; st.edit("ts") { (it as? TextItem)?.apply { size = v * st.dp } != null } }
    ColorRow(st, ColorAttr.TEXT)
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        FitzChip("Bold", { val v = !st.textBold; st.textBold = v; st.edit("bd") { (it as? TextItem)?.apply { bold = v } != null } }, selected = st.textBold, modifier = Modifier.height(44.dp).padding(vertical = 4.dp))
        FitzChip("Background", { val v = !st.textBg; st.textBg = v; st.edit("bg") { (it as? TextItem)?.apply { bg = v } != null } }, selected = st.textBg, modifier = Modifier.height(44.dp).padding(vertical = 4.dp))
    }
    if (st.textBg) ColorRow(st, ColorAttr.TEXT_BG)
}

@Composable
private fun ToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = FitzType.body, color = Fitz.colors.textPrimary, modifier = Modifier.weight(1f))
        GummySwitch(value, onChange, Modifier.semantics { contentDescription = label })
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, min: Float, max: Float, unit: String, preview: (@Composable () -> Unit)? = null, onChange: (Float) -> Unit) {
    val c = Fitz.colors
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = FitzType.label, color = c.textSecondary, modifier = Modifier.width(56.dp))
        Box(Modifier.weight(1f)) {
            GradientSlider((value - min) / (max - min), { onChange(min + it * (max - min)) }, label) { tl, sz ->
                drawRect(c.hairline, tl, sz)
                drawRect(Brush.horizontalGradient(listOf(Spectrum.Brass, Spectrum.Gold), tl.x, tl.x + sz.width), tl, Size(sz.width * (value - min) / (max - min), sz.height))
            }
        }
        Text("${value.roundToInt()} $unit", style = FitzType.monoSmall, color = c.textMuted, modifier = Modifier.width(44.dp).padding(start = 4.dp))
        preview?.invoke()
    }
}

@Composable
private fun ShapeButton(k: ShapeKind, selected: Boolean, onClick: () -> Unit) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val s by androidx.compose.animation.core.animateFloatAsState(if (selected) 1.08f else 1f, if (reduce) Motion.reduced() else Motion.jelly(), label = "shape")
    Box(
        Modifier.size(44.dp).semantics { contentDescription = k.label; this.selected = selected }.squish(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(38.dp).graphicsLayer { scaleX = s; scaleY = s }.clip(FitzShapes.input)
                .background(if (selected) c.accentSoft else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            val tint = if (selected) c.accent else c.textPrimary
            Canvas(Modifier.size(22.dp)) {
                val w = 2.dp.toPx()
                val st = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val r = androidx.compose.ui.geometry.Rect(w, w + 3.dp.toPx(), size.width - w, size.height - w - 3.dp.toPx())
                when (k) {
                    ShapeKind.RECT -> drawRect(tint, r.topLeft, r.size, style = Stroke(w, join = StrokeJoin.Miter))
                    ShapeKind.ROUND_RECT -> drawRoundRect(tint, r.topLeft, r.size, androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()), style = st)
                    ShapeKind.ELLIPSE -> drawOval(tint, r.topLeft, r.size, style = st)
                    ShapeKind.LINE -> drawLine(tint, Offset(w, size.height - w), Offset(size.width - w, w), w, StrokeCap.Round)
                    ShapeKind.ARROW -> {
                        val a = Offset(w, size.height - w); val b = Offset(size.width - w, w)
                        drawLine(tint, a, b, w, StrokeCap.Round)
                        drawLine(tint, b, Offset(b.x - 8.dp.toPx(), b.y), w, StrokeCap.Round)
                        drawLine(tint, b, Offset(b.x, b.y + 8.dp.toPx()), w, StrokeCap.Round)
                    }
                    ShapeKind.TRIANGLE -> drawPath(Path().apply { moveTo(size.width / 2, w); lineTo(size.width - w, size.height - w); lineTo(w, size.height - w); close() }, tint, style = st)
                    ShapeKind.STAR -> drawPath(Path().apply {
                        val cx = size.width / 2; val cy = size.height / 2 + 1.dp.toPx(); val ro = size.width / 2 - w
                        for (i in 0 until 10) {
                            val a = -Math.PI / 2 + i * Math.PI / 5
                            val rr = if (i % 2 == 0) ro else ro * 0.45f
                            val x = cx + (kotlin.math.cos(a) * rr).toFloat(); val y = cy + (kotlin.math.sin(a) * rr).toFloat()
                            if (i == 0) moveTo(x, y) else lineTo(x, y)
                        }
                        close()
                    }, tint, style = st)
                }
            }
        }
    }
}

@Suppress("unused")
private val unusedIcon = Icons.Rounded.Colorize
