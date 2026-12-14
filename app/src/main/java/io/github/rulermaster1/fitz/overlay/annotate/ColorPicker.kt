package io.github.rulermaster1.fitz.overlay.annotate

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzType
import android.graphics.Color as AColor

/** ARGB → "#RRGGBB" (or "#AARRGGBB" when translucent). */
internal fun hexOf(c: Int): String {
    val a = (c ushr 24) and 0xFF
    return if (a == 0xFF) "#%06X".format(c and 0xFFFFFF) else "#%08X".format(c)
}

internal fun parseHex(s: String): Int? {
    val h = s.trim().removePrefix("#")
    return when (h.length) {
        3 -> h.toIntOrNull(16)?.let { v -> val r = (v shr 8) and 0xF; val g = (v shr 4) and 0xF; val b = v and 0xF; (0xFF shl 24) or (r * 17 shl 16) or (g * 17 shl 8) or (b * 17) }
        6 -> h.toLongOrNull(16)?.let { (0xFF000000L or it).toInt() }
        8 -> h.toLongOrNull(16)?.toInt()
        else -> null
    }
}

/** Checkerboard behind translucent colours. */
internal fun DrawScope.checker(cell: Float = 4.dp.toPx(), topLeft: Offset = Offset.Zero, size: Size = this.size) {
    drawRect(Color.White, topLeft, size)
    val nx = (size.width / cell).toInt() + 1
    val ny = (size.height / cell).toInt() + 1
    for (y in 0 until ny) for (x in 0 until nx) if ((x + y) % 2 == 0) {
        val w = minOf(cell, size.width - x * cell); val h = minOf(cell, size.height - y * cell)
        if (w > 0 && h > 0) drawRect(Color(0xFFCCCCCC), Offset(topLeft.x + x * cell, topLeft.y + y * cell), Size(w, h))
    }
}

/** One swatch: 44 dp target, jelly scale + ring when selected. */
@Composable
internal fun Swatch(color: Int, selected: Boolean, name: String, onClick: () -> Unit) {
    val reduce = LocalReduceMotion.current
    val s by animateFloatAsState(if (selected) 1.12f else 1f, if (reduce) Motion.reduced() else Motion.jelly(), label = "swatch")
    val c = Fitz.colors
    Box(
        Modifier.size(44.dp).semantics { contentDescription = name; this.selected = selected }.squish(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(30.dp).graphicsLayer { scaleX = s; scaleY = s }) {
            val r = size.minDimension / 2f
            if ((color ushr 24) != 0xFF) {
                drawCircle(Color.White, r)
                val cell = 4.dp.toPx()
                for (y in 0..((2 * r) / cell).toInt()) for (x in 0..((2 * r) / cell).toInt()) if ((x + y) % 2 == 0) {
                    val o = Offset(x * cell, y * cell)
                    if ((o.x + cell / 2 - r).let { it * it } + (o.y + cell / 2 - r).let { it * it } < r * r) drawRect(Color(0xFFCCCCCC), o, Size(cell, cell))
                }
            }
            drawCircle(Color(color), r)
            drawCircle(c.hairline.copy(alpha = 0.5f), r, style = Stroke(1.dp.toPx()))
            if (selected) {
                drawCircle(c.accent, r + 3.dp.toPx(), style = Stroke(2.dp.toPx()))
            }
        }
    }
}

