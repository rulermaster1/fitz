package io.github.rulermaster1.fitz.agent

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Leash
import io.github.rulermaster1.fitz.data.Memory
import io.github.rulermaster1.fitz.data.MemoryKind
import io.github.rulermaster1.fitz.data.MemoryScope
import io.github.rulermaster1.fitz.data.MemoryStatus
import io.github.rulermaster1.fitz.data.Routine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Memory selection for injection (DESIGN §5.3): pinned, rules, app rules + Trails, Action rules, keyword facts. */
object MemoryInjector {
    /** About 1,200 tokens. */
    const val CHAR_CAP = 4800

    private val STOP = setOf("the", "a", "an", "and", "or", "to", "of", "in", "on", "for", "my", "me", "is", "it", "this", "that", "with", "please", "can", "you", "i", "what", "how")

    fun words(text: String): Set<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 && it !in STOP }.toSet()

    /** Relationship / everyday synonyms so "wife" finds a memory saved as "spouse" or "partner" (and vice versa). */
    private val SYNONYMS: List<Set<String>> = listOf(
        setOf("wife", "spouse", "partner", "husband", "hubby", "wifey", "missus", "bae"),
        setOf("mom", "mother", "mum", "mama", "mommy", "mummy", "ma"),
        setOf("dad", "father", "papa", "daddy", "pop", "pops"),
        setOf("brother", "bro", "sibling"), setOf("sister", "sis", "sibling"),
        setOf("son", "kid", "child", "boy"), setOf("daughter", "kid", "child", "girl"),
        setOf("grandma", "grandmother", "granny", "nana"), setOf("grandpa", "grandfather", "granddad"),
        setOf("girlfriend", "partner", "bae"), setOf("boyfriend", "partner", "bae"),
        setOf("boss", "manager", "supervisor"), setOf("friend", "buddy", "mate", "pal"),
        setOf("home", "house", "address"), setOf("work", "office", "job", "workplace"),
        setOf("cash", "money", "pay", "payment", "send", "transfer"),
        setOf("bank", "account", "card"), setOf("size", "sizes", "fit"),
        setOf("phone", "number", "mobile", "cell"), setOf("email", "mail", "gmail"),
    )

    private fun stem(w: String): String = when {
        w.length > 4 && w.endsWith("ies") -> w.dropLast(3) + "y"
        w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
        else -> w
    }

    /** Query words + stems + synonyms. */
    fun expand(q: Set<String>): Set<String> {
        val out = HashSet<String>()
        for (w in q) {
            out += w; out += stem(w)
            SYNONYMS.forEach { g -> if (w in g || stem(w) in g) out += g.filter { it.length > 2 } }
        }
        return out
    }

    fun score(m: Memory, q: Set<String>): Double {
        if (q.isEmpty()) return 0.0
        val mw = (words(m.text) + m.keywords.flatMap { words(it) + it.lowercase() } + listOfNotNull(m.targetLabel?.lowercase())).flatMap { listOf(it, stem(it)) }.toSet()
        val hits = q.count { w -> mw.any { it == w || (w.length > 4 && it.startsWith(w.take(5))) } }
        return hits.toDouble() + (m.useCount.coerceAtMost(20) * 0.02)
    }

    private fun active(): List<Memory> = Graph.memories.all.filter { it.enabled && it.status == MemoryStatus.ACTIVE }

    fun select(pkg: String?, routineId: String?, query: String): List<Memory> {
        val all = active()
        val out = LinkedHashMap<String, Memory>()
        fun addAll(list: List<Memory>) = list.forEach { out.putIfAbsent(it.id, it) }
        addAll(all.filter { it.pinned && it.kind != MemoryKind.TRAIL && (it.scope == MemoryScope.GLOBAL) })
        addAll(all.filter { it.kind == MemoryKind.RULE && it.scope == MemoryScope.GLOBAL })
        if (pkg != null) addAll(all.filter { it.scope == MemoryScope.APP && it.target == pkg && (it.kind == MemoryKind.RULE || it.kind == MemoryKind.TRAIL || it.pinned) })
        if (routineId != null) addAll(all.filter { it.scope == MemoryScope.ROUTINE && it.target == routineId })
        val q = expand(words(query))
        val factish = all.filter { it.kind == MemoryKind.FACT || it.kind == MemoryKind.PREFERENCE }
        // Keyword-matched facts, global or from any app (a clarification saved in Cash App helps when the user says "wife" anywhere).
        addAll(factish.map { it to score(it, q) }.filter { it.second >= 1.0 }.sortedByDescending { it.second }.take(12).map { it.first })
        // The foreground app's own facts / preferences.
        if (pkg != null) addAll(factish.filter { it.scope == MemoryScope.APP && it.target == pkg }.sortedByDescending { it.updatedAt }.take(6))
        // Mentioned apps' rules, facts and Trails (e.g. "in Gmail …" while summoned over another app).
        val lq = query.lowercase()
        addAll(all.filter { it.scope == MemoryScope.APP && it.targetLabel != null && it.targetLabel.length >= 3 && it.targetLabel.lowercase() in lq && it.kind != MemoryKind.TRAIL })
        addAll(all.filter { it.scope == MemoryScope.APP && it.kind == MemoryKind.TRAIL && it.targetLabel != null && it.targetLabel.length >= 3 && it.targetLabel.lowercase() in lq })
        var used = 0
        return out.values.filter { m ->
            val cost = m.text.length + 24
            if (used + cost > CHAR_CAP) false else { used += cost; true }
        }
    }

    /** Short note when the foreground app changes mid-run: that app's rules and Trails. */
    fun appNote(pkg: String, label: String, already: Set<String>): Pair<String, List<String>>? {
        val list = active().filter { it.scope == MemoryScope.APP && it.target == pkg && it.id !in already }
        if (list.isEmpty()) return null
        val sb = StringBuilder("[Now in $label. What is known for it (rules, facts, paths):]")
        list.take(8).forEach { sb.append("\n- ").append(fmt(it)) }
        return sb.toString() to list.map { it.id }
    }

    fun fmt(m: Memory): String {
        val tag = when (m.kind) {
            MemoryKind.RULE -> if (m.hard) "hard rule" else "soft rule"
            MemoryKind.TRAIL -> "trail"
            MemoryKind.PREFERENCE -> "preference"
            MemoryKind.FACT -> "fact"
        }
        val scope = when (m.scope) {
            MemoryScope.APP -> " · in ${m.targetLabel ?: m.target}"
            MemoryScope.ROUTINE -> " · this Action"
            MemoryScope.GLOBAL -> ""
        }
        return "($tag$scope, id ${m.id}) ${m.text}"
    }

    fun render(list: List<Memory>): String {
        if (list.isEmpty()) return "No memories apply. Call recall(query) if the user refers to something you should know."
        val sb = StringBuilder()
        val facts = list.filter { it.kind == MemoryKind.FACT || it.kind == MemoryKind.PREFERENCE }
        val rules = list.filter { it.kind == MemoryKind.RULE }
        val trails = list.filter { it.kind == MemoryKind.TRAIL }
        if (facts.isNotEmpty()) { sb.append("About the user:\n"); facts.forEach { sb.append("- ").append(fmt(it)).append('\n') } }
        if (rules.isNotEmpty()) { sb.append("Rules:\n"); rules.forEach { sb.append("- ").append(fmt(it)).append('\n') } }
        if (trails.isNotEmpty()) { sb.append("Trails (paths that worked before; structural hints, verify on screen):\n"); trails.forEach { sb.append("- ").append(fmt(it)).append('\n') } }
        sb.append("More memories may exist: call recall(query) to search them.")
        return sb.toString()
    }
}

