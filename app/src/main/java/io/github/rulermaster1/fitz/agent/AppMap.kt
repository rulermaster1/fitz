package io.github.rulermaster1.fitz.agent

import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.data.now
import io.github.rulermaster1.fitz.device.ScreenElement
import io.github.rulermaster1.fitz.device.ScreenObservation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.io.File

// AppMap (passive app learning): the machine graph behind Trails. Per package it records screen signatures
// (activity + stable control labels/ids), transitions (screen + control → next screen) and paths that reached a
// goal. Recording needs no model call. Only structural data is kept: control labels that pass [AppMap.safeLabel]
// (short, no digits runs, no emails/amounts) and view ids; never list content, typed text, names or amounts.

@Serializable
data class MapScreen(
    val sig: String,
    val name: String,
    val activity: String? = null,
    val keys: List<String> = emptyList(),
    val seen: Int = 1,
    val lastAt: Long = now(),
)

@Serializable
data class MapEdge(val from: String, val action: String, val to: String, val count: Int = 1, val lastAt: Long = now())

@Serializable
data class MapPath(val goal: String, val steps: List<String>, val count: Int = 1, val lastAt: Long = now())

@Serializable
data class AppGraph(
    val pkg: String,
    val label: String = "",
    val screens: List<MapScreen> = emptyList(),
    val edges: List<MapEdge> = emptyList(),
    val paths: List<MapPath> = emptyList(),
    val updatedAt: Long = now(),
)

/** One acting step of a run inside an app (for path recording at the end of the run). */
data class MapStep(val pkg: String, val from: String, val action: String, val to: String)

object AppMap {
    private const val MAX_SCREENS = 60
    private const val MAX_EDGES = 200
    private const val MAX_PATHS = 20
    private const val MAX_FILES = 100
    private const val MAX_BYTES = 96_000
    private const val NOTE_CAP = 600

    private val cache = HashMap<String, AppGraph?>()
    private val saveJobs = HashMap<String, Job>()

    val enabled: Boolean get() = Graph.settings.value.trailsEnabled

    private val dir: File get() = File(Graph.app.filesDir, "appmaps")
    private fun file(pkg: String) = File(dir, pkg.replace(Regex("[^\\w.]"), "_") + ".json")

    fun graph(pkg: String): AppGraph? = synchronized(this) {
        cache.getOrPut(pkg) {
            runCatching { file(pkg).takeIf { it.exists() }?.readText()?.let { AppJson.decodeFromString(AppGraph.serializer(), it) } }.getOrNull()
        }
    }

    /** Packages with a map whose label is mentioned in [text] (e.g. "in the calculator app"). */
    fun mentioned(text: String): List<String> {
        val t = text.lowercase()
        val files = dir.listFiles()?.map { it.name.removeSuffix(".json") }.orEmpty()
        return files.mapNotNull { pkg -> graph(pkg)?.takeIf { g -> g.label.length >= 3 && Regex("\\b" + Regex.escape(g.label.lowercase()) + "\\b").containsMatchIn(t) }?.pkg }.take(2)
    }

    private fun put(g: AppGraph) {
        synchronized(this) {
            cache[g.pkg] = g
            saveJobs[g.pkg]?.cancel()
            saveJobs[g.pkg] = Graph.scope.launch(Dispatchers.IO) {
                delay(1500)
                save(g.pkg)
            }
        }
    }

