package io.github.rulermaster1.fitz.applet

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Applet
import io.github.rulermaster1.fitz.data.now
import io.github.rulermaster1.fitz.ui.components.FitzSpinner
import io.github.rulermaster1.fitz.ui.components.FitzIconButton
import io.github.rulermaster1.fitz.ui.components.FitzIcons
import io.github.rulermaster1.fitz.ui.components.BubbleMenu
import io.github.rulermaster1.fitz.ui.components.ButtonStyle
import io.github.rulermaster1.fitz.ui.components.FitzButton
import io.github.rulermaster1.fitz.ui.components.EmptyBow
import io.github.rulermaster1.fitz.ui.components.GlassSurface
import io.github.rulermaster1.fitz.ui.components.MenuItem
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.motion.squish
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzShapes
import io.github.rulermaster1.fitz.ui.theme.FitzType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.hypot

// ------------------------------------------------------------------------------------------------
// WebView pool (§8.8): at most 2 live applet WebViews. Newer leases evict the oldest; FULL leases are evicted last.
// ------------------------------------------------------------------------------------------------

object AppletPool {
    const val MAX_LIVE = 2

    class Lease internal constructor(val key: String, val priority: Boolean) {
        internal var at = SystemClock.uptimeMillis()
        internal val state = mutableStateOf(true)
        val active: Boolean get() = state.value
    }

    private val leases = mutableListOf<Lease>()

    fun acquire(key: String, priority: Boolean = false): Lease {
        val l = Lease(key, priority)
        synchronized(leases) {
            leases += l
            while (leases.count { it.active } > MAX_LIVE) {
                val victim = leases.filter { it.active && it !== l }.sortedWith(compareBy<Lease>({ it.priority }, { it.at })).firstOrNull() ?: break
                victim.state.value = false
            }
        }
        return l
    }

    fun release(l: Lease) {
        synchronized(leases) { leases.remove(l) }
        l.state.value = false
    }
}

// ------------------------------------------------------------------------------------------------
// Shared pieces
// ------------------------------------------------------------------------------------------------

@Composable
private fun rememberApplet(appletId: String): Applet? {
    val all by Graph.applets.state.collectAsState()
    return all.firstOrNull { it.id == appletId }
}

/** Bloom (§6.4): circular clip expands from centre. A circle is a rounded square, so it clips on every API level. */
private class BloomShape(private val p: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = hypot(size.width, size.height) / 2f * p.coerceIn(0.001f, 1f)
        val cx = size.width / 2f; val cy = size.height / 2f
        return Outline.Rounded(RoundRect(cx - r, cy - r, cx + r, cy + r, CornerRadius(r)))
    }
}

private fun Modifier.bloom(p: Float): Modifier = graphicsLayer {
    val s = 0.9f + 0.1f * p
    scaleX = s; scaleY = s
    if (p < 1f) { shape = BloomShape(p); clip = true }
    alpha = (p * 2f).coerceAtMost(1f)
}

@Composable
private fun rememberBloom(): Float {
    val reduce = LocalReduceMotion.current
    val a = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) { if (a.value < 1f) a.animateTo(1f, tween(380, easing = FastOutSlowInEasing)) }
    return a.value
}

