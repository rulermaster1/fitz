package io.github.rulermaster1.fitz.ui.hub

import android.content.Context
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Applet
import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.data.Conversation
import io.github.rulermaster1.fitz.data.ConversationStatus
import io.github.rulermaster1.fitz.data.HistoryIndex
import io.github.rulermaster1.fitz.data.Memory
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.data.Settings
import io.github.rulermaster1.fitz.data.now
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File

/** System › Data: export / import / retention / caches / wipe. All heavy work on Dispatchers.IO. */
object DataOps {

    suspend fun applyRetention() = withContext(Dispatchers.IO) {
        val days = Graph.settings.value.historyRetentionDays ?: return@withContext
        val cutoff = now() - days * 86_400_000L
        Graph.conversations.state.value.conversations
            .filter { it.updatedAt < cutoff && !it.pinned && it.status != ConversationStatus.RUNNING && it.status != ConversationStatus.NEEDS_USER }
            .forEach { Graph.conversations.delete(it.id) }
    }

    suspend fun exportAll(): String = withContext(Dispatchers.IO) {
        val idx = Graph.conversations.state.value
        val convs = idx.conversations.mapNotNull { Graph.conversations.get(it.id) }
        val obj = buildJsonObject {
            put("format", "fitz-export")
            put("version", 1)
            put("exportedAt", now())
            put("settings", AppJson.encodeToJsonElement(Settings.serializer(), Graph.settings.value))
            put("memories", AppJson.encodeToJsonElement(ListSerializer(Memory.serializer()), Graph.memories.all))
            put("routines", AppJson.encodeToJsonElement(ListSerializer(Routine.serializer()), Graph.routines.all))
            put("applets", AppJson.encodeToJsonElement(ListSerializer(Applet.serializer()), Graph.applets.all))
            put("history", AppJson.encodeToJsonElement(HistoryIndex.serializer(), idx))
            put("conversations", JsonArray(convs.map { AppJson.encodeToJsonElement(Conversation.serializer(), it) }))
        }
        AppJson.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), obj)
    }

    /** Merges an export into the current data. Returns a one-line summary. API keys are never part of exports. */
    suspend fun importAll(text: String): String = withContext(Dispatchers.IO) {
        val root = AppJson.parseToJsonElement(text).jsonObject
        require(root["format"]?.toString()?.contains("fitz-export") == true) { "Not an Fitz export" }
        var n = 0
        root["settings"]?.let { el ->
            val s = AppJson.decodeFromJsonElement(Settings.serializer(), el)
            Graph.settings.update { s.copy(onboarded = true) }
        }
        root["memories"]?.let { el -> AppJson.decodeFromJsonElement(ListSerializer(Memory.serializer()), el).forEach { Graph.memories.upsert(it); n++ } }
        root["routines"]?.let { el -> AppJson.decodeFromJsonElement(ListSerializer(Routine.serializer()), el).forEach { Graph.routines.upsert(it); n++ } }
        root["applets"]?.let { el -> AppJson.decodeFromJsonElement(ListSerializer(Applet.serializer()), el).forEach { Graph.applets.upsert(it); n++ } }
        val folderMap = HashMap<String, String>()
        root["history"]?.let { el ->
            val idx = AppJson.decodeFromJsonElement(HistoryIndex.serializer(), el)
            val existing = Graph.conversations.state.value.folders
            idx.folders.forEach { f ->
                val match = existing.firstOrNull { it.name == f.name }
                folderMap[f.id] = match?.id ?: Graph.conversations.createFolder(f.name, f.emoji).id
            }
        }
        root["conversations"]?.jsonArray?.forEach { el ->
            val conv = AppJson.decodeFromJsonElement(Conversation.serializer(), el)
            if (Graph.conversations.meta(conv.meta.id) != null) return@forEach
            val m = Graph.conversations.create(conv.meta.title, conv.meta.kind, conv.meta.routineId, conv.meta.folderId?.let { folderMap[it] })
            conv.messages.forEach { Graph.conversations.append(m.id, it) }
            Graph.conversations.updateMeta(m.id) { conv.meta.copy(id = m.id, folderId = m.folderId, status = if (conv.meta.status == ConversationStatus.RUNNING) ConversationStatus.STOPPED else conv.meta.status) }
            n++
        }
        "Imported $n items"
    }

    fun workspaceRoot(ctx: Context) = File(ctx.filesDir, "workspace")

    data class Entry(val file: File, val bytes: Long)

    suspend fun workspaceEntries(ctx: Context): List<Entry> = withContext(Dispatchers.IO) {
        workspaceRoot(ctx).listFiles()?.map { Entry(it, it.walkTopDown().filter { f -> f.isFile }.sumOf { f -> f.length() }) }?.sortedByDescending { it.bytes } ?: emptyList()
    }

    suspend fun dirSize(dir: File): Long = withContext(Dispatchers.IO) { if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }

    suspend fun clearCaches(ctx: Context): Long = withContext(Dispatchers.IO) {
        val size = dirSize(ctx.cacheDir)
        ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        runCatching { Graph.sandbox.release() }
        size
    }

    /** Erases everything: history, Actions, applets, memories, settings and keys. Back to onboarding. */
    suspend fun wipe(ctx: Context) = withContext(Dispatchers.IO) {
        runCatching { Graph.engine.stop() }
        Graph.conversations.state.value.conversations.forEach { Graph.conversations.delete(it.id) }
        Graph.conversations.state.value.folders.forEach { Graph.conversations.deleteFolder(it.id) }
        Graph.routines.all.forEach { Graph.routines.remove(it.id) }
        Graph.applets.all.forEach { Graph.applets.remove(it.id) }
        Graph.memories.all.forEach { Graph.memories.remove(it.id) }
        Graph.secrets.names.value.forEach { Graph.secrets.set(it, null) }
        workspaceRoot(ctx).deleteRecursively()
        ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        ctx.getSharedPreferences("history_ui", Context.MODE_PRIVATE).edit().clear().apply()
        Graph.settings.update { Settings() }
    }
}
