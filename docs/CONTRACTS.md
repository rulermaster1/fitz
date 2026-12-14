# Fitz — engineering contracts

Read `docs/DESIGN.md` (normative product spec; §11 amendments override) first. This file fixes **module ownership** and the **cross-module APIs** so five builders can work in parallel. Code against these signatures exactly; if you must add to another module's API, don't — implement what you need inside your own module or note it in your final report.

Stack: Kotlin 2.5, AGP 9.5 (built-in Kotlin), Compose BOM 2026.09, minSdk 30, compileSdk 36, OkHttp 5, kotlinx.serialization, WorkManager, jsoup. No Room/Hilt/KSP. Package root `io.github.rulermaster1.fitz`.

## Already written (shared; do not rewrite — small additive edits only if essential, and say so in your report)
- `data/Models.kt`, `data/Settings.kt`, `data/Stores.kt` (JSON-file stores with StateFlows), `data/SecretStore.kt` (Keystore-encrypted keys: `SecretStore.providerKey(p)`, `searchKey(e)`).
- `llm/LlmTypes.kt` (ProviderId, Wire, ThinkingLevel, Block, LlmMessage, ToolSpec, LlmRequest/Response, LlmClient, ModelInfo, LlmException).
- `agent/AgentContracts.kt` (AgentPhase, UiMode, RunSource, RiskLevel, PromptKind, TrayKind, UserPrompt, TouchMark, AgentUiState, ScreenHost, ToolOutput, Tool, ToolContext).
- `core/Graph.kt` (service locator), `FitzApp.kt`.
- `ui/theme/Theme.kt` (colour tokens `Fitz.colors`, `Spectrum`, `FitzType`, `FitzShapes`, `FitzFonts`, `FitzTheme`), `ui/motion/Motion.kt` (spring tokens jelly/bounce/snap/drift, transitions, `Modifier.squish`, `LocalReduceMotion`), `ui/components/Components.kt` (GlassSurface, HubCard, FitzButton, FitzIconButton, FitzChip, GummySwitch, BeadSlider, FitzTextField, SectionHeader, FitzMark, ArchLoader, EmptyArch, BubbleMenu, BeadRow, FitzIcons).
- Fonts: `res/font/{fraunces,figtree,martian_mono}.ttf`, also in `assets/fonts/` for WebViews. Icons: `drawable/ic_stat_fitz`, launcher icon.
- `AndroidManifest.xml` (components listed below already declared), `res/xml/*`.

## Ownership

| Builder | Owns (create/edit only these) |
|---|---|
| **W1 Providers & tools** | `llm/**` (except LlmTypes.kt), `sandbox/**`, `assets/sandbox/**` |
| **W2 Agent & device** | `agent/**` (except AgentContracts.kt), `device/**` |
| **W3 Film Kit & applets** | `applet/**`, `assets/film/**` |
| **W4 Overlay** | `overlay/**`, `voice/**` |
| **W5 Hub, history & background** | `ui/HubActivity.kt`, `ui/PermissionActivity.kt`, `ui/hub/**`, `ui/history/**`, `background/**`, `assist/**`, `res/values/strings.xml` (append only) |

## Manifest components (already declared — implement these exact classes)
- `io.github.rulermaster1.fitz.ui.HubActivity` (launcher, ASSIST intent) — W5
- `io.github.rulermaster1.fitz.ui.PermissionActivity` — W5
- `io.github.rulermaster1.fitz.device.FitzAccessibilityService` — W2
- `io.github.rulermaster1.fitz.assist.FitzVoiceInteractionService`, `FitzSessionService` (VoiceInteractionSessionService), `FitzRecognitionService` (stub RecognitionService) — W5
- `io.github.rulermaster1.fitz.background.SummonTileService` (TileService), `NotificationActionReceiver`, `BootReceiver` — W5
- `io.github.rulermaster1.fitz.background.AgentNotifier` (object, `fun init(app: Application)`), `RoutineScheduler` (object, `fun observe(app: Application)`) — referenced from `FitzApp` — W5

## Cross-module APIs

