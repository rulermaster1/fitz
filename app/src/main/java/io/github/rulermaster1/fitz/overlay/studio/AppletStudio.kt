package io.github.rulermaster1.fitz.overlay.studio

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.format.DateUtils
import android.view.ViewGroup
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdsClick
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.rulermaster1.fitz.R
import io.github.rulermaster1.fitz.applet.AppletHost
import io.github.rulermaster1.fitz.applet.AppletKit
import io.github.rulermaster1.fitz.applet.AppletPool
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Applet
import io.github.rulermaster1.fitz.data.now
import io.github.rulermaster1.fitz.overlay.BubbleHost
import io.github.rulermaster1.fitz.overlay.annotate.AnnFont
import io.github.rulermaster1.fitz.overlay.annotate.AnnFonts
import io.github.rulermaster1.fitz.overlay.annotate.AnnRenderer
import io.github.rulermaster1.fitz.overlay.annotate.AnnState
import io.github.rulermaster1.fitz.overlay.annotate.AnnotatorScreen
import io.github.rulermaster1.fitz.overlay.annotate.ShapeKind
import io.github.rulermaster1.fitz.overlay.annotate.Tool
import io.github.rulermaster1.fitz.ui.components.FitzSpinner
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.FitzIconButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.BubbleMenu
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.EmptyBow
import io.github.rulermaster1.fitz.ui.components.GlassSurface
import io.github.rulermaster1.fitz.ui.components.MenuItem
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import io.github.rulermaster1.fitz.voice.VoiceInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Host hooks the Studio needs from wherever it is shown (overlay window or Hub). */
internal class StudioEnv(
    /** Hides the host's windows for a system dialog (mic permission); returns the restore function. */
    val stepAside: (() -> (() -> Unit))? = null,
)

/** Back handling registered by the screen (menus → modes → close). */
internal class StudioBack { var handler: (() -> Boolean)? = null }

private val QUICK = listOf("Fix", "Bigger", "Smaller", "Restyle", "Remove", "Explain")
private val QUICK_PROMPTS = mapOf(
    "Fix" to "Fix whatever looks broken or wrong in the picked elements",
    "Bigger" to "Make the picked elements bigger",
    "Smaller" to "Make the picked elements smaller / more compact",
    "Restyle" to "Restyle the picked elements so they look more polished, using kit tokens and tones",
    "Remove" to "Remove the picked elements (and any script that only serves them)",
    "Explain" to "Explain what the picked elements show and how they get their data. Do not change anything",
)
private val CIRCLED = listOf("①", "②", "③", "④", "⑤", "⑥", "⑦", "⑧", "⑨")

/**
 * Applet Studio: a full-screen editor for one applet. Live preview on a stage, element picking (numbered badges),
 * annotate-on-preview, quick actions and a change composer. Edits run through [io.github.rulermaster1.fitz.applet.AppletEditor]
 * and hot-reload the preview in place; nothing is posted to any chat.
 */
@Composable
internal fun AppletStudioScreen(appletId: String, onClose: () -> Unit, env: StudioEnv = StudioEnv(), back: StudioBack? = null) {
    var current by remember { mutableStateOf(appletId) }
    key(current) {
        val st = remember { StudioState(current) }
        StudioContent(st, onClose, env, back, onSwitch = { current = it })
    }
}