/** The quick colour row: common colours + eyedropper + full picker. */
@Composable
internal fun ColorRow(st: AnnState, attr: ColorAttr) {
    val current = st.colorOf(attr)
    val c = Fitz.colors
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(44.dp).semantics { contentDescription = "Eyedropper: pick a colour from the screen"; selected = st.dropper == attr }
                .squish { st.picker = null; st.dropper = if (st.dropper == attr) null else attr },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(32.dp).clip(CircleShape)
                    .background(if (st.dropper == attr) c.accentSoft else c.glassRaised)
                    .border(1.dp, if (st.dropper == attr) c.accent else c.hairline, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Colorize, null, tint = if (st.dropper == attr) c.accent else c.textPrimary, modifier = Modifier.size(18.dp)) }
        }
        Box(
            Modifier.size(44.dp).semantics { contentDescription = "More colours" }.squish { st.dropper = null; st.picker = attr },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(32.dp).clip(CircleShape)
                    .background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red))),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(18.dp).clip(CircleShape).background(Color(current or (0xFF shl 24))).border(1.5.dp, Color.White, CircleShape))
            }
        }
        Box(Modifier.padding(horizontal = 2.dp).width(1.dp).height(24.dp).background(c.hairline))
        val alpha = current and 0xFF000000.toInt()
        for (i in CommonColors.indices) {
            // Keep the attribute's alpha (fills default translucent) when picking from the row.
            val base = CommonColors[i]
            val col = if (attr == ColorAttr.FILL || attr == ColorAttr.TEXT_BG) (base and 0xFFFFFF) or alpha else base
            Swatch(col, (current or (0xFF shl 24)) == (base or (0xFF shl 24)), CommonColorNames[i]) { st.setColor(attr, col) }
        }
    }
}

/** Full picker (Bubble Pop card): HSV square, hue, alpha, hex, recents, common colours, eyedropper. */
@Composable
internal fun FullColorPicker(st: AnnState, attr: ColorAttr) {
    val c = Fitz.colors
    val start = remember(attr) { st.colorOf(attr) }
    val hsv0 = remember(attr) { FloatArray(3).also { AColor.colorToHSV(start, it) } }
    var h by remember(attr) { mutableFloatStateOf(hsv0[0]) }
    var s by remember(attr) { mutableFloatStateOf(hsv0[1]) }
    var v by remember(attr) { mutableFloatStateOf(hsv0[2]) }
    var a by remember(attr) { mutableFloatStateOf(((start ushr 24) and 0xFF) / 255f) }
    var hex by remember(attr) { mutableStateOf(hexOf(start)) }
    val focus = LocalFocusManager.current
    val tmp = remember { FloatArray(3) }

    fun current(): Int { tmp[0] = h; tmp[1] = s; tmp[2] = v; return AColor.HSVToColor((a * 255f).toInt().coerceIn(0, 255), tmp) }
    fun push(updateHex: Boolean = true) { val col = current(); if (updateHex) hex = hexOf(col); st.setColor(attr, col, remember = false) }
    fun load(col: Int) {
        AColor.colorToHSV(col, tmp); h = tmp[0]; s = tmp[1]; v = tmp[2]; a = ((col ushr 24) and 0xFF) / 255f
        hex = hexOf(col); st.setColor(attr, col, remember = false)
    }
    val hueColor = remember(h) { tmp[0] = h; tmp[1] = 1f; tmp[2] = 1f; Color(AColor.HSVToColor(tmp)) }
    val shown = Color(current())

    Column(
        Modifier.widthIn(max = 360.dp).padding(horizontal = 12.dp).clip(Fitz.shapes.card).background(c.glassRaised)
            .border(1.dp, c.hairline, Fitz.shapes.card).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Palette, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(attr.label, style = FitzType.title, color = c.textPrimary, modifier = Modifier.weight(1f))
            Canvas(Modifier.size(28.dp).semantics { contentDescription = "Current colour ${hexOf(current())}" }) {
                checker(topLeft = Offset.Zero)
                drawRoundRect(shown, cornerRadius = CornerRadius(8.dp.toPx()))
            }
        }
        Spacer(Modifier.height(12.dp))
        // Saturation / value square
        Canvas(
            Modifier.fillMaxWidth().height(170.dp).clip(Fitz.shapes.input)
                .semantics { contentDescription = "Saturation and brightness" }
                .pointerInput(attr) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun upd(p: Offset) { s = (p.x / size.width).coerceIn(0f, 1f); v = 1f - (p.y / size.height).coerceIn(0f, 1f); push() }
                        upd(down.position); down.consume()
                        while (true) {
                            val e = awaitPointerEvent()
                            val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            upd(ch.position); ch.consume()
                        }
                    }
                },
        ) {
            drawRect(Brush.horizontalGradient(listOf(Color.White, hueColor)))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            val p = Offset(s * size.width, (1f - v) * size.height)
            drawCircle(Color.Black.copy(alpha = 0.4f), 11.dp.toPx(), p, style = Stroke(1.dp.toPx()))
            drawCircle(Color.White, 10.dp.toPx(), p, style = Stroke(3.dp.toPx()))
        }
        Spacer(Modifier.height(12.dp))
        GradientSlider(h / 360f, { h = it * 360f; push() }, "Hue") { tl, sz ->
            drawRect(Brush.horizontalGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red), tl.x, tl.x + sz.width), tl, sz)
        }
        Spacer(Modifier.height(10.dp))
        GradientSlider(a, { a = it; push() }, "Opacity") { tl, sz ->
            checker(topLeft = tl, size = sz)
            drawRect(Brush.horizontalGradient(listOf(shown.copy(alpha = 0f), shown.copy(alpha = 1f)), tl.x, tl.x + sz.width), tl, sz)
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                hex,
                { t -> hex = t.take(9); parseHex(hex)?.let { load(it); hex = t.take(9) } },
                singleLine = true,
                textStyle = FitzType.mono.copy(color = c.textPrimary),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.weight(1f).height(44.dp).clip(Fitz.shapes.input).background(c.surfaceRaised.copy(alpha = 0.7f))
                    .border(1.dp, c.hairline, Fitz.shapes.input).padding(horizontal = 12.dp, vertical = 12.dp)
                    .semantics { contentDescription = "Hex colour" },
            )
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(44.dp).semantics { contentDescription = "Eyedropper: pick a colour from the screen" }
                    .squish { focus.clearFocus(); st.picker = null; st.dropper = attr },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Colorize, null, tint = c.accent, modifier = Modifier.size(20.dp))
                }
            }
        }
        if (st.recent.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Recent", style = FitzType.caption, color = c.textMuted)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                st.recent.toList().forEach { col -> Swatch(col, col == current(), hexOf(col)) { load(col) } }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("Common", style = FitzType.caption, color = c.textMuted)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            for (i in CommonColors.indices) {
                val col = CommonColors[i]
                Swatch(col, (current() or (0xFF shl 24)) == col, CommonColorNames[i]) { load((col and 0xFFFFFF) or ((a * 255f).toInt() shl 24)) }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            FitzButton("Reset", { load(start) }, style = io.github.rulermaster1.fitz.ui.components.ButtonStyle.GHOST)
            FitzButton("Done", {
                focus.clearFocus()
                st.setColor(attr, current())
                st.picker = null
            })
        }
    }
}

