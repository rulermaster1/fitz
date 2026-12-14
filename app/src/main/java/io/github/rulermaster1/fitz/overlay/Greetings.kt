package io.github.rulermaster1.fitz.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import io.github.rulermaster1.fitz.ui.motion.LocalReduceMotion
import io.github.rulermaster1.fitz.ui.theme.Fitz
import io.github.rulermaster1.fitz.ui.theme.FitzType
import androidx.compose.ui.unit.dp
import java.util.Calendar
import kotlin.random.Random

// ------------------------------------------------------------------------------------------------
// Empty-state welcome: a varied headline + subtitle, rolled once per summon. Weighted toward the moment
// (hour, weekday, season), the user's name and the app under the summon; never an immediate repeat.
// Voice (§2.1): calm, capable steward. Playful, never cringe; no exclamation marks.
// ------------------------------------------------------------------------------------------------

internal data class Greeting(val headline: String, val subtitle: String)

internal object Greetings {
    private class Line(val text: String, val weight: Int)

    private val recentHeads = ArrayDeque<String>()
    private val recentSubs = ArrayDeque<String>()
    private const val MEMORY = 10

    // --- headlines ---------------------------------------------------------------------------------------------

    private val anytime = listOf(
        "Let's noodle.", "Back at it.", "What's on deck?", "Ready when you are.", "Hold. Ask. Handled.",
        "Your move.", "Let's get into it.", "What are we fixing?", "Point me at it.", "Hello again.",
        "Here, and listening.", "Fresh slate.", "What's the plan?", "Let's make it quick.", "Go on, ask.",
        "At your service.", "What's next?", "Let's untangle something.", "Name the chore.", "One thing at a time.",
        "Let's sort it out.", "Small task or big one?", "Lighten the load.", "Let's tidy something up.", "Almost there already.",
        "What needs doing?", "The usual?", "Shall we?", "Ready for errands.", "Thinking cap on.",
        "Let's get you unstuck.", "Something to hand off?", "Clear head, open hands.", "Hand it over.", "Quiet. Capable. Here.",
    )

    private fun timely(cal: Calendar): List<Line> {
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val month = cal.get(Calendar.MONTH)
        val day = cal.get(Calendar.DAY_OF_MONTH)
        return buildList {
            when (h) {
                in 0..3 -> addAll(listOf("Hello, night owl.", "Still up?", "The quiet hours.", "Burning the midnight oil?", "Late one, huh.").map { Line(it, 4) })
                4 -> addAll(listOf("Up before the birds.", "Very early, or very late?").map { Line(it, 4) })
                in 5..8 -> addAll(listOf("Morning, early bird.", "Good morning.", "Coffee first?", "Rise and plan.", "Early start.").map { Line(it, 3) })
                in 9..11 -> addAll(listOf("Good morning.", "Morning momentum.", "Let's start the day right.").map { Line(it, 3) })
                in 12..13 -> addAll(listOf("Lunch break?", "Midday check-in.", "Good afternoon.").map { Line(it, 3) })
                in 14..17 -> addAll(listOf("Good afternoon.", "Afternoon slump? Hand it over.", "Second wind.").map { Line(it, 3) })
                in 18..21 -> addAll(listOf("Good evening.", "Evening, unwinding.", "Winding down?", "Wrapping up the day?").map { Line(it, 3) })
                else -> addAll(listOf("Late evening.", "One more thing before bed?", "Night shift.").map { Line(it, 3) })
            }
            when (dow) {
                Calendar.MONDAY -> addAll(listOf("Monday. Let's ease in.", "New week, clean slate.").map { Line(it, 2) })
                Calendar.TUESDAY -> add(Line("Tuesday, in stride.", 1))
                Calendar.WEDNESDAY -> add(Line("Midweek already.", 2))
                Calendar.THURSDAY -> add(Line("Almost Friday.", 2))
                Calendar.FRIDAY -> addAll(listOf("Happy Friday.", "Friday. Let's clear the deck.").map { Line(it, 3) })
                Calendar.SATURDAY, Calendar.SUNDAY -> addAll(listOf("Weekend mode.", "Slow weekend?", "Weekend errands?").map { Line(it, 3) })
            }
            if (dow == Calendar.SUNDAY && h >= 17) add(Line("Sunday reset.", 3))
            when (month) {
                Calendar.DECEMBER, Calendar.JANUARY, Calendar.FEBRUARY -> addAll(listOf("Cozy season.", "Cold out. Warm in here.").map { Line(it, 1) })
                Calendar.MARCH, Calendar.APRIL, Calendar.MAY -> add(Line("Spring cleaning?", 1))
                Calendar.JUNE, Calendar.JULY, Calendar.AUGUST -> add(Line("Long summer days.", 1))
                else -> add(Line("Sweater weather.", 1))
            }
            if (month == Calendar.JANUARY && day <= 3) add(Line("New year, clean slate.", 6))
            if (month == Calendar.DECEMBER && day in 24..26) add(Line("Happy holidays.", 6))
            if (month == Calendar.DECEMBER && day == 31) add(Line("Last one of the year.", 6))
            if (month == Calendar.OCTOBER && day == 31) add(Line("Spooky hours.", 6))
            if (month == Calendar.FEBRUARY && day == 14) add(Line("Love is in the air.", 5))
        }
    }

