package io.github.rulermaster1.fitz.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    isLenient = true
}

/**
 * A JSON-file backed value with an in-memory [StateFlow]. Reads are instant; writes are debounced and
 * atomic (write to temp then rename) on the IO dispatcher, so UI code can call [update] freely.
 */
class JsonFileState<T>(
    private val file: File,
    private val serializer: KSerializer<T>,
    default: T,
    private val scope: CoroutineScope,
    private val debounceMs: Long = 250,
) {
    private val _state = MutableStateFlow(load() ?: default)
    val state: StateFlow<T> = _state.asStateFlow()
    val value: T get() = _state.value
    private var pending: Job? = null
    private val writeLock = Mutex()

    private fun load(): T? = runCatching {
        if (file.exists()) AppJson.decodeFromString(serializer, file.readText()) else null
    }.getOrNull()

    fun update(fn: (T) -> T) {
        _state.update(fn)
        schedule()
    }

    fun set(v: T) = update { v }

    private fun schedule() {
        pending?.cancel()
        pending = scope.launch(Dispatchers.IO) {
            delay(debounceMs)
            flush()
        }
    }

    suspend fun flush() = writeLock.withLock {
        val text = AppJson.encodeToString(serializer, _state.value)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }
}

class SettingsStore(ctx: Context, scope: CoroutineScope) {
    private val s = JsonFileState(File(ctx.filesDir, "settings.json"), Settings.serializer(), Settings(), scope, 100)
    val state: StateFlow<Settings> = s.state
    val value: Settings get() = s.value
    fun update(fn: (Settings) -> Settings) = s.update(fn)

    init {
        // settings.json is written with encodeDefaults, so old defaults persist: migrate them explicitly.
        if (s.value.settingsVersion < 2) s.update { it.copy(haptics = false) }
        // v3: the default step budget went from 60 to 150 (issue #1); keep a value the user changed.
        if (s.value.settingsVersion < 3) s.update { if (it.maxSteps == 60) it.copy(maxSteps = 150) else it }
        if (s.value.settingsVersion < Settings.CURRENT_VERSION) s.update { it.copy(settingsVersion = Settings.CURRENT_VERSION) }
    }
}

class MemoryStore(ctx: Context, scope: CoroutineScope) {
    private val s = JsonFileState(File(ctx.filesDir, "memories.json"), ListSerializer(Memory.serializer()), emptyList(), scope)
    val state: StateFlow<List<Memory>> = s.state
    val all: List<Memory> get() = s.value
    fun add(m: Memory): Memory { s.update { it + m }; return m }
    fun upsert(m: Memory) = s.update { list -> if (list.any { it.id == m.id }) list.map { if (it.id == m.id) m else it } else list + m }
    fun remove(id: String) = s.update { list -> list.filterNot { it.id == id } }
    fun get(id: String) = s.value.firstOrNull { it.id == id }

    /** Memories relevant to a run: all enabled global ones + app ones for [packageName] + routine ones. */
    fun relevant(packageName: String? = null, routineId: String? = null): List<Memory> = s.value.filter {
        it.enabled && it.status == MemoryStatus.ACTIVE && when (it.scope) {
            MemoryScope.GLOBAL -> true
            MemoryScope.APP -> packageName == null || it.target == packageName
            MemoryScope.ROUTINE -> it.target == routineId
        }
    }
}

class RoutineStore(ctx: Context, scope: CoroutineScope) {
    private val s = JsonFileState(File(ctx.filesDir, "routines.json"), ListSerializer(Routine.serializer()), emptyList(), scope)
    val state: StateFlow<List<Routine>> = s.state
    val all: List<Routine> get() = s.value
    fun get(id: String) = s.value.firstOrNull { it.id == id }
    fun upsert(r: Routine) = s.update { list -> if (list.any { it.id == r.id }) list.map { if (it.id == r.id) r else it } else list + r }
    fun remove(id: String) = s.update { list -> list.filterNot { it.id == id } }
    fun update(id: String, fn: (Routine) -> Routine) = s.update { list -> list.map { if (it.id == id) fn(it) else it } }
}

class AppletStore(ctx: Context, scope: CoroutineScope) {
    private val s = JsonFileState(File(ctx.filesDir, "applets.json"), ListSerializer(Applet.serializer()), emptyList(), scope)
    val state: StateFlow<List<Applet>> = s.state
    val all: List<Applet> get() = s.value
    fun get(id: String) = s.value.firstOrNull { it.id == id }
    fun upsert(a: Applet) = s.update { list -> if (list.any { it.id == a.id }) list.map { if (it.id == a.id) a.copy(updatedAt = now()) else it } else list + a }
    fun remove(id: String) = s.update { list -> list.filterNot { it.id == id } }
    fun update(id: String, fn: (Applet) -> Applet) = s.update { list -> list.map { if (it.id == id) fn(it).copy(updatedAt = now()) else it } }
}

@kotlinx.serialization.Serializable
data class HistoryIndex(
    val conversations: List<ConversationMeta> = emptyList(),
    val folders: List<Folder> = emptyList(),
)

