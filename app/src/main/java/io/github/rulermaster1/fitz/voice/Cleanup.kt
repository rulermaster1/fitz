package io.github.rulermaster1.fitz.voice

import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.Settings
import io.github.rulermaster1.fitz.llm.LlmJson
import io.github.rulermaster1.fitz.llm.LlmMessage
import io.github.rulermaster1.fitz.llm.LlmRequest
import io.github.rulermaster1.fitz.llm.ProviderId
import io.github.rulermaster1.fitz.llm.ThinkingLevel
import io.github.rulermaster1.fitz.llm.obj
import io.github.rulermaster1.fitz.llm.s
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Dictation cleanup: a deterministic vocabulary pre-pass, then one fast cheap-model call (Haiku-class, thinking
 * off, ≤ 300 tokens, 3 s budget) that fixes misheard names/terms, casing and punctuation without rephrasing.
 */
object Cleanup {
    data class Result(val raw: String, val text: String, val changed: Boolean, val byModel: Boolean, val model: String?)

    /** Fast default per provider; the cached model list is consulted for a newer Haiku. */
    fun fastModel(p: ProviderId): String = when (p) {
        ProviderId.ANTHROPIC -> Graph.settings.value.configFor(p).cachedModels.map { it.id }.filter { it.contains("haiku") && !it.contains("3") }
            .maxOrNull() ?: "claude-haiku-5-5"
        ProviderId.OPENAI -> "gpt-4.1-mini"
        ProviderId.GROQ -> "llama-3.1-8b-instant"
        ProviderId.GOOGLE -> "gemini-2.5-flash-lite"
        ProviderId.MISTRAL -> "mistral-small-latest"
        ProviderId.XAI -> "grok-3-mini"
        ProviderId.DEEPSEEK -> "deepseek-chat"
        else -> Graph.settings.value.configFor(p).model ?: p.defaultModel
    }

    private val preferred = listOf(ProviderId.ANTHROPIC, ProviderId.GROQ, ProviderId.GOOGLE, ProviderId.OPENAI, ProviderId.MISTRAL, ProviderId.XAI, ProviderId.DEEPSEEK)

    /** (provider, model) used for cleanup, or null when no provider has a key. */
    fun target(s: Settings): Pair<ProviderId, String>? {
        s.sttCleanupProvider?.let { p -> if (Graph.llm.hasKey(p)) return p to (s.sttCleanupModel?.takeIf { it.isNotBlank() } ?: fastModel(p)) }
        preferred.firstOrNull { Graph.llm.hasKey(it) && it.needsKey }?.let { return it to fastModel(it) }
        return Graph.llm.backgroundTarget().takeIf { Graph.llm.hasKey(it.provider) }?.let { it.provider to it.model }
    }

    /** Runs the pre-pass and (if enabled) the model pass. Never throws; on timeout returns the pre-pass text. */
    suspend fun run(raw: String, terms: List<VocabTerm>, appLabel: String?, s: Settings = Graph.settings.value, timeoutMs: Long = 3000): Result {
        val fixes = VocabMatcher.analyze(raw, terms)
        val confident = fixes.filter { it.confident }
        val pre = VocabMatcher.apply(raw, confident)
        val unsure = fixes.filterNot { it.confident }
        // Without a model, a user-taught "sounds like" is enough evidence on its own.
        val offline = VocabMatcher.apply(raw, fixes.filter { it.confident || it.kind == VocabMatcher.Kind.SOUNDS_LIKE })
        val t = if (s.sttCleanup) target(s) else null
        if (t == null) return Result(raw, offline, offline != raw, false, null)
        val (p, model) = t
        val text = try {
            withTimeoutOrNull(timeoutMs) {
                val lowest = Graph.llm.thinkingLevels(p, model).minOrNull() ?: ThinkingLevel.OFF
                val req = LlmRequest(model, SttPrompts.CLEANUP_SYSTEM, listOf(LlmMessage.user(SttPrompts.cleanupUser(pre, terms, appLabel, unsure))),
                    thinking = lowest, maxTokens = 300 + pre.length / 3)
                val out = Graph.llm.client(p).complete(req).text.trim()
                val json = out.replace(Regex("^```[a-zA-Z]*\\s*|\\s*```$"), "").let { u ->
                    val a = u.indexOf('{'); val b = u.lastIndexOf('}')
                    if (a >= 0 && b > a) u.substring(a, b + 1) else u
                }
                LlmJson.parse(json).obj().s("text")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val cleaned = text?.trim()?.takeIf { SttPrompts.plausibleCleanup(pre, it) }
        return if (cleaned != null) Result(raw, cleaned, cleaned != raw, true, model)
        else Result(raw, pre, pre != raw, false, null)
    }
}
