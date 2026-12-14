package io.github.rulermaster1.fitz.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.rulermaster1.fitz.R
import io.github.rulermaster1.fitz.agent.AgentPhase
import io.github.rulermaster1.fitz.data.Settings
import io.github.rulermaster1.fitz.data.ThemeMode

// ------------------------------------------------------------------------------------------------
// Brand tokens — docs/DESIGN.md §13 (navy, cream and gold). Gold appears where the AI is alive.
// ------------------------------------------------------------------------------------------------

/**
 * Brand palette "navy, cream and gold" (DESIGN §13). Gold is Fitz (glow, send Dot, ghost touches, focus rings,
 * dark-mode accent); brass is its deep / pressed tone; cream is the highlight and the knot. Navy is the ground.
 * Historical object name kept so every surface picked up the rebrand at once; the rainbow lives ONLY in
 * [SummonRainbow]. No violet, no orange, no cobalt.
 */
object Spectrum {
    val Gold = Color(0xFFFFC93C)
    val GoldLight = Color(0xFFFFE08A)
    val Brass = Color(0xFFD4A933)
    val Cream = Color(0xFFF5E6B8)
    val Navy = Color(0xFF16213E)
    val NavyDeep = Color(0xFF0E1530)

    val stops = listOf(Brass, Gold, GoldLight)
    /** Soft gold loop for sweep rims / glows (cream highlight travelling round). */
    val loop = listOf(Gold, GoldLight, Gold, Cream, Gold)
    val thinking = listOf(Brass, GoldLight, Brass)
    fun sweep(): Brush = Brush.sweepGradient(loop)
    fun linear(): Brush = Brush.linearGradient(listOf(GoldLight, Gold, Brass))
}

/** The only rainbow in the app: the side-key summon ripple (DESIGN §12). Thin-film / soap-bubble hues. */
object SummonRainbow {
    val stops = listOf(
        Color(0xFF7C5CFF), Color(0xFF3BA7FF), Color(0xFF2EE6C5), Color(0xFFB8F25C),
        Color(0xFFFFC247), Color(0xFFFF6B8B), Color(0xFF7C5CFF),
    )
}

@Immutable
data class FitzColors(
    val dark: Boolean,
    val ink: Color,
    val glass: Color,
    val glassRaised: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val pillSurface: Color,
    val hairline: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    /** Text / icons sitting on an [accent] fill (navy on gold in dark mode, cream on navy in light). */
    val onAccent: Color,
    /** Soft accent fill (selected rows, soft buttons, tinted icon wells). Gold-over-navy alpha turns muddy, so it is a
     *  lifted navy in dark mode and a navy-tinted cream in light. */
    val accentSoft: Color,
    /** Gold highlight: send Dot, status dots, focus-ring glow, Learned chips. Brass in light mode for contrast. */
    val highlight: Color,
    val userBubble: Color,
    val onUserBubble: Color,
    val good: Color,
    val warn: Color,
    val bad: Color,
    val scrim: Color,
) {
    /** Phase colours (§2.4). */
    fun phase(p: AgentPhase): Color = when (p) {
        AgentPhase.THINKING -> highlight
        AgentPhase.ACTING -> Spectrum.Gold
        AgentPhase.WAITING_USER -> warn
        AgentPhase.PAUSED -> Color.White.copy(alpha = 0.3f)
        AgentPhase.ERROR -> bad
        AgentPhase.DONE -> good
        AgentPhase.IDLE -> accent
    }
}

private data class AccentPair(
    val darkAccent: Color, val darkOn: Color, val darkBubble: Color,
    val lightAccent: Color, val lightOn: Color, val lightBubble: Color,
)

/** Accent palettes (System › Look), all inside the navy / cream / gold family (§13). */
val AccentNames = listOf("Gold", "Brass", "Cream", "Mono")