/** The live WebView surface for one applet. Recreated when the HTML changes or [reloadKey] bumps. */
@Composable
private fun AppletLive(
    applet: Applet,
    mode: AppletHost.Mode,
    visible: Boolean,
    modifier: Modifier = Modifier,
    onExpand: () -> Unit = {},
    bottomInsetDp: Int = 0,
    reloadKey: Int = 0,
    hostOut: (AppletHost?) -> Unit = {},
) {
    val context = LocalContext.current
    val settings by Graph.settings.state.collectAsState()
    val dark = Fitz.colors.dark
    val reduce = LocalReduceMotion.current || settings.reduceMotion
    val theme = AppletHost.themeFor(applet, settings.appletTheme)
    val host = remember(applet.id, applet.html.hashCode(), reloadKey) { AppletHost(context, applet.id, mode) }
    DisposableEffect(host) {
        hostOut(host)
        host.load(theme, dark, reduce, visible)
        onDispose { hostOut(null); host.destroy() }
    }
    SideEffect { host.onExpand = onExpand }
    LaunchedEffect(host, theme, dark) { host.applyTheme(theme, dark) }
    LaunchedEffect(host, reduce) { host.setReduceMotion(reduce) }
    LaunchedEffect(host, visible) { host.setVisible(visible) }
    LaunchedEffect(host, bottomInsetDp) { host.setBottomInset(bottomInsetDp) }
    val ready by host.ready.collectAsState()
    Box(modifier) {
        AndroidView(
            factory = { host.webView.also { (it.parent as? ViewGroup)?.removeView(it) } },
            modifier = Modifier.fillMaxSize(),
        )
        AnimatedVisibility(!ready, enter = fadeIn(tween(1)), exit = fadeOut(tween(220))) {
            ThumbnailImpl(applet, Modifier.fillMaxSize(), loading = true)
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Public composables (CONTRACTS.md)
// ------------------------------------------------------------------------------------------------

/**
 * Inline applet card (§3.8): 20 dp glass card, host header, body height = heightDp (max 420 dp).
 * Live WebView only while on screen and holding a pool lease; otherwise its thumbnail.
 */
@Composable
fun AppletCard(appletId: String, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val applet = rememberApplet(appletId)
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    if (applet == null) {
        GlassSurface(modifier.fillMaxWidth().height(72.dp), shape = FitzShapes.card, raised = true) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Applet removed", style = FitzType.label, color = c.textMuted) }
        }
        return
    }
    val bodyHeight by animateDpAsState(applet.heightDp.coerceIn(120, 420).dp, if (reduce) Motion.reduced() else Motion.bounce(), label = "appletHeight")
    val view = LocalView.current
    val minVisiblePx = with(LocalDensity.current) { 96.dp.toPx() }
    var onScreen by remember { mutableStateOf(false) }
    var lease by remember { mutableStateOf<AppletPool.Lease?>(null) }
    var host by remember { mutableStateOf<AppletHost?>(null) }
    LaunchedEffect(onScreen) {
        if (onScreen) { delay(120); if (lease?.active != true) { lease?.let(AppletPool::release); lease = AppletPool.acquire("card:$appletId:${System.identityHashCode(view)}") } }
        else { delay(500); lease?.let(AppletPool::release); lease = null }
    }
    DisposableEffect(Unit) { onDispose { lease?.let(AppletPool::release) } }
    val live = lease?.active == true
    val refreshing = host?.refreshing?.collectAsState()?.value == true
    val p = rememberBloom()

    GlassSurface(
        modifier.fillMaxWidth().bloom(p).onGloballyPositioned { co ->
            val b = co.boundsInWindow()
            onScreen = b.height >= minOf(minVisiblePx, co.size.height * 0.3f) && b.bottom > 0 && b.top < view.rootView.height
        },
        shape = FitzShapes.card, raised = true, alive = refreshing,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().height(44.dp).squish(onClick = onOpen).padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(applet.emoji, fontSize = 18.sp)
                Spacer(Modifier.width(8.dp))
                Text(applet.name, style = FitzType.title.copy(fontSize = 15.sp), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (applet.lastError != null) Box(Modifier.padding(horizontal = 6.dp).size(8.dp).background(c.warn, CircleShape))
                if (applet.draft) Text("Draft", style = FitzType.caption, color = c.textMuted, modifier = Modifier.padding(horizontal = 6.dp))
                FitzIconButton(Icons.Rounded.OpenInFull, "Open full screen", onOpen, size = 36.dp, tint = c.textMuted)
            }
            Box(Modifier.fillMaxWidth().height(bodyHeight)) {
                if (live) {
                    AppletLive(applet, AppletHost.Mode.CARD, visible = onScreen, modifier = Modifier.fillMaxSize(), onExpand = onOpen, hostOut = { host = it })
                } else {
                    ThumbnailImpl(applet, Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) {
                        lease?.let(AppletPool::release); lease = AppletPool.acquire("card:$appletId:${System.identityHashCode(view)}")
                    }, loading = false)
                }
            }
        }
    }
}

