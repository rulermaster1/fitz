package io.github.rulermaster1.fitz.applet

import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.data.Applet
import io.github.rulermaster1.fitz.data.AppletVersion
import io.github.rulermaster1.fitz.data.now
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Film Kit applets (DESIGN §7): creation, patch edits, versions, input push and the authoring guide given to the model.
 * Storage goes through [Graph.applets]; live WebView hosts register here so pushes and edits reach them.
 */
object AppletKit {
    /** DESIGN §7.7, verbatim. */
    const val AUTHORING_GUIDE: String = """**Film Kit — applet rules.** Write ONE HTML fragment (no `<html>`, no external scripts, fonts or CDNs). `film.css`, `film.js` and `Fitz` are already loaded.
1. **Header.** Line 1 is a manifest comment: `<!-- name: … | emoji: … | height: 360 | refresh: 15m | hosts: api.example.com -->`. List every extra host you fetch from. Never embed API keys.
2. **Structure.** Root is one `<f-stack>`. Mobile-first, 320–420 px wide, any height; no fixed heights except charts. No horizontal page scroll; use `f-scroll x` or `f-pager`. Touch targets ≥ 44 px.
3. **Components, not divs.** Numbers → `f-hero` / `f-stat` / `f-number`; choices → `f-segmented`; collections → `f-list`; anything over time → `f-chart`. Custom CSS only for what the kit lacks, ≤ 30 lines, using tokens (`var(--f-accent)`) or `tone="ok|warn|bad|accent|dim"`. Never hard-code colours or fonts. Never use `alert`, native `<select>` or file inputs.
4. **Charts.** Simplest: `<f-chart source="stock:NVDA" types="line,area,candle" ranges="1D,1W,1M,1Y">` — data, type switcher and range switcher included, no script. For your own data: `<f-chart data="rows" x="t" y="close" bind-type="type" bind-range="range" height="220">` plus `<f-range bind="range">` and `<f-chart-type bind="type" options="line,area,candle">`. Change the bound value; the chart morphs. Never rebuild it.
5. **State.** `const s = Film.store({range:'1M', type:'line', rows:[]}, {persist:['range','type']})`. Wire UI with `bind`, `text`, `show`, `each`, `on-tap`. Do not touch the DOM by hand. The applet must look right when reopened tomorrow from saved state alone.
6. **Data.** Only `Fitz.stocks`, `Fitz.news`, `Fitz.fetch` — never `fetch` or `XMLHttpRequest`. Render first from `Fitz.input` (data pushed by the owning Action) or saved state, then load inside `Fitz.onRefresh(async () => { … })`. Show `f-skeleton` while loading (or `<f-loader size="40">`, the bow-tie spinner, for short waits), `f-empty` when there is nothing, `f-banner tone="bad"` with a retry button on failure. Never show raw errors or a blank card. Read `Fitz.params` for inputs and provide defaults so the applet works standalone.
7. **Motion.** Root gets `anim="rise" stagger="40"`. Numbers that change go in `f-number`. Wrap layout changes in `Film.flip(() => …)`. One accent animation per interaction; no endless loops.
8. **Theme.** Set `data-theme` on the root only if the user asked or the content strongly fits: finance → `ledger`, reading → `paper`, fun → `arcade`. Otherwise omit it (inherits `film`).
9. **AI inside.** `Fitz.ask(prompt, {json:true})` only on an explicit user tap, with a strict output shape; cache the answer in state. To do something on the phone call `Fitz.agent("…")`.
10. **Size and edits.** ≤ 250 lines, one purpose per applet. To change an existing applet call `update_applet` with a patch, not a rewrite.
11. **Check before returning.** Works from cached state offline; no overflow; dark and light both readable; every tap gives feedback.

Skeleton:
`<!-- name: Portfolio | emoji: 📈 | height: 380 | refresh: 15m -->`
`<f-stack gap="12" anim="rise" stagger="40">`
`<f-hero bind="total" format="currency" delta="{dayPct}"></f-hero>`
`<f-chart source="stock:AAPL" types="line,area,candle" ranges="1D,1W,1M,1Y" height="220"></f-chart>`
`<f-list each="h in holdings"><f-item title="{h.symbol}" sub="{h.shares} shares" trailing="{h.value}"></f-item></f-list>`
`</f-stack>`
`<script>const s = Film.store({total:0, dayPct:0, holdings:[]}); Fitz.onRefresh(async () => { const d = Fitz.input || await Fitz.state.get('last'); if (d) Object.assign(s, d); });</script>`"""

    const val KIT_VERSION = 1
    const val MAX_VERSIONS = 20
    const val MAX_HTML_CHARS = 200_000
    const val MAX_STATE_CHARS = 262_144

    data class Manifest(val name: String?, val emoji: String?, val height: Int?, val refreshMinutes: Int?, val hosts: List<String>)

