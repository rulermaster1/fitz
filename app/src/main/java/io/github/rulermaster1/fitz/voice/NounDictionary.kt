package io.github.rulermaster1.fitz.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.data.Conversation
import io.github.rulermaster1.fitz.data.JsonFileState
import io.github.rulermaster1.fitz.data.MemoryKind
import io.github.rulermaster1.fitz.data.MemoryStatus
import io.github.rulermaster1.fitz.data.Role
import io.github.rulermaster1.fitz.data.now
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import kotlin.math.exp

/** Counted term mined from the user's own chat messages (only the term is stored, never message text). */
@Serializable
data class NounStat(val term: String, val count: Double = 0.0, val lastSeen: Long = 0, val proper: Boolean = true)

@Serializable
data class NounIndex(
    val stats: Map<String, NounStat> = emptyMap(),
    /** conversation id → createdAt of the newest user message already scanned. */
    val scanned: Map<String, Long> = emptyMap(),
)

/** Where a speech request comes from: biases ranking toward the app on screen and the current chat. */
data class SttContext(val appPackage: String? = null, val appLabel: String? = null, val conversationId: String? = null)

/**
 * The personal noun dictionary behind STT: user/learned entries, plus terms mined automatically and cheaply from
 * memories, launcher apps (boosted by apps Fitz touched), opt-in contacts and the user's own chat messages
 * (frequency × recency). Mining is incremental and debounced; no model calls.
 */
object NounDictionary {
    private const val MAX_STATS = 600
    private const val DAY = 86_400_000.0

    val store: VocabularyStore by lazy { VocabularyStore(Graph.app, Graph.scope) }
    private val index by lazy { JsonFileState(File(Graph.app.filesDir, "voice_nouns.json"), NounIndex.serializer(), NounIndex(), Graph.scope, 2000) }
    private val lock = Mutex()

    @Volatile private var apps: List<Pair<String, String>> = emptyList() // pkg to label
    @Volatile private var appsAt = 0L
    @Volatile private var contacts: List<String> = emptyList()
    @Volatile private var contactsAt = 0L
    @Volatile private var lastMine = 0L
    private val _version = MutableStateFlow(0)
    /** Bumps whenever the automatic dictionary changes (UI refresh). */
    val version: StateFlow<Int> = _version
    @Volatile private var watching = false

    private val genericApps = setOf("settings", "phone", "camera", "clock", "calendar", "contacts", "files", "gallery", "photos",
        "messages", "calculator", "maps", "music", "notes", "weather", "news", "email", "recorder", "downloads", "browser", "store",
        "play store", "wallet", "health", "fitness", "radio", "search", "assistant", "home", "drive", "keep notes", "sim toolkit")

    /** Starts background refresh on memory / history changes (idempotent, debounced). */
    @OptIn(FlowPreview::class)
    fun watch() {
        if (watching) return
        watching = true
        merge(Graph.memories.state.drop(1).onEach { }, Graph.conversations.state.drop(1).onEach { }, store.state.drop(1).onEach { })
            .debounce(20_000)
            .onEach { refresh() }
            .launchIn(Graph.scope)
        Graph.scope.launch { refresh() }
    }

