package io.github.rulermaster1.fitz.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Anthropic Messages API over raw HTTP + SSE.
 *
 * Never sends temperature/top_p/top_k. Thinking: adaptive + `output_config.effort` on current models, budgeted
 * extended thinking on 3.7/4.0–4.5, nothing on older ones. Thinking blocks are kept verbatim in
 * [Block.Thinking.raw] and replayed unchanged (signatures must round-trip).
 */
class AnthropicClient(
    private val http: OkHttpClient,
    private val apiKey: String,
    baseUrl: String = ProviderId.ANTHROPIC.defaultBaseUrl,
) : LlmClient {
    private val base = baseUrl.trimEnd('/').removeSuffix("/v1")
    private val label = "Anthropic"

    private fun request(path: String) = Request.Builder()
        .url("$base$path")
        .header("x-api-key", apiKey)
        .header("anthropic-version", "2023-06-01")
        .header("accept", "application/json")

    override suspend fun complete(req: LlmRequest, onText: ((String) -> Unit)?, onThinking: ((String) -> Unit)?): LlmResponse {
        return try {
            send(req, bindingControls = true, onText, onThinking)
        } catch (e: LlmException) {
            val m = e.message.orEmpty()
            when {
                // The beta field isn't accepted here (older model / platform): resend without it.
                "block_binding" in m && "not permitted" in m -> send(req, bindingControls = false, onText, onThinking)
                // Preserved-thinking check: history before a replayed thinking block changed. Recover once by
                // stripping replayed thinking blocks (text and tool calls stay).
                "thinking" in m && ("different conversation" in m || "Invalid `signature`" in m || "Invalid signature" in m) ->
                    send(req.copy(messages = req.messages.map { msg -> msg.copy(blocks = msg.blocks.filterNot { it is Block.Thinking }) }), bindingControls = false, onText, onThinking)
                else -> throw e
            }
        }
    }

    private suspend fun send(req: LlmRequest, bindingControls: Boolean, onText: ((String) -> Unit)?, onThinking: ((String) -> Unit)?): LlmResponse {
        val adaptive = ModelCatalog.isAnthropicAdaptive(req.model)
        val useBinding = bindingControls && adaptive
        val body = buildBody(req, useBinding)
        var emitted = false
        return withRetries(label, canRetry = { !emitted }) {
            val builder = request("/v1/messages").header("accept", "text/event-stream")
            // Fitz collapses old screen readings to save tokens, which edits history before earlier thinking
            // blocks; drop_block makes the API drop those stale blocks instead of failing the request.
            if (useBinding) builder.header("anthropic-beta", "thinking-binding-controls-2026-08-01")
            val httpReq = builder.post(LlmJson.body(body)).build()
            http.execute(httpReq) { resp ->
                if (!resp.isSuccessful) throw httpFailure(label, resp)
                val acc = StreamAccumulator(
                    onText = { emitted = true; onText?.invoke(it) },
                    onThinking = { emitted = true; onThinking?.invoke(it) },
                )
                readSse(resp.body.source()) { event, data -> acc.handle(event, data) }
                acc.finish()
            }
        }
    }

    // ---- Request -----------------------------------------------------------------------------------

    internal fun buildBody(req: LlmRequest, bindingControls: Boolean = false): JsonObject {
        val model = req.model
        val adaptive = ModelCatalog.isAnthropicAdaptive(model)
        val budgetThinking = ModelCatalog.isAnthropicBudgetThinking(model)
        val limit = ModelCatalog.anthropicMaxOutput(model)
        // LlmRequest's default (16000) is treated as "unspecified": streaming lets us afford 32k.
        var maxTokens = (if (req.maxTokens == 16_000) 32_000 else req.maxTokens).coerceAtMost(limit)

        val budget = if (budgetThinking) when (req.thinking) {
            ThinkingLevel.OFF -> 0
            ThinkingLevel.LOW -> 2048
            ThinkingLevel.MEDIUM -> 6000
            ThinkingLevel.HIGH -> 16_000
            ThinkingLevel.MAX -> 32_000
        } else 0
        val effectiveBudget = if (budget > 0) budget.coerceAtMost(limit - 1024).coerceAtLeast(1024) else 0
        if (effectiveBudget > 0 && maxTokens <= effectiveBudget) maxTokens = (effectiveBudget + maxOf(req.maxTokens, 4096)).coerceAtMost(limit)

        return buildJsonObject {
            put("model", model)
            put("max_tokens", maxTokens)
            put("stream", true)
            if (req.system.isNotBlank()) {
                putJsonArray("system") {
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", req.system)
                        putJsonObject("cache_control") { put("type", "ephemeral") }
                    })
                }
            }
            put("messages", encodeMessages(req.messages))
            if (req.tools.isNotEmpty()) {
                putJsonArray("tools") {
                    req.tools.forEachIndexed { idx, t ->
                        add(buildJsonObject {
                            put("name", t.name)
                            put("description", t.description)
                            put("input_schema", t.parameters)
                            if (idx == req.tools.lastIndex) putJsonObject("cache_control") { put("type", "ephemeral") }
                        })
                    }
                }
                putJsonObject("tool_choice") { put("type", "auto") }
            }
            when {
                adaptive -> {
                    putJsonObject("thinking") {
                        put("type", "adaptive")
                        put("display", "summarized")
                        if (bindingControls) putJsonObject("block_binding") { put("prefix_mismatch_behavior", "drop_block") }
                    }
                    putJsonObject("output_config") {
                        put(
                            "effort", when (req.thinking) {
                                ThinkingLevel.OFF, ThinkingLevel.LOW -> "low"
                                ThinkingLevel.MEDIUM -> "medium"
                                ThinkingLevel.HIGH -> "high"
                                ThinkingLevel.MAX -> "max"
                            }
                        )
                    }
                }
                effectiveBudget > 0 -> putJsonObject("thinking") {
                    put("type", "enabled")
                    put("budget_tokens", effectiveBudget)
                }
            }
        }
    }

    private fun encodeMessages(messages: List<LlmMessage>): JsonArray {
        val merged = mergeConsecutive(messages)
        val encoded = merged.mapNotNull { m ->
            val blocks = if (m.role == LlmRole.USER) {
                // tool_result blocks must lead the user turn. The API rejects an error tool_result that contains
                // anything but text (issues #3, #5), so images from failed tools move after the results.
                val (results, rest) = m.blocks.partition { it is Block.ToolResult }
                val movedImages = ArrayList<Block>()
                val cleaned = results.map { r ->
                    r as Block.ToolResult
                    if (r.isError && r.content.any { it !is Block.Text }) {
                        val imgs = r.content.filterIsInstance<Block.Image>()
                        if (imgs.isNotEmpty()) {
                            movedImages += Block.Text("Screenshot from the failed ${r.name} call:")
                            movedImages += imgs
                        }
                        r.copy(content = r.content.filterIsInstance<Block.Text>())
                    } else r
                }
                cleaned + movedImages + rest
            } else m.blocks
            val content = blocks.mapNotNull { encodeBlock(it, m.role) }
            if (content.isEmpty()) null else m.role to content
        }
        return buildJsonArray {
            encoded.forEachIndexed { idx, (role, content) ->
                add(buildJsonObject {
                    put("role", if (role == LlmRole.USER) "user" else "assistant")
                    // Cache breakpoint on the newest block so the conversation prefix stays warm between turns.
                    val withCache = if (idx == encoded.lastIndex) markLastCacheable(content) else content
                    put("content", JsonArray(withCache))
                })
            }
        }
    }

    private fun markLastCacheable(content: List<JsonObject>): List<JsonObject> {
        val i = content.indexOfLast { it.s("type") in setOf("text", "image", "tool_result", "tool_use") }
        if (i < 0) return content
        return content.toMutableList().also {
            it[i] = JsonObject(it[i] + ("cache_control" to buildJsonObject { put("type", "ephemeral") }))
        }
    }

    private fun encodeBlock(b: Block, role: LlmRole): JsonObject? = when (b) {
        is Block.Text -> if (b.text.isBlank()) null else buildJsonObject { put("type", "text"); put("text", b.text) }
        is Block.Image -> imageJson(b)
        is Block.ToolUse -> if (role != LlmRole.ASSISTANT) null else buildJsonObject {
            put("type", "tool_use"); put("id", b.id); put("name", b.name); put("input", b.input)
        }
        is Block.ToolResult -> buildJsonObject {
            put("type", "tool_result")
            put("tool_use_id", b.toolUseId)
            val parts = b.content.mapNotNull {
                when (it) {
                    is Block.Text -> if (it.text.isEmpty()) null else buildJsonObject { put("type", "text"); put("text", it.text) }
                    is Block.Image -> imageJson(it)
                    else -> null
                }
            }
            put("content", if (parts.isEmpty()) JsonArray(listOf(buildJsonObject { put("type", "text"); put("text", if (b.isError) "Error" else "(no output)") })) else JsonArray(parts))
            if (b.isError) put("is_error", true)
        }
        is Block.Thinking -> if (role == LlmRole.ASSISTANT && b.provider == ProviderId.ANTHROPIC) b.raw.obj() else null
    }

    private fun imageJson(img: Block.Image) = buildJsonObject {
        put("type", "image")
        putJsonObject("source") {
            put("type", "base64")
            put("media_type", img.mime)
            put("data", img.base64)
        }
    }

    // ---- Stream decoding ------------------------------------------------------------------------------

    private class Partial(val type: String, val start: JsonObject) {
        val text = StringBuilder()
        val thinking = StringBuilder()
        var signature: String? = null
        val json = StringBuilder()
    }

    private inner class StreamAccumulator(val onText: (String) -> Unit, val onThinking: (String) -> Unit) {
        private val partials = sortedMapOf<Int, Partial>()
        private val blocks = sortedMapOf<Int, Block>()
        private var stopReason: String? = null
        private var inputTokens = 0
        private var outputTokens = 0
        private var gotStop = false

        fun handle(event: String?, data: String): Boolean {
            val o = LlmJson.parse(data).obj() ?: return true
            when (event ?: o.s("type")) {
                "message_start" -> {
                    val u = o.o("message").o("usage")
                    inputTokens = (u.i("input_tokens") ?: 0) + (u.i("cache_creation_input_tokens") ?: 0) + (u.i("cache_read_input_tokens") ?: 0)
                    outputTokens = u.i("output_tokens") ?: 0
                }
                "content_block_start" -> {
                    val idx = o.i("index") ?: return true
                    val cb = o.o("content_block") ?: return true
                    val p = Partial(cb.s("type") ?: "text", cb)
                    cb.s("text")?.let { if (it.isNotEmpty()) { p.text.append(it); onText(it) } }
                    cb.s("thinking")?.let { if (it.isNotEmpty()) { p.thinking.append(it); onThinking(it) } }
                    cb.s("signature")?.let { p.signature = it }
                    partials[idx] = p
                }
                "content_block_delta" -> {
                    val p = partials[o.i("index") ?: return true] ?: return true
                    val d = o.o("delta") ?: return true
                    when (d.s("type")) {
                        "text_delta" -> d.s("text")?.let { p.text.append(it); onText(it) }
                        "thinking_delta" -> d.s("thinking")?.let { p.thinking.append(it); onThinking(it) }
                        "signature_delta" -> d.s("signature")?.let { p.signature = (p.signature ?: "") + it }
                        "input_json_delta" -> d.s("partial_json")?.let { p.json.append(it) }
                        "citations_delta" -> Unit
                    }
                }
                "content_block_stop" -> {
                    val idx = o.i("index") ?: return true
                    partials.remove(idx)?.let { p -> finalize(p)?.let { blocks[idx] = it } }
                }
                "message_delta" -> {
                    o.o("delta").s("stop_reason")?.let { stopReason = it }
                    o.o("usage").i("output_tokens")?.let { outputTokens = it }
                    o.o("usage").i("input_tokens")?.let { if (it > 0) inputTokens = maxOf(inputTokens, it) }
                }
                "message_stop" -> gotStop = true
                "error" -> {
                    val e = o.o("error")
                    val type = e.s("type") ?: "error"
                    val msg = e.s("message") ?: type
                    val retryable = type == "overloaded_error" || type == "api_error" || type == "rate_limit_error"
                    val status = when (type) { "overloaded_error" -> 529; "rate_limit_error" -> 429; "api_error" -> 500; else -> 400 }
                    val ex = LlmException("$label: $msg", status, retryable)
                    throw if (retryable) RetryableError(ex) else ex
                }
            }
            return true
        }

        private fun finalize(p: Partial): Block? = when (p.type) {
            "text" -> if (p.text.isEmpty()) null else Block.Text(p.text.toString())
            "thinking" -> Block.Thinking(
                ProviderId.ANTHROPIC,
                buildJsonObject {
                    put("type", "thinking")
                    put("thinking", p.thinking.toString())
                    put("signature", p.signature ?: "")
                },
                p.thinking.toString(),
            )
            "redacted_thinking" -> Block.Thinking(ProviderId.ANTHROPIC, p.start, "")
            "tool_use" -> {
                val input = if (p.json.isBlank()) p.start.o("input") ?: JsonObject(emptyMap())
                else LlmJson.parse(p.json.toString()).obj() ?: JsonObject(emptyMap())
                Block.ToolUse(p.start.s("id") ?: newToolId("toolu_"), p.start.s("name") ?: "", input)
            }
            else -> null // server tools etc. are not used by Fitz
        }

        fun finish(): LlmResponse {
            // Flush blocks that never got a stop event (truncated stream).
            partials.forEach { (idx, p) -> finalize(p)?.let { blocks[idx] = it } }
            partials.clear()
            if (!gotStop && stopReason == null && blocks.isEmpty()) {
                throw RetryableError(LlmException("$label: stream ended unexpectedly", 0, true))
            }
            val out = blocks.values.toList()
            val stop = when (stopReason) {
                "end_turn", "stop_sequence" -> StopReason.END
                "tool_use" -> StopReason.TOOL_USE
                "max_tokens", "model_context_window_exceeded" -> StopReason.MAX_TOKENS
                "refusal" -> StopReason.REFUSAL
                null -> if (out.any { it is Block.ToolUse }) StopReason.TOOL_USE else StopReason.OTHER
                else -> StopReason.OTHER
            }
            return LlmResponse(out, stop, Usage(inputTokens, outputTokens))
        }
    }

    // ---- Models ---------------------------------------------------------------------------------------

    override suspend fun listModels(): List<ModelInfo> {
        val out = ArrayList<ModelInfo>()
        var after: String? = null
        repeat(10) {
            val url = "$base/v1/models".toHttpUrl().newBuilder().addQueryParameter("limit", "100")
                .apply { after?.let { addQueryParameter("after_id", it) } }.build()
            val page = withRetries(label) {
                http.execute(request("").url(url).get().build()) { resp ->
                    if (!resp.isSuccessful) throw httpFailure(label, resp)
                    LlmJson.parse(resp.body.string()).obj()
                }
            } ?: return@repeat
            page.a("data")?.forEach { el ->
                val m = el.obj() ?: return@forEach
                val id = m.s("id") ?: return@forEach
                out += ModelInfo(
                    id = id,
                    displayName = m.s("display_name") ?: id,
                    vision = ModelCatalog.supportsVision(ProviderId.ANTHROPIC, id),
                    thinking = ModelCatalog.thinkingLevels(ProviderId.ANTHROPIC, id).size > 1,
                )
            }
            if (page.b("has_more") != true) return out
            after = page.s("last_id") ?: return out
        }
        return out
    }
}