/** Full-screen applet (Chat panel at Full): host header with name, Refresh, Theme, Edit with AI and menu; Bloom entrance. */
@Composable
fun AppletFull(appletId: String, onClose: () -> Unit, onEditWithAi: () -> Unit, modifier: Modifier = Modifier) {
    val applet = rememberApplet(appletId)
    val c = Fitz.colors
    val context = LocalContext.current
    val p = rememberBloom()
    var host by remember { mutableStateOf<AppletHost?>(null) }
    var menu by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    val lease = remember(appletId) { AppletPool.acquire("full:$appletId", priority = true) }
    DisposableEffect(lease) { onDispose { AppletPool.release(lease) } }
    LaunchedEffect(appletId) { Graph.applets.update(appletId) { it.copy(lastOpenedAt = now()) } }
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val refreshing = host?.refreshing?.collectAsState()?.value == true

    Box(modifier.fillMaxSize().bloom(p).background(c.ink)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(top = topInset).height(56.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FitzIconButton(FitzIcons.Close, "Close", onClose)
                Text(applet?.emoji ?: "", fontSize = 20.sp, modifier = Modifier.padding(start = 4.dp, end = 8.dp))
                Text(applet?.name ?: "Applet", style = FitzType.title, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (refreshing) FitzSpinner(22.dp)
                FitzIconButton(Icons.Rounded.Refresh, "Refresh", { host?.refreshFromHost() })
                FitzIconButton(Icons.Rounded.Palette, "Theme", { menu = if (menu == "theme") null else "theme" })
                FitzIconButton(FitzIcons.Edit, "Edit in Studio", { io.github.rulermaster1.fitz.overlay.studio.AppletStudioLauncher.open(context, appletId) }, tint = c.accent)
                FitzIconButton(FitzIcons.More, "More", { menu = if (menu == "more") null else "more" })
            }
            if (applet?.lastError != null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                        .background(c.bad.copy(alpha = 0.12f), FitzShapes.input).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Applet crashed — fix it in Studio?", style = FitzType.label, color = c.textPrimary, modifier = Modifier.weight(1f))
                    FitzButton("Fix", { io.github.rulermaster1.fitz.overlay.studio.AppletStudioLauncher.open(context, appletId) }, style = ButtonStyle.SOFT)
                    FitzIconButton(FitzIcons.Close, "Dismiss", { AppletKit.clearError(appletId) }, size = 36.dp)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    applet == null -> EmptyBow("This applet was deleted", Modifier.align(Alignment.Center))
                    lease.active -> AppletLive(
                        applet, AppletHost.Mode.FULL, visible = true, modifier = Modifier.fillMaxSize(),
                        bottomInsetDp = bottomInset.value.toInt(), reloadKey = reloadKey, hostOut = { host = it },
                    )
                    else -> ThumbnailImpl(applet, Modifier.fillMaxSize(), loading = false)
                }
            }
        }

        if (menu != null) Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { menu = null })
        val a = applet
        if (a != null) {
            val themeItems = (listOf("" to "Default") + AppletKit.themes.map { it to it.replaceFirstChar(Char::titlecase) }).map { (key, label) ->
                MenuItem(label, icon = if (a.theme == key) Icons.Rounded.Check else null) { Graph.applets.update(appletId) { it.copy(theme = key) } }
            }
            BubbleMenu(menu == "theme", themeItems, { menu = null }, Modifier.align(Alignment.TopEnd).padding(top = topInset + 52.dp, end = 12.dp))
            val more = buildList {
                add(MenuItem("Edit in chat", FitzIcons.Sparkle) { onEditWithAi() })
                if (a.draft) add(MenuItem("Keep in library", FitzIcons.Pin) { AppletKit.keep(appletId); host?.toast("Kept") })
                add(MenuItem(if (a.availableToAi) "Hide from AI" else "Make available to AI", FitzIcons.Eye) { Graph.applets.update(appletId) { it.copy(availableToAi = !it.availableToAi) } })
                if (a.versions.isNotEmpty()) add(MenuItem("Undo last edit", FitzIcons.History) { runCatching { AppletKit.restoreVersion(appletId, a.versions.lastIndex) } })
                add(MenuItem("Copy source", FitzIcons.Edit) {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(a.name, a.html)); host?.toast("Source copied")
                })
                add(MenuItem("Reset saved data", FitzIcons.Delete, danger = true) { Graph.applets.update(appletId) { it.copy(stateJson = "{}") }; reloadKey++ })
            }
            BubbleMenu(menu == "more", more, { menu = null }, Modifier.align(Alignment.TopEnd).padding(top = topInset + 52.dp, end = 12.dp))
        }
    }
}

/** Static image (last capture) or a placeholder, for grids and off-screen cards. */
@Composable
fun AppletThumbnail(appletId: String, modifier: Modifier = Modifier) {
    val applet = rememberApplet(appletId)
    if (applet == null) {
        Box(modifier.background(Fitz.colors.surfaceRaised, FitzShapes.card))
        return
    }
    ThumbnailImpl(applet, modifier.background(Fitz.colors.surfaceRaised, FitzShapes.card), loading = false)
}

@Composable
private fun ThumbnailImpl(applet: Applet, modifier: Modifier, loading: Boolean) {
    val c = Fitz.colors
    val versions by AppletKit.thumbVersions.collectAsState()
    val path = applet.thumbnailPath
    val bmp by produceState<ImageBitmap?>(null, path, versions[applet.id]) {
        value = if (path == null) null else withContext(Dispatchers.IO) {
            runCatching { File(path).takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.absolutePath)?.asImageBitmap() } }.getOrNull()
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) {
            Image(b, contentDescription = applet.name, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
            if (loading) Box(Modifier.fillMaxSize().background(c.ink.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) { FitzSpinner(40.dp) }
        } else {
            Box(
                Modifier.fillMaxSize().background(Brush.radialGradient(listOf(c.accent.copy(alpha = 0.10f), c.surfaceRaised.copy(alpha = 0f)))),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (loading) FitzSpinner(44.dp) else Text(applet.emoji, fontSize = 34.sp)
                    Text(applet.name, style = FitzType.label, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
        }
    }
}
