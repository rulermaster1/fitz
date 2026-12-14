package io.github.rulermaster1.fitz.overlay

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.motion.Motion
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzTheme
import io.github.rulermaster1.fitz.ui.theme.Spectrum
import io.github.rulermaster1.fitz.ui.theme.isDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Every overlay Compose root: theme from settings + reduce motion (setting, animator scale 0, battery saver). */
@Composable
internal fun OverlayRoot(m: OverlayModel, uri: UriHandler, content: @Composable () -> Unit) {
    val s = m.settings
    FitzTheme(dark = isDark(s), accent = s.accent) {
        CompositionLocalProvider(LocalReduceMotion provides m.reduceMotion, LocalUriHandler provides uri) { content() }
    }
}

/** Links from overlay windows: a service context needs NEW_TASK; the overlay steps aside first. */
internal class OverlayUriHandler(private val context: Context, private val beforeOpen: () -> Unit) : UriHandler {
    override fun openUri(uri: String) {
        beforeOpen()
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

// ------------------------------------------------------------------------------------------------
// App icons / labels (cached; loaded off the main thread)
// ------------------------------------------------------------------------------------------------

internal data class LaunchableApp(val label: String, val pkg: String)

internal object AppIcons {
    private val icons = LruCache<String, ImageBitmap>(64)
    private val labels = HashMap<String, String>()
    @Volatile private var apps: List<LaunchableApp>? = null

    fun cached(pkg: String?): ImageBitmap? = pkg?.let { icons.get(it) }

    suspend fun load(ctx: Context, pkg: String): ImageBitmap? = icons.get(pkg) ?: withContext(Dispatchers.IO) {
        runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()?.also { icons.put(pkg, it) }
    }

    fun label(ctx: Context, pkg: String?): String {
        if (pkg == null) return ""
        synchronized(labels) { labels[pkg]?.let { return it } }
        val l = runCatching {
            ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrElse { pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() } }
        synchronized(labels) { labels[pkg] = l }
        return l
    }

    suspend fun launchables(ctx: Context): List<LaunchableApp> = apps ?: withContext(Dispatchers.IO) {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            .map { LaunchableApp(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .filter { it.pkg != ctx.packageName }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
            .also { apps = it }
    }
}

@Composable
internal fun AppIcon(pkg: String?, size: Dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val img by produceState(AppIcons.cached(pkg), pkg) { value = pkg?.let { AppIcons.load(ctx, it) } }
    val bmp = img
    if (bmp != null) Image(bmp, null, modifier.size(size).clip(RoundedCornerShape(size * 0.28f)))
    else Box(modifier.size(size).clip(CircleShape).background(Fitz.colors.hairline))
}

// ------------------------------------------------------------------------------------------------
// IME in overlay windows
// ------------------------------------------------------------------------------------------------

internal enum class Win { CHAT, TASKS, TRAY, MODAL }

/**
 * Wires a BasicTextField: first touch makes its window focusable, then focuses the field and shows the keyboard;
 * focus changes feed [OverlayController.fieldFocus] (→ imeFocused, no auto-collapse while focused).
 */
internal fun Modifier.imeField(host: OverlayController, win: Win, key: String, requester: FocusRequester): Modifier = composed {
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    this
        .pointerInput(win) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (win != Win.CHAT) {
                    host.wantIme(win)
                    scope.launch { delay(90); runCatching { requester.requestFocus() }; keyboard?.show() }
                }
            }
        }
        .onFocusChanged { host.fieldFocus(win, key, it.isFocused) }
}

// ------------------------------------------------------------------------------------------------
// Bubble host (Bubble Pop with a 20 % scrim)
// ------------------------------------------------------------------------------------------------

@Composable
internal fun BubbleHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    align: Alignment = Alignment.BottomCenter,
    origin: TransformOrigin = TransformOrigin(0.5f, 1f),
    content: @Composable BoxScope.() -> Unit,
) {
    val reduce = LocalReduceMotion.current
    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(tween(120)), exit = fadeOut(tween(140))) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.2f)).pointerInput(Unit) { detectTapGestures { onDismiss() } })
        }
        AnimatedVisibility(
            visible,
            modifier = Modifier.align(align),
            enter = if (reduce) fadeIn(tween(150)) else Motion.bubblePopIn(origin),
            exit = if (reduce) fadeOut(tween(140)) else Motion.bubblePopOut(origin),
        ) { Box(Modifier.pointerInput(Unit) { detectTapGestures { } }, content = content) }
    }
}

// ------------------------------------------------------------------------------------------------
// Alive rim that rotates with the Halo (Bead) — reads the shared angle in the draw pass only.
// ------------------------------------------------------------------------------------------------

internal fun Modifier.rotatingRim(m: OverlayModel, colors: List<Color>, corner: Dp, width: Dp = 1.5.dp, glow: Boolean = true): Modifier =
    drawWithCache {
        val r = corner.toPx()
        val w = width.toPx()
        val g = 10.dp.toPx()
        val center = Offset(size.width / 2, size.height / 2)
        val glowColors = colors.map { it.copy(alpha = it.alpha * 0.28f) }
        onDrawWithContent {
            drawContent()
            val turn = m.haloAngle / 6.2831855f
            if (glow) drawRoundRect(
                Brush.sweepGradient(rotateStops(glowColors, turn), center),
                topLeft = Offset(-g / 2, -g / 2), size = androidx.compose.ui.geometry.Size(size.width + g, size.height + g),
                cornerRadius = CornerRadius(r + g / 2), style = Stroke(g),
            )
            drawRoundRect(
                Brush.sweepGradient(rotateStops(colors, turn), center),
                topLeft = Offset(w / 2, w / 2), size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
                cornerRadius = CornerRadius(r), style = Stroke(w),
            )
        }
    }

/** Rotates a looping colour list by [turn] (0..1) for sweep gradients drawn on non-circular shapes. */
internal fun rotateStops(colors: List<Color>, turn: Float): List<Color> {
    if (colors.size < 2) return colors
    val loop = if (colors.first() == colors.last()) colors.dropLast(1) else colors
    val n = loop.size
    val steps = 24
    val t0 = ((turn % 1f) + 1f) % 1f
    return List(steps + 1) { i ->
        val pos = ((i.toFloat() / steps) - t0 + 1f) % 1f * n
        val a = loop[pos.toInt() % n]
        val b = loop[(pos.toInt() + 1) % n]
        androidx.compose.ui.graphics.lerp(a, b, pos - pos.toInt())
    }
}

internal val PhaseSpectrum: List<Color> get() = Spectrum.loop
