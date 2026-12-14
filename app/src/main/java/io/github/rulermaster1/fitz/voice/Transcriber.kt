package io.github.rulermaster1.fitz.voice

import android.util.Base64
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.SecretStore
import io.github.rulermaster1.fitz.data.Settings
import io.github.rulermaster1.fitz.data.SttEngine
import io.github.rulermaster1.fitz.llm.LlmJson
import io.github.rulermaster1.fitz.llm.ProviderId
import io.github.rulermaster1.fitz.llm.a
import io.github.rulermaster1.fitz.llm.errorMessageFrom
import io.github.rulermaster1.fitz.llm.execute
import io.github.rulermaster1.fitz.llm.o
import io.github.rulermaster1.fitz.llm.obj
import io.github.rulermaster1.fitz.llm.s
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Cloud speech-to-text (OpenAI transcribe / Groq Whisper / Gemini audio) with a vocabulary prompt. */
object Transcriber {
    data class Choice(val engine: SttEngine, val provider: ProviderId?, val model: String?) {
        val cloud: Boolean get() = engine != SttEngine.ANDROID
        val label: String get() = when (engine) {
            SttEngine.OPENAI -> "OpenAI · ${model ?: ""}"
            SttEngine.GROQ -> "Groq · ${model ?: ""}"
            SttEngine.GEMINI -> "Gemini · ${model ?: ""}"
            else -> "Phone recogniser"
        }
    }

    fun providerOf(e: SttEngine): ProviderId? = when (e) {
        SttEngine.OPENAI -> ProviderId.OPENAI
        SttEngine.GROQ -> ProviderId.GROQ
        SttEngine.GEMINI -> ProviderId.GOOGLE
        else -> null
    }

    fun defaultModel(e: SttEngine): String? = when (e) {
        SttEngine.OPENAI -> "gpt-4o-transcribe"
        SttEngine.GROQ -> "whisper-large-v3"
        SttEngine.GEMINI -> "gemini-2.5-flash"
        else -> null
    }

    fun hasKey(e: SttEngine): Boolean = providerOf(e)?.let { Graph.secrets.has(SecretStore.providerKey(it)) } ?: true

    /** Engine actually used for [s]: AUTO → OpenAI, Groq, Gemini (first with a key), else the phone recogniser. */
    fun choose(s: Settings): Choice {
        val e = when (s.sttEngine) {
            SttEngine.AUTO -> listOf(SttEngine.OPENAI, SttEngine.GROQ, SttEngine.GEMINI).firstOrNull { hasKey(it) } ?: SttEngine.ANDROID
            SttEngine.ANDROID -> SttEngine.ANDROID
            else -> if (hasKey(s.sttEngine)) s.sttEngine else SttEngine.ANDROID
        }
        val model = if (e == SttEngine.ANDROID) null else s.sttModel?.takeIf { it.isNotBlank() && s.sttEngine == e } ?: defaultModel(e)
        return Choice(e, providerOf(e), model)
    }

    private val client: OkHttpClient by lazy {
        Graph.http.newBuilder().callTimeout(20, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true).build()
    }

    private fun baseUrl(p: ProviderId): String =
        Graph.settings.value.configFor(p).baseUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: p.defaultBaseUrl

    /** Transcribes 16 kHz mono PCM. Throws on failure (the caller falls back to the phone recogniser). */
    suspend fun transcribe(choice: Choice, pcm: ByteArray, terms: List<VocabTerm>, locale: String): String {
        val p = choice.provider ?: error("Not a cloud engine")
        val key = Graph.secrets.get(SecretStore.providerKey(p)) ?: error("No ${p.display} key")
        val wav = Wav.fromPcm(pcm)
        val lang = locale.substringBefore('-').ifBlank { "en" }
        return when (choice.engine) {
            SttEngine.GEMINI -> gemini(key, choice.model ?: "gemini-2.5-flash", wav, SttPrompts.audioInstruction(terms, locale))
            else -> {
                val prompt = SttPrompts.transcriptionPrompt(terms)
                val model = choice.model ?: defaultModel(choice.engine)!!
                try {
                    openAiCompatible(p, key, model, wav, prompt, lang)
                } catch (e: SttHttpError) {
                    // Older OpenAI-compatible proxies lack the 4o transcribe models: retry once on whisper-1.
                    if (choice.engine == SttEngine.OPENAI && model != "whisper-1" && e.code in 400..404) openAiCompatible(p, key, "whisper-1", wav, prompt, lang)
                    else throw e
                }
            }
        }.trim().let { t -> if (t.isNotEmpty() && t == SttPrompts.transcriptionPrompt(terms)) "" else t } // prompt echo on silence
    }

    class SttHttpError(val code: Int, msg: String) : IOException(msg)

    private suspend fun openAiCompatible(p: ProviderId, key: String, model: String, wav: ByteArray, prompt: String, lang: String): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", "speech.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .addFormDataPart("model", model)
            .addFormDataPart("language", lang)
            .addFormDataPart("response_format", "json")
            .addFormDataPart("temperature", "0")
            .apply { if (prompt.isNotBlank()) addFormDataPart("prompt", prompt) }
            .build()
        val req = Request.Builder().url("${baseUrl(p)}/audio/transcriptions").header("Authorization", "Bearer $key").post(body).build()
        return client.execute(req) { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) throw SttHttpError(resp.code, "${p.display}: ${errorMessageFrom(text) ?: "HTTP ${resp.code}"}")
            LlmJson.parse(text).obj().s("text") ?: text
        }
    }

    private suspend fun gemini(key: String, model: String, wav: ByteArray, instruction: String): String {
        val payload = buildJsonObject {
            putJsonArray("contents") {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", instruction) })
                        add(buildJsonObject {
                            putJsonObject("inline_data") {
                                put("mime_type", "audio/wav")
                                put("data", JsonPrimitive(Base64.encodeToString(wav, Base64.NO_WRAP)))
                            }
                        })
                    })
                })
            }
            putJsonObject("generationConfig") {
                put("temperature", 0)
                if (model.startsWith("gemini-2.5")) putJsonObject("thinkingConfig") { put("thinkingBudget", 0) }
            }
        }
        val url = "${baseUrl(ProviderId.GOOGLE)}/models/$model:generateContent"
        val req = Request.Builder().url(url).header("x-goog-api-key", key).post(LlmJson.body(payload)).build()
        return client.execute(req) { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) throw SttHttpError(resp.code, "Gemini: ${errorMessageFrom(text) ?: "HTTP ${resp.code}"}")
            val parts = LlmJson.parse(text).obj().a("candidates")?.firstOrNull().obj().o("content").a("parts")
            parts?.mapNotNull { it.obj().s("text") }?.joinToString("").orEmpty()
        }
    }
}
