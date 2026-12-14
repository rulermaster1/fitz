package io.github.rulermaster1.fitz.llm

import io.github.rulermaster1.fitz.llm.ModelCatalog.ReasoningStyle
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest

/**
 * Chat Completions client for every [Wire.OPENAI_CHAT] provider (OpenAI, xAI, Mistral, DeepSeek, Groq, OpenRouter,
 * Together, custom/Ollama). Provider quirks are handled here:
 *  - tool results go in `role: tool` messages; images they return are moved into a following user message
 *    (tool messages can't carry images on most hosts);
 *  - reasoning parameters differ per host/model (see [reasoningParams]); temperature is never sent;
 *  - Mistral requires 9-char alphanumeric tool-call ids, so foreign ids are mapped deterministically.
 */
class OpenAiChatClient(
    private val http: OkHttpClient,
    private val provider: ProviderId,
    private val apiKey: String?,
    baseUrl: String = provider.defaultBaseUrl,
    /** Whether a model accepts image input; images are replaced by a note otherwise. */
    private val vision: (String) -> Boolean = { ModelCatalog.supportsVision(provider, it) },
) : LlmClient {
    private val base = baseUrl.trimEnd('/')
    private val label = provider.display

    private fun request(path: String) = Request.Builder().url("$base$path").apply {
        if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey")
        if (provider == ProviderId.OPENROUTER) {
            header("HTTP-Referer", "https://fitz.app")
            header("X-Title", "Fitz")
        }
    }

    override suspend fun complete(req: LlmRequest, onText: ((String) -> Unit)?, onThinking: ((String) -> Unit)?): LlmResponse {
        val body = buildBody(req)
        var emitted = false
        return withRetries(label, canRetry = { !emitted }) {
            val httpReq = request("/chat/completions").header("Accept", "text/event-stream").post(LlmJson.body(body)).build()
            http.execute(httpReq) { resp ->
                if (!resp.isSuccessful) throw httpFailure(label, resp)
                val ctype = resp.header("Content-Type").orEmpty()
                val acc = Accumulator(
                    onText = { emitted = true; onText?.invoke(it) },
                    onThinking = { emitted = true; onThinking?.invoke(it) },
                )
                if (ctype.contains("application/json")) {
                    // Some self-hosted servers ignore stream=true and answer in one JSON document.
                    acc.handleWhole(LlmJson.parse(resp.body.string()).obj())
                } else {
                    readSse(resp.body.source()) { _, data ->
                        if (data.trim() == "[DONE]") false else { acc.handleChunk(data); true }
                    }
                }
                acc.finish()
            }
        }
    }

    // ---- Request -----------------------------------------------------------------------------------

    internal fun buildBody(req: LlmRequest): JsonObject {
        val style = ModelCatalog.reasoningStyle(provider, req.model)
        val canSee = vision(req.model)
        return buildJsonObject {
            put("model", req.model)
            put("stream", true)
            if (provider != ProviderId.MISTRAL) putJsonObject("stream_options") { put("include_usage", true) }
            put("messages", encodeMessages(req, canSee, style))
            val maxKey = if (ModelCatalog.usesMaxCompletionTokens(provider, req.model)) "max_completion_tokens" else "max_tokens"
            put(maxKey, clampMaxTokens(req))
            if (req.tools.isNotEmpty()) {
                putJsonArray("tools") {
                    req.tools.forEach { t ->
                        add(buildJsonObject {
                            put("type", "function")
                            putJsonObject("function") {
                                put("name", t.name)
                                put("description", t.description)
                                put("parameters", t.parameters)
                            }
                        })
                    }
                }
                put("tool_choice", "auto")
            }
            reasoningParams(style, req).forEach { (k, v) -> put(k, v) }
        }
    }

    private fun clampMaxTokens(req: LlmRequest): Int {
        val m = req.model.lowercase()
        return when {
            provider == ProviderId.DEEPSEEK && !m.contains("reasoner") -> req.maxTokens.coerceAtMost(8192)
            else -> req.maxTokens
        }
    }

    private fun reasoningParams(style: ReasoningStyle, req: LlmRequest): Map<String, JsonElement> {
        val lvl = req.thinking
        fun effort(e: String) = mapOf("reasoning_effort" to JsonPrimitive(e))
        return when (style) {
            ReasoningStyle.OPENAI_GPT5 -> effort(
                when (lvl) {
                    ThinkingLevel.OFF -> if (Regex("""gpt-5\.[1-9]""").containsMatchIn(req.model.lowercase())) "none" else "minimal"
                    ThinkingLevel.LOW -> "low"
                    ThinkingLevel.MEDIUM -> "medium"
                    ThinkingLevel.HIGH, ThinkingLevel.MAX -> "high"
                }
            )
            ReasoningStyle.OPENAI_O -> when (lvl) {
                ThinkingLevel.OFF -> emptyMap()
                ThinkingLevel.LOW -> effort("low")
                ThinkingLevel.MEDIUM -> effort("medium")
                ThinkingLevel.HIGH, ThinkingLevel.MAX -> effort("high")
            }
            ReasoningStyle.GPT_OSS -> effort(
                when (lvl) {
                    ThinkingLevel.OFF, ThinkingLevel.LOW -> "low"
                    ThinkingLevel.MEDIUM -> "medium"
                    ThinkingLevel.HIGH, ThinkingLevel.MAX -> "high"
                }
            )
            ReasoningStyle.OPENROUTER -> if (lvl == ThinkingLevel.OFF) emptyMap() else mapOf(
                "reasoning" to buildJsonObject {
                    put(
                        "effort", when (lvl) {
                            ThinkingLevel.LOW -> "low"
                            ThinkingLevel.MEDIUM -> "medium"
                            else -> "high"
                        }
                    )
                }
            )
            ReasoningStyle.XAI_MINI -> effort(if (lvl >= ThinkingLevel.HIGH) "high" else "low")
            ReasoningStyle.FIXED, ReasoningStyle.NONE -> emptyMap()
        }
    }

    private fun encodeMessages(req: LlmRequest, canSee: Boolean, style: ReasoningStyle): JsonArray {
        val messages = mergeConsecutive(req.messages)
        // DeepSeek thinking mode wants reasoning_content passed back during the current turn's tool loop only.
        val lastUserTurn = messages.indexOfLast { m -> m.role == LlmRole.USER && m.blocks.any { it !is Block.ToolResult } }
        val replayReasoning = provider == ProviderId.DEEPSEEK && style == ReasoningStyle.FIXED

        return buildJsonArray {
            if (req.system.isNotBlank()) add(buildJsonObject { put("role", "system"); put("content", req.system) })
            messages.forEachIndexed { idx, m ->
                when (m.role) {
                    LlmRole.USER -> encodeUser(m, canSee).forEach { add(it) }
                    LlmRole.ASSISTANT -> encodeAssistant(m, replayReasoning && idx > lastUserTurn)?.let { add(it) }
                }
            }
        }
    }

    private fun encodeUser(m: LlmMessage, canSee: Boolean): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        val parts = ArrayList<JsonObject>() // follow-up user content (text + images)
        for (b in m.blocks.filterIsInstance<Block.ToolResult>()) {
            val texts = b.content.filterIsInstance<Block.Text>().joinToString("\n") { it.text }
            val images = b.content.filterIsInstance<Block.Image>()
            val note = when {
                images.isEmpty() -> ""
                canSee -> "\n[${images.size} image(s) returned; attached in the next message]"
                else -> "\n[${images.size} image(s) omitted: this model can't see images]"
            }
            val content = (if (b.isError) "Error: " else "") + texts.ifBlank { if (images.isEmpty()) "(no output)" else "" } + note
            out += buildJsonObject {
                put("role", "tool")
                put("tool_call_id", callId(b.toolUseId))
                put("content", content.trim())
            }
            if (canSee && images.isNotEmpty()) {
                parts += textPart("Image output from tool `${b.name}`:")
                images.forEach { parts += imagePart(it) }
            }
        }
        for (b in m.blocks) when (b) {
            is Block.Text -> if (b.text.isNotBlank()) parts += textPart(b.text)
            is Block.Image -> parts += if (canSee) imagePart(b) else textPart("[image omitted: this model can't see images]")
            else -> Unit
        }
        if (parts.isNotEmpty()) {
            out += buildJsonObject {
                put("role", "user")
                if (parts.size == 1 && parts[0].s("type") == "text") put("content", parts[0].s("text"))
                else put("content", JsonArray(parts))
            }
        }
        return out
    }

    private fun encodeAssistant(m: LlmMessage, withReasoning: Boolean): JsonObject? {
        val text = m.blocks.filterIsInstance<Block.Text>().joinToString("") { it.text }
        val calls = m.blocks.filterIsInstance<Block.ToolUse>()
        if (text.isBlank() && calls.isEmpty()) return null
        return buildJsonObject {
            put("role", "assistant")
            if (text.isNotBlank() || calls.isEmpty()) put("content", text)
            if (withReasoning) {
                val r = m.blocks.filterIsInstance<Block.Thinking>().filter { it.provider == provider }.joinToString("") { it.text }
                if (r.isNotEmpty()) put("reasoning_content", r)
            }
            if (calls.isNotEmpty()) putJsonArray("tool_calls") {
                calls.forEach { c ->
                    add(buildJsonObject {
                        put("id", callId(c.id))
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", c.name)
                            put("arguments", LlmJson.json.encodeToString(JsonObject.serializer(), c.input))
                        }
                    })
                }
            }
        }
    }

    private fun textPart(t: String) = buildJsonObject { put("type", "text"); put("text", t) }
    private fun imagePart(img: Block.Image) = buildJsonObject {
        put("type", "image_url")
        putJsonObject("image_url") { put("url", "data:${img.mime};base64,${img.base64}") }
    }

    /** Mistral only accepts ids matching ^[a-zA-Z0-9]{9}$; map anything else to a stable hash. */
    private fun callId(id: String): String {
        if (provider != ProviderId.MISTRAL || Regex("^[a-zA-Z0-9]{9}$").matches(id)) return id
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val digest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
        return (0 until 9).map { alphabet[(digest[it].toInt() and 0xff) % alphabet.length] }.joinToString("")
    }

    // ---- Stream decoding ------------------------------------------------------------------------------

    private class ToolAcc(var id: String? = null, var name: String = "", val args: StringBuilder = StringBuilder())

    private inner class Accumulator(val onText: (String) -> Unit, val onThinking: (String) -> Unit) {
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val tools = sortedMapOf<Int, ToolAcc>()
        var finish: String? = null
        var usage = Usage()
        var sawAnything = false

        fun handleChunk(data: String) {
            val o = LlmJson.parse(data).obj() ?: return
            o.o("error")?.let { e ->
                val msg = e.s("message") ?: "stream error"
                val code = e.i("code") ?: 0
                val ex = LlmException("$label: $msg", code, isRetryableStatus(code) || code == 0)
                throw if (ex.retryable) RetryableError(ex) else ex
            }
            sawAnything = true
            readUsage(o.o("usage"))
            val choice = o.a("choices")?.firstOrNull().obj() ?: return
            choice.s("finish_reason")?.let { finish = it }
            val d = choice.o("delta") ?: choice.o("message") ?: return
            readContent(d.get("content"))
            (d.s("reasoning_content") ?: d.s("reasoning"))?.let { if (it.isNotEmpty()) { reasoning.append(it); onThinking(it) } }
            d.a("tool_calls")?.forEachIndexed { pos, el ->
                val tc = el.obj() ?: return@forEachIndexed
                val id = tc.s("id")
                val index = tc.i("index")
                    ?: id?.let { wanted -> tools.entries.firstOrNull { it.value.id == wanted }?.key }
                    ?: (tools.size + pos)
                val acc = tools.getOrPut(index) { ToolAcc() }
                if (!id.isNullOrEmpty()) acc.id = id
                tc.o("function")?.let { f ->
                    f.s("name")?.let { if (it.isNotEmpty()) acc.name = if (acc.name.isEmpty() || acc.name == it) it else acc.name + it }
                    when (val a = f.get("arguments")) {
                        is JsonObject -> acc.args.append(LlmJson.json.encodeToString(JsonObject.serializer(), a))
                        else -> a.prim()?.content?.let { acc.args.append(it) }
                    }
                }
            }
        }

        fun handleWhole(o: JsonObject?) {
            if (o == null) throw LlmException("$label: empty response")
            o.o("error")?.let { throw LlmException("$label: ${it.s("message") ?: "error"}") }
            handleChunk(o.toString())
        }

        /** Content may be a plain string or (Mistral/Magistral) an array of typed chunks. */
        private fun readContent(c: JsonElement?) {
            when (c) {
                is JsonPrimitive -> c.prim()?.content?.let { if (it.isNotEmpty()) { text.append(it); onText(it) } }
                is JsonArray -> c.forEach { part ->
                    val p = part.obj() ?: return@forEach
                    when (p.s("type")) {
                        "text" -> p.s("text")?.let { text.append(it); onText(it) }
                        "thinking" -> p.a("thinking")?.forEach { t ->
                            t.obj().s("text")?.let { reasoning.append(it); onThinking(it) }
                        }
                    }
                }
                else -> Unit
            }
        }

        private fun readUsage(u: JsonObject?) {
            if (u == null) return
            usage = Usage(u.i("prompt_tokens") ?: usage.inputTokens, u.i("completion_tokens") ?: usage.outputTokens)
        }

        fun finish(): LlmResponse {
            if (!sawAnything) throw RetryableError(LlmException("$label: empty stream", 0, true))
            val blocks = ArrayList<Block>()
            if (reasoning.isNotEmpty()) blocks += Block.Thinking(provider, JsonPrimitive(reasoning.toString()), reasoning.toString())
            if (text.isNotEmpty()) blocks += Block.Text(text.toString())
            tools.values.forEach { t ->
                if (t.name.isEmpty()) return@forEach
                val input = if (t.args.isBlank()) JsonObject(emptyMap()) else LlmJson.parse(t.args.toString()).obj()
                    ?: JsonObject(mapOf("_raw" to JsonPrimitive(t.args.toString())))
                blocks += Block.ToolUse(t.id ?: newToolId(), t.name, input)
            }
            val hasTools = blocks.any { it is Block.ToolUse }
            val stop = when (finish) {
                "tool_calls", "function_call" -> StopReason.TOOL_USE
                "length" -> StopReason.MAX_TOKENS
                "content_filter", "refusal" -> StopReason.REFUSAL
                "stop", "end_turn", "eos" -> if (hasTools) StopReason.TOOL_USE else StopReason.END
                null -> if (hasTools) StopReason.TOOL_USE else StopReason.END
                else -> if (hasTools) StopReason.TOOL_USE else StopReason.OTHER
            }
            return LlmResponse(blocks, stop, usage)
        }
    }

    // ---- Models ---------------------------------------------------------------------------------------

    override suspend fun listModels(): List<ModelInfo> {
        val root = withRetries(label) {
            http.execute(request("/models").get().build()) { resp ->
                if (!resp.isSuccessful) throw httpFailure(label, resp)
                LlmJson.parse(resp.body.string())
            }
        }
        val items = root.arr() ?: root.obj().a("data") ?: root.obj().a("models") ?: JsonArray(emptyList())
        data class Row(val info: ModelInfo, val created: Long)
        val rows = items.mapNotNull { el ->
            val m = el.obj() ?: return@mapNotNull null
            val id = m.s("id") ?: m.s("name") ?: m.s("model") ?: return@mapNotNull null
            if (ModelCatalog.isNonChat(id)) return@mapNotNull null
            m.s("type")?.let { if (it !in setOf("chat", "language", "code", "model")) return@mapNotNull null }
            m.o("capabilities")?.b("completion_chat")?.let { if (!it) return@mapNotNull null }
            val modalities = m.o("architecture")?.a("input_modalities")?.mapNotNull { it.prim()?.content }
            val params = m.a("supported_parameters")?.mapNotNull { it.prim()?.content }
            val vision = m.o("capabilities")?.b("vision") ?: modalities?.contains("image") ?: ModelCatalog.supportsVision(provider, id)
            val thinking = params?.let { "reasoning" in it || "include_reasoning" in it }
                ?: (ModelCatalog.thinkingLevels(provider, id).size > 1 || ModelCatalog.reasoningStyle(provider, id) == ReasoningStyle.FIXED)
            val name = m.s("name")?.takeIf { provider == ProviderId.OPENROUTER || provider == ProviderId.MISTRAL && it != id } ?: m.s("display_name") ?: id
            Row(ModelInfo(id, name, vision, thinking), m.l("created") ?: m.l("created_at") ?: 0L)
        }.distinctBy { it.info.id }
        return if (rows.any { it.created > 0 }) rows.sortedByDescending { it.created }.map { it.info } else rows.map { it.info }
    }
}