    private fun named(name: String, h: Int) = listOf(
        "Hey, $name.", "Hi, $name.", "Welcome back, $name.", "What's up, $name?", "Over to you, $name.",
        "Ready, $name.", "$name. What's the plan?",
        when (h) { in 5..11 -> "Morning, $name."; in 12..17 -> "Afternoon, $name."; in 18..23 -> "Evening, $name."; else -> "Still up, $name?" },
    ).map { Line(it, 2) }

    private class AppLines(val heads: List<String>, val subs: List<String>)

    private val apps: List<Pair<List<String>, AppLines>> = listOf(
        listOf("spotify", "music", "soundcloud", "deezer", "tidal") to AppLines(
            listOf("Over {app}. What's the vibe?", "Queue something good?"),
            listOf("Try: 'play something for focus'", "Try: 'add this song to my running playlist'"),
        ),
        listOf("android.gm", "gmail", "mail", "outlook") to AppLines(
            listOf("{app} again? Let's tame it.", "Inbox duty."),
            listOf("Try: 'archive the newsletters'", "Try: 'draft a polite no to this one'"),
        ),
        listOf("maps", "waze") to AppLines(
            listOf("Where to?", "Plotting a course?"),
            listOf("Try: 'how long to get home?'", "Try: 'find coffee on the way'"),
        ),
        listOf("chrome", "firefox", "browser", "brave", "opera") to AppLines(
            listOf("Down a rabbit hole?", "Reading something good?"),
            listOf("Try: 'summarise this page'", "Try: 'turn this into a table'"),
        ),
        listOf("youtube") to AppLines(
            listOf("Just one more video?", "Over {app}. Need the gist?"),
            listOf("Try: 'summarise this video'", "Try: 'save this to watch later'"),
        ),
        listOf("messaging", "whatsapp", "telegram", "signal", "messenger", "mms") to AppLines(
            listOf("Need the right words?", "Over {app}. Reply for you?"),
            listOf("Try: 'reply that I'm running late'", "Try: 'summarise this thread'"),
        ),
        listOf("calendar") to AppLines(
            listOf("Let's wrangle the week.", "Busy week?"),
            listOf("Try: 'find a free hour on Thursday'", "Try: 'move my 3 pm to tomorrow'"),
        ),
        listOf("camera", "photos", "gallery") to AppLines(
            listOf("Nice shot?", "Over {app}. Sorting the pile?"),
            listOf("Try: 'send the last photo to Sam'", "Try: 'what's in this picture?'"),
        ),
        listOf("slack", "teams", "discord") to AppLines(
            listOf("Catching up on {app}?", "So many threads."),
            listOf("Try: 'what did I miss?'", "Try: 'summarise this channel'"),
        ),
        listOf("amazon", "shop", "ebay", "etsy") to AppLines(
            listOf("Shopping around?", "Add to cart, or think twice?"),
            listOf("Try: 'compare these two'", "Try: 'track my last order'"),
        ),
        listOf("settings") to AppLines(
            listOf("Fiddling with settings?", "Lost in {app}?"),
            listOf("Try: 'turn on dark mode'", "Try: 'where's the battery saver?'"),
        ),
        listOf("clock", "deskclock") to AppLines(
            listOf("Time things?",),
            listOf("Try: 'set a timer for the pasta'", "Try: 'wake me at 7'"),
        ),
        listOf("instagram", "tiktok", "reddit", "twitter", "x.android", "threads") to AppLines(
            listOf("Scrolling break?", "Over {app}. Anything worth saving?"),
            listOf("Try: 'explain this post'", "Try: 'save this for later'"),
        ),
        listOf("keep", "notes", "docs", "notion", "obsidian") to AppLines(
            listOf("Thinking out loud?", "Let's shape some notes."),
            listOf("Try: 'turn this into a checklist'", "Try: 'tighten this paragraph'"),
        ),
    )