private val Accents = mapOf(
    "Gold" to AccentPair(Color(0xFFFFC93C), Color(0xFF16213E), Color(0xFF24325C), Color(0xFF16213E), Color(0xFFF7F1E3), Color(0xFFE9DFC5)),
    "Brass" to AccentPair(Color(0xFFD4A933), Color(0xFF0E1530), Color(0xFF2A3354), Color(0xFF7A5C0E), Color(0xFFFFFDF7), Color(0xFFEDE0BC)),
    "Cream" to AccentPair(Color(0xFFF5E6B8), Color(0xFF16213E), Color(0xFF2B3760), Color(0xFF24325C), Color(0xFFF5E6B8), Color(0xFFF1E8CF)),
    "Mono" to AccentPair(Color(0xFFE9E6DD), Color(0xFF0E1530), Color(0xFF26304F), Color(0xFF0E1530), Color(0xFFFFFFFF), Color(0xFFE6E2D8)),
)

fun fitzColors(dark: Boolean, accent: String = "Gold"): FitzColors {
    val a = Accents[accent] ?: Accents.getValue("Gold")
    return if (dark) FitzColors(
        dark = true,
        ink = Color(0xFF0E1530),
        glass = Color(0xFF16213E).copy(alpha = 0.72f),
        glassRaised = Color(0xFF1E2A4D).copy(alpha = 0.95f),
        surface = Color(0xFF16213E),
        surfaceRaised = Color(0xFF1E2A4D),
        pillSurface = Color(0xFF0E1530).copy(alpha = 0.90f),
        hairline = Color(0xFFF5F1E6).copy(alpha = 0.11f),
        textPrimary = Color(0xFFF5F1E6),
        textSecondary = Color(0xFFBFC3D4),
        textMuted = Color(0xFF8189A3),
        accent = a.darkAccent,
        onAccent = a.darkOn,
        accentSoft = Color(0xFF2A365E),
        highlight = Spectrum.Gold,
        userBubble = a.darkBubble,
        onUserBubble = Color(0xFFF5F1E6),
        good = Color(0xFF2EE6A6),
        warn = Color(0xFFFF9F1C),
        bad = Color(0xFFFF4D6A),
        scrim = Color.Black.copy(alpha = 0.30f),
    ) else FitzColors(
        dark = false,
        ink = Color(0xFFF7F1E3),
        glass = Color(0xFFF7F1E3).copy(alpha = 0.80f),
        glassRaised = Color(0xFFFFFDF7).copy(alpha = 0.97f),
        surface = Color(0xFFFFFDF7),
        surfaceRaised = Color(0xFFEFE7D3),
        pillSurface = Color(0xFF16213E).copy(alpha = 0.92f),
        hairline = Color(0xFF16213E).copy(alpha = 0.12f),
        textPrimary = Color(0xFF16213E),
        textSecondary = Color(0xFF4A5370),
        textMuted = Color(0xFF8A8FA3),
        accent = a.lightAccent,
        onAccent = a.lightOn,
        accentSoft = Color(0xFFE6DFCC),
        highlight = Spectrum.Brass,
        userBubble = a.lightBubble,
        onUserBubble = Color(0xFF16213E),
        good = Color(0xFF0FA877),
        warn = Color(0xFFC75A00),
        bad = Color(0xFFD92B4B),
        scrim = Color.Black.copy(alpha = 0.18f),
    )
}

val LocalFitzColors = staticCompositionLocalOf { fitzColors(true) }

// ------------------------------------------------------------------------------------------------
// Type — Fraunces (display, never below 22 sp), Figtree (UI), Martian Mono (counters/code). §2.3
// ------------------------------------------------------------------------------------------------

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun fraunces(weight: Int) = Font(
    R.font.fraunces, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.Setting("SOFT", 100f), FontVariation.Setting("opsz", 72f)),
)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun figtree(weight: Int) = Font(R.font.figtree, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun martian(weight: Int) = Font(
    R.font.martian_mono, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.Setting("wdth", 87.5f)),
)

object FitzFonts {
    val Display = FontFamily(fraunces(500), fraunces(600))
    val Ui = FontFamily(figtree(400), figtree(500), figtree(600), figtree(700))
    val Mono = FontFamily(martian(400), martian(600))
}

