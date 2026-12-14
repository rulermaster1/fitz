package io.github.rulermaster1.fitz.voice

import android.content.Context
import io.github.rulermaster1.fitz.data.JsonFileState
import io.github.rulermaster1.fitz.data.newId
import io.github.rulermaster1.fitz.data.now
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.io.File

/** A word the user taught (or Fitz learned from their edits): spelling + how recognisers mishear it. */
@Serializable
data class VocabEntry(
    val id: String = newId(),
    val term: String,
    val soundsLike: List<String> = emptyList(),
    /** Optional origin tag, e.g. "Urdu" (display only; recognition stays English). */
    val language: String? = null,
    val note: String? = null,
    /** USER or LEARNED. */
    val source: VocabSource = VocabSource.USER,
    val createdAt: Long = now(),
    val updatedAt: Long = now(),
)

@Serializable
data class VocabData(
    val entries: List<VocabEntry> = emptyList(),
    /** Lower-cased automatic terms the user removed. */
    val hidden: List<String> = emptyList(),
    /** Lower-cased automatic terms the user pinned (always in the prompt). */
    val pinned: List<String> = emptyList(),
)

class VocabularyStore(ctx: Context, scope: CoroutineScope) {
    private val s = JsonFileState(File(ctx.filesDir, "vocabulary.json"), VocabData.serializer(), VocabData(), scope)
    val state: StateFlow<VocabData> = s.state
    val value: VocabData get() = s.value

    fun upsert(e: VocabEntry) = s.update { d ->
        val list = if (d.entries.any { it.id == e.id }) d.entries.map { if (it.id == e.id) e.copy(updatedAt = now()) else it } else d.entries + e
        d.copy(entries = list, hidden = d.hidden - e.term.lowercase())
    }

    fun remove(id: String) = s.update { d -> d.copy(entries = d.entries.filterNot { it.id == id }) }

    fun hide(term: String, hidden: Boolean = true) = s.update { d ->
        val k = term.lowercase()
        d.copy(hidden = if (hidden) (d.hidden + k).distinct() else d.hidden - k, pinned = if (hidden) d.pinned - k else d.pinned)
    }

    fun pin(term: String, pinned: Boolean) = s.update { d ->
        val k = term.lowercase()
        d.copy(pinned = if (pinned) (d.pinned + k).distinct() else d.pinned - k)
    }

    /** Learned correction: adds [misheard] as a sounds-like of [term] (dedupes; caps). */
    fun learn(term: String, misheard: String?) = s.update { d ->
        val k = term.trim().lowercase()
        val m = misheard?.trim()?.takeIf { it.isNotEmpty() && it.lowercase() != k }
        val existing = d.entries.firstOrNull { it.term.lowercase() == k }
        val list = if (existing != null) {
            val sl = if (m == null || existing.soundsLike.any { it.equals(m, true) }) existing.soundsLike else (existing.soundsLike + m).takeLast(MAX_SOUNDS_LIKE)
            d.entries.map { if (it.id == existing.id) it.copy(soundsLike = sl, updatedAt = now()) else it }
        } else {
            val learned = d.entries.filter { it.source == VocabSource.LEARNED }
            val trimmed = if (learned.size >= MAX_LEARNED) d.entries - learned.minBy { it.updatedAt } else d.entries
            trimmed + VocabEntry(term = term.trim(), soundsLike = listOfNotNull(m), source = VocabSource.LEARNED)
        }
        d.copy(entries = list, hidden = d.hidden - k)
    }

    companion object {
        const val MAX_LEARNED = 300
        const val MAX_SOUNDS_LIKE = 6
    }
}