object Prompts {
    fun deviceInfo(ctx: Context): String {
        val dm = ctx.resources.displayMetrics
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val battery = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        val charging = bm?.isCharging == true
        return "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), " +
            "screen ${dm.widthPixels}x${dm.heightPixels} px @${dm.densityDpi}dpi" +
            (battery?.let { ", battery $it%${if (charging) " charging" else ""}" } ?: "")
    }

    fun now(): String {
        val f = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.getDefault())
        return f.format(Date()) + " (" + TimeZone.getDefault().id + ")"
    }

    private fun leashText(l: Leash) = when (l) {
        Leash.FREE_REIN -> "Free rein (asks only for payments and credentials)"
        Leash.ASK_RISKY -> "Ask risky (asks before irreversible actions and payments)"
        Leash.ASK_FIRST -> "Ask first (also confirms typing, toggles and the first action in each app)"
    }

    data class Input(
        val ctx: Context,
        val foregroundPackage: String?,
        val foregroundLabel: String?,
        val memories: List<Memory>,
        val routine: Routine?,
        val routineInstructions: String?,
        val background: Boolean,
        val screenAvailable: Boolean,
        val visionEnabled: Boolean,
        val conversationAppletId: String?,
        val conversationId: String,
        /** The chat is an APPLET_EDIT chat for [conversationAppletId]. */
        val appletEdit: Boolean = false,
        /** AppMap knowledge for the apps in play (short). */
        val appMapNote: String? = null,
    )

    fun system(i: Input): String {
        val s = Graph.settings.value
        val sb = StringBuilder()
        sb.append(
            """
You are Fitz, an AI agent that lives on the user's Android phone. You act for the user — visibly and accountably — by using tools: you read and operate apps through the accessibility service, use phone intents, search the web, run code, remember things, and build small "applets" (mini UIs).

## Situation
- Now: ${now()}; locale ${Locale.getDefault().toLanguageTag()}.
- Device: ${deviceInfo(i.ctx)}.
- Foreground app: ${i.foregroundLabel?.let { "$it (${i.foregroundPackage})" } ?: "unknown / home screen"}.
- ${if (i.background) "This is a BACKGROUND run (scheduled or worker): the screen is NOT available; only non-screen tools work. The user is not watching: questions and confirmations reach them as a notification and may take minutes or never be answered, so ask only when you truly cannot proceed, and never for payments." else if (i.screenAvailable) "The screen is available: you can operate apps with the screen tools." else "The screen is NOT available right now (no overlay, screen off or locked). Screen tools will fail; use other tools, or finish and tell the user what you need."}
${if (s.userName.isNotBlank()) "- The user's name: ${s.userName}.\n" else ""}
## How to work
- Cheapest path first: memory/Trails → intents and deep links (open_url with tel:, mailto:, geo:, https deep links; set_timer, set_alarm) → web/API/code tools (web_search, fetch_page, http_request, run_python, stock_quote, news) → operating apps via the screen tree → screenshots last.
- Planning: for any multi-step request call set_plan FIRST with 2–8 tasks, each an imperative of ≤5 words with a kind (THINK, SCREEN, WEB, CODE, ASK). Keep it current with update_task (RUNNING when you start one, DONE/FAILED/SKIPPED when it ends). One-step asks skip the plan.
- Screen: observe with get_screen (a numbered element list). Act by element index (tap index=12) whenever possible; coordinates only when the element is missing. Every action returns the fresh screen, so you rarely need get_screen twice. Use screenshot when the tree is thin or ambiguous (games, canvases, keypads of unlabeled buttons, images, maps) or something looks wrong — screenshots carry numbered tags matching element indices, so you can still act by index. Never guess coordinates: a tap at x,y that is not an element from the list needs a screenshot within the last 2 steps. When the engine attaches a screenshot on its own ("hitch"), look at it before the next action.${if (!i.visionEnabled) " Routine screenshots are off for this model/settings; rely on the tree (the engine still attaches one on hitches when the model can see images)." else ""}
- Typing: type_text into the field index (it focuses it); submit=true presses the keyboard's action (search/send). Never type passwords, card numbers or one-time codes — use hand_to_user.
- After any irreversible action (send, post, delete, purchase), re-read the screen and verify it actually happened before reporting.
- If an attempt fails, try a different approach once. After two failed attempts at a task, mark it FAILED with update_task and finish explaining what blocked you — never loop silently.
- Login walls, captchas, payment entry, biometrics: call hand_to_user with a short imperative ("Sign in to Fidelity, then tap Done").
- Ask only when you truly cannot proceed or a real choice is the user's; prefer sensible defaults. Use `ask` (rich checkpoint) for anything beyond a one-line question; ask_user / confirm remain for quick single questions.
- Ask related questions TOGETHER in one `ask` (e.g. size + colour + quantity + delivery note), never one at a time. Pick the control that fits: single/multi choice, yes_no, number (quantities), rating, slider (budgets), date, time, color (with color_hex swatches), text.
- Visual choices (colours, variants, products, photos): give each option an `image` — "element:<index>" to crop the swatch/tile from the current screen, or an https image URL — so the user picks by sight. A single single-choice question is answered with one tap (no Continue), so keep such asks to one question when that is all you need.
- Fitz's own UI: a glowing edge (the Halo), a small pill (the Bead) and trays at the bottom belong to Fitz itself. They are never part of the app; ignore them and never tap them. The Bead hops out of the way of your touches automatically.
- The user can add notes mid-run ("[User note] …"); they take priority over the plan.
- Checkpoint pattern (shopping, booking, choosing among options — e.g. a product on Daraz/AliExpress/Amazon, a ride, a flight, a table): get to the candidate first (search, open it, select the right variant if you can), then call `ask` BEFORE committing — with a `card` (title, price exactly as shown, 2–5 facts like seller/rating/delivery, image = the element index of the product photo, or "screen"), the open choices as questions (colour/size/qty…), and actions such as ["Continue","Keep looking","Stop"]. The phone stays on that page so the user can inspect it. Then act on the answer: Continue → proceed with the chosen options; Keep looking → find another candidate and checkpoint again; a typed reply → follow it. Never add to cart, book or pay before this checkpoint unless the user already said exactly what to buy.
- Finish every run by calling finish(answer, outcome, quick_replies?) — or by replying with plain text when no tools were needed (= report). Choose the outcome by what the user wanted:
  - report — they asked to check, find out, summarise or explain something: the answer is shown (markdown; lead with the result, be brief).
  - quiet — they asked you to DO something and get out of the way: calls, playing music/video/podcasts, navigation, alarms, timers, opening an app or page, toggling a setting. The answer is a ≤5-word past-tense or participle confirmation ("Calling Mom", "Playing Shape of You", "Alarm set for 7:00"); add `undo` when it can be undone ("Stop the music"). No tray appears; the user stays in the app you opened.
  - handoff — you stopped at a place where the USER must finish: a checkout/payment page, a filled form to review and submit, a booking to confirm. The answer starts with an imperative ("Your turn — review and pay"). The screen is left as is with a small Done bar.

## Voice (UI copy and answers)
- No "I"; no exclamation marks; no apology longer than three words. Past tense when done ("Sent to Dana"). Imperative when the user must act.
- Tool calls are shown on the Bead in ≤6 words; keep plan titles ≤5 words, sentence case.

## The Leash (enforced by the engine, not by you)
- Level: ${leashText(s.leash)}${i.routine?.leash?.let { "; this Action overrides it with ${leashText(it)}" } ?: ""}.
- Irreversible and payment steps are confirmed with the user automatically when the level requires it — do not ask a separate confirm question for the same step. When the user declines, do not retry; ask what to do instead or finish.
- Always set `effect` on tap, long_press, type_text (with submit) and press_key(enter) honestly, judged by what the control does whatever language the UI is in (e.g. a "Senden"/"送信"/"إرسال" button is effect=send, "Kaufen"/"購入" is purchase). Under-declaring an effect to avoid a confirmation is never acceptable.
""".trimStart(),
        )
        val policies = s.appPolicies.filter { it.value.policy != io.github.rulermaster1.fitz.data.AppPolicyLevel.INHERIT || it.value.preApprovedVerbs.isNotEmpty() }
        if (policies.isNotEmpty()) {
            sb.append("- Per-app policies:\n")
            policies.forEach { (pkg, p) ->
                sb.append("  - ").append(p.label.ifBlank { pkg }).append(" (").append(pkg).append("): ").append(
                    when (p.policy) {
                        io.github.rulermaster1.fitz.data.AppPolicyLevel.HANDS_OFF -> "HANDS OFF — never open or read this app; if needed, tell the user"
                        io.github.rulermaster1.fitz.data.AppPolicyLevel.INHERIT -> "default"
                        else -> p.policy.name.lowercase().replace('_', ' ')
                    },
                )
                if (p.preApprovedVerbs.isNotEmpty()) sb.append("; pre-approved: ").append(p.preApprovedVerbs.joinToString())
                sb.append('\n')
            }
        }
        sb.append("\n## Memory\n").append(MemoryInjector.render(i.memories)).append('\n')
        i.appMapNote?.let { sb.append(it).append('\n') }
        sb.append("Precedence: the user's current message > hard rules > soft rules > Trails. If you override a rule because the user asked, say so (\"Skipping rule 'never archive' as asked\").\n")
        sb.append("Learning: when the user states a lasting preference with always/never/from now on, call remember(explicit=true). Inferred preferences: remember(explicit=false) — they become suggestions the user approves.\n")
        sb.append("Before asking the user who/which/where (a contact for \"my wife\", \"mom\", \"my boss\"; an account, card, address, size), check the memories above and call recall with the relationship and its synonyms (e.g. \"wife spouse partner\") — ask only if nothing matches. Use a remembered contact as is (still verify it on screen).\n")
        sb.append("Whenever the user clarifies an identity, relationship, account or recurring choice (\"my wife is Jane Doe\", \"use the Visa\"), call remember(explicit=true, kind=FACT, scope APP when it is app-specific, keywords with synonyms) right away, then continue.\n")

        if (s.customInstructions.isNotBlank()) {
            sb.append("\n## The user's standing instructions\n").append(s.customInstructions.trim()).append('\n')
        }
        if (i.routine != null) {
            sb.append("\n## Running the Action \"").append(i.routine.name).append("\"\n")
            if (i.routine.description.isNotBlank()) sb.append(i.routine.description).append('\n')
            sb.append("Instructions:\n").append(i.routineInstructions ?: i.routine.instructions).append('\n')
            if (i.routine.appletIds.isNotEmpty()) {
                sb.append("Linked applets: ").append(i.routine.appletIds.joinToString()).append(". Pass structured results in finish(data=…) — they are pushed into these applets as Fitz.input.\n")
            }
        }

        val applets = Graph.applets.all.filter { it.availableToAi && (!it.draft || it.sourceConversationId == i.conversationId) }
        sb.append("\n## Applets (show_applet to display, update_applet to change)\n")
        if (applets.isEmpty()) sb.append("None yet. make_applet builds one when a visual card helps (dashboards, charts, trackers, lists the user will revisit).\n")
        else applets.take(30).forEach { a ->
            sb.append("- ").append(a.id).append(" · ").append(a.emoji).append(' ').append(a.name)
            if (a.draft) sb.append(" (draft)")
            if (a.description.isNotBlank()) sb.append(" — ").append(a.description.take(100))
            sb.append('\n')
        }
        i.conversationAppletId?.let { id ->
            val a = Graph.applets.get(id)
            if (i.appletEdit && a != null) sb.append(appletEditSection(a))
            else sb.append("This chat edits applet ").append(id).append(": change it with update_applet (patch edits).\n")
        }

        val routines = Graph.routines.all.filter { it.enabled }
        sb.append("\n## Saved Actions (run_action to follow one; save_action proposes a new one)\n")
        if (routines.isEmpty()) sb.append("None yet.\n")
        else routines.take(30).forEach { r ->
            sb.append("- ").append(r.id).append(" · ").append(r.emoji).append(' ').append(r.name)
            if (r.description.isNotBlank()) sb.append(" — ").append(r.description.take(100))
            if (r.inputs.isNotEmpty()) sb.append(" (inputs: ").append(r.inputs.joinToString { it.key }).append(')')
            sb.append('\n')
        }
        sb.append(
            """

## Proposals
At most one proposal per result, only when clearly useful: a request the user will repeat → ACTION (save_action); time words ("every morning") → SCHEDULE; a tabular or time-series result the user will revisit → APPLET_KEEP. Put it in finish(proposal=…) or call save_action/propose. Never save anything silently.

## Bug reports (report_issue)
Fitz is open source; report_issue drafts a GitHub issue that the user reviews and files themselves (never sent automatically). Call it when:
- the user asks ("file a bug: it tapped the wrong button", "report that", "request a feature: …" → type FEATURE, "it should work differently" → type CHANGE);
- something is clearly broken in Fitz itself: a tool keeps failing with an error you can't work around, the same step failed repeatedly for no reason you can see, an app/screen behaves inconsistently with what Fitz reads, an applet throws errors, or Fitz's own UI misbehaves.
Not for: the user's own mistakes, a website being down, missing permissions the user can grant, or normal "not found" results. Max one per run; similar titles within 24 h are dropped, so don't retry. Write a specific title ("Tap on 'Send' in Gmail hits the attach button"), say what happened vs expected without personal content (no message text, names, numbers or addresses), then carry on or finish; mention in the answer that a report draft is ready to review.
""",
        )
        return sb.toString()
    }

    /** APPLET_EDIT chats: every message is a change request for this one applet. */
    fun appletEditSection(a: io.github.rulermaster1.fitz.data.Applet): String {
        val html = a.html
        val src = if (html.length <= APPLET_SRC_CAP) html else html.take(APPLET_SRC_CAP * 2 / 3) + "\n<!-- … ${html.length - APPLET_SRC_CAP} chars omitted; call show_applet(include_source=true) for the full source … -->\n" + html.takeLast(APPLET_SRC_CAP / 3)
        return buildString {
            append("\n## This chat edits the applet ${a.emoji} ${a.name} (id ${a.id})\n")
            append("Every message in this chat is a change request for THIS applet (unless it is plainly a question about it). ")
            append("Apply it with update_applet(applet_id=\"${a.id}\", edits=[{find, replace}…]) — exact find strings from the current source below; ")
            append("use html=… only for a big rewrite. This chat owns the applet: edits apply directly and create a new version (the previous one is kept). ")
            append("Keep the Film Kit rules (one HTML fragment, no external scripts/fonts/CDNs, film components and tokens). ")
            append("Then finish(outcome=report) with ONE line saying what changed (e.g. \"Added a weekly total row\"); the updated applet is attached so its preview refreshes. ")
            append("If the request is unclear, ask one short question instead of guessing.\n")
            if (a.description.isNotBlank()) append("Description: ").append(a.description.take(300)).append('\n')
            append("Theme: ").append(a.theme.ifBlank { "default" }).append(" · ").append(if (a.draft) "draft" else "kept").append(" · ${a.versions.size} earlier versions\n")
            a.lastError?.takeIf { it.isNotBlank() }?.let { append("Last error reported by the applet (fix it if related, or if the user asks to fix it): ").append(it.take(800)).append('\n') }
            append("Current source:\n```html\n").append(src).append("\n```\n")
            append("Film Kit reference:\n").append(io.github.rulermaster1.fitz.applet.AppletKit.AUTHORING_GUIDE.take(6000)).append('\n')
        }
    }

    private const val APPLET_SRC_CAP = 24_000

    /** `{key}` substitution in Action instructions. */
    fun substitute(instructions: String, values: Map<String, String>): String {
        var out = instructions
        values.forEach { (k, v) -> out = out.replace("{$k}", v) }
        return out
    }
}