    private fun appLines(pkg: String?): AppLines? {
        val p = pkg?.lowercase() ?: return null
        return apps.firstOrNull { (keys, _) -> keys.any { p.contains(it) } }?.second
    }

    private fun overApp(label: String) = listOf(
        "Over $label. What's the move?", "Ready over $label.", "Need a hand with $label?", "$label, huh. Let's see.",
    ).map { Line(it, 2) }

    // --- subtitles ---------------------------------------------------------------------------------------------

    private val subtitles = listOf(
        "Try: 'set a timer for the pasta'", "Try: 'text Mom I'm on my way'", "Try: 'what's on my calendar tomorrow?'",
        "Try: 'turn on Do Not Disturb until 6'", "Try: 'remind me to water the plants'", "Try: 'find that email from Dana'",
        "Try: 'make a packing list for the weekend'", "Try: 'what's this app for?'", "Try: 'split the bill four ways'",
        "Try: 'play rain sounds for 20 minutes'", "Try: 'convert 5 miles to km'", "Try: 'plan a quiet Saturday'",
        "Hold the side key anytime.", "Ask out loud. The mic is right there.", "Widgets on request. Just describe one.",
        "Need a tracker? Say the word, it gets built.", "House rules per app. Add one anytime.", "Pin a favourite Action to the Shelf.",
        "Tap the eye chip to keep the screen private.", "Drag me down to go away, swipe up for more room.", "Type @ to point at an app.",
        "Type / to run a saved Action.", "Long-press a Shelf card to edit it.", "Runs show every tap they make.",
        "Every step is visible, and stoppable.", "Sensitive apps can be hands-off. Your call.", "Stuck mid-task? A nudge works.",
        "Big job? It can run while you do other things.", "Anything repetitive can become an Action.", "Annotate the screen to point at something.",
        "Attach a photo and ask about it.", "Short questions, short answers.", "Long errands welcome.",
        "Ask, or pick a start below.", "Say what you want done, not how.", "Errands, answers, small miracles.",
        "Fewer taps, same result.", "The boring parts, handled.", "A second pair of hands.",
        "Describe the outcome. The taps are covered.", "Nothing leaves without a check.", "Pause or stop at any point.",
        "Mini apps, made to order.", "Ask for a chart of anything.", "Lists, timers, replies, research.",
        "Whatever's on screen is fair game.", "Half a thought is enough to start.", "Think it, say it, done.",
        "Your phone, handled.", "Calm hands, quick work.", "One sentence is plenty.",
        "Choose a start below, or freestyle.", "The keyboard is optional.", "Rules stick. Say it once.",
        "Settings has the model picker.", "Thinking level is adjustable. Tap the model chip.", "Your history lives in the drawer.",
        "Bring the clutter, leave with a list.", "Ideas welcome, half-baked ones too.", "Today's chores, tomorrow's Actions.",
        "No task too small.", "The fine print, summarised.", "Compare, decide, done.",
    )

