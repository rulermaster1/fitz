package io.github.rulermaster1.fitz.llm

import io.github.rulermaster1.fitz.llm.ThinkingLevel.HIGH
import io.github.rulermaster1.fitz.llm.ThinkingLevel.LOW
import io.github.rulermaster1.fitz.llm.ThinkingLevel.MAX
import io.github.rulermaster1.fitz.llm.ThinkingLevel.MEDIUM
import io.github.rulermaster1.fitz.llm.ThinkingLevel.OFF

/**
 * Name-based heuristics about models: thinking support, vision, output limits. Used when the provider's model
 * listing doesn't say (most don't). Everything here is keyed on lower-cased model ids, and tolerant of
 * OpenRouter-style "vendor/model" ids.
 */
object ModelCatalog {
    private val ALL = ThinkingLevel.entries.toList()
    private val NONE = listOf(OFF)
    private val FIXED = listOf(MEDIUM) // reasons, but the depth is not configurable
    private val LMH = listOf(LOW, MEDIUM, HIGH)

    // ---- Anthropic ----------------------------------------------------------------------------------

    private val claudeVersion = Regex("""claude-(?:(opus|sonnet|haiku)-(\d+)(?:-(\d)(?!\d))?|(\d+)(?:-(\d)(?!\d))?-(opus|sonnet|haiku))""")

    /** (major, minor) of a Claude model id, e.g. claude-sonnet-4-5-20250929 → (4,5); claude-3-7-sonnet → (3,7). */
    fun claudeVersion(model: String): Pair<Int, Int>? {
        val m = claudeVersion.find(model.lowercase()) ?: return null
        val g = m.groupValues
        return if (g[1].isNotEmpty()) g[2].toInt() to (g[3].toIntOrNull() ?: 0)
        else g[4].toInt() to (g[5].toIntOrNull() ?: 0)
    }

    /** Current Claude models: adaptive thinking + `output_config.effort`. */
    fun isAnthropicAdaptive(model: String): Boolean {
        val id = model.lowercase()
        if (listOf("fable", "mythos").any { it in id }) return true
        val v = claudeVersion(id) ?: return !id.startsWith("claude-3") && !id.startsWith("claude-2") && !id.contains("instant")
        return v.first >= 5 || (v.first == 4 && v.second >= 6)
    }

    /** Older Claude models that take `thinking: {type: enabled, budget_tokens}` (3.7 and 4.0–4.5). */
    fun isAnthropicBudgetThinking(model: String): Boolean {
        if (isAnthropicAdaptive(model)) return false
        val v = claudeVersion(model) ?: return false
        return (v.first == 3 && v.second >= 7) || v.first == 4
    }

    /** Max output tokens for older Claude models (new ones accept ≥ 64k). */
    fun anthropicMaxOutput(model: String): Int {
        if (isAnthropicAdaptive(model)) return 128_000
        val v = claudeVersion(model) ?: return 8192
        return when {
            v.first < 3 -> 4096
            v.first == 3 && v.second == 0 -> 4096
            v.first == 3 && v.second == 5 -> 8192
            v.first == 3 -> 64_000
            v.first == 4 && v.second <= 1 && model.contains("opus") -> 32_000
            else -> 64_000
        }
    }

    // ---- OpenAI-compatible ----------------------------------------------------------------------------

    enum class ReasoningStyle {
        NONE,
        /** OpenAI o-series: `reasoning_effort` low/medium/high, no way to switch off. */
        OPENAI_O,
        /** gpt-5 family: `reasoning_effort` incl. minimal/none. */
        OPENAI_GPT5,
        /** gpt-oss on any host: `reasoning_effort` low/medium/high. */
        GPT_OSS,
        /** OpenRouter unified `reasoning: {effort}`. */
        OPENROUTER,
        /** xAI grok-3-mini: `reasoning_effort` low/high. */
        XAI_MINI,
        /** Always reasons, not configurable (deepseek-reasoner, grok-4, magistral, r1, qwq). */
        FIXED,
    }

    private fun bare(model: String) = model.lowercase().substringAfterLast('/')

    fun isGpt5Reasoning(model: String): Boolean {
        val id = bare(model)
        return id.startsWith("gpt-5") && !id.contains("-chat")
    }

    fun isOSeries(model: String): Boolean = Regex("""^o\d""").containsMatchIn(bare(model))

    fun reasoningStyle(p: ProviderId, model: String): ReasoningStyle {
        val id = model.lowercase()
        val b = bare(model)
        return when {
            p == ProviderId.OPENROUTER -> if (looksReasoning(id)) ReasoningStyle.OPENROUTER else ReasoningStyle.NONE
            b.startsWith("gpt-oss") -> ReasoningStyle.GPT_OSS
            p == ProviderId.OPENAI && isGpt5Reasoning(b) -> ReasoningStyle.OPENAI_GPT5
            p == ProviderId.OPENAI && isOSeries(b) -> ReasoningStyle.OPENAI_O
            p == ProviderId.XAI && b.startsWith("grok-3-mini") -> ReasoningStyle.XAI_MINI
            p == ProviderId.XAI && b.startsWith("grok-4") && !b.contains("non-reasoning") -> ReasoningStyle.FIXED
            p == ProviderId.XAI && b.contains("reasoning") && !b.contains("non-reasoning") -> ReasoningStyle.FIXED
            b.contains("deepseek-reasoner") || b.contains("deepseek-r1") || b.contains("qwq") -> ReasoningStyle.FIXED
            b.startsWith("magistral") -> ReasoningStyle.FIXED
            p == ProviderId.CUSTOM && (isGpt5Reasoning(b) || isOSeries(b)) -> ReasoningStyle.OPENAI_O
            else -> ReasoningStyle.NONE
        }
    }