    val themes: List<String> = listOf("film", "ledger", "paper", "arcade")

    private val manifestRe = Regex("""<!--([\s\S]*?)-->""")

    /** Parses the line-1 manifest comment: `<!-- name: … | emoji: … | height: 360 | refresh: 15m | hosts: a.com, b.com -->`. */
    fun parseManifest(html: String): Manifest {
        val head = html.trimStart()
        val m = manifestRe.find(head)?.takeIf { it.range.first < 400 } ?: return Manifest(null, null, null, null, emptyList())
        val fields = HashMap<String, String>()
        for (part in m.groupValues[1].split('|')) {
            val i = part.indexOf(':')
            if (i <= 0) continue
            fields[part.substring(0, i).trim().lowercase()] = part.substring(i + 1).trim()
        }
        val height = fields["height"]?.let { Regex("""\d+""").find(it)?.value?.toIntOrNull() }
        val refresh = fields["refresh"]?.let { parseMinutes(it) }
        val hosts = (fields["hosts"] ?: fields["host"]).orEmpty()
            .split(',', ' ', ';').map { normalizeHost(it) }.filter { it.isNotEmpty() }.distinct()
        return Manifest(
            name = fields["name"]?.takeIf { it.isNotBlank() && it != "…" }?.take(60),
            emoji = fields["emoji"]?.takeIf { it.isNotBlank() && it != "…" }?.take(8),
            height = height,
            refreshMinutes = refresh,
            hosts = hosts,
        )
    }

    private fun parseMinutes(s: String): Int? {
        val t = s.trim().lowercase()
        if (t.isEmpty() || t == "off" || t == "none" || t == "0") return null
        val m = Regex("""^(\d+(?:\.\d+)?)\s*(s|sec|m|min|mins|minutes|h|hr|hours|d|day|days)?$""").find(t) ?: return null
        val n = m.groupValues[1].toDouble()
        val minutes = when (m.groupValues[2]) {
            "s", "sec" -> n / 60
            "h", "hr", "hours" -> n * 60
            "d", "day", "days" -> n * 1440
            else -> n
        }
        return minutes.toInt().coerceAtLeast(15)
    }

    internal fun normalizeHost(h: String): String =
        h.trim().lowercase().removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore('?').trim('.', ' ')

    /** Declared-host match; `*.example.com` covers subdomains. */
    internal fun hostMatches(pattern: String, host: String): Boolean {
        val p = normalizeHost(pattern)
        return when {
            p.isEmpty() -> false
            p.startsWith("*.") -> host == p.removePrefix("*.") || host.endsWith(p.removePrefix("*"))
            else -> host == p
        }
    }

    fun create(
        html: String,
        conversationId: String?,
        name: String? = null,
        description: String = "",
        theme: String? = null,
        params: String = "{}",
    ): Applet {
        val clean = html.trim()
        require(clean.isNotEmpty()) { "Applet HTML is empty" }
        require(clean.length <= MAX_HTML_CHARS) { "Applet HTML is too large (${clean.length} chars, max $MAX_HTML_CHARS)" }
        val m = parseManifest(clean)
        val a = Applet(
            name = name?.takeIf { it.isNotBlank() } ?: m.name ?: "Applet",
            emoji = m.emoji ?: "✨",
            description = description,
            html = clean,
            theme = theme?.lowercase()?.takeIf { it in themes } ?: "",
            kitVersion = KIT_VERSION,
            draft = true,
            paramsJson = validJson(params) ?: "{}",
            refreshMinutes = m.refreshMinutes,
            heightDp = (m.height ?: 360).coerceIn(120, 1200),
            sourceConversationId = conversationId,
        )
        Graph.applets.upsert(a)
        return a
    }

    /**
     * Patch = list of exact find→replace edits applied in order (each find must occur exactly once), or a full
     * replacement when [html] != null. The previous HTML is kept as a version (max 5).
     */
    fun update(appletId: String, edits: List<Pair<String, String>> = emptyList(), html: String? = null, note: String = ""): Applet {
        val a = Graph.applets.get(appletId) ?: throw IllegalArgumentException("No applet with id $appletId")
        var h = a.html
        if (html != null) {
            h = html.trim()
        } else {
            require(edits.isNotEmpty()) { "No edits given" }
            edits.forEachIndexed { i, (find, replace) ->
                require(find.isNotEmpty()) { "Edit ${i + 1}: find text is empty" }
                val idx = h.indexOf(find)
                if (idx < 0) throw IllegalArgumentException("Edit ${i + 1}: find text not found: \"${find.take(120)}\"")
                if (h.indexOf(find, idx + 1) >= 0) throw IllegalArgumentException("Edit ${i + 1}: find text occurs more than once; include more surrounding text")
                h = h.replaceRange(idx, idx + find.length, replace)
            }
        }
        require(h.isNotEmpty()) { "Applet HTML would be empty" }
        require(h.length <= MAX_HTML_CHARS) { "Applet HTML is too large (${h.length} chars, max $MAX_HTML_CHARS)" }
        if (h == a.html) return a
        val m = parseManifest(h)
        val updated = a.copy(
            html = h,
            name = m.name ?: a.name,
            emoji = m.emoji ?: a.emoji,
            heightDp = m.height?.coerceIn(120, 1200) ?: a.heightDp,
            refreshMinutes = if (m.refreshMinutes != null) m.refreshMinutes else a.refreshMinutes,
            versions = (a.versions + AppletVersion(a.html, now(), note.ifBlank { "Before edit" })).takeLast(MAX_VERSIONS),
            kitVersion = KIT_VERSION,
            lastError = null,
            updatedAt = now(),
        )
        Graph.applets.upsert(updated)
        return updated
    }