### W1 — `io.github.rulermaster1.fitz.llm.LlmRouter`
```kotlin
class LlmRouter(http: OkHttpClient, settings: SettingsStore, secrets: SecretStore) {
    data class Target(val provider: ProviderId, val model: String, val thinking: ThinkingLevel)
    fun hasKey(p: ProviderId): Boolean                       // CUSTOM never needs one
    fun client(p: ProviderId): LlmClient                       // throws LlmException("No API key for …") if missing
    fun mainTarget(conv: ConversationMeta? = null): Target     // conversation override > settings
    fun backgroundTarget(): Target                             // settings.backgroundProvider/Model, else main
    suspend fun models(p: ProviderId, refresh: Boolean = false): List<ModelInfo> // also caches into ProviderConfig.cachedModels
    suspend fun test(p: ProviderId, key: String, baseUrl: String? = null): Result<Long> // latency ms; minimal call
    fun detectProvider(key: String): ProviderId?               // sk-ant- → ANTHROPIC, sk-or- → OPENROUTER, AIza → GOOGLE, xai- → XAI, gsk_ → GROQ, sk-proj-/sk- → OPENAI …
    fun thinkingLevels(p: ProviderId, model: String): List<ThinkingLevel>
    fun supportsVision(p: ProviderId, model: String): Boolean
    /** One-shot, no tools. background=true uses backgroundTarget(). */
    suspend fun quick(prompt: String, system: String = "", background: Boolean = true, maxTokens: Int = 2000, json: Boolean = false): String
}
```
Clients: `AnthropicClient`, `OpenAiChatClient` (all OPENAI_CHAT providers), `GeminiClient`, SSE streaming, retry 429/5xx/overloaded ×2 with backoff. Thinking mapping per DESIGN/notes in W1 brief.

### W1 — `io.github.rulermaster1.fitz.sandbox.WebTools`
```kotlin
class WebTools(http: OkHttpClient, settings: SettingsStore, secrets: SecretStore) {
    data class SearchResult(val title: String, val url: String, val snippet: String)
    data class Page(val url: String, val title: String, val markdown: String, val status: Int)
    data class HttpResult(val status: Int, val headers: Map<String, String>, val body: String)
    data class NewsItem(val title: String, val url: String, val source: String, val publishedAt: Long?)
    data class Quote(val symbol: String, val name: String, val price: Double, val change: Double, val changePct: Double, val currency: String, val marketState: String, val dayHigh: Double?, val dayLow: Double?, val volume: Long?, val marketCap: Double?)
    data class Candle(val t: Long, val o: Double, val h: Double, val l: Double, val c: Double, val v: Long)
    data class History(val symbol: String, val currency: String, val range: String, val interval: String, val candles: List<Candle>)
    data class SymbolMatch(val symbol: String, val name: String, val exchange: String, val type: String)
    suspend fun search(query: String, count: Int = 8): List<SearchResult>
    suspend fun fetchPage(url: String, maxChars: Int = 20_000): Page
    suspend fun http(method: String, url: String, headers: Map<String, String> = emptyMap(), body: String? = null, maxChars: Int = 50_000): HttpResult
    suspend fun news(query: String, days: Int = 7, limit: Int = 10): List<NewsItem>
    suspend fun quotes(symbols: List<String>): List<Quote>
    suspend fun history(symbol: String, range: String = "1mo", interval: String = "1d"): History
    suspend fun symbolSearch(q: String): List<SymbolMatch>
}
```
All suspend functions run on Dispatchers.IO and throw `IOException` with a readable message on failure. Responses cached in memory with short TTL (quotes 30 s, history 5 min, news 10 min).

### W1 — `io.github.rulermaster1.fitz.sandbox.Sandbox`
```kotlin
class Sandbox(context: Context) {
    data class ExecResult(val ok: Boolean, val stdout: String, val stderr: String, val result: String?, val images: List<String> /* base64 PNG */, val durationMs: Long)
    val pythonReady: StateFlow<PyStatus>   // enum PyStatus { NOT_DOWNLOADED, DOWNLOADING, READY, ERROR }
    suspend fun runJs(code: String, workDir: File, timeoutMs: Long = 30_000): ExecResult
    suspend fun runPython(code: String, workDir: File, timeoutMs: Long = 30_000): ExecResult // downloads Pyodide on first use (CDN), cached
    fun release()                          // destroy the headless WebView (also auto after 60 s idle)
}
```

### W2 — `io.github.rulermaster1.fitz.agent.AgentEngine`
```kotlin
class AgentEngine(app: Context) {
    val state: StateFlow<AgentUiState>
    fun send(text: String, conversationId: String? = null, attachScreen: Boolean = true, imagePaths: List<String> = emptyList(),
             source: RunSource = RunSource.OVERLAY, originPackage: String? = null): String // returns conversationId; queues if busy
    fun runRoutine(routineId: String, source: RunSource = RunSource.ROUTINE, inputs: Map<String, String> = emptyMap()): String
    suspend fun runRoutineInBackground(routineId: String, source: RunSource = RunSource.SCHEDULE): Boolean // BACKGROUND worker path; returns success
    fun answer(promptId: String, response: String?)   // CONFIRM: "yes"/"no"/"edit:<text>"/"always"; INPUT text; HANDOFF "done"/null
    fun nudge(text: String)
    fun pause(reason: String? = null)
    fun resume()
    fun stop()
    fun resumeParked(conversationId: String)
    fun dismissTray()                                  // tray closed → IDLE (result stays in history)
    fun newChat()                                       // clear finished state; next send starts a new conversation
    fun acceptProposal(conversationId: String, messageId: String, proposalId: String)
    fun dismissProposal(conversationId: String, messageId: String, proposalId: String)
    fun undoLearned(memoryId: String)
    suspend fun draftActionFrom(conversationId: String): Routine   // AI-distilled, NOT saved (UI opens editor)
    suspend fun improveInstructions(instructions: String): String  // "Improve with AI"
    suspend fun titleFor(conversationId: String)                    // background title generation
}
```