    private fun timelySubs(cal: Calendar): List<Line> {
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        return buildList {
            when (h) {
                in 0..4 -> addAll(listOf("Try: 'set an alarm for 7'", "Quick one, then sleep.", "Night mode, low voice.").map { Line(it, 3) })
                in 5..9 -> addAll(listOf("Try: 'what's my day look like?'", "Try: 'how's the commute?'").map { Line(it, 3) })
                in 11..13 -> add(Line("Try: 'find lunch nearby'", 3))
                in 17..20 -> addAll(listOf("Try: 'what should I cook tonight?'", "Try: 'remind me about this tomorrow'").map { Line(it, 3) })
                in 21..23 -> add(Line("Try: 'set an alarm for the morning'", 3))
            }
            if (dow == Calendar.FRIDAY) add(Line("Try: 'plan something for tonight'", 2))
            if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) add(Line("Try: 'weekend to-do list'", 2))
            if (dow == Calendar.MONDAY) add(Line("Try: 'what's due this week?'", 2))
        }
    }

    // --- picking -----------------------------------------------------------------------------------------------

    fun roll(pkg: String?, appLabel: String?, userName: String, cal: Calendar = Calendar.getInstance(), rnd: Random = Random.Default): Greeting {
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val name = userName.trim().substringBefore(' ')
        val app = appLines(pkg)
        val label = appLabel?.takeIf { it.isNotBlank() && pkg != null && !pkg.startsWith("io.github.rulermaster1.fitz") && !pkg.contains("launcher") }
        val heads = buildList {
            anytime.forEach { add(Line(it, 1)) }
            addAll(timely(cal))
            if (name.isNotEmpty()) addAll(named(name, h))
            if (label != null) {
                addAll(overApp(label))
                app?.heads?.forEach { add(Line(it.replace("{app}", label), 4)) }
            }
        }
        val subs = buildList {
            subtitles.forEach { add(Line(it, 1)) }
            addAll(timelySubs(cal))
            if (label != null) app?.subs?.forEach { add(Line(it, 5)) }
        }
        return synchronized(this) {
            Greeting(pick(heads, recentHeads, rnd), pick(subs, recentSubs, rnd))
        }
    }

    private fun pick(lines: List<Line>, recent: ArrayDeque<String>, rnd: Random): String {
        val pool = lines.filter { it.text !in recent }.ifEmpty { lines }
        var r = rnd.nextInt(pool.sumOf { it.weight })
        val chosen = pool.first { r -= it.weight; r < 0 }.text
        recent.addLast(chosen)
        while (recent.size > MEMORY) recent.removeFirst()
        return chosen
    }
}

/**
 * The welcome headline (Fraunces) with its subtitle (Figtree). Words rise in with a 55 ms stagger; the
 * subtitle fades in behind them. Reduce motion → static.
 */
@Composable
internal fun GreetingBlock(g: Greeting, modifier: Modifier = Modifier) {
    val c = Fitz.colors
    val reduce = LocalReduceMotion.current
    val words = remember(g.headline) { g.headline.split(' ') }
    val stagger = 55L
    val per = 460L
    val total = stagger * (words.size - 1).coerceAtLeast(0) + per
    var elapsed by remember(g.headline) { mutableLongStateOf(if (reduce) Long.MAX_VALUE / 2 else 0L) }
    val sub = remember(g.subtitle) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(g.headline) {
        if (reduce) return@LaunchedEffect
        val t0 = withFrameNanos { it }
        while (elapsed < total) withFrameNanos { elapsed = (it - t0) / 1_000_000L }
    }
    LaunchedEffect(g.subtitle) {
        if (reduce) return@LaunchedEffect
        kotlinx.coroutines.delay(total / 2)
        sub.animateTo(1f, tween(360, easing = FastOutSlowInEasing))
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        val headline = if (elapsed >= total) buildAnnotatedString { append(g.headline) } else buildAnnotatedString {
            words.forEachIndexed { i, w ->
                if (i > 0) append(' ')
                val p = ((elapsed - i * stagger).toFloat() / per).coerceIn(0f, 1f)
                val e = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.9f, 0.3f, 1.1f).transform(p).coerceIn(0f, 1.1f)
                pushStyle(SpanStyle(color = c.textPrimary.copy(alpha = e.coerceAtMost(1f)), baselineShift = BaselineShift(-0.28f * (1f - e))))
                append(w)
                pop()
            }
        }
        Text(
            headline, style = FitzType.display, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            g.subtitle, style = FitzType.body, color = c.textSecondary, textAlign = TextAlign.Center,
            modifier = Modifier.graphicsLayer { alpha = sub.value; translationY = (1f - sub.value) * 6.dp.toPx() },
        )
    }
}