    fun keep(appletId: String) {
        Graph.applets.update(appletId) { it.copy(draft = false) }
    }

    /** Stores the payload as Fitz.input and fires `on("data")` + refresh handlers in any live host. */
    fun pushInput(appletId: String, json: String) {
        val payload = validJson(json) ?: AppJson.encodeToString(kotlinx.serialization.json.JsonPrimitive.serializer(), kotlinx.serialization.json.JsonPrimitive(json))
        Graph.applets.update(appletId) { it.copy(inputJson = payload, inputUpdatedAt = now()) }
        val hosts = live[appletId]?.toList().orEmpty()
        if (hosts.isNotEmpty()) Graph.scope.launch(Dispatchers.Main) { hosts.forEach { it.pushInput(payload) } }
    }

    fun restoreVersion(appletId: String, index: Int) {
        val a = Graph.applets.get(appletId) ?: throw IllegalArgumentException("No applet with id $appletId")
        val v = a.versions.getOrNull(index) ?: throw IllegalArgumentException("No version $index (have ${a.versions.size})")
        val rest = a.versions.filterIndexed { i, _ -> i != index } + AppletVersion(a.html, now(), "Before restore")
        val m = parseManifest(v.html)
        Graph.applets.upsert(
            a.copy(
                html = v.html, versions = rest.takeLast(MAX_VERSIONS), lastError = null,
                name = m.name ?: a.name, emoji = m.emoji ?: a.emoji, heightDp = m.height?.coerceIn(120, 1200) ?: a.heightDp,
                updatedAt = now(),
            )
        )
    }

    // ------------------------------------------------------------------------------------------------
    // Extras (additive): logs for AI debugging, error capture, samples, live host registry.
    // ------------------------------------------------------------------------------------------------

    private val logs = ConcurrentHashMap<String, ArrayDeque<String>>()
    internal val live = ConcurrentHashMap<String, MutableSet<AppletHost>>()
    private val _thumbs = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** Bumped whenever an applet's thumbnail file is rewritten. */
    val thumbVersions: StateFlow<Map<String, Long>> = _thumbs.asStateFlow()

    /** Last ~50 `Fitz.log` / console / error lines of an applet (newest last). Shown to the AI when it debugs. */
    fun recentLogs(appletId: String): List<String> = logs[appletId]?.let { synchronized(it) { it.toList() } }.orEmpty()

    internal fun log(appletId: String, level: String, line: String) {
        val q = logs.getOrPut(appletId) { ArrayDeque() }
        synchronized(q) {
            q.addLast("${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())} $level ${line.take(600)}")
            while (q.size > 50) q.removeFirst()
        }
    }

    internal fun recordError(appletId: String, message: String) {
        log(appletId, "ERROR", message)
        val msg = message.take(2000)
        Graph.applets.update(appletId) { if (it.lastError == msg) it else it.copy(lastError = msg) }
    }

    fun clearError(appletId: String) {
        Graph.applets.update(appletId) { it.copy(lastError = null) }
    }

    internal fun register(host: AppletHost) { live.getOrPut(host.appletId) { CopyOnWriteArraySet() }.add(host) }
    internal fun unregister(host: AppletHost) { live[host.appletId]?.remove(host) }
    internal fun thumbUpdated(appletId: String) { _thumbs.update { it + (appletId to now()) } }

    /** Bundled sample applets (assets/film/samples): "portfolio", "gallery". */
    suspend fun sampleHtml(name: String): String? = withContext(Dispatchers.IO) {
        runCatching { Graph.app.assets.open("film/samples/${name.substringAfterLast('/')}.html").bufferedReader().use { it.readText() } }.getOrNull()
    }

    internal fun validJson(s: String?): String? {
        if (s == null) return null
        return runCatching { AppJson.parseToJsonElement(s); s }.getOrNull()
    }
}