@Composable
private fun StudioContent(st: StudioState, onClose: () -> Unit, env: StudioEnv, back: StudioBack?, onSwitch: (String) -> Unit) {
    val c = Fitz.colors
    val all by Graph.applets.state.collectAsState()
    val applet = all.firstOrNull { it.id == st.appletId }
    val reduce = LocalReduceMotion.current
    val enter = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) {
        Graph.applets.update(st.appletId) { it.copy(lastOpenedAt = now()) }
        if (enter.value < 1f) enter.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
    }
    var annotating by remember { mutableStateOf<AnnSession?>(null) }
    val inkArgb = c.ink.toArgbCompat()
    var rootPos by remember { mutableStateOf(Offset.Zero) }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    var previewPos by remember { mutableStateOf(Offset.Zero) }
    val ctx = LocalContext.current

    if (back != null) back.handler = {
        when {
            annotating != null -> { annotating = null; st.mode = StudioMode.PICK; true }
            st.menu != null -> { st.menu = null; true }
            st.timelineOpen -> { st.timelineOpen = false; st.scrub = null; true }
            st.renameOpen -> { st.renameOpen = false; true }
            st.sourceOpen -> { st.sourceOpen = false; true }
            st.scrub != null -> { st.scrub = null; true }
            else -> { onClose(); true }
        }
    }

    // Annotate: freeze the preview into a screen-sized shot and hand it to the shared annotator.
    val scope = rememberCoroutineScope()
    fun startAnnotate() = scope.launch {
        val web = st.web ?: return@launch
        st.hover = null
        val cap = StudioState.capturePreview(web) ?: return@launch
        val w = (rootPos.x + rootSize.width).toInt().coerceAtLeast(1)
        val h = (rootPos.y + rootSize.height).toInt().coerceAtLeast(1)
        val shot = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return@launch
        Canvas(shot).apply {
            drawColor(inkArgb)
            drawBitmap(st.withBadges(cap, web.resources.displayMetrics.density), previewPos.x, previewPos.y, null)
        }
        val density = ctx.resources.displayMetrics.density
        val fonts = AnnFonts { f ->
            when (f) {
                AnnFont.FIGTREE -> ctx.resources.getFont(R.font.figtree)
                AnnFont.FRAUNCES -> ctx.resources.getFont(R.font.fraunces)
                AnnFont.MARTIAN -> ctx.resources.getFont(R.font.martian_mono)
                AnnFont.SERIF -> android.graphics.Typeface.SERIF
                AnnFont.SANS -> android.graphics.Typeface.SANS_SERIF
            }
        }
        val ann = AnnState(shot, density, fonts).apply {
            // Light weight: pen + arrow by default, brand colours.
            penColor = 0xFFFFC93C.toInt(); shapeStrokeColor = 0xFFFFC93C.toInt(); shapeKind = ShapeKind.ARROW; tool = Tool.PEN
        }
        annotating = AnnSession(ann, AnnRenderer(density), android.graphics.Rect(previewPos.x.toInt(), previewPos.y.toInt(), previewPos.x.toInt() + cap.width, previewPos.y.toInt() + cap.height))
        cap.recycle()
        st.mode = StudioMode.ANNOTATE
    }

    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { rootPos = it.positionOnScreen(); rootSize = it.size }
            .background(c.ink)
            .drawBehind {
                drawRect(Brush.radialGradient(listOf(Spectrum.Gold.copy(alpha = if (c.dark) 0.16f else 0.10f), Color.Transparent), center = Offset(size.width * 0.5f, 0f), radius = size.width * 1.1f))
            }
            .graphicsLayer { alpha = enter.value; val s = 0.96f + 0.04f * enter.value; scaleX = s; scaleY = s },
    ) {
        if (applet == null) {
            EmptyBow("This applet was deleted", Modifier.align(Alignment.Center))
            FitzIconButton(FitzIcons.Back, "Back", onClose, Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp))
            return@Box
        }
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            TopBar(st, applet, onClose)
            CrashBanner(st, applet)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Stage(st, applet, onPreviewPos = { previewPos = it })
                ToastPill(st, Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp))
            }
            Composer(st, env, onAnnotate = { startAnnotate() })
        }

        // Menus and panels (Bubble Pop).
        if (st.menu != null) Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { st.menu = null })
        val themeItems = (listOf("" to "Default") + AppletKit.themes.map { it to it.replaceFirstChar(Char::titlecase) }).map { (k, label) ->
            MenuItem(label, icon = if (applet.theme == k) Icons.Rounded.Check else null) { Graph.applets.update(st.appletId) { it.copy(theme = k) } }
        }
        val topPad = Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 56.dp, end = 12.dp)
        BubbleMenu(st.menu == "theme", themeItems, { st.menu = null }, Modifier.align(Alignment.TopEnd).then(topPad))
        val more = listOf(
            MenuItem("View source", Icons.Rounded.Code) { st.sourceOpen = true },
            MenuItem("Duplicate", Icons.Rounded.ContentCopy) {
                runCatching {
                    val name = "${applet.name} copy"
                    val copy = AppletKit.create(StudioState.renameHtml(applet.html, name), null, name = name, description = applet.description, theme = applet.theme.ifBlank { null }, params = applet.paramsJson)
                    if (!applet.draft) AppletKit.keep(copy.id)
                    onSwitch(copy.id)
                }
            },
        )
        BubbleMenu(st.menu == "more", more, { st.menu = null }, Modifier.align(Alignment.TopEnd).then(topPad))

        BubbleHost(st.timelineOpen, { st.timelineOpen = false; st.scrub = null }, align = Alignment.TopCenter, origin = TransformOrigin(0.5f, 0f)) {
            Timeline(st, applet, Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 56.dp))
        }
        BubbleHost(st.renameOpen, { st.renameOpen = false }, align = Alignment.TopCenter, origin = TransformOrigin(0.3f, 0f)) {
            RenameBubble(st, applet, Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 56.dp))
        }
        BubbleHost(st.sourceOpen, { st.sourceOpen = false }, align = Alignment.Center) {
            SourceBubble(applet)
        }

        annotating?.let { s ->
            AnnotatorScreen(
                st = s.state, renderer = s.renderer, modelPerPx = 1f,
                onDone = {
                    s.state.stopEditing()
                    val out = runCatching { s.state.shot.copy(Bitmap.Config.ARGB_8888, true) }.getOrNull()
                    if (out != null) {
                        s.renderer.drawItems(Canvas(out), s.state.items, null, false, 0)
                        val r = s.crop
                        val l = r.left.coerceIn(0, out.width - 1); val t = r.top.coerceIn(0, out.height - 1)
                        val cw = r.width().coerceAtMost(out.width - l).coerceAtLeast(1); val ch = r.height().coerceAtMost(out.height - t).coerceAtLeast(1)
                        st.annotation = if (s.state.items.isEmpty()) null else runCatching { Bitmap.createBitmap(out, l, t, cw, ch) }.getOrNull()
                        if (st.annotation == null || st.annotation !== out) out.recycle()
                    }
                    annotating = null
                    st.mode = StudioMode.PICK
                },
                onCancel = { annotating = null; st.mode = StudioMode.PICK },
            )
        }
    }
}