/** Scale (sp): 11 caption · 13 label · 15 body · 17 title · 22 headline · 30 display · 44 hero. */
object FitzType {
    val hero = TextStyle(fontFamily = FitzFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-0.6).sp)
    val display = TextStyle(fontFamily = FitzFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.3).sp)
    val headline = TextStyle(fontFamily = FitzFonts.Display, fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp)
    val title = TextStyle(fontFamily = FitzFonts.Ui, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp)
    val body = TextStyle(fontFamily = FitzFonts.Ui, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp)
    val bodyStrong = body.copy(fontWeight = FontWeight.SemiBold)
    val label = TextStyle(fontFamily = FitzFonts.Ui, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp)
    val button = TextStyle(fontFamily = FitzFonts.Ui, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    val caption = TextStyle(fontFamily = FitzFonts.Ui, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp)
    /** Counters, timers, prices, model ids — always tabular. */
    val mono = TextStyle(fontFamily = FitzFonts.Mono, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, fontFeatureSettings = "tnum")
    val monoSmall = mono.copy(fontSize = 11.sp, fontWeight = FontWeight.Normal)
    val code = TextStyle(fontFamily = FitzFonts.Mono, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 18.sp)
}

private val MaterialType = Typography(
    displayLarge = FitzType.hero, displayMedium = FitzType.display, headlineMedium = FitzType.headline,
    headlineSmall = FitzType.headline, titleLarge = FitzType.title, titleMedium = FitzType.title,
    bodyLarge = FitzType.body, bodyMedium = FitzType.body, bodySmall = FitzType.label,
    labelLarge = FitzType.button, labelMedium = FitzType.label, labelSmall = FitzType.caption,
)

// ------------------------------------------------------------------------------------------------
// Shape — arched shoulders (§2.5)
// ------------------------------------------------------------------------------------------------

object FitzShapes {
    /** Sheets and trays: 32 top, 20 bottom. */
    val sheet = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp, bottomStart = 20.dp, bottomEnd = 20.dp)
    val sheetFlush = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    val card = RoundedCornerShape(20.dp)
    val input = RoundedCornerShape(16.dp)
    val pill = RoundedCornerShape(50)
    val bubbleUser = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)
    val bubbleAssistant = RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)
}

object Fitz {
    val colors: FitzColors @Composable get() = LocalFitzColors.current
    val type = FitzType
    val shapes = FitzShapes
}

@Composable
fun isDark(settings: Settings): Boolean = when (settings.themeMode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
}

@Composable
fun FitzTheme(dark: Boolean = isSystemInDarkTheme(), accent: String = "Gold", content: @Composable () -> Unit) {
    val c = fitzColors(dark, accent)
    val scheme = if (dark) darkColorScheme(
        primary = c.accent, secondary = c.highlight, background = c.ink, surface = c.surface,
        surfaceVariant = c.surfaceRaised, onPrimary = c.onAccent, onBackground = c.textPrimary,
        onSurface = c.textPrimary, onSurfaceVariant = c.textSecondary, error = c.bad, outline = c.hairline,
    ) else lightColorScheme(
        primary = c.accent, secondary = c.highlight, background = c.ink, surface = c.surface,
        surfaceVariant = c.surfaceRaised, onPrimary = c.onAccent, onBackground = c.textPrimary,
        onSurface = c.textPrimary, onSurfaceVariant = c.textSecondary, error = c.bad, outline = c.hairline,
    )
    // Every Compose host (Hub, overlay windows, annotator, pickers) wraps in FitzTheme: route its haptics through the gate.
    val baseHaptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val gated = androidx.compose.runtime.remember(baseHaptics) { io.github.rulermaster1.fitz.overlay.GatedHapticFeedback(baseHaptics) }
    CompositionLocalProvider(LocalFitzColors provides c, androidx.compose.ui.platform.LocalHapticFeedback provides gated) {
        MaterialTheme(colorScheme = scheme, typography = MaterialType, content = content)
    }
}
