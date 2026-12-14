package io.github.rulermaster1.fitz.llm

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Wire protocol a provider speaks. */
enum class Wire { ANTHROPIC, OPENAI_CHAT, GEMINI }

@Serializable
enum class ProviderId(
    val display: String,
    val wire: Wire,
    val defaultBaseUrl: String,
    /** Model used until the user picks one (the model list is fetched live from the provider). */
    val defaultModel: String,
    /** Where the user can create a key. */
    val keyUrl: String,
    val needsKey: Boolean = true,
) {
    ANTHROPIC("Anthropic Claude", Wire.ANTHROPIC, "https://api.anthropic.com", "claude-opus-5-5", "https://console.anthropic.com/settings/keys"),
    OPENAI("OpenAI", Wire.OPENAI_CHAT, "https://api.openai.com/v1", "gpt-5", "https://platform.openai.com/api-keys"),
    GOOGLE("Google Gemini", Wire.GEMINI, "https://generativelanguage.googleapis.com/v1beta", "gemini-2.5-pro", "https://aistudio.google.com/apikey"),
    XAI("xAI Grok", Wire.OPENAI_CHAT, "https://api.x.ai/v1", "grok-4", "https://console.x.ai"),
    MISTRAL("Mistral", Wire.OPENAI_CHAT, "https://api.mistral.ai/v1", "mistral-large-latest", "https://console.mistral.ai/api-keys"),
    DEEPSEEK("DeepSeek", Wire.OPENAI_CHAT, "https://api.deepseek.com/v1", "deepseek-chat", "https://platform.deepseek.com/api_keys"),
    GROQ("Groq", Wire.OPENAI_CHAT, "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", "https://console.groq.com/keys"),
    OPENROUTER("OpenRouter", Wire.OPENAI_CHAT, "https://openrouter.ai/api/v1", "anthropic/claude-opus-5-5", "https://openrouter.ai/keys"),
    TOGETHER("Together AI", Wire.OPENAI_CHAT, "https://api.together.xyz/v1", "meta-llama/Llama-3.3-70B-Instruct-Turbo", "https://api.together.ai/settings/api-keys"),
    CUSTOM("Custom (OpenAI-compatible)", Wire.OPENAI_CHAT, "http://192.168.1.2:11434/v1", "", "", needsKey = false),
}

@Serializable
enum class ThinkingLevel(val label: String) { OFF("Off"), LOW("Low"), MEDIUM("Medium"), HIGH("High"), MAX("Max") }

enum class LlmRole { USER, ASSISTANT }

/** Provider-neutral content block. */
sealed interface Block {
    data class Text(val text: String) : Block

    /** Base64 (no newlines) image data. */
    data class Image(val base64: String, val mime: String = "image/jpeg") : Block

    data class ToolUse(val id: String, val name: String, val input: JsonObject) : Block

    data class ToolResult(
        val toolUseId: String,
        val name: String,
        /** Text and/or Image blocks. */
        val content: List<Block>,
        val isError: Boolean = false,
    ) : Block

    /**
     * Reasoning produced by the model. [raw] is the provider's own JSON for this block (Anthropic thinking block
     * incl. signature, Gemini part carrying thoughtSignature, ...) and must be sent back unchanged to the same
     * provider; other providers drop it. [text] is a readable summary if the provider gave one.
     */
    data class Thinking(val provider: ProviderId, val raw: JsonElement, val text: String = "") : Block
}

data class LlmMessage(val role: LlmRole, val blocks: List<Block>) {
    companion object {
        fun user(text: String) = LlmMessage(LlmRole.USER, listOf(Block.Text(text)))
        fun assistant(text: String) = LlmMessage(LlmRole.ASSISTANT, listOf(Block.Text(text)))
    }
}

/** [parameters] is a JSON Schema object ({"type":"object","properties":{...},"required":[...]}). */
data class ToolSpec(val name: String, val description: String, val parameters: JsonObject)

data class LlmRequest(
    val model: String,
    val system: String,
    val messages: List<LlmMessage>,
    val tools: List<ToolSpec> = emptyList(),
    val thinking: ThinkingLevel = ThinkingLevel.MEDIUM,
    val maxTokens: Int = 16000,
)

enum class StopReason { END, TOOL_USE, MAX_TOKENS, REFUSAL, OTHER }

data class Usage(val inputTokens: Int = 0, val outputTokens: Int = 0)

data class LlmResponse(
    val blocks: List<Block>,
    val stopReason: StopReason,
    val usage: Usage = Usage(),
) {
    val text: String get() = blocks.filterIsInstance<Block.Text>().joinToString("") { it.text }
    val toolUses: List<Block.ToolUse> get() = blocks.filterIsInstance<Block.ToolUse>()
}

data class ModelInfo(
    val id: String,
    val displayName: String = id,
    val vision: Boolean = true,
    val thinking: Boolean = true,
)

class LlmException(message: String, val status: Int = 0, val retryable: Boolean = false) : Exception(message)

interface LlmClient {
    /**
     * One model turn. [onText] receives visible text deltas as they stream (may be called from a background
     * thread); [onThinking] receives reasoning-summary deltas when the provider exposes them.
     */
    suspend fun complete(
        req: LlmRequest,
        onText: ((String) -> Unit)? = null,
        onThinking: ((String) -> Unit)? = null,
    ): LlmResponse

    /** Models available for this key, newest / most capable first where the provider says so. */
    suspend fun listModels(): List<ModelInfo>
}