private class AnnSession(val state: AnnState, val renderer: AnnRenderer, val crop: android.graphics.Rect)

private fun Color.toArgbCompat(): Int = android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

// ------------------------------------------------------------------------------------------------
// Top bar
// ------------------------------------------------------------------------------------------------

@Composable
private fun TopBar(st: StudioState, a: Applet, onClose: () -> Unit) {
    val c = Fitz.colors
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        FitzIconButton(FitzIcons.Back, "Close Studio", onClose)
        Row(
            Modifier.weight(1f).squish(shape = FitzShapes.pill) { st.renameOpen = true }.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(a.emoji, fontSize = 20.sp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(a.name, style = FitzType.title, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Applet Studio", style = FitzType.caption, color = c.textMuted)
            }
        }
        val ver = a.versions.size + 1
        Row(
            Modifier.squish(shape = FitzShapes.pill) { st.timelineOpen = !st.timelineOpen }
                .clip(FitzShapes.pill).background(if (st.scrub != null) Spectrum.Gold.copy(alpha = 0.18f) else c.glassRaised)
                .border(1.dp, if (st.scrub != null) Spectrum.Gold else c.hairline, FitzShapes.pill)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(FitzIcons.History, null, tint = c.textSecondary, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(st.scrub?.let { "v${it + 1}" } ?: "v$ver", style = FitzType.mono, color = c.textPrimary)
        }
        FitzIconButton(Icons.Rounded.Palette, "Theme", { st.menu = if (st.menu == "theme") null else "theme" })
        FitzIconButton(FitzIcons.More, "More", { st.menu = if (st.menu == "more") null else "more" })
    }
}

@Composable
private fun CrashBanner(st: StudioState, a: Applet) {
    val c = Fitz.colors
    val err = a.lastError
    AnimatedVisibility(err != null && st.running == null && st.scrub == null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(FitzShapes.input).background(c.bad.copy(alpha = 0.14f)).border(1.dp, c.bad.copy(alpha = 0.4f), FitzShapes.input)
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Warning, null, tint = c.bad, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Applet crashed", style = FitzType.label, color = c.textPrimary)
                Text(err.orEmpty().lineSequence().first().take(90), style = FitzType.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FitzButton("Fix it", { st.submit(quick = "Fix the crash", fixError = err) }, style = ButtonStyle.SOFT)
            FitzIconButton(FitzIcons.Close, "Dismiss", { AppletKit.clearError(st.appletId) }, size = 36.dp)
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Stage + live preview + pick layer
// ------------------------------------------------------------------------------------------------

@Composable
private fun Stage(st: StudioState, a: Applet, onPreviewPos: (Offset) -> Unit) {
    val c = Fitz.colors
    val checker = c.textPrimary.copy(alpha = if (c.dark) 0.025f else 0.035f)
    Box(
        Modifier.fillMaxSize().drawBehind {
            val s = 14.dp.toPx()
            val cols = (size.width / s).toInt() + 1; val rows = (size.height / s).toInt() + 1
            for (y in 0 until rows) for (x in 0 until cols) if ((x + y) % 2 == 0) drawRect(checker, Offset(x * s, y * s), Size(s, s))
        },
        contentAlignment = Alignment.TopCenter,
    ) {
        val frame = RoundedCornerShape(28.dp)
        Box(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp).widthIn(max = 440.dp).fillMaxWidth().fillMaxHeight()
                .drawBehind {
                    // Soft gold glow behind the device frame.
                    drawRoundRect(Spectrum.Gold.copy(alpha = 0.10f), Offset(-6.dp.toPx(), -6.dp.toPx()), Size(size.width + 12.dp.toPx(), size.height + 12.dp.toPx()), CornerRadius(34.dp.toPx()))
                }
                .clip(frame).background(c.surface).border(1.dp, c.hairline, frame),
        ) {
            Preview(st, a, Modifier.fillMaxSize().onGloballyPositioned { onPreviewPos(it.positionOnScreen()) })
        }
        if (st.scrub != null) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).clip(FitzShapes.pill).background(c.pillSurface)
                    .border(1.dp, Spectrum.Gold.copy(alpha = 0.6f), FitzShapes.pill).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Previewing v${st.scrub!! + 1}", style = FitzType.label, color = Color.White)
                Spacer(Modifier.width(8.dp))
                FitzButton("Restore", { st.restore(st.scrub!!) }, style = ButtonStyle.SOLID)
                FitzIconButton(FitzIcons.Close, "Back to current", { st.scrub = null }, size = 36.dp, tint = Color.White)
            }
        }
    }
}

