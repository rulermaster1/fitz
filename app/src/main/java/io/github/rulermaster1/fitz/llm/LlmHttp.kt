package io.github.rulermaster1.fitz.llm

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** Shared plumbing for the provider clients and the web tools: JSON, cancellable calls, SSE, retries, errors. */
internal object LlmJson {
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        isLenient = true
    }
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    fun body(obj: JsonElement): RequestBody = json.encodeToString(JsonElement.serializer(), obj).toRequestBody(JSON_MEDIA)
    fun parse(text: String): JsonElement? = runCatching { json.parseToJsonElement(text) }.getOrNull()
}

// ---- JSON accessors (null-tolerant) ------------------------------------------------------------

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.arr(): JsonArray? = this as? JsonArray
internal fun JsonElement?.prim(): JsonPrimitive? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }
internal fun JsonObject?.o(key: String): JsonObject? = this?.get(key) as? JsonObject
internal fun JsonObject?.a(key: String): JsonArray? = this?.get(key) as? JsonArray
internal fun JsonObject?.s(key: String): String? = this?.get(key).prim()?.content
internal fun JsonObject?.i(key: String): Int? = this?.get(key).prim()?.intOrNull
internal fun JsonObject?.l(key: String): Long? = this?.get(key).prim()?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
internal fun JsonObject?.d(key: String): Double? = this?.get(key).prim()?.doubleOrNull
internal fun JsonObject?.b(key: String): Boolean? = this?.get(key).prim()?.booleanOrNull

// ---- Errors & retries ------------------------------------------------------------------------------

/** Thrown internally for retryable failures; [retry] unwraps it into [ex] when retries are exhausted. */
internal class RetryableError(val ex: LlmException, val retryAfterMs: Long? = null) : Exception(ex.message)

/** Best-effort extraction of a human-readable message from a provider error body. */
internal fun errorMessageFrom(body: String): String? {
    val el = LlmJson.parse(body) ?: return body.trim().take(300).ifBlank { null }
    val root = (el as? JsonArray)?.firstOrNull() ?: el
    val o = root.obj() ?: return null
    o.o("error")?.let { e ->
        val msg = e.s("message") ?: e.s("msg")
        val meta = e.o("metadata")?.s("raw")?.take(300)
        if (msg != null) return if (meta != null && !msg.contains(meta)) "$msg ($meta)" else msg
    }
    o.s("error")?.let { return it }
    o.s("message")?.let { return it }
    o.s("detail")?.let { return it }
    o.a("detail")?.firstOrNull()?.obj()?.s("msg")?.let { return it }
    return null
}

private fun retryAfterMs(resp: Response): Long? {
    resp.header("retry-after-ms")?.toLongOrNull()?.let { return it }
    val ra = resp.header("retry-after") ?: return null
    return ra.toDoubleOrNull()?.let { (it * 1000).toLong() }
}

internal fun isRetryableStatus(code: Int) = code == 408 || code == 409 || code == 429 || code >= 500

/** Builds the exception for a non-2xx response (consumes the body). */
internal fun httpFailure(label: String, resp: Response): Exception {
    val body = runCatching { resp.body.string() }.getOrDefault("")
    val msg = errorMessageFrom(body) ?: resp.message.ifBlank { "HTTP ${resp.code}" }
    val friendly = when (resp.code) {
        401 -> "$label rejected the API key: $msg"
        403 -> "$label denied access: $msg"
        404 -> "$label: not found ($msg)"
        429 -> "$label rate limit: $msg"
        529 -> "$label is overloaded: $msg"
        else -> "$label: $msg"
    }
    val ex = LlmException("$friendly (HTTP ${resp.code})", resp.code, isRetryableStatus(resp.code))
    return if (ex.retryable) RetryableError(ex, retryAfterMs(resp)) else ex
}

/**
 * Runs [block] with up to [maxRetries] retries for retryable HTTP failures and network errors.
 * [canRetry] lets streaming callers refuse a retry once output has already been delivered.
 */
internal suspend fun <T> withRetries(
    label: String,
    maxRetries: Int = 2,
    canRetry: () -> Boolean = { true },
    block: suspend () -> T,
): T {
    var attempt = 0
    while (true) {
        try {
            return block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: RetryableError) {
            if (attempt >= maxRetries || !canRetry()) throw e.ex
            delay((e.retryAfterMs ?: backoff(attempt)).coerceIn(250, 30_000))
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            if (attempt >= maxRetries || !canRetry()) {
                throw LlmException("$label: network error (${e.message ?: e.javaClass.simpleName})", 0, true)
            }
            delay(backoff(attempt))
        }
        attempt++
    }
}

private fun backoff(attempt: Int): Long = (1000L shl (attempt * 2)) + (0..400).random() // 1 s, 4 s, …

// ---- Cancellable calls ---------------------------------------------------------------------------

/**
 * Executes [request] on the IO dispatcher and hands the open [Response] to [handle] (which may block reading
 * the body). Coroutine cancellation cancels the OkHttp call, which unblocks any read in progress.
 */
internal suspend fun <T> OkHttpClient.execute(request: Request, handle: (Response) -> T): T = withContext(Dispatchers.IO) {
    val call = newCall(request)
    coroutineScope {
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            call.execute().use { handle(it) }
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            throw e
        } finally {
            watcher.cancel()
        }
    }
}

/**
 * Parses a Server-Sent-Events stream. [onEvent] gets (event name or null, data); return false to stop early.
 */
internal fun readSse(source: BufferedSource, onEvent: (String?, String) -> Boolean) {
    var event: String? = null
    val data = StringBuilder()
    fun dispatch(): Boolean {
        val keepGoing = if (data.isNotEmpty() || event != null) onEvent(event, data.toString()) else true
        event = null
        data.setLength(0)
        return keepGoing
    }
    while (true) {
        val line = source.readUtf8Line() ?: break
        if (line.isEmpty()) {
            if (!dispatch()) return
            continue
        }
        if (line.startsWith(":")) continue
        val colon = line.indexOf(':')
        val field = if (colon < 0) line else line.substring(0, colon)
        var value = if (colon < 0) "" else line.substring(colon + 1)
        if (value.startsWith(" ")) value = value.substring(1)
        when (field) {
            "event" -> event = value
            "data" -> {
                if (data.isNotEmpty()) data.append('\n')
                data.append(value)
            }
        }
    }
    dispatch()
}

internal fun newToolId(prefix: String = "call_"): String {
    val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    return prefix + (1..22).map { chars.random() }.joinToString("")
}

/** Merges consecutive messages with the same role (most providers require strict alternation). */
internal fun mergeConsecutive(messages: List<LlmMessage>): List<LlmMessage> {
    val out = ArrayList<LlmMessage>(messages.size)
    for (m in messages) {
        if (m.blocks.isEmpty()) continue
        val last = out.lastOrNull()
        if (last != null && last.role == m.role) out[out.size - 1] = LlmMessage(m.role, last.blocks + m.blocks)
        else out += m
    }
    return out
}