    private fun save(pkg: String) {
        val g = synchronized(this) { cache[pkg] } ?: return
        runCatching {
            dir.mkdirs()
            var out = g
            var text = AppJson.encodeToString(AppGraph.serializer(), out)
            while (text.length > MAX_BYTES && (out.edges.size > 10 || out.screens.size > 10)) {
                out = out.copy(edges = out.edges.sortedByDescending { it.lastAt }.take(out.edges.size / 2), screens = out.screens.sortedByDescending { it.lastAt }.take(out.screens.size * 3 / 4))
                text = AppJson.encodeToString(AppGraph.serializer(), out)
            }
            val f = file(pkg)
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            // LRU over apps.
            val files = dir.listFiles { x -> x.name.endsWith(".json") }.orEmpty()
            if (files.size > MAX_FILES) files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES).forEach { old ->
                old.delete(); synchronized(this) { cache.remove(old.name.removeSuffix(".json")) }
            }
        }
    }

    fun clear(pkg: String? = null) = synchronized(this) {
        if (pkg == null) { cache.clear(); dir.listFiles()?.forEach { it.delete() } } else { cache.remove(pkg); file(pkg).delete() }
    }

    // ------------------------------------------------------------------ scrubbing

    private val DIGITS2 = Regex("\\d{2,}")
    private val MONEY = Regex("[$€£¥₹₩₺₽₫฿]|\\b(usd|eur|gbp|rs)\\b", RegexOption.IGNORE_CASE)
    private val TIMEISH = Regex("\\d[:/.]\\d")

    /** A control label safe to keep: short, no digit runs, emails, amounts or times. Null = do not keep it. */
    fun safeLabel(raw: String?): String? {
        val l = raw?.trim()?.replace(Regex("\\s+"), " ") ?: return null
        if (l.isEmpty() || l.length > 28) return null
        if (l.split(' ').size > 4) return null
        if ('@' in l || DIGITS2.containsMatchIn(l) || MONEY.containsMatchIn(l) || TIMEISH.containsMatchIn(l)) return null
        return l
    }

    private fun idOf(e: ScreenElement): String? = e.viewId?.substringAfterLast('/')?.takeIf { it.isNotBlank() && it.length <= 40 }

    private fun listAreas(obs: ScreenObservation) =
        obs.elements.filter { it.scrollable && !it.horizontal && it.bounds.height() > obs.height / 5 }.map { it.bounds }

    private fun inList(e: ScreenElement, areas: List<android.graphics.Rect>) =
        areas.any { a -> a != e.bounds && a.contains(e.bounds) }

    /** How a control is named in the map: safe label, else #viewId; list content only by id. */
    private fun controlName(e: ScreenElement, areas: List<android.graphics.Rect>): String? {
        if (e.password) return null
        if (inList(e, areas)) return idOf(e)?.let { "list item #$it" }
        if (e.editable) return (if (e.showingHint) safeLabel(e.label) else null) ?: idOf(e)?.let { "#$it" } ?: "a text field"
        return safeLabel(e.label) ?: idOf(e)?.let { "#$it" }
    }

    // ------------------------------------------------------------------ screens

    data class ScreenKey(val sig: String, val name: String, val activity: String?, val keys: List<String>)

    private fun skip(pkg: String?): Boolean =
        pkg == null || pkg == Graph.app.packageName || pkg == "com.android.systemui" || pkg.contains("launcher", true)

    fun keyOf(obs: ScreenObservation): ScreenKey? {
        val pkg = obs.packageName
        if (skip(pkg) || obs.elements.isEmpty()) return null
        val areas = listAreas(obs)
        val keys = obs.elements.asSequence()
            .filter { (it.clickable || it.checkable || it.editable) && !inList(it, areas) }
            .mapNotNull { controlName(it, areas) }
            .distinct().take(24).toList().sorted().take(16)
        if (keys.isEmpty()) return null
        val activity = obs.activity
        val selectedTab = obs.elements.firstOrNull { it.selected && !inList(it, areas) }?.let { safeLabel(it.label) }
        val name = (selectedTab ?: activity?.removeSuffix("Activity")?.takeIf { it.isNotBlank() } ?: keys.first()).take(30)
        // Reuse an existing screen when this one is mostly the same (toggles, badges, optional buttons).
        val g = graph(pkg!!)
        g?.screens?.filter { it.activity == activity }?.maxByOrNull { jaccard(it.keys, keys) }?.let { s ->
            if (jaccard(s.keys, keys) >= 0.6) return ScreenKey(s.sig, s.name, activity, keys)
        }
        val sig = Integer.toHexString(((activity ?: "") + "|" + keys.joinToString("|")).hashCode())
        return ScreenKey(sig, name, activity, keys)
    }

    private fun jaccard(a: List<String>, b: List<String>): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        val sa = a.toSet(); val sb = b.toSet()
        return sa.intersect(sb).size.toDouble() / sa.union(sb).size
    }

    /** The control a screen tool acted on, in map words ("tap 'Transfer'"); null when it says nothing reusable. */
    fun actionOf(tool: String, args: JsonObject, pre: ScreenObservation?): String? {
        fun target(): ScreenElement? {
            val obs = pre ?: return null
            args.int("index")?.let { return obs.element(it) }
            val x = args.int("x"); val y = args.int("y")
            return if (x != null && y != null) obs.elements.filter { it.bounds.contains(x, y) }.minByOrNull { it.bounds.width() * it.bounds.height() } else null
        }
        val areas = pre?.let { listAreas(it) }.orEmpty()
        return when (tool) {
            "tap", "long_press" -> {
                val n = target()?.let { controlName(it, areas) } ?: return null
                (if (tool == "tap") "tap" else "long-press") + " '$n'"
            }
            "type_text" -> {
                val f = args.int("index")?.let { pre?.element(it) } ?: pre?.elements?.firstOrNull { it.editable && it.focused }
                "type in '${f?.let { controlName(it, areas) } ?: "a text field"}'" + if (args.bool("submit") == true) " + submit" else ""
            }
            "press_key" -> args.str("key")?.let { "press $it" }
            "swipe" -> "swipe"
            else -> null
        }
    }

    /**
     * Records one screen step: the screen reached and, when an acting tool moved between screens of the same app,
     * the transition. Cheap; called by the engine after every successful screen tool.
     */
    fun onStep(run: Run, tool: String, args: JsonObject, pre: ScreenObservation?, post: ScreenObservation?) {
        if (!enabled || run.background) return
        val obs = post ?: return
        if (obs === pre && tool !in setOf("get_screen", "screenshot")) return
        val pkg = obs.packageName ?: return
        val to = keyOf(obs) ?: return
        val label = run.appLabelOf(pkg)
        val t = now()
        var g = graph(pkg) ?: AppGraph(pkg, label)
        val existing = g.screens.firstOrNull { it.sig == to.sig }
        val screens = if (existing != null) g.screens.map { if (it.sig == to.sig) it.copy(seen = it.seen + 1, lastAt = t, keys = to.keys) else it }
        else (g.screens + MapScreen(to.sig, uniqueName(g, to.name), to.activity, to.keys, 1, t)).let { l -> if (l.size > MAX_SCREENS) l.sortedByDescending { it.lastAt }.take(MAX_SCREENS) else l }
        g = g.copy(label = label, screens = screens, updatedAt = t)
        val toName = g.screens.firstOrNull { it.sig == to.sig }?.name ?: to.name
        val from = pre?.takeIf { it.packageName == pkg }?.let { keyOf(it) }
        val action = if (from != null) actionOf(tool, args, pre) else null
        if (from != null && action != null) {
            val fromName = g.screens.firstOrNull { it.sig == from.sig }?.name ?: from.name
            run.mapSteps += MapStep(pkg, fromName, action, toName)
            if (from.sig != to.sig) {
                val e = g.edges.firstOrNull { it.from == from.sig && it.action == action && it.to == to.sig }
                val edges = if (e != null) g.edges.map { if (it === e) it.copy(count = it.count + 1, lastAt = t) else it }
                else (g.edges + MapEdge(from.sig, action, to.sig, 1, t)).let { l -> if (l.size > MAX_EDGES) l.sortedWith(compareByDescending<MapEdge> { it.lastAt }.thenByDescending { it.count }).take(MAX_EDGES) else l }
                g = g.copy(edges = edges)
            }
        }
        put(g)
    }

    private fun uniqueName(g: AppGraph, name: String): String {
        if (g.screens.none { it.name == name }) return name
        var i = 2
        while (g.screens.any { it.name == "$name $i" }) i++
        return "$name $i"
    }

    /** At the end of a successful run: the path that reached [goal] in [pkg] (keypad digit runs collapsed). */
    fun recordPath(run: Run, pkg: String, goal: String) {
        if (!enabled) return
        val steps = run.mapSteps.filter { it.pkg == pkg }
        if (steps.isEmpty()) return
        val out = ArrayList<String>()
        var screen: String? = null
        for (s in steps) {
            if (s.from != screen) { out += "on '${s.from}'"; screen = s.from }
            val keypad = Regex("tap '(.{1,2})'").matchEntire(s.action) != null
            if (keypad) { if (out.lastOrNull() != "tap keypad keys") out += "tap keypad keys" } else out += s.action
            if (s.to != s.from) { out += "→ '${s.to}'"; screen = s.to }
        }
        val compact = out.take(16)
        val g = graph(pkg) ?: return
        val goalClean = goal.trim().take(60)
        if (goalClean.isBlank()) return
        val same = g.paths.firstOrNull { it.goal.equals(goalClean, true) || (it.steps == compact && MemoryInjector.words(it.goal).intersect(MemoryInjector.words(goalClean)).size >= 2) }
        val t = now()
        val paths = if (same != null) g.paths.map { if (it === same) it.copy(goal = goalClean, steps = compact, count = it.count + 1, lastAt = t) else it }
        else (g.paths + MapPath(goalClean, compact, 1, t)).let { l -> if (l.size > MAX_PATHS) l.sortedByDescending { it.lastAt }.take(MAX_PATHS) else l }
        put(g.copy(paths = paths, updatedAt = t))
    }

    /** Fallback goal text without a model: personal bits removed. */
    fun scrubGoal(text: String, appLabel: String?): String {
        val keep = appLabel?.lowercase()?.split(' ')?.toSet().orEmpty()
        val t = text.replace(Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+"), "…")
            .replace(Regex("[$€£¥₹]?\\d[\\d.,:]*"), "#")
            .replace(Regex("[\"“”'‘’][^\"“”'‘’]{1,80}[\"“”'‘’]"), "…")
        val words = t.split(Regex("\\s+")).filter { it.isNotBlank() }
        return words.mapIndexed { i, w -> if (i > 0 && w.first().isUpperCase() && w.lowercase().trim(',', '.') !in keep) "…" else w }
            .joinToString(" ").replace(Regex("(… ?)+"), "… ").trim().take(60)
    }

    // ------------------------------------------------------------------ reading

    private fun nameOf(g: AppGraph, sig: String) = g.screens.firstOrNull { it.sig == sig }?.name ?: "?"

    /** Short prompt note (≤ ~600 chars) for an app the agent is entering or was asked about. */
    fun note(pkg: String, query: String): String? {
        if (!enabled) return null
        val g = graph(pkg) ?: return null
        if (g.edges.isEmpty() && g.paths.isEmpty()) return null
        val q = MemoryInjector.words(query)
        val sb = StringBuilder("[Known in ${g.label.ifBlank { pkg }} from earlier runs (AppMap; verify on screen, call app_map for more):")
        val paths = g.paths.sortedWith(compareByDescending<MapPath> { MemoryInjector.words(it.goal).intersect(q).size }.thenByDescending { it.count }.thenByDescending { it.lastAt })
        for (p in paths.take(2)) {
            val line = "\n- to ${p.goal}: ${p.steps.joinToString(" ")}"
            if (sb.length + line.length > NOTE_CAP - 60) break
            sb.append(line)
        }
        for (e in g.edges.sortedWith(compareByDescending<MapEdge> { it.count }.thenByDescending { it.lastAt })) {
            val line = "\n- from '${nameOf(g, e.from)}' ${e.action} → '${nameOf(g, e.to)}'"
            if (sb.length + line.length > NOTE_CAP - 1) break
            sb.append(line)
        }
        return sb.append(']').toString()
    }

    /** Full answer for the app_map tool. */
    fun describe(pkg: String, goal: String?, current: ScreenObservation?): String {
        val g = graph(pkg) ?: return "Nothing learned about this app yet."
        val sb = StringBuilder("AppMap for ${g.label.ifBlank { pkg }} ($pkg): ${g.screens.size} screens, ${g.edges.size} moves, ${g.paths.size} known paths. Learned passively; verify on screen.\n")
        val q = MemoryInjector.words(goal.orEmpty())
        val cur = current?.takeIf { it.packageName == pkg }?.let { keyOf(it) }
        if (goal != null && q.isNotEmpty()) {
            val targets = g.screens.filter { s -> (MemoryInjector.words(s.name + " " + s.keys.joinToString(" ")).intersect(q)).isNotEmpty() }.map { it.sig }.toSet()
            if (cur != null && targets.isNotEmpty()) {
                route(g, cur.sig, targets)?.let { r -> sb.append("Route from the current screen '${nameOf(g, cur.sig)}': ").append(r).append('\n') }
            }
            g.paths.filter { MemoryInjector.words(it.goal).intersect(q).isNotEmpty() }.sortedByDescending { it.count }.take(4).forEach {
                sb.append("Path that worked (×${it.count}) to ${it.goal}: ${it.steps.joinToString(" ")}\n")
            }
        }
        sb.append("Screens:\n")
        g.screens.sortedByDescending { it.seen }.take(20).forEach { s ->
            sb.append("- '${s.name}'${if (s.sig == cur?.sig) " (current)" else ""}: ${s.keys.take(10).joinToString(", ")}\n")
        }
        sb.append("Moves:\n")
        g.edges.sortedByDescending { it.count }.take(30).forEach { e -> sb.append("- '${nameOf(g, e.from)}' ${e.action} → '${nameOf(g, e.to)}' (×${e.count})\n") }
        if (goal == null && g.paths.isNotEmpty()) {
            sb.append("Paths:\n")
            g.paths.sortedByDescending { it.lastAt }.take(8).forEach { sb.append("- ${it.goal}: ${it.steps.joinToString(" ")}\n") }
        }
        return sb.toString().take(3500)
    }

    /** BFS over learned moves. */
    private fun route(g: AppGraph, from: String, targets: Set<String>): String? {
        if (from in targets) return "already there"
        val prev = HashMap<String, MapEdge>()
        val queue = ArrayDeque(listOf(from))
        val seen = hashSetOf(from)
        while (queue.isNotEmpty()) {
            val s = queue.removeFirst()
            for (e in g.edges.filter { it.from == s }) {
                if (!seen.add(e.to)) continue
                prev[e.to] = e
                if (e.to in targets) {
                    val chain = ArrayList<MapEdge>()
                    var c = e.to
                    while (c != from) { val pe = prev[c]!!; chain.add(0, pe); c = pe.from }
                    return chain.joinToString(" → ") { "${it.action} ('${nameOf(g, it.to)}')" }
                }
                queue.addLast(e.to)
            }
        }
        return null
    }
}