/** Horizontal 0..1 slider over a custom track ([track] draws the full-size track). 44 dp tall target. */
@Composable
internal fun GradientSlider(value: Float, onChange: (Float) -> Unit, label: String, track: DrawScope.(Offset, Size) -> Unit) {
    Canvas(
        Modifier.fillMaxWidth().height(32.dp)
            .semantics { contentDescription = "$label ${(value * 100).toInt()} percent" }
            .pointerInput(label) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val pad = 12.dp.toPx()
                    fun upd(p: Offset) = onChange(((p.x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f))
                    upd(down.position); down.consume()
                    while (true) {
                        val e = awaitPointerEvent()
                        val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        upd(ch.position); ch.consume()
                    }
                }
            },
    ) {
        val pad = 12.dp.toPx()
        val th = 14.dp.toPx()
        val tl = Offset(pad, (size.height - th) / 2)
        val sz = Size(size.width - 2 * pad, th)
        val clip = androidx.compose.ui.graphics.Path().apply {
            addRoundRect(androidx.compose.ui.geometry.RoundRect(tl.x, tl.y, tl.x + sz.width, tl.y + sz.height, CornerRadius(th / 2)))
        }
        clipPath(clip) { track(tl, sz) }
        val x = pad + value * (size.width - 2 * pad)
        drawCircle(Color.Black.copy(alpha = 0.35f), 12.dp.toPx(), Offset(x, size.height / 2), style = Stroke(1.dp.toPx()))
        drawCircle(Color.White, 11.dp.toPx(), Offset(x, size.height / 2), style = Stroke(3.5.dp.toPx()))
    }
}

@Suppress("unused")
private val unusedStyle = TextStyle()
