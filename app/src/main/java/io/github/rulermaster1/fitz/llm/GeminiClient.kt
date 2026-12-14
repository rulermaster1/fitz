package io.github.rulermaster1.fitz.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Gemini `generateContent` (SSE streaming) over raw HTTP.
 *
 * Thought signatures: Gemini attaches `thoughtSignature` to parts (always to the first functionCall of a step on
 * thinking models) and requires it back verbatim. We surface each signature as a [Block.Thinking] whose raw JSON is
 * `{"thoughtSignature": "...", "_fitz": "sig"}`, placed directly after the block it belongs to; on replay the
 * signature is re-attached to the preceding part. Thought-summary parts (`thought: true`) are kept as Thinking
 * blocks with the original part as raw and replayed unchanged.
 */
class GeminiClient(
    private val http: OkHttpClient,
    private val apiKey: String,
    baseUrl: String = ProviderId.GOOGLE.defaultBaseUrl,
) : LlmClient {
    private val base = baseUrl.trimEnd('/')
    private val label = "Gemini"

    private fun modelPath(model: String) = model.removePrefix("models/")

    override suspend fun complete(req: LlmRequest, onText: ((String) -> Unit)?, onThinking: ((String) -> Unit)?): LlmResponse {
        val body = buildBody(req)
        val url = "$base/models/${modelPath(req.model)}:streamGenerateContent".toHttpUrl().newBuilder()
            .addQueryParameter("alt", "sse").build()
        var emitted = false
        return withRetries(label, canRetry = { !emitted }) {
            val httpReq = Request.Builder().url(url).header("x-goog-api-key", apiKey).post(LlmJson.body(body)).build()
            http.execute(httpReq) { resp ->
                if (!resp.isSuccessful) throw httpFailure(label, resp)
                val acc = Accumulator(
                    onText = { emitted = true; onText?.invoke(it) },
                    onThinking = { emitted = true; onThinking?.invoke(it) },
                )
                readSse(resp.body.source()) { _, data -> acc.handle(data); true }
                acc.finish()
            }
        }
    }

    // ---- Request -----------------------------------------------------------------------------------

    internal fun buildBody(req: LlmRequest): JsonObject {
        val model = req.model
        val g3 = ModelCatalog.isGemini3(model)
        val budget: Int? = when {
            g3 -> null
            ModelCatalog.isGemini25(model) -> when (req.thinking) {
                ThinkingLevel.OFF -> if (ModelCatalog.isGemini25Pro(model)) 128 else 0
                ThinkingLevel.LOW -> 1024
                ThinkingLevel.MEDIUM -> 8192
                ThinkingLevel.HIGH -> 24_576
                ThinkingLevel.MAX -> -1
            }
            else -> null
        }
        val thinks = g3 || (budget != null && budget != 0)
        val maxOut = when {
            !thinks -> req.maxTokens
            budget != null && budget > 0 -> req.maxTokens + budget
            else -> req.maxTokens + 16_384
        }.coerceAtMost(65_536)

        return buildJsonObject {
            if (req.system.isNotBlank()) putJsonObject("systemInstruction") {
                putJsonArray("parts") { add(buildJsonObject { put("text", req.system) }) }
            }
            put("contents", encodeContents(req.messages, g3))
            if (req.tools.isNotEmpty()) {
                putJsonArray("tools") {
                    add(buildJsonObject {
                        putJsonArray("functionDeclarations") {
                            req.tools.forEach { t ->
                                add(buildJsonObject {
                                    put("name", t.name)
                                    put("description", t.description)
                                    val params = sanitizeSchema(t.parameters)
                                    if (params.o("properties")?.isNotEmpty() == true) put("parameters", params)
                                })
                            }
                        }
                    })
                }
            }
            putJsonObject("generationConfig") {
                put("maxOutputTokens", maxOut)
                when {
                    g3 -> putJsonObject("thinkingConfig") {
                        put("thinkingLevel", if (req.thinking <= ThinkingLevel.LOW) "low" else "high")
                        put("includeThoughts", true)
                    }
                    budget != null -> putJsonObject("thinkingConfig") {
                        put("thinkingBudget", budget)
                        if (budget != 0) put("includeThoughts", true)
                    }
                }
            }
        }
    }

    private fun encodeContents(messages: List<LlmMessage>, g3: Boolean): JsonArray = buildJsonArray {
        for (m in mergeConsecutive(messages)) {
            val parts = if (m.role == LlmRole.USER) userParts(m) else modelParts(m, g3)
            if (parts.isEmpty()) continue
            add(buildJsonObject {
                put("role", if (m.role == LlmRole.USER) "user" else "model")
                put("parts", JsonArray(parts))
            })
        }
    }

    private fun userParts(m: LlmMessage): List<JsonObject> {
        val responses = ArrayList<JsonObject>()
        val extra = ArrayList<JsonObject>()
        for (b in m.blocks) when (b) {
            is Block.ToolResult -> {
                val text = b.content.filterIsInstance<Block.Text>().joinToString("\n") { it.text }
                val images = b.content.filterIsInstance<Block.Image>()
                responses += buildJsonObject {
                    putJsonObject("functionResponse") {
                        put("name", b.name)
                        putJsonObject("response") {
                            val payload = text.ifBlank { if (images.isNotEmpty()) "[${images.size} image(s) attached below]" else "(no output)" }
                            if (b.isError) put("error", payload) else put("result", payload)
                        }
                    }
                }
                if (images.isNotEmpty()) {
                    extra += buildJsonObject { put("text", "Image output from tool `${b.name}`:") }
                    images.forEach { extra += inline(it) }
                }
            }
            is Block.Text -> if (b.text.isNotBlank()) extra += buildJsonObject { put("text", b.text) }
            is Block.Image -> extra += inline(b)
            else -> Unit
        }
        return responses + extra
    }

    private fun modelParts(m: LlmMessage, g3: Boolean): List<JsonObject> {
        val parts = ArrayList<JsonObject>()
        var sawCallSig = false
        for (b in m.blocks) {
            when (b) {
                is Block.Text -> if (b.text.isNotEmpty()) parts += buildJsonObject { put("text", b.text) }
                is Block.ToolUse -> parts += buildJsonObject {
                    putJsonObject("functionCall") {
                        put("name", b.name)
                        put("args", b.input)
                    }
                }
                is Block.Thinking -> {
                    if (b.provider != ProviderId.GOOGLE) continue
                    val raw = b.raw.obj() ?: continue
                    if (raw.s("_fitz") == "sig") {
                        val sig = raw.s("thoughtSignature") ?: continue
                        val i = parts.lastIndex
                        if (i >= 0 && parts[i]["thoughtSignature"] == null) {
                            parts[i] = JsonObject(parts[i] + ("thoughtSignature" to JsonPrimitive(sig)))
                            if (parts[i].containsKey("functionCall")) sawCallSig = true
                        }
                    } else parts += raw
                }
                else -> Unit
            }
        }
        // Gemini 3 rejects a step whose first functionCall lacks a signature (e.g. history from another provider).
        if (g3 && !sawCallSig) {
            val i = parts.indexOfFirst { it.containsKey("functionCall") }
            if (i >= 0 && parts[i]["thoughtSignature"] == null) {
                parts[i] = JsonObject(parts[i] + ("thoughtSignature" to JsonPrimitive("skip_thought_signature_validator")))
            }
        }
        return parts
    }

    private fun inline(img: Block.Image) = buildJsonObject {
        putJsonObject("inlineData") {
            put("mimeType", img.mime)
            put("data", img.base64)
        }
    }

    // ---- Stream decoding ------------------------------------------------------------------------------

    private inner class Accumulator(val onText: (String) -> Unit, val onThinking: (String) -> Unit) {
        private val blocks = ArrayList<Block>()
        private val text = StringBuilder()
        private var textSig: String? = null
        private val thought = StringBuilder()
        private var thoughtSig: String? = null
        private var finish: String? = null
        private var blockReason: String? = null
        private var usage = Usage()
        private var sawAnything = false

        private fun flushThought() {
            if (thought.isEmpty() && thoughtSig == null) return
            val raw = buildJsonObject {
                put("text", thought.toString())
                put("thought", true)
                thoughtSig?.let { put("thoughtSignature", it) }
            }
            blocks += Block.Thinking(ProviderId.GOOGLE, raw, thought.toString())
            thought.setLength(0); thoughtSig = null
        }

        private fun flushText() {
            if (text.isEmpty() && textSig == null) return
            if (text.isNotEmpty()) blocks += Block.Text(text.toString())
            textSig?.let { blocks += sigBlock(it) }
            text.setLength(0); textSig = null
        }

        private fun sigBlock(sig: String) = Block.Thinking(
            ProviderId.GOOGLE,
            buildJsonObject { put("thoughtSignature", sig); put("_fitz", "sig") },
        )

        fun handle(data: String) {
            val o = LlmJson.parse(data).obj() ?: return
            o.o("error")?.let { e ->
                val code = e.i("code") ?: 0
                val ex = LlmException("$label: ${e.s("message") ?: "error"}", code, isRetryableStatus(code))
                throw if (ex.retryable) RetryableError(ex) else ex
            }
            sawAnything = true
            o.o("promptFeedback")?.s("blockReason")?.let { blockReason = it }
            o.o("usageMetadata")?.let { u ->
                usage = Usage(
                    u.i("promptTokenCount") ?: usage.inputTokens,
                    (u.i("candidatesTokenCount") ?: 0) + (u.i("thoughtsTokenCount") ?: 0),
                )
            }
            val cand = o.a("candidates")?.firstOrNull().obj() ?: return
            cand.s("finishReason")?.let { finish = it }
            cand.o("content")?.a("parts")?.forEach { el ->
                val p = el.obj() ?: return@forEach
                val sig = p.s("thoughtSignature")
                when {
                    p.b("thought") == true -> {
                        flushText()
                        p.s("text")?.let { thought.append(it); onThinking(it) }
                        if (sig != null) thoughtSig = sig
                    }
                    p.containsKey("functionCall") -> {
                        flushThought(); flushText()
                        val fc = p.o("functionCall")!!
                        blocks += Block.ToolUse(
                            fc.s("id") ?: newToolId("gem_"),
                            fc.s("name") ?: "",
                            fc.o("args") ?: JsonObject(emptyMap()),
                        )
                        if (sig != null) blocks += sigBlock(sig)
                    }
                    p.containsKey("text") -> {
                        flushThought()
                        val t = p.s("text").orEmpty()
                        if (t.isNotEmpty()) { text.append(t); onText(t) }
                        if (sig != null) textSig = sig
                    }
                    else -> {
                        // Unknown part kinds (executableCode, inlineData output …): keep them verbatim for replay.
                        flushThought(); flushText()
                        if (sig != null || p.isNotEmpty()) blocks += Block.Thinking(ProviderId.GOOGLE, p, "")
                    }
                }
            }
        }

        fun finish(): LlmResponse {
            flushThought(); flushText()
            if (!sawAnything) throw RetryableError(LlmException("$label: empty stream", 0, true))
            val hasTools = blocks.any { it is Block.ToolUse }
            val stop = when {
                blockReason != null -> StopReason.REFUSAL
                hasTools -> StopReason.TOOL_USE
                finish == null || finish == "STOP" -> StopReason.END
                finish == "MAX_TOKENS" -> StopReason.MAX_TOKENS
                finish in setOf("SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY") -> StopReason.REFUSAL
                else -> StopReason.OTHER
            }
            if (blockReason != null && blocks.none { it is Block.Text }) {
                blocks += Block.Text("(Gemini blocked this request: $blockReason)")
            }
            return LlmResponse(blocks.toList(), stop, usage)
        }
    }

    // ---- Schema ----------------------------------------------------------------------------------------

    /** Reduces a JSON Schema to the OpenAPI subset Gemini's functionDeclarations accept. */
    internal fun sanitizeSchema(schema: JsonObject): JsonObject {
        val allowed = setOf(
            "type", "format", "description", "nullable", "enum", "items", "properties", "required", "anyOf",
            "minItems", "maxItems", "minimum", "maximum", "minLength", "maxLength", "pattern", "title", "propertyOrdering",
        )
        val out = LinkedHashMap<String, JsonElement>()
        for ((k, v) in schema) {
            when (k) {
                "type" -> when (v) {
                    is JsonArray -> {
                        val types = v.mapNotNull { it.prim()?.content }
                        val nonNull = types.filter { it != "null" }
                        nonNull.firstOrNull()?.let { out["type"] = JsonPrimitive(it) }
                        if ("null" in types) out["nullable"] = JsonPrimitive(true)
                    }
                    else -> out["type"] = v
                }
                "const" -> out["enum"] = JsonArray(listOf(JsonPrimitive(v.prim()?.content ?: v.toString())))
                "enum" -> {
                    val values = v.arr()?.mapNotNull { it.prim()?.content }.orEmpty()
                    if (values.isNotEmpty()) {
                        out["enum"] = JsonArray(values.map { JsonPrimitive(it) })
                        out["type"] = JsonPrimitive("string") // Gemini only accepts string enums
                    }
                }
                "properties" -> v.obj()?.let { props ->
                    out["properties"] = JsonObject(props.mapValues { (_, p) -> p.obj()?.let { sanitizeSchema(it) } ?: JsonObject(emptyMap()) })
                }
                "items" -> v.obj()?.let { out["items"] = sanitizeSchema(it) }
                "anyOf", "oneOf" -> v.arr()?.let { alts ->
                    val sAlts = alts.mapNotNull { it.obj() }.filter { it.s("type") != "null" }.map { sanitizeSchema(it) }
                    if (alts.any { it.obj().s("type") == "null" }) out["nullable"] = JsonPrimitive(true)
                    if (sAlts.size == 1) sAlts[0].forEach { (kk, vv) -> if (kk !in out) out[kk] = vv }
                    else if (sAlts.isNotEmpty()) out["anyOf"] = JsonArray(sAlts)
                }
                "required" -> out["required"] = v
                else -> if (k in allowed) out[k] = v
            }
        }
        // `required` may only name existing properties.
        val props = out["properties"].obj()
        (out["required"] as? JsonArray)?.let { req ->
            val kept = req.mapNotNull { it.prim()?.content }.filter { props?.containsKey(it) == true }
            if (kept.isEmpty()) out.remove("required") else out["required"] = JsonArray(kept.map { JsonPrimitive(it) })
        }
        // Enum values are strings now; numeric bounds on a string would be rejected.
        if (out["enum"] != null) { out.remove("minimum"); out.remove("maximum") }
        if (out["type"].prim()?.content == "object" && props != null && props.isEmpty()) out.remove("properties")
        if (out["type"] == null && out["anyOf"] == null) out["type"] = JsonPrimitive(if (props != null) "object" else "string")
        return JsonObject(out)
    }

    // ---- Models ---------------------------------------------------------------------------------------

    override suspend fun listModels(): List<ModelInfo> {
        val out = ArrayList<ModelInfo>()
        var token: String? = null
        repeat(10) {
            val url = "$base/models".toHttpUrl().newBuilder().addQueryParameter("pageSize", "1000")
                .apply { token?.let { addQueryParameter("pageToken", it) } }.build()
            val page = withRetries(label) {
                http.execute(Request.Builder().url(url).header("x-goog-api-key", apiKey).get().build()) { resp ->
                    if (!resp.isSuccessful) throw httpFailure(label, resp)
                    LlmJson.parse(resp.body.string()).obj()
                }
            }
            page.a("models")?.forEach { el ->
                val m = el.obj() ?: return@forEach
                val id = m.s("name")?.removePrefix("models/") ?: return@forEach
                val methods = m.a("supportedGenerationMethods")?.mapNotNull { it.prim()?.content }.orEmpty()
                if ("generateContent" !in methods || ModelCatalog.isNonChat(id)) return@forEach
                out += ModelInfo(
                    id = id,
                    displayName = m.s("displayName") ?: id,
                    vision = ModelCatalog.supportsVision(ProviderId.GOOGLE, id),
                    thinking = m.b("thinking") ?: (ModelCatalog.thinkingLevels(ProviderId.GOOGLE, id).size > 1),
                )
            }
            token = page.s("nextPageToken")
            if (token.isNullOrEmpty()) return sortNewestFirst(out)
        }
        return sortNewestFirst(out)
    }

    private fun sortNewestFirst(list: List<ModelInfo>): List<ModelInfo> {
        val ver = Regex("""gemini-(\d+(?:\.\d+)?)""")
        fun version(id: String) = ver.find(id)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        fun tier(id: String) = when {
            id.contains("pro") -> 0
            id.contains("flash-lite") -> 2
            id.contains("flash") -> 1
            else -> 3
        }
        fun preview(id: String) = if (id.contains("preview") || id.contains("exp")) 1 else 0
        return list.distinctBy { it.id }.sortedWith(
            compareByDescending<ModelInfo> { version(it.id) }.thenBy { tier(it.id) }.thenBy { preview(it.id) }.thenBy { it.id.length }
        )
    }
}
