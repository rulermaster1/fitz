package io.github.rulermaster1.fitz.llm

import io.github.rulermaster1.fitz.data.CachedModel
import io.github.rulermaster1.fitz.data.ConversationMeta
import io.github.rulermaster1.fitz.data.ProviderConfig
import io.github.rulermaster1.fitz.data.SecretStore
import io.github.rulermaster1.fitz.data.SettingsStore
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Picks provider/model/thinking for a run and hands out [LlmClient]s for them. Clients are cached per
 * (provider, base URL, key) so a key or base-URL change transparently yields a fresh client.
 */
class LlmRouter(
    private val http: OkHttpClient,
    private val settings: SettingsStore,
    private val secrets: SecretStore,
) {
    data class Target(val provider: ProviderId, val model: String, val thinking: ThinkingLevel)

    private val clients = ConcurrentHashMap<String, LlmClient>()
    private val modelCache = ConcurrentHashMap<ProviderId, List<ModelInfo>>()

    private fun key(p: ProviderId): String? = secrets.get(SecretStore.providerKey(p))?.takeIf { it.isNotBlank() }

    private fun baseUrl(p: ProviderId): String =
        settings.value.configFor(p).baseUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: p.defaultBaseUrl

    fun hasKey(p: ProviderId): Boolean = !p.needsKey || secrets.has(SecretStore.providerKey(p))

    fun client(p: ProviderId): LlmClient {
        val k = key(p)
        if (p.needsKey && k == null) throw LlmException("No API key for ${p.display}. Add one in Hub › Models.")
        val base = baseUrl(p)
        val cacheKey = "${p.name}|$base|${k?.hashCode() ?: 0}"
        return clients.getOrPut(cacheKey) {
            clients.keys.removeAll { it.startsWith("${p.name}|") } // drop clients for the old key/base
            build(p, k, base)
        }
    }

    private fun build(p: ProviderId, key: String?, base: String): LlmClient = when (p.wire) {
        Wire.ANTHROPIC -> AnthropicClient(http, key.orEmpty(), base)
        Wire.GEMINI -> GeminiClient(http, key.orEmpty(), base)
        Wire.OPENAI_CHAT -> OpenAiChatClient(http, p, key, base) { model -> supportsVision(p, model) }
    }

    // ---- Targets ----------------------------------------------------------------------------------------

    private fun modelFor(p: ProviderId): String =
        settings.value.configFor(p).model?.takeIf { it.isNotBlank() } ?: p.defaultModel

    fun mainTarget(conv: ConversationMeta? = null): Target {
        val s = settings.value
        val p = conv?.provider ?: s.provider
        val model = conv?.model?.takeIf { it.isNotBlank() } ?: modelFor(p)
        val thinking = conv?.thinking ?: s.configFor(p).thinking ?: s.thinking
        return Target(p, model, clampThinking(p, model, thinking))
    }

    fun backgroundTarget(): Target {
        val s = settings.value
        val bp = s.backgroundProvider
        if (bp == null || !hasKey(bp)) {
            val main = mainTarget()
            // Same provider: honour an explicit background model choice even without a background provider.
            val bm = s.backgroundModel?.takeIf { it.isNotBlank() && bp == null }
            return if (bm != null) Target(main.provider, bm, clampThinking(main.provider, bm, main.thinking)) else main
        }
        val model = s.backgroundModel?.takeIf { it.isNotBlank() } ?: modelFor(bp)
        val thinking = s.configFor(bp).thinking ?: s.thinking
        return Target(bp, model, clampThinking(bp, model, thinking))
    }

    private fun clampThinking(p: ProviderId, model: String, level: ThinkingLevel) =
        ModelCatalog.clamp(level, thinkingLevels(p, model))

    // ---- Models -----------------------------------------------------------------------------------------

    suspend fun models(p: ProviderId, refresh: Boolean = false): List<ModelInfo> {
        if (!refresh) {
            modelCache[p]?.let { return it }
            val cached = settings.value.configFor(p).cachedModels
            if (cached.isNotEmpty()) {
                return cached.map { ModelInfo(it.id, it.label, it.vision, it.thinkingLevels.size > 1 || it.thinkingLevels.firstOrNull() != ThinkingLevel.OFF) }
                    .also { modelCache[p] = it }
            }
        }
        val list = client(p).listModels()
        modelCache[p] = list
        val cachedModels = list.map { CachedModel(it.id, it.displayName, it.vision, levelsFromInfo(p, it)) }
        settings.update { s ->
            val cfg = s.configFor(p)
            s.copy(providers = s.providers + (p to cfg.copy(cachedModels = cachedModels)))
        }
        return list
    }

    private fun levelsFromInfo(p: ProviderId, info: ModelInfo): List<ThinkingLevel> {
        val heuristic = ModelCatalog.thinkingLevels(p, info.id)
        return when {
            p == ProviderId.OPENROUTER -> if (info.thinking) listOf(ThinkingLevel.OFF, ThinkingLevel.LOW, ThinkingLevel.MEDIUM, ThinkingLevel.HIGH) else listOf(ThinkingLevel.OFF)
            else -> heuristic
        }
    }

    private fun cachedEntry(p: ProviderId, model: String): CachedModel? =
        settings.value.configFor(p).cachedModels.firstOrNull { it.id == model }

    fun thinkingLevels(p: ProviderId, model: String): List<ThinkingLevel> =
        cachedEntry(p, model)?.thinkingLevels?.takeIf { it.isNotEmpty() } ?: ModelCatalog.thinkingLevels(p, model)

    fun supportsVision(p: ProviderId, model: String): Boolean =
        cachedEntry(p, model)?.vision ?: ModelCatalog.supportsVision(p, model)

    // ---- Keys ---------------------------------------------------------------------------------------------

    fun detectProvider(key: String): ProviderId? {
        val k = key.trim()
        return when {
            k.startsWith("sk-ant-") -> ProviderId.ANTHROPIC
            k.startsWith("sk-or-") -> ProviderId.OPENROUTER
            k.startsWith("AIza") -> ProviderId.GOOGLE
            k.startsWith("xai-") -> ProviderId.XAI
            k.startsWith("gsk_") -> ProviderId.GROQ
            k.startsWith("tgp_") -> ProviderId.TOGETHER
            k.startsWith("sk-proj-") || k.startsWith("sk-svcacct-") || k.startsWith("sk-admin-") -> ProviderId.OPENAI
            // DeepSeek keys are "sk-" + 32 hex chars; OpenAI legacy keys are "sk-" + 48 alphanumerics.
            Regex("^sk-[0-9a-f]{32}$").matches(k) -> ProviderId.DEEPSEEK
            k.startsWith("sk-") -> ProviderId.OPENAI
            // Together legacy keys: 64 hex chars. Mistral keys: 32 alphanumerics.
            Regex("^[0-9a-f]{64}$").matches(k) -> ProviderId.TOGETHER
            Regex("^[A-Za-z0-9]{32}$").matches(k) -> ProviderId.MISTRAL
            else -> null
        }
    }

    /** Validates [key] (and optional [baseUrl]) with the cheapest authenticated call: the model list. */
    suspend fun test(p: ProviderId, key: String, baseUrl: String? = null): Result<Long> {
        val base = baseUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: baseUrl(p)
        val c = build(p, key.trim().takeIf { it.isNotEmpty() }, base)
        val start = System.nanoTime()
        return try {
            val models = c.listModels()
            val ms = (System.nanoTime() - start) / 1_000_000
            if (models.isNotEmpty()) modelCache[p] = models
            settings.update { s ->
                val cfg: ProviderConfig = s.configFor(p)
                s.copy(providers = s.providers + (p to cfg.copy(lastValidatedAt = System.currentTimeMillis(), lastLatencyMs = ms)))
            }
            Result.success(ms)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ---- One-shot -----------------------------------------------------------------------------------------

    suspend fun quick(prompt: String, system: String = "", background: Boolean = true, maxTokens: Int = 2000, json: Boolean = false): String {
        val target = if (background) backgroundTarget() else mainTarget()
        val sys = if (json) {
            (system.trim() + "\n\nRespond with a single valid JSON value only: no prose, no Markdown code fences.").trim()
        } else system
        suspend fun run(t: Target): String {
            val lowest = thinkingLevels(t.provider, t.model).minOrNull() ?: ThinkingLevel.OFF
            val req = LlmRequest(t.model, sys, listOf(LlmMessage.user(prompt)), thinking = lowest, maxTokens = maxTokens)
            val text = client(t.provider).complete(req).text.trim()
            return if (json) extractJson(text) else text
        }
        return try {
            run(target)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A broken background model shouldn't break titles etc.: retry once on the main model.
            val main = mainTarget()
            if (background && (main.provider != target.provider || main.model != target.model)) run(main) else throw e
        }
    }

    private fun extractJson(text: String): String {
        val unfenced = text.replace(Regex("^```[a-zA-Z]*\\s*|\\s*```$"), "").trim()
        if (LlmJson.parse(unfenced) != null) return unfenced
        val start = unfenced.indexOfFirst { it == '{' || it == '[' }
        val end = unfenced.indexOfLast { it == '}' || it == ']' }
        if (start >= 0 && end > start) {
            val candidate = unfenced.substring(start, end + 1)
            if (LlmJson.parse(candidate) != null) return candidate
        }
        return unfenced
    }
}
