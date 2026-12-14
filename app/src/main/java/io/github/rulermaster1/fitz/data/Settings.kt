package io.github.rulermaster1.fitz.data

import io.github.rulermaster1.fitz.llm.ProviderId
import io.github.rulermaster1.fitz.llm.ThinkingLevel
import kotlinx.serialization.Serializable

/** Speech-to-text engine (System › Voice). AUTO = best cloud engine with a key, else the phone's recogniser. */
@Serializable
enum class SttEngine { AUTO, ANDROID, OPENAI, GROQ, GEMINI }

@Serializable
enum class SearchEngine { DUCKDUCKGO, BRAVE, TAVILY }

@Serializable
enum class AppPolicyLevel { INHERIT, FREE_REIN, ASK_RISKY, ASK_FIRST, HANDS_OFF }

@Serializable
data class AppPolicy(
    val label: String = "",
    val policy: AppPolicyLevel = AppPolicyLevel.INHERIT,
    /** Verbs pre-approved in this app ("send"), never payment-class. */
    val preApprovedVerbs: List<String> = emptyList(),
)

@Serializable
enum class LearnMode { OFF, SUGGEST, AUTO_FACTS }

@Serializable
enum class ThemeMode { SYSTEM, DARK, LIGHT }

@Serializable
enum class SummonEffect { FULL, SUBTLE, OFF }

@Serializable
enum class ScreenSide { LEFT, RIGHT, BOTTOM }

@Serializable
enum class BeadEdge { TOP, BOTTOM, LEFT, RIGHT }

@Serializable
data class CachedModel(
    val id: String,
    val label: String = id,
    val vision: Boolean = true,
    /** Thinking levels the model supports (bead slider: unsupported stops are hollow). */
    val thinkingLevels: List<ThinkingLevel> = ThinkingLevel.entries,
)

@Serializable
data class ProviderConfig(
    /** Base URL override (custom endpoints, proxies). Null = provider default. */
    val baseUrl: String? = null,
    /** Last model the user picked for this provider. */
    val model: String? = null,
    val favorites: List<String> = emptyList(),
    val thinking: ThinkingLevel? = null,
    /** Display label (useful for custom endpoints). */
    val label: String? = null,
    val lastValidatedAt: Long? = null,
    val lastLatencyMs: Long? = null,
    val cachedModels: List<CachedModel> = emptyList(),
)

/** Non-secret settings. API keys are NOT stored here: see [SecretStore]. */
@Serializable
data class Settings(
    val provider: ProviderId = ProviderId.ANTHROPIC,
    val providers: Map<ProviderId, ProviderConfig> = emptyMap(),
    val thinking: ThinkingLevel = ThinkingLevel.MEDIUM,
    /** Cheap model for scheduled runs, titles, Fitz.ask. Null = same as main. */
    val backgroundProvider: ProviderId? = null,
    val backgroundModel: String? = null,
    /** Send screenshots to vision-capable models in addition to the tree. */
    val vision: Boolean = true,
    val maxSteps: Int = 60,
    val leash: Leash = Leash.ASK_RISKY,
    /** Keyed by package name. */
    val appPolicies: Map<String, AppPolicy> = emptyMap(),
    val pauseOnTouch: Boolean = false,
    /** Show Android's floating accessibility button as a summon shortcut (off by default). */
    val accessibilityButton: Boolean = false,
    val showTouches: Boolean = true,
    val learning: LearnMode = LearnMode.SUGGEST,
    val trailsEnabled: Boolean = true,
    /** Context suggestions + AI Proposals. */
    val suggestions: Boolean = true,
    val attachScreenOnSummon: Boolean = true,
    val voiceReplies: Boolean = false,
    val listenOnSummon: Boolean = false,
    val ttsVoice: String? = null,
    // ---- Speech to text (voice/) ----
    val sttEngine: SttEngine = SttEngine.AUTO,
    /** Recognition locale (English variant, BCP-47). Native-language words come from the vocabulary, not the locale. */
    val sttLocale: String = "en-US",
    /** Cloud transcription model override (null = engine default). */
    val sttModel: String? = null,
    /** Opt-in: contact display names join the vocabulary (needs READ_CONTACTS). */
    val sttUseContacts: Boolean = false,
    /** Mine proper nouns from your own chat messages for the vocabulary. */
    val sttLearnFromChats: Boolean = true,
    /** Fast-model cleanup of every transcript (misheard names, casing, punctuation). */
    val sttCleanup: Boolean = true,
    /** Cleanup model; null = fastest cheap model of a configured provider. */
    val sttCleanupProvider: ProviderId? = null,
    val sttCleanupModel: String? = null,
    /** Phone recogniser only: prefer on-device recognition. */
    val sttPreferOffline: Boolean = false,
    /** Put the transcript in the composer instead of sending it (your edits teach the vocabulary). */
    val sttReviewBeforeSend: Boolean = false,
    /** Off by default (user feedback: too buzzy). Old installs are migrated off once; see [SettingsStore]. */
    val haptics: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Gold | Brass | Cream | Mono (DESIGN §13). Older names (Violet, Ocean, Ember) fall back to Gold. */
    val accent: String = "Gold",
    /** 0..1 strength of the Halo. */
    val glowIntensity: Float = 0.85f,
    val reduceMotion: Boolean = false,
    val summonEffect: SummonEffect = SummonEffect.FULL,
    val summonOriginSide: ScreenSide = ScreenSide.RIGHT,
    val summonOriginY: Float = 0.34f,
    val beadEdge: BeadEdge = BeadEdge.TOP,
    val beadOffset: Float = 0.5f,
    val appletTheme: String = "film",
    val pythonEnabled: Boolean = true,
    val searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    val routineMinBattery: Int = 15,
    val routineWifiOnly: Boolean = false,
    /** Minutes after midnight; null = no quiet hours. */
    val quietHoursStart: Int? = null,
    val quietHoursEnd: Int? = null,
    val historyRetentionDays: Int? = null,
    /** Standing instructions prepended to every run. */
    val customInstructions: String = "",
    val onboarded: Boolean = false,
    val userName: String = "",
    // ---- Updates (update/, Hub › System › Updates) ----
    /** Daily background check of GitHub releases, plus a cheap check on app start at most every 12 h. */
    val autoCheckUpdates: Boolean = true,
    /** Download a found update in the background — on unmetered (Wi-Fi) networks only. */
    val autoDownloadUpdates: Boolean = true,
    val includePrereleases: Boolean = false,
    /** Version the user chose to skip: no notification or auto-download for it (newer versions still offered). */
    val skippedVersion: String? = null,
    /** Schema/migration version. Missing in old files (0); [SettingsStore] migrates to [CURRENT_VERSION]. */
    val settingsVersion: Int = 0,
) {
    companion object { const val CURRENT_VERSION = 2 }

    fun configFor(p: ProviderId): ProviderConfig = providers[p] ?: ProviderConfig()
    val model: String get() = configFor(provider).model ?: provider.defaultModel
    fun policyFor(pkg: String?): AppPolicyLevel = pkg?.let { appPolicies[it]?.policy } ?: AppPolicyLevel.INHERIT
}