    /** Re-mines new chat messages (debounced to once a minute unless [force]). Cheap; IO thread. */
    suspend fun refresh(force: Boolean = false) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!force && now() - lastMine < 60_000) return@withLock
            lastMine = now()
            runCatching { mineMessages() }
            runCatching { loadApps(Graph.app, force) }
            runCatching { loadContacts(Graph.app, force) }
            _version.value++
        }
    }

    private fun mineMessages() {
        if (!Graph.settings.value.sttLearnFromChats) return
        val idx = index.value
        val metas = Graph.conversations.state.value.conversations.sortedByDescending { it.updatedAt }.take(60)
        val stats = HashMap(idx.stats)
        val scanned = HashMap(idx.scanned)
        val dir = File(Graph.app.filesDir, "conversations")
        var changed = false
        for (m in metas) {
            val since = scanned[m.id] ?: 0L
            if (m.updatedAt <= since) continue
            val conv = runCatching { File(dir, "${m.id}.json").takeIf { it.exists() }?.readText()?.let { AppJson.decodeFromString(Conversation.serializer(), it) } }.getOrNull() ?: continue
            var newest = since
            for (msg in conv.messages) {
                if (msg.role != Role.USER || msg.createdAt <= since) continue
                newest = maxOf(newest, msg.createdAt)
                val text = msg.text.substringBefore("\n```") // never mine attached file bodies
                for (n in NounExtractor.properNouns(text)) bump(stats, n, 1.0, msg.createdAt, true)
                for (w in NounExtractor.uncommonWords(text)) bump(stats, w, 0.34, msg.createdAt, false)
            }
            scanned[m.id] = maxOf(newest, m.updatedAt)
            changed = true
        }
        if (!changed) return
        val live = Graph.conversations.state.value.conversations.mapTo(HashSet()) { it.id }
        val pruned = stats.values.sortedByDescending { rank(it) }.take(MAX_STATS).associateBy { it.term.lowercase() }
        index.set(NounIndex(pruned, scanned.filterKeys { it in live }))
    }

    private fun bump(stats: HashMap<String, NounStat>, term: String, w: Double, at: Long, proper: Boolean) {
        val k = term.lowercase()
        val old = stats[k]
        stats[k] = if (old == null) NounStat(term, w, at, proper)
        else old.copy(term = if (proper && !old.proper) term else old.term, count = old.count + w, lastSeen = maxOf(old.lastSeen, at), proper = old.proper || proper)
    }

    private fun recency(at: Long) = exp(-(now() - at).coerceAtLeast(0) / (60 * DAY))
    private fun rank(s: NounStat) = s.count * recency(s.lastSeen) * (if (s.proper) 3.0 else 1.0)

    private fun loadApps(ctx: Context, force: Boolean) {
        if (!force && apps.isNotEmpty() && now() - appsAt < 30 * 60_000) return
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        apps = pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            .distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName != ctx.packageName }
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString().trim() }
            .filter { it.second.isNotEmpty() }
        appsAt = now()
    }

    fun contactsAllowed(ctx: Context = Graph.app) =
        Graph.settings.value.sttUseContacts && ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Display names only (never numbers); starred first; capped. */
    private fun loadContacts(ctx: Context, force: Boolean) {
        if (!contactsAllowed(ctx)) { contacts = emptyList(); return }
        if (!force && contacts.isNotEmpty() && now() - contactsAt < 30 * 60_000) return
        val out = ArrayList<String>()
        ctx.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY, ContactsContract.Contacts.STARRED),
            null, null, "${ContactsContract.Contacts.STARRED} DESC",
        )?.use { c ->
            while (c.moveToNext() && out.size < 400) c.getString(0)?.trim()?.takeIf { it.length >= 2 && it.any { ch -> ch.isLetter() } }?.let { out += it }
        }
        contacts = out.distinct()
        contactsAt = now()
    }

    private fun memoryTerms(): List<Pair<String, Long>> {
        val out = ArrayList<Pair<String, Long>>()
        for (m in Graph.memories.all) {
            if (!m.enabled || m.status != MemoryStatus.ACTIVE || m.kind == MemoryKind.TRAIL) continue
            val at = m.lastUsedAt ?: m.updatedAt
            NounExtractor.properNouns(m.text).forEach { out += it to at }
            m.keywords.filter { k -> k.any { it.isUpperCase() } && !Phonetics.isCommon(k) }.forEach { out += it to at }
            m.targetLabel?.takeIf { it.isNotBlank() }?.let { out += it to at }
        }
        return out
    }

    /** Apps Fitz touched or was summoned over, with counts. */
    private fun touchedApps(): Map<String, Int> {
        val counts = HashMap<String, Int>()
        for (m in Graph.conversations.state.value.conversations.take(300)) {
            (m.appsTouched + listOfNotNull(m.originPackage)).distinct().forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        return counts
    }

    /** One automatic term for the Vocabulary screen. */
    data class AutoTerm(val text: String, val source: VocabSource, val score: Double, val pinned: Boolean)

    /** Automatic terms (memory / app / contact / your messages), ranked, hidden ones excluded. */
    fun autoTerms(ctx: SttContext? = null): List<AutoTerm> {
        val data = store.value
        val hidden = data.hidden.toHashSet()
        val pinned = data.pinned.toHashSet()
        val map = LinkedHashMap<String, AutoTerm>()
        fun add(text: String, src: VocabSource, score: Double) {
            val k = text.lowercase()
            if (k in hidden || text.length < 2) return
            val s = score + if (k in pinned) 1000.0 else 0.0
            val old = map[k]
            map[k] = when {
                old == null -> AutoTerm(text, src, s, k in pinned)
                s > old.score -> AutoTerm(old.text, src, s + old.score * 0.2, k in pinned)
                else -> old.copy(score = old.score + s * 0.2)
            }
        }
        contacts.forEachIndexed { i, n -> add(n, VocabSource.CONTACT, 8.0 - i * 0.01) }
        memoryTerms().forEach { (t, at) -> add(t, VocabSource.MEMORY, 10.0 * (0.3 + recency(at))) }
        index.value.stats.values.filterNot { Phonetics.isCommon(it.term) }.forEach { s ->
            val r = rank(s)
            if (s.proper || s.count >= 2.0) add(s.term, VocabSource.MESSAGES, 2.0 * r) // lowercase words need ~6 uses
        }
        val touched = touchedApps()
        apps.forEach { (pkg, label) ->
            val generic = label.lowercase() in genericApps
            var sc = (if (generic) 0.2 else 1.0) + 2.0 * (touched[pkg] ?: 0)
            if (ctx?.appPackage == pkg) sc += 60.0
            add(label, VocabSource.APP, sc)
        }
        return map.values.sortedByDescending { it.score }
    }

    /**
     * All terms for one recognition, in priority order: your words and learned corrections first, then pinned,
     * the app on screen, contacts / memory names / your messages, then app names.
     */
    fun terms(ctx: SttContext? = null, max: Int = 400): List<VocabTerm> {
        val data = store.value
        val out = ArrayList<VocabTerm>()
        data.entries.sortedWith(compareBy<VocabEntry> { if (it.source == VocabSource.USER) 0 else 1 }.thenByDescending { it.updatedAt })
            .forEach { out += VocabTerm(it.term, it.soundsLike, it.source, 1000.0, it.note) }
        val recentConv = ctx?.conversationId?.let { id -> Graph.conversations.get(id)?.messages?.takeLast(8)?.joinToString(" ") { it.text.take(400) } }.orEmpty().lowercase()
        autoTerms(ctx).map { a -> if (recentConv.isNotEmpty() && recentConv.contains(a.text.lowercase())) a.copy(score = a.score + 40) else a }
            .sortedByDescending { it.score }
            .forEach { out += VocabTerm(it.text, emptyList(), it.source, it.score) }
        return out.distinctBy { it.text.lowercase() }.take(max)
    }

    /** Learned / user entries, for quick membership checks. */
    fun isKnown(term: String) = store.value.entries.any { it.term.equals(term, true) }
}