    /** Models that reject `temperature`/`max_tokens` and want `max_completion_tokens` on OpenAI. */
    fun usesMaxCompletionTokens(p: ProviderId, model: String): Boolean =
        p == ProviderId.OPENAI || isGpt5Reasoning(model) || isOSeries(model)

    /** Rough "is this a reasoning model" check for OpenRouter-style ids. */
    fun looksReasoning(id: String): Boolean {
        val m = id.lowercase()
        return listOf(
            "claude-3.7", "claude-3-7", "claude-opus-4", "claude-sonnet-4", "claude-haiku-4", "claude-opus-5", "claude-sonnet-5",
            "claude-haiku-5", "claude-fable", "claude-mythos", "/o1", "/o3", "/o4", "gpt-5", "gpt-oss", "gemini-2.5", "gemini-3",
            "deepseek-r1", "deepseek-reasoner", "grok-3-mini", "grok-4", "qwq", "qwen3", "magistral", ":thinking", "kimi-k2-thinking",
            "glm-4.5", "glm-4.6", "minimax-m",
        ).any { it in m } && !m.contains("gpt-5-chat") && !m.contains("non-reasoning")
    }

    // ---- Gemini ---------------------------------------------------------------------------------------

    fun isGemini3(model: String) = bare(model).let { it.startsWith("gemini-3") || it.startsWith("gemini-exp-3") }
    fun isGemini25(model: String) = bare(model).startsWith("gemini-2.5")
    fun isGemini25Pro(model: String) = isGemini25(model) && bare(model).contains("pro")

    // ---- Public heuristics ------------------------------------------------------------------------------

    fun thinkingLevels(p: ProviderId, model: String): List<ThinkingLevel> = when (p.wire) {
        Wire.ANTHROPIC -> if (isAnthropicAdaptive(model) || isAnthropicBudgetThinking(model)) ALL else NONE
        Wire.GEMINI -> when {
            isGemini3(model) -> listOf(LOW, HIGH)
            isGemini25Pro(model) -> listOf(LOW, MEDIUM, HIGH, MAX)
            isGemini25(model) -> ALL
            else -> NONE
        }
        Wire.OPENAI_CHAT -> when (reasoningStyle(p, model)) {
            ReasoningStyle.NONE -> NONE
            ReasoningStyle.OPENAI_GPT5 -> ALL
            ReasoningStyle.OPENAI_O, ReasoningStyle.GPT_OSS -> LMH
            ReasoningStyle.OPENROUTER -> listOf(OFF, LOW, MEDIUM, HIGH)
            ReasoningStyle.XAI_MINI -> listOf(LOW, HIGH)
            ReasoningStyle.FIXED -> FIXED
        }
    }

    fun supportsVision(p: ProviderId, model: String): Boolean {
        val id = model.lowercase()
        val b = bare(model)
        return when (p) {
            ProviderId.ANTHROPIC -> !(id.contains("claude-3-5-haiku") || id.contains("claude-2") || id.contains("instant"))
            ProviderId.GOOGLE -> !(b.startsWith("gemma-3-1b") || b.contains("embedding"))
            ProviderId.OPENAI -> when {
                b.startsWith("gpt-3.5") || b.startsWith("o1-mini") || b.startsWith("o3-mini") || b.startsWith("gpt-oss") -> false
                b.contains("audio") || b.contains("search") && !b.startsWith("gpt-5") -> false
                b.startsWith("gpt-4o") || b.startsWith("chatgpt-4o") || b.startsWith("gpt-4.1") || b.startsWith("gpt-4-turbo") -> true
                b.startsWith("gpt-4") -> false
                else -> true // gpt-5+, o1, o3, o4, newer
            }
            ProviderId.XAI -> b.contains("vision") || (b.startsWith("grok-4") && !b.contains("code")) || b.startsWith("grok-5")
            ProviderId.MISTRAL -> listOf("pixtral", "mistral-medium", "mistral-small", "mistral-large", "magistral", "ministral").any { b.startsWith(it) }
            ProviderId.DEEPSEEK -> false
            ProviderId.GROQ -> b.contains("llama-4") || b.contains("vision")
            ProviderId.OPENROUTER -> listOf(
                "claude", "gpt-4o", "gpt-4.1", "gpt-5", "/o3", "/o4", "gemini", "grok-4", "vision", "llama-4", "pixtral", "-vl", "vl-",
                "mistral-medium", "mistral-small", "gemma-3",
            ).any { it in id }
            ProviderId.TOGETHER -> id.contains("vision") || id.contains("-vl") || id.contains("llama-4")
            ProviderId.CUSTOM -> listOf(
                "vision", "-vl", "vl-", "llava", "gemma3", "gemma-3", "llama4", "llama-4", "qwen2.5vl", "qwen3-vl", "minicpm-v",
                "moondream", "bakllava", "mistral-small3", "pixtral",
            ).any { it in id }
        }
    }

    /** Snaps [level] to the nearest supported one (ties go to the cheaper level). */
    fun clamp(level: ThinkingLevel, supported: List<ThinkingLevel>): ThinkingLevel {
        if (supported.isEmpty() || level in supported) return level
        return supported.minWith(compareBy<ThinkingLevel> { kotlin.math.abs(it.ordinal - level.ordinal) }.thenBy { it.ordinal })
    }

    /** Model ids that are not chat models (embeddings, speech, images, moderation …). */
    fun isNonChat(id: String): Boolean {
        val m = id.lowercase()
        return listOf(
            "embed", "tts", "whisper", "dall-e", "moderation", "davinci", "babbage", "realtime", "transcribe", "gpt-image",
            "-image", "imagen", "veo", "rerank", "guard", "aqa", "audio", "computer-use", "sora", "-ocr",
        ).any { it in m }
    }
}
