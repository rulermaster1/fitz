package io.github.rulermaster1.fitz.ui.history

import android.content.Context
import android.content.Intent
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.ChatMessage
import io.github.rulermaster1.fitz.data.Conversation
import io.github.rulermaster1.fitz.data.ConversationMeta
import io.github.rulermaster1.fitz.data.ConversationStatus
import io.github.rulermaster1.fitz.data.Role
import io.github.rulermaster1.fitz.data.StepStatus
import io.github.rulermaster1.fitz.ui.hub.AppCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * History-only UI state that the shared ConversationStore has no setters for (folder colour / collapsed).
 * Persisted in SharedPreferences; [version] bumps on change so composables recompose.
 */
object HistoryPrefs {
    private const val NAME = "history_ui"
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun color(ctx: Context, folderId: String, fallback: Long?): Long? =
        prefs(ctx).getLong("color_$folderId", Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE } ?: fallback

    fun setColor(ctx: Context, folderId: String, color: Long?) {
        prefs(ctx).edit().apply { if (color == null) remove("color_$folderId") else putLong("color_$folderId", color) }.apply()
        _version.value++
    }

    fun collapsed(ctx: Context, folderId: String, fallback: Boolean): Boolean =
        if (prefs(ctx).contains("collapsed_$folderId")) prefs(ctx).getBoolean("collapsed_$folderId", false) else fallback

    fun setCollapsed(ctx: Context, folderId: String, v: Boolean) {
        prefs(ctx).edit().putBoolean("collapsed_$folderId", v).apply()
        _version.value++
    }
}

object HistoryOps {
    val FolderColors: List<Long> = listOf(0xFFFFC93C, 0xFFD4A933, 0xFFF5E6B8, 0xFF2EE6A6, 0xFFFF5C8A, 0xFFFF9F1C, 0xFF8189A3, 0xFFBFC3D4)

    fun isUnfinished(m: ConversationMeta) = m.status == ConversationStatus.NEEDS_USER || m.status == ConversationStatus.STOPPED

    /** `in:gmail` — matches the origin app or any app touched, by package or label. */
    fun matchesApp(ctx: Context, m: ConversationMeta, token: String): Boolean {
        val t = token.lowercase()
        if (t.isEmpty()) return true
        val pkgs = listOfNotNull(m.originPackage) + m.appsTouched
        if (m.originLabel?.lowercase()?.contains(t) == true) return true
        return pkgs.any { p -> p.lowercase().contains(t) || (AppCatalog.cachedLabel(p) ?: AppCatalog.label(ctx, p)).lowercase().contains(t) }
    }

    private fun stepGlyph(s: StepStatus) = when (s) { StepStatus.DONE -> "[x]"; StepStatus.FAILED -> "[!]"; StepStatus.SKIPPED -> "[-]"; else -> "[ ]" }

    fun markdown(conv: Conversation): String = buildString {
        val m = conv.meta
        append("# ").append(m.title).append("\n\n")
        append("_Exported from Fitz · ").append(SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(m.updatedAt))).append("_\n\n")
        conv.messages.forEach { msg -> appendMessage(msg) }
    }

    private fun StringBuilder.appendMessage(msg: ChatMessage) {
        when (msg.role) {
            Role.USER -> append("**You").append(if (msg.nudge) " (nudge)" else "").append(":** ").append(msg.text.trim()).append("\n\n")
            Role.ASSISTANT -> {
                if (msg.steps.isNotEmpty()) {
                    msg.steps.forEach { s -> append("- ").append(stepGlyph(s.status)).append(' ').append(s.title).append('\n') }
                    append('\n')
                }
                append("**Fitz:** ").append(msg.text.trim()).append("\n\n")
                msg.receipt?.let { r -> append("_").append(r.durationMs / 1000).append(" s · ").append(r.stepCount).append(" steps_\n\n") }
            }
            Role.NOTE -> append("> ").append(msg.text.trim().replace("\n", "\n> ")).append("\n\n")
        }
    }

    fun plainText(conv: Conversation): String = buildString {
        append(conv.meta.title).append("\n\n")
        conv.messages.filter { it.role != Role.NOTE }.forEach { msg ->
            append(if (msg.role == Role.USER) "You: " else "Fitz: ").append(msg.text.trim()).append("\n\n")
        }
    }

    suspend fun load(id: String): Conversation? = withContext(Dispatchers.IO) { Graph.conversations.get(id) }

    /** Share sheet (works from the overlay: NEW_TASK). */
    fun share(ctx: Context, subject: String, text: String, markdown: Boolean) {
        val send = Intent(Intent.ACTION_SEND)
            .setType(if (markdown) "text/markdown" else "text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, text)
        runCatching {
            ctx.startActivity(Intent.createChooser(send, subject).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            runCatching { ctx.startActivity(send.setType("text/plain").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    suspend fun duplicate(id: String): String? = withContext(Dispatchers.IO) {
        val conv = Graph.conversations.get(id) ?: return@withContext null
        val m = Graph.conversations.create("${conv.meta.title} (copy)", conv.meta.kind, conv.meta.routineId, conv.meta.folderId)
        conv.messages.forEach { Graph.conversations.append(m.id, it) }
        Graph.conversations.updateMeta(m.id) {
            conv.meta.copy(id = m.id, title = "${conv.meta.title} (copy)", pinned = false, archived = false, status = ConversationStatus.IDLE, createdAt = m.createdAt, updatedAt = m.updatedAt, savedRoutineId = null)
        }
        m.id
    }
}