@Composable
private fun Preview(st: StudioState, a: Applet, modifier: Modifier) {
    val ctx = LocalContext.current
    val c = Fitz.colors
    val settings by Graph.settings.state.collectAsState()
    val reduce = LocalReduceMotion.current || settings.reduceMotion
    val dark = c.dark
    val theme = AppletHost.themeFor(a, settings.appletTheme)
    val scrub = st.scrub?.takeIf { it in a.versions.indices }
    val override = scrub?.let { a.versions[it].html }
    val lease = remember { AppletPool.acquire("studio:${st.appletId}", priority = true) }
    DisposableEffect(lease) { onDispose { AppletPool.release(lease) } }

    // Cross-fade: the outgoing host's last frame stays on top until the new one has rendered.
    var lastFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(0f) }
    val host = remember(a.id, a.html.hashCode(), scrub, st.reloadKey) {
        AppletHost(ctx, a.id, AppletHost.Mode.FULL).also { it.htmlOverride = override }
    }
    DisposableEffect(host) {
        st.host = host
        host.load(theme, dark, reduce, true)
        onDispose {
            StudioState.captureWeb(host.webView)?.let { lastFrame = it.asImageBitmap() }
            if (st.host === host) st.host = null
            host.destroy()
        }
    }
    LaunchedEffect(host, theme, dark) { host.applyTheme(theme, dark) }
    LaunchedEffect(host, reduce) { host.setReduceMotion(reduce) }
    val ready by host.ready.collectAsState()
    LaunchedEffect(host, ready) {
        if (lastFrame != null) {
            if (!ready) { fade.snapTo(1f); return@LaunchedEffect }
            delay(60)
            fade.animateTo(0f, tween(if (reduce) 150 else 420, easing = FastOutSlowInEasing))
            lastFrame = null
        }
    }

    // Keep the picked elements' rects in sync with layout (scrolling, data loads) while the Studio is open.
    LaunchedEffect(host, st.picks.size, ready) {
        while (true) {
            val sels = st.picks.map { it.selector }
            if (sels.isNotEmpty() && ready) {
                val rs = StudioPicker.rects(host.webView, sels)
                sels.zip(rs).forEach { (s, r) -> if (r != null) st.rects[s] = r else st.rects.remove(s) }
            }
            delay(450)
        }
    }

    Box(modifier) {
        key(host) {
            AndroidView(factory = { host.webView.also { (it.parent as? ViewGroup)?.removeView(it) } }, modifier = Modifier.fillMaxSize())
        }
        lastFrame?.let { f ->
            Image(f, null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize().graphicsLayer {
                alpha = fade.value
                if (!reduce) { val s = 1f + 0.015f * (1f - fade.value); scaleX = s; scaleY = s }
            })
        }
        if (!ready && lastFrame == null) FitzSpinner(40.dp, Modifier.align(Alignment.Center))
        PickLayer(st, host)
    }
}