/**
 * Chat / action history. The index (titles, folders, pins) is one small file; each conversation's messages
 * are a separate file loaded on demand and cached.
 */
class ConversationStore(ctx: Context, private val scope: CoroutineScope) {
    private val dir = File(ctx.filesDir, "conversations").apply { mkdirs() }
    private val index = JsonFileState(File(ctx.filesDir, "history_index.json"), HistoryIndex.serializer(), HistoryIndex(), scope)
    val state: StateFlow<HistoryIndex> = index.state
    private val cache = HashMap<String, JsonFileState<Conversation>>()

    private fun fileState(id: String, meta: ConversationMeta? = null): JsonFileState<Conversation>? = synchronized(cache) {
        cache[id] ?: run {
            val m = meta ?: index.value.conversations.firstOrNull { it.id == id } ?: return null
            JsonFileState(File(dir, "$id.json"), Conversation.serializer(), Conversation(m), scope, 400).also { cache[id] = it }
        }
    }

    fun meta(id: String): ConversationMeta? = index.value.conversations.firstOrNull { it.id == id }

    /** Live flow of one conversation (null if it does not exist). */
    fun observe(id: String): StateFlow<Conversation>? = fileState(id)?.state

    fun get(id: String): Conversation? = fileState(id)?.value

    fun create(title: String = "New chat", kind: ConversationKind = ConversationKind.CHAT, routineId: String? = null, folderId: String? = null): ConversationMeta {
        val m = ConversationMeta(title = title, kind = kind, routineId = routineId, folderId = folderId)
        index.update { it.copy(conversations = listOf(m) + it.conversations) }
        fileState(m.id, m)!!.set(Conversation(m))
        return m
    }

    fun append(id: String, msg: ChatMessage) {
        val fs = fileState(id) ?: return
        fs.update { it.copy(messages = it.messages + msg) }
        touch(id, msg)
    }

    /** Replace a message (by id) – used while an assistant message is being built up. */
    fun replace(id: String, msg: ChatMessage) {
        val fs = fileState(id) ?: return
        fs.update { c -> c.copy(messages = c.messages.map { if (it.id == msg.id) msg else it }) }
        touch(id, msg)
    }

    private fun touch(id: String, msg: ChatMessage) {
        val count = fileState(id)?.value?.messages?.size ?: 0
        updateMeta(id) { it.copy(updatedAt = now(), preview = msg.text.take(140), messageCount = count) }
    }

    fun updateMeta(id: String, fn: (ConversationMeta) -> ConversationMeta) {
        index.update { idx -> idx.copy(conversations = idx.conversations.map { if (it.id == id) fn(it) else it }) }
        fileState(id)?.update { it.copy(meta = meta(id) ?: it.meta) }
    }

    fun rename(id: String, title: String) = updateMeta(id) { it.copy(title = title) }
    fun setPinned(id: String, pinned: Boolean) = updateMeta(id) { it.copy(pinned = pinned) }
    fun setArchived(id: String, archived: Boolean) = updateMeta(id) { it.copy(archived = archived) }
    fun move(id: String, folderId: String?) = updateMeta(id) { it.copy(folderId = folderId) }

    fun delete(id: String) {
        index.update { idx -> idx.copy(conversations = idx.conversations.filterNot { it.id == id }) }
        synchronized(cache) { cache.remove(id) }
        File(dir, "$id.json").delete()
    }

    fun createFolder(name: String, emoji: String = "📁"): Folder {
        val f = Folder(name = name, emoji = emoji, order = index.value.folders.size)
        index.update { it.copy(folders = it.folders + f) }
        return f
    }

    fun renameFolder(id: String, name: String, emoji: String? = null) = index.update { idx ->
        idx.copy(folders = idx.folders.map { if (it.id == id) it.copy(name = name, emoji = emoji ?: it.emoji) else it })
    }

    /** Deletes the folder; its conversations move back to the root (or are deleted when [deleteChats]). */
    fun deleteFolder(id: String, deleteChats: Boolean = false) {
        val inFolder = index.value.conversations.filter { it.folderId == id }.map { it.id }
        if (deleteChats) inFolder.forEach { delete(it) }
        index.update { idx ->
            idx.copy(
                folders = idx.folders.filterNot { it.id == id },
                conversations = idx.conversations.map { if (it.folderId == id) it.copy(folderId = null) else it },
            )
        }
    }

    fun reorderFolders(ids: List<String>) = index.update { idx ->
        idx.copy(folders = idx.folders.sortedBy { f -> ids.indexOf(f.id).let { if (it < 0) Int.MAX_VALUE else it } }
            .mapIndexed { i, f -> f.copy(order = i) })
    }

    /** Simple full-text search over titles, previews and (loaded on demand) message text. */
    fun search(query: String): List<ConversationMeta> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return index.value.conversations
        return index.value.conversations.filter { m ->
            m.title.lowercase().contains(q) || m.preview.lowercase().contains(q) ||
                (get(m.id)?.messages?.any { it.text.lowercase().contains(q) } == true)
        }
    }
}