### W2 — `io.github.rulermaster1.fitz.device.FitzAccessibilityService`
```kotlin
class FitzAccessibilityService : AccessibilityService() {
    companion object { @Volatile var instance: FitzAccessibilityService? }
    val foregroundPackage: StateFlow<String?>
    fun appLabel(pkg: String): String
    /** Full-display screenshot as software ARGB_8888 bitmap (null on failure / rate limit). */
    suspend fun captureScreen(): Bitmap?
    val isScreenInteractive: Boolean  // screen on and unlocked
}
```
On connect it creates `OverlayController(this)` and sets `Graph.overlay`; registers the accessibility-button callback → `Graph.summon(source = RunSource.A11Y_BUTTON)`. On unbind/destroy: `overlay.destroy()`, `Graph.overlay = null`.

### W3 — applets (`io.github.rulermaster1.fitz.applet`)
```kotlin
object AppletKit {
    const val AUTHORING_GUIDE: String            // DESIGN §7.7 verbatim
    data class Manifest(val name: String?, val emoji: String?, val height: Int?, val refreshMinutes: Int?, val hosts: List<String>)
    fun parseManifest(html: String): Manifest
    fun create(html: String, conversationId: String?, name: String? = null, description: String = "", theme: String? = null, params: String = "{}"): Applet // saves draft
    /** Patch = list of exact find→replace edits; or full replacement when html != null. Keeps previous version (max 5). */
    fun update(appletId: String, edits: List<Pair<String, String>> = emptyList(), html: String? = null, note: String = ""): Applet
    fun keep(appletId: String)                    // draft=false
    fun pushInput(appletId: String, json: String) // Fitz.input + fires on("data")
    fun restoreVersion(appletId: String, index: Int)
    val themes: List<String>                      // ["film","ledger","paper","arcade"]
}
@Composable fun AppletCard(appletId: String, modifier: Modifier = Modifier, onOpen: () -> Unit)   // inline; live only when visible
@Composable fun AppletFull(appletId: String, onClose: () -> Unit, onEditWithAi: () -> Unit, modifier: Modifier = Modifier)
@Composable fun AppletThumbnail(appletId: String, modifier: Modifier = Modifier)                   // static image / placeholder for grids
```
Bridge actions that need the agent go through `Graph.engine` (`send(..., source = RunSource.APPLET)`, `runRoutine`), always after an in-WebView kit-drawn confirmation.

### W4 — `io.github.rulermaster1.fitz.overlay.OverlayController`
```kotlin
class OverlayController(service: AccessibilityService) : ScreenHost {
    fun dismiss()          // remove chat windows (runs continue in phone/background mode)
    fun destroy()
    fun openConversation(conversationId: String)
}
```
Shared composables W4 provides for W5: none required. W4 embeds W5's `HistoryScreen` and W3's `AppletCard`/`AppletFull`.

### W5 — history & hub
```kotlin
// io.github.rulermaster1.fitz.ui.history
@Composable fun HistoryScreen(
    currentConversationId: String?, originPackage: String?, onOpen: (String) -> Unit, onNewChat: () -> Unit,
    onClose: () -> Unit, modifier: Modifier = Modifier, inOverlay: Boolean = true)
// io.github.rulermaster1.fitz.ui.hub
@Composable fun ActionEditor(routineId: String?, draft: Routine? = null, onClose: () -> Unit) // usable in overlay bubble too
object HubLinks { fun open(context: Context, tab: String? = null, routineId: String? = null, appletId: String? = null) }
// tabs: "actions" | "applets" | "mind" | "models" | "system"
// io.github.rulermaster1.fitz.ui
object PermissionActivity { fun request(context: Context, permissions: Array<String>, onResult: (Boolean) -> Unit) } // companion
```

## Build & compile
- Build: `./gradlew :app:compileDebugKotlin --offline -q 2>&1 | grep '^e:'`. Other builders work concurrently, so errors in files you don't own (or unresolved references to APIs above that are not written yet) are expected — fix only errors in your files. Don't create stubs for other modules' classes.
- Gradle runs serialize on a lock; if a build waits, that's another builder.
- No new Gradle dependencies without noting it in your report (allowed already: compose, material3, material-icons-extended, activity-compose, core-ktx, coroutines, serialization-json, okhttp, datastore, lifecycle(+service, runtime-compose), savedstate, work-runtime-ktx, jsoup).