@Composable
private fun PickLayer(st: StudioState, host: AppletHost) {
    val c = Fitz.colors
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val reduce = LocalReduceMotion.current
    val picking = st.mode == StudioMode.PICK && st.scrub == null
    var busy by remember { mutableStateOf(false) }

    Box(
        Modifier.fillMaxSize().then(
            if (!picking) Modifier else Modifier.pointerInputPick(st.mode) { phase, pos ->
                val x = pos.x / density; val y = pos.y / density
                when (phase) {
                    0, 1 -> if (!busy) { busy = true; scope.launch { st.hover = StudioPicker.hover(host.webView, x, y); busy = false } }
                    2 -> scope.launch {
                        val p = StudioPicker.hover(host.webView, x, y) ?: st.hover
                        st.hover = null
                        if (p != null) { st.togglePick(p); haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                    }
                    else -> st.hover = null
                }
            }
        ),
    ) {
        // Shimmer over what is being edited (picked rects, or the whole preview).
        val running = st.running != null
        if (running) {
            val sweep = if (reduce) 0.5f else rememberInfiniteTransition(label = "shimmer").animateFloat(
                -0.4f, 1.4f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "sweep",
            ).value
            val sels = st.running?.picks?.map { it.selector }.orEmpty()
            Canvas(Modifier.fillMaxSize()) {
                val rects = sels.mapNotNull { st.rects[it] }.map { r -> androidx.compose.ui.geometry.Rect(r.x * density, r.y * density, (r.x + r.w) * density, (r.y + r.h) * density) }
                    .ifEmpty { listOf(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height)) }
                rects.forEach { r ->
                    val w = r.width.coerceAtLeast(1f)
                    val cx = r.left + w * sweep
                    val brush = if (reduce) Brush.linearGradient(listOf(Spectrum.Gold.copy(alpha = 0.14f), Spectrum.Gold.copy(alpha = 0.14f)))
                    else Brush.linearGradient(
                        listOf(Color.Transparent, Spectrum.GoldLight.copy(alpha = 0.28f), Spectrum.Cream.copy(alpha = 0.12f), Color.Transparent),
                        start = Offset(cx - w * 0.35f, r.top), end = Offset(cx + w * 0.35f, r.bottom),
                    )
                    drawRoundRect(brush, r.topLeft, r.size, CornerRadius(8.dp.toPx()))
                }
            }
        }
        // Picked outlines + numbered gold badges.
        Canvas(Modifier.fillMaxSize()) {
            st.picks.forEach { p ->
                val r = st.rects[p.selector] ?: return@forEach
                drawRoundRect(Spectrum.Gold.copy(alpha = 0.10f), Offset(r.x * density, r.y * density), Size(r.w * density, r.h * density), CornerRadius(8.dp.toPx()))
                drawRoundRect(Spectrum.Gold, Offset(r.x * density, r.y * density), Size(r.w * density, r.h * density), CornerRadius(8.dp.toPx()), style = Stroke(2.dp.toPx()))
            }
            st.hover?.let { h ->
                val r = h.rect
                drawRoundRect(Spectrum.GoldLight.copy(alpha = 0.16f), Offset(r.x * density, r.y * density), Size(r.w * density, r.h * density), CornerRadius(8.dp.toPx()))
                drawRoundRect(Spectrum.GoldLight, Offset(r.x * density, r.y * density), Size(r.w * density, r.h * density), CornerRadius(8.dp.toPx()), style = Stroke(2.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 6f))))
            }
        }
        st.picks.forEachIndexed { i, p ->
            val r = st.rects[p.selector] ?: return@forEachIndexed
            val pop = remember(p.selector) { Animatable(if (reduce) 1f else 0.3f) }
            LaunchedEffect(p.selector) { pop.animateTo(1f, if (reduce) Motion.reduced() else Motion.jelly()) }
            Box(
                Modifier.offset((r.x - 8).coerceAtLeast(0f).dp, (r.y - 8).coerceAtLeast(0f).dp).size(22.dp)
                    .graphicsLayer { scaleX = pop.value; scaleY = pop.value }
                    .clip(CircleShape).background(Spectrum.Gold).border(1.5.dp, Spectrum.Navy.copy(alpha = 0.9f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text("${i + 1}", style = FitzType.caption.copy(fontSize = 11.sp), color = Spectrum.Navy) }
        }
        st.hover?.let { h ->
            val above = h.rect.y > 30
            Text(
                h.chip,
                style = FitzType.caption, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset(h.rect.x.coerceAtLeast(4f).dp, (if (above) h.rect.y - 26 else h.rect.y + h.rect.h + 4).dp)
                    .widthIn(max = 260.dp).clip(FitzShapes.pill).background(Spectrum.Brass).padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

/** Pick gestures: 0 = down, 1 = move, 2 = up (select), 3 = cancel. Consumes everything so the applet never sees it. */
private fun Modifier.pointerInputPick(key: Any, on: (Int, Offset) -> Unit): Modifier = this.then(
    Modifier.pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            on(0, down.position)
            var last = down.position
            while (true) {
                val e = awaitPointerEvent()
                val ch = e.changes.firstOrNull { it.id == down.id }
                if (ch == null) { on(3, last); break }
                if (!ch.pressed) { on(2, ch.position); ch.consume(); break }
                if (ch.position != last) { last = ch.position; on(1, last) }
                ch.consume()
            }
        }
    }
)

// ------------------------------------------------------------------------------------------------
// Toast
// ------------------------------------------------------------------------------------------------

@Composable
private fun ToastPill(st: StudioState, modifier: Modifier) {
    val t = st.toast
    LaunchedEffect(t?.id) { if (t != null) { delay(if (t.undoIndex != null) 6000 else 8000); if (st.toast?.id == t.id) st.toast = null } }
    val last = remember { arrayOfNulls<StudioToast>(1) }
    if (t != null) last[0] = t
    AnimatedVisibility(t != null, modifier = modifier, enter = Motion.bubblePopIn(TransformOrigin(0.5f, 1f)), exit = Motion.bubblePopOut(TransformOrigin(0.5f, 1f))) {
        val shown = last[0] ?: return@AnimatedVisibility
        Row(
            Modifier.padding(horizontal = 20.dp).widthIn(max = 420.dp).clip(FitzShapes.pill).background(Color(0xF00B0C10))
                .border(1.dp, Spectrum.Gold.copy(alpha = 0.45f), FitzShapes.pill).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(Spectrum.Gold))
            Spacer(Modifier.width(10.dp))
            Text(shown.text, style = FitzType.label, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (shown.undoIndex != null) {
                Spacer(Modifier.width(6.dp))
                Text("Undo", style = FitzType.button, color = Spectrum.GoldLight, modifier = Modifier.squish(shape = FitzShapes.pill) { st.undo(shown) }.padding(horizontal = 12.dp, vertical = 8.dp))
            } else Spacer(Modifier.width(10.dp))
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Composer: chips, quick actions, status, input + mic + send, mode toggles
// ------------------------------------------------------------------------------------------------

@Composable
private fun Composer(st: StudioState, env: StudioEnv, onAnnotate: () -> Unit) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    val voice = remember { VoiceInput(ctx.applicationContext) }
    DisposableEffect(voice) { onDispose { voice.destroy() } }
    val vstatus by voice.status.collectAsState()
    val partial by voice.partial.collectAsState()
    val listening = vstatus == VoiceInput.Status.LISTENING
    val fr = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    GlassSurface(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 8.dp), shape = FitzShapes.card, raised = true, alive = st.running != null, rimColors = Spectrum.loop) {
        Column(Modifier.fillMaxWidth()) {
            // Progress + status line.
            AnimatedVisibility(st.running != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                val p by animateFloatAsState(st.progress, tween(500), label = "progress")
                Column {
                    Box(Modifier.fillMaxWidth().height(3.dp).background(c.hairline)) {
                        Box(Modifier.fillMaxWidth(p.coerceIn(0.02f, 1f)).height(3.dp).background(Brush.horizontalGradient(listOf(Spectrum.Gold, Spectrum.Brass))))
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        FitzSpinner(18.dp)
                        Spacer(Modifier.width(8.dp))
                        AnimatedContent(st.status, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "status", modifier = Modifier.weight(1f)) { s ->
                            Text("$s…", style = FitzType.label, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (st.queue.isNotEmpty()) Text("+${st.queue.size} queued", style = FitzType.monoSmall, color = c.textMuted, modifier = Modifier.padding(end = 6.dp))
                        FitzIconButton(FitzIcons.Stop, "Stop", { st.cancelRunning() }, size = 32.dp, tint = c.textMuted)
                    }
                }
            }
            // Inline error.
            st.error?.let { (msg, _) ->
                Row(
                    Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 10.dp).clip(FitzShapes.input).background(c.bad.copy(alpha = 0.12f))
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(msg, style = FitzType.label, color = c.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    FitzButton("Try again", { st.retry() }, style = ButtonStyle.SOFT)
                    FitzIconButton(FitzIcons.Close, "Dismiss", { st.error = null }, size = 34.dp)
                }
            }
            // Chips: picks + annotation.
            if (st.picks.isNotEmpty() || st.annotation != null) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    st.picks.forEachIndexed { i, p ->
                        PickChip("${CIRCLED.getOrElse(i) { "${i + 1}" }} ${p.chip}", onParent = {
                            st.web?.let { w -> scope.launch { StudioPicker.parent(w, p.selector)?.let { np -> st.replacePick(p, np) } } }
                        }, onRemove = { st.removePick(p) })
                    }
                    st.annotation?.let { b ->
                        val img = remember(b) { b.asImageBitmap() }
                        Row(
                            Modifier.clip(FitzShapes.pill).background(Spectrum.Gold.copy(alpha = 0.16f)).border(1.dp, Spectrum.Gold.copy(alpha = 0.5f), FitzShapes.pill)
                                .padding(start = 4.dp, end = 2.dp, top = 3.dp, bottom = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Image(img, null, contentScale = ContentScale.Crop, modifier = Modifier.size(26.dp).clip(CircleShape))
                            Spacer(Modifier.width(6.dp))
                            Text("Marked up", style = FitzType.label, color = c.textPrimary)
                            FitzIconButton(FitzIcons.Close, "Remove drawing", { st.annotation = null }, size = 28.dp, tint = c.textMuted)
                        }
                    }
                }
            }
            // Quick actions for picked elements.
            AnimatedVisibility(st.picks.isNotEmpty(), enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    QUICK.forEach { q ->
                        Text(
                            q, style = FitzType.label, color = if (q == "Remove") c.bad else c.textPrimary,
                            modifier = Modifier.squish(shape = FitzShapes.pill) { st.submit(quick = QUICK_PROMPTS[q]) }
                                .clip(FitzShapes.pill).background(c.glass).border(1.dp, c.hairline, FitzShapes.pill).padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            // Input row.
            Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 8.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                Box(
                    Modifier.weight(1f).heightIn(min = 44.dp).clip(FitzShapes.input).background(c.glass).border(1.dp, if (listening) Spectrum.Gold else c.hairline, FitzShapes.input)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val placeholder = when {
                        listening -> partial.ifBlank { "Listening…" }
                        st.picks.isNotEmpty() -> "What should change about ${if (st.picks.size == 1) "it" else "them"}?"
                        st.mode == StudioMode.PICK -> "Tap elements to pick them, or describe a change"
                        else -> "Describe a change"
                    }
                    if (st.input.text.isEmpty()) Text(placeholder, style = FitzType.body, color = if (listening) c.textPrimary else c.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    BasicTextField(
                        value = st.input, onValueChange = { st.input = it },
                        textStyle = FitzType.body.copy(color = c.textPrimary), cursorBrush = Brush.linearGradient(listOf(Spectrum.Gold, Spectrum.Brass)),
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { st.submit() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(fr),
                    )
                }
                Spacer(Modifier.width(6.dp))
                FitzIconButton(FitzIcons.Mic, if (listening) "Stop listening" else "Speak", {
                    if (listening) voice.stop() else VoiceInput.withPermission(ctx, aside = env.stepAside) {
                        voice.start(true) { text ->
                            val prev = st.input.text.trim()
                            val t = if (prev.isEmpty()) text else "$prev $text"
                            st.input = TextFieldValue(t, androidx.compose.ui.text.TextRange(t.length))
                        }
                    }
                }, size = 44.dp, tint = if (listening) Spectrum.Gold else c.textSecondary)
                val canSend = st.input.text.isNotBlank() || st.annotation != null
                Box(
                    Modifier.size(44.dp).graphicsLayer { alpha = if (canSend) 1f else 0.4f }
                        .squish(shape = CircleShape, enabled = canSend) { st.submit() }
                        .clip(CircleShape).background(Brush.linearGradient(listOf(Spectrum.Gold, Spectrum.Brass))),
                    contentAlignment = Alignment.Center,
                ) { Icon(FitzIcons.Send, if (st.running != null) "Queue change" else "Apply change", tint = Spectrum.Navy, modifier = Modifier.size(20.dp)) }
            }
            // Mode toggles.
            ModeToggle(st, onAnnotate, Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp, top = 2.dp))
        }
    }
}

@Composable
private fun PickChip(text: String, onParent: () -> Unit, onRemove: () -> Unit) {
    val c = Fitz.colors
    Row(
        Modifier.clip(FitzShapes.pill).background(Spectrum.Gold.copy(alpha = 0.16f)).border(1.dp, Spectrum.Gold.copy(alpha = 0.55f), FitzShapes.pill)
            .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = FitzType.label, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        FitzIconButton(Icons.Rounded.VerticalAlignTop, "Pick the parent instead", onParent, size = 30.dp, tint = c.textMuted)
        FitzIconButton(FitzIcons.Close, "Remove", onRemove, size = 30.dp, tint = c.textMuted)
    }
}

@Composable
private fun ModeToggle(st: StudioState, onAnnotate: () -> Unit, modifier: Modifier) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val modes = listOf(Triple(StudioMode.VIEW, "Use", Icons.Rounded.TouchApp), Triple(StudioMode.PICK, "Pick", Icons.Rounded.AdsClick), Triple(StudioMode.ANNOTATE, "Draw", Icons.Rounded.Draw))
    val idx = modes.indexOfFirst { it.first == st.mode }.coerceAtLeast(0)
    val pos by animateFloatAsState(idx.toFloat(), if (reduce) Motion.reduced() else Motion.jelly(), label = "mode")
    BoxWithConstraints(modifier.fillMaxWidth().height(38.dp).clip(FitzShapes.pill).background(c.glass).border(1.dp, c.hairline, FitzShapes.pill)) {
        val w = maxWidth / modes.size
        // Gummy thumb: stretches while travelling.
        val frac = pos - kotlin.math.floor(pos)
        val stretch = 1f + 0.25f * (1f - kotlin.math.abs(frac * 2f - 1f))
        Box(
            Modifier.offset(x = w * pos).width(w).fillMaxHeight().padding(3.dp)
                .graphicsLayer { scaleX = if (reduce) 1f else stretch.coerceAtMost(1.25f) }
                .clip(FitzShapes.pill).background(Spectrum.Gold.copy(alpha = 0.22f)).border(1.dp, Spectrum.Gold.copy(alpha = 0.6f), FitzShapes.pill),
        )
        Row(Modifier.fillMaxSize()) {
            modes.forEach { (m, label, icon) ->
                Row(
                    Modifier.weight(1f).fillMaxHeight().squish(shape = FitzShapes.pill) {
                        st.hover = null
                        if (m == StudioMode.ANNOTATE) onAnnotate() else st.mode = m
                    },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                ) {
                    val sel = m == st.mode
                    Icon(icon, null, tint = if (sel) c.textPrimary else c.textMuted, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(label, style = FitzType.label, color = if (sel) c.textPrimary else c.textMuted)
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Version timeline, rename, source
// ------------------------------------------------------------------------------------------------

@Composable
private fun Timeline(st: StudioState, a: Applet, modifier: Modifier) {
    val c = Fitz.colors
    val n = a.versions.size + 1 // including current
    GlassSurface(modifier.padding(horizontal = 12.dp).widthIn(max = 460.dp).fillMaxWidth(), shape = FitzShapes.card, raised = true) {
        Column(Modifier.padding(16.dp)) {
            Text("Versions", style = FitzType.headline, color = c.textPrimary)
            Text("Drag to preview. Restore keeps the current one in history.", style = FitzType.label, color = c.textSecondary)
            Spacer(Modifier.height(14.dp))
            // Scrub track: one dot per version, current on the right.
            val sel = st.scrub ?: (n - 1)
            Box(
                Modifier.fillMaxWidth().height(36.dp).pointerInput(n) {
                    fun at(x: Float): Int = if (n <= 1) 0 else ((x / size.width) * (n - 1) + 0.5f).toInt().coerceIn(0, n - 1)
                    fun set(i: Int) { st.scrub = if (i == n - 1) null else i }
                    detectHorizontalDragGestures(onDragStart = { set(at(it.x)) }) { ch, _ -> set(at(ch.position.x)) }
                }.pointerInput("tap$n") {
                    detectTapGestures { o -> val i = if (n <= 1) 0 else ((o.x / size.width) * (n - 1) + 0.5f).toInt().coerceIn(0, n - 1); st.scrub = if (i == n - 1) null else i }
                },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val cy = size.height / 2
                    val r = 6.dp.toPx()
                    val step = if (n <= 1) 0f else (size.width - 2 * r) / (n - 1)
                    drawLine(c.hairline, Offset(r, cy), Offset(size.width - r, cy), 2.dp.toPx())
                    for (i in 0 until n) {
                        val x = r + step * i
                        val on = i == sel
                        drawCircle(if (on) Spectrum.Gold else if (i == n - 1) Spectrum.Brass else c.textMuted, if (on) r * 1.5f else r * 0.8f, Offset(x, cy))
                        if (on) drawCircle(Color.White, r * 1.5f, Offset(x, cy), style = Stroke(1.5.dp.toPx()))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                for (i in (n - 1) downTo 0) {
                    val isCurrent = i == n - 1
                    val at = if (isCurrent) a.updatedAt else a.versions[i].at
                    val selected = (st.scrub ?: (n - 1)) == i
                    Row(
                        Modifier.fillMaxWidth().squish(shape = FitzShapes.input) { st.scrub = if (isCurrent) null else i }
                            .clip(FitzShapes.input).background(if (selected) Spectrum.Gold.copy(alpha = 0.14f) else Color.Transparent)
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("v${i + 1}", style = FitzType.mono, color = if (isCurrent) Spectrum.Gold else c.textSecondary, modifier = Modifier.width(40.dp))
                        Column(Modifier.weight(1f)) {
                            Text(StudioState.versionLabel(a, if (isCurrent) null else i), style = FitzType.body, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                (if (isCurrent) "Current · " else "") + DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
                                style = FitzType.caption, color = c.textMuted,
                            )
                        }
                        if (!isCurrent && selected) FitzButton("Restore", { st.restore(i) }, style = ButtonStyle.SOFT)
                    }
                }
            }
        }
    }
}

@Composable
private fun RenameBubble(st: StudioState, a: Applet, modifier: Modifier) {
    val c = Fitz.colors
    var name by remember { mutableStateOf(TextFieldValue(a.name, androidx.compose.ui.text.TextRange(a.name.length))) }
    var emoji by remember { mutableStateOf(a.emoji) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(120); runCatching { fr.requestFocus() } }
    fun save() {
        val n = name.text.trim().take(60)
        if (n.isNotEmpty()) Graph.applets.update(st.appletId) { it.copy(name = n, emoji = emoji.trim().ifEmpty { it.emoji }.take(8), html = StudioState.renameHtml(it.html, n)) }
        st.renameOpen = false
    }
    GlassSurface(modifier.padding(horizontal = 16.dp).widthIn(max = 420.dp).fillMaxWidth(), shape = FitzShapes.card, raised = true) {
        Column(Modifier.padding(16.dp)) {
            Text("Rename", style = FitzType.title, color = c.textPrimary)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    emoji, { emoji = it.take(8) }, singleLine = true, textStyle = FitzType.title.copy(color = c.textPrimary),
                    modifier = Modifier.width(56.dp).clip(FitzShapes.input).background(c.glass).border(1.dp, c.hairline, FitzShapes.input).padding(12.dp),
                )
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    name, { name = it }, singleLine = true, textStyle = FitzType.body.copy(color = c.textPrimary), cursorBrush = Brush.linearGradient(listOf(Spectrum.Gold, Spectrum.Brass)),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.weight(1f).focusRequester(fr).clip(FitzShapes.input).background(c.glass).border(1.dp, Spectrum.Gold.copy(alpha = 0.6f), FitzShapes.input).padding(horizontal = 14.dp, vertical = 13.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FitzButton("Cancel", { st.renameOpen = false }, style = ButtonStyle.GHOST)
                Spacer(Modifier.width(8.dp))
                FitzButton("Save", { save() })
            }
        }
    }
}

@Composable
private fun SourceBubble(a: Applet) {
    val c = Fitz.colors
    val ctx = LocalContext.current
    GlassSurface(Modifier.padding(16.dp).widthIn(max = 520.dp).fillMaxWidth().heightIn(max = 560.dp), shape = FitzShapes.card, raised = true) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Source", style = FitzType.title, color = c.textPrimary, modifier = Modifier.weight(1f))
                Text("${a.html.length} chars", style = FitzType.monoSmall, color = c.textMuted)
                Spacer(Modifier.width(8.dp))
                FitzButton("Copy", {
                    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(a.name, a.html))
                }, style = ButtonStyle.SOFT, icon = Icons.Rounded.ContentCopy)
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().weight(1f, fill = false).clip(FitzShapes.input).background(c.ink.copy(alpha = 0.6f)).padding(12.dp)) {
                SelectionContainer {
                    Text(a.html, style = FitzType.code, color = c.textSecondary, modifier = Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()))
                }
            }
        }
    }
}
