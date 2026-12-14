package io.github.rulermaster1.fitz.applet

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.rulermaster1.fitz.R
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.data.Applet
import io.github.rulermaster1.fitz.ui.HubActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * One live applet WebView (DESIGN §7). Loads a host document from the private `https://appassets.fitz/` origin,
 * serves `film/` and `fonts/` files from assets through [WebViewClient.shouldInterceptRequest], enforces a CSP with no
 * external resources, blocks all navigation and native popups, and exposes the `Fitz` bridge (§7.6) as promise
 * calls over `FitzNative`. Works with an Activity-less (accessibility-overlay) context: every dialog is kit-drawn.
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class AppletHost(context: Context, val appletId: String, val mode: Mode) {
    enum class Mode(val js: String) { CARD("card"), FULL("full") }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _ready = MutableStateFlow(false)
    /** True after the first render (fonts loaded, bindings applied). */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    var onExpand: (() -> Unit)? = null

    /** Applet Studio: render this HTML instead of the stored one (version scrubbing). Set before [load]. */
    var htmlOverride: String? = null

    private var destroyed = false
    private var document: String = ""
    private var loadedTheme: String? = null
    private var loadedDark: Boolean? = null
    private var lastThumbAt = 0L
    private var lastRoutineRunAt = 0L

    // Real touches (CSS px) used to validate kit-drawn confirmations: a script cannot fake a native touch.
    @Volatile private var lastUpX = -1f
    @Volatile private var lastUpY = -1f
    @Volatile private var lastUpAt = 0L
    private val density = appContext.resources.displayMetrics.density

    private class Pending(val result: CompletableDeferred<Boolean>) { @Volatile var rect: FloatArray? = null }
    private val confirms = ConcurrentHashMap<String, Pending>()
    private val confirmLock = Mutex()

    val webView: WebView = WebView(context).apply {
        // System long-press / selection haptics off; Fitz.ui.haptic goes through HapticGate below.
        isHapticFeedbackEnabled = false
        setBackgroundColor(Color.TRANSPARENT)
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isFocusable = true
        isFocusableInTouchMode = true
        with(settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            setGeolocationEnabled(false)
            cacheMode = WebSettings.LOAD_NO_CACHE
            textZoom = 100
            loadsImagesAutomatically = true
            safeBrowsingEnabled = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        webViewClient = Client()
        webChromeClient = Chrome()
        addJavascriptInterface(Bridge(), "FitzNative")
        setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                lastUpX = e.x / density; lastUpY = e.y / density; lastUpAt = SystemClock.uptimeMillis()
            }
            false
        }
    }

    init {
        AppletKit.register(this)
    }

    private val applet: Applet? get() = Graph.applets.get(appletId)

    // ------------------------------------------------------------------------------------------------
    // Loading and host → page calls
    // ------------------------------------------------------------------------------------------------

    /** Loads (or reloads) the applet document with [theme] and scheme. */
    fun load(theme: String, dark: Boolean, reduceMotion: Boolean, visible: Boolean = true) {
        val a = applet?.let { a -> htmlOverride?.let { a.copy(html = it) } ?: a } ?: return
        document = buildDocument(a, theme, dark, mode, reduceMotion, visible)
        loadedTheme = theme; loadedDark = dark
        _ready.value = false
        webView.loadUrl("$ORIGIN/applet/${a.id}/index.html?t=${SystemClock.uptimeMillis()}")
    }

    /** Live re-theme without reloading. */
    fun applyTheme(theme: String, dark: Boolean) {
        if (theme == loadedTheme && dark == loadedDark) return
        loadedTheme = theme; loadedDark = dark
        js("__filmHost.theme(${q(theme)}, ${q(if (dark) "dark" else "light")})")
        scope.launch { delay(700); captureThumbnail(force = true) }
    }

    fun setReduceMotion(v: Boolean) = js("__filmHost.reduce($v)")

    fun setVisible(v: Boolean) {
        if (destroyed) return
        if (v) webView.onResume() else webView.onPause()
        js("__filmHost.visible($v)")
    }

    fun setBottomInset(dp: Int) = js("__filmHost.insets($dp)")

    fun pushInput(json: String) = js("__filmHost.input(${q(json)})")

    /** Header Refresh / pull: runs the linked Action (if any) and the applet's onRefresh handlers. */
    fun refreshFromHost() {
        runLinkedRoutine()
        js("__filmHost.refresh()")
    }

    fun toast(text: String) = js("__filmHost.toast(${q(text)})")

    fun destroy() {
        if (destroyed) return
        destroyed = true
        AppletKit.unregister(this)
        confirms.values.forEach { it.result.complete(false) }
        scope.cancel()
        runCatching {
            webView.stopLoading()
            webView.removeJavascriptInterface("FitzNative")
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            webView.destroy()
        }
    }

    private fun js(code: String) {
        if (destroyed) return
        val run = { if (!destroyed) webView.evaluateJavascript("try{if(window.__filmHost){$code}}catch(e){}", null) }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) run() else webView.post(run)
    }

    private fun runLinkedRoutine(): Boolean {
        val rid = applet?.refreshRoutineId ?: return false
        if (Graph.routines.get(rid) == null) return false
        val t = SystemClock.uptimeMillis()
        if (t - lastRoutineRunAt < 30_000) return true
        lastRoutineRunAt = t
        runCatching { Graph.engine.runRoutine(rid, RunSource.APPLET) }
            .onFailure { AppletKit.log(appletId, "WARN", "refresh routine failed: ${it.message}") }
        return true
    }

    // ------------------------------------------------------------------------------------------------
    // Thumbnail
    // ------------------------------------------------------------------------------------------------

    fun captureThumbnail(force: Boolean = false) {
        if (destroyed) return
        val t = SystemClock.uptimeMillis()
        if (!force && t - lastThumbAt < 20_000) return
        val w = webView.width; val h = webView.height
        if (w <= 0 || h <= 0 || !webView.isAttachedToWindow) return
        lastThumbAt = t
        val scale = (480f / w).coerceAtMost(1f)
        val bmp = runCatching {
            Bitmap.createBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also {
                val c = Canvas(it); c.scale(scale, scale); webView.draw(c)
            }
        }.getOrNull() ?: return
        Graph.scope.launch(Dispatchers.IO) {
            runCatching {
                val dir = File(Graph.app.filesDir, "applet_thumbs").apply { mkdirs() }
                val f = File(dir, "$appletId.png")
                val tmp = File(dir, "$appletId.png.tmp")
                tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                tmp.renameTo(f)
                bmp.recycle()
                Graph.applets.update(appletId) { if (it.thumbnailPath == f.absolutePath) it else it.copy(thumbnailPath = f.absolutePath) }
                AppletKit.thumbUpdated(appletId)
            }
        }
    }

    // ------------------------------------------------------------------------------------------------
    // WebView clients: asset origin, CSP, navigation and popup blocking
    // ------------------------------------------------------------------------------------------------

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val url = request.url
            if (url.scheme != "https" || url.host != HOST) return blocked()
            val path = url.path.orEmpty()
            return when {
                path.startsWith("/applet/") -> text(document, "text/html", csp = true)
                path.startsWith("/film/") -> asset("film/" + path.removePrefix("/film/"))
                path.startsWith("/fonts/") -> asset("fonts/" + path.removePrefix("/fonts/"))
                path == "/proxy" -> proxy(url.getQueryParameter("u"))
                else -> notFound()
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            AppletKit.recordError(appletId, "The applet's renderer stopped (${if (detail.didCrash()) "crash" else "memory"}).")
            destroyed = true
            AppletKit.unregister(this@AppletHost)
            runCatching { (view.parent as? android.view.ViewGroup)?.removeView(view); view.destroy() }
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
            val lvl = m.messageLevel()
            if (lvl == ConsoleMessage.MessageLevel.ERROR || lvl == ConsoleMessage.MessageLevel.WARNING) {
                AppletKit.log(appletId, lvl.name, "${m.message()} (${m.sourceId().substringAfterLast('/')}:${m.lineNumber()})")
            }
            return true
        }
        override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean { result.cancel(); return true }
        override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean { result.cancel(); return true }
        override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String?, result: JsPromptResult): Boolean { result.cancel(); return true }
        override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult): Boolean { result.confirm(); return true }
        override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean { cb.onReceiveValue(null); return true }
        override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) { callback.invoke(origin, false, false) }
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean = false
    }

    private fun headers(csp: Boolean, mime: String): MutableMap<String, String> = mutableMapOf<String, String>().apply {
        put("Cache-Control", if (mime.startsWith("text/html")) "no-store" else "max-age=3600")
        put("X-Content-Type-Options", "nosniff")
        put("Referrer-Policy", "no-referrer")
        if (csp) put("Content-Security-Policy", CSP)
    }

    private fun text(body: String, mime: String, csp: Boolean = false) =
        WebResourceResponse(mime, "utf-8", 200, "OK", headers(csp, mime), ByteArrayInputStream(body.toByteArray(Charsets.UTF_8)))

    private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", headers(false, "text/plain"), ByteArrayInputStream(ByteArray(0)))
    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not found", headers(false, "text/plain"), ByteArrayInputStream(ByteArray(0)))

    private fun asset(path: String): WebResourceResponse {
        if (path.contains("..") || path.contains('\\')) return notFound()
        val mime = when (path.substringAfterLast('.').lowercase()) {
            "css" -> "text/css"; "js" -> "text/javascript"; "ttf" -> "font/ttf"; "otf" -> "font/otf"; "woff2" -> "font/woff2"
            "svg" -> "image/svg+xml"; "png" -> "image/png"; "json" -> "application/json"; "html" -> "text/html"; else -> "application/octet-stream"
        }
        return runCatching {
            WebResourceResponse(mime, if (mime.startsWith("text") || mime.endsWith("json")) "utf-8" else null, 200, "OK", headers(false, mime), appContext.assets.open(path))
        }.getOrElse { notFound() }
    }

    /** f-img proxy: only images from hosts this applet is allowed to reach; 5 MB cap. Runs on the WebView IO thread. */
    private fun proxy(target: String?): WebResourceResponse {
        val u = target?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return notFound()
        val host = u.host?.lowercase() ?: return notFound()
        if (u.scheme != "https" && u.scheme != "http") return blocked()
        val a = applet ?: return blocked()
        if (a.allowedHosts.none { AppletKit.hostMatches(it, host) } && AppletKit.parseManifest(a.html).hosts.none { AppletKit.hostMatches(it, host) }) return blocked()
        return runCatching {
            val client = Graph.http.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()
            client.newCall(Request.Builder().url(target).header("User-Agent", "Fitz/1 (applet image)").build()).execute().use { r ->
                val type = r.header("Content-Type").orEmpty().substringBefore(';').trim()
                val body = r.body
                if (!r.isSuccessful || !type.startsWith("image/")) return@use notFound()
                val bytes = body.byteStream().use { s -> readCapped(s, MAX_IMAGE + 1) }
                if (bytes.size > MAX_IMAGE) return@use blocked()
                WebResourceResponse(type, null, 200, "OK", headers(false, type), ByteArrayInputStream(bytes))
            }
        }.getOrElse { notFound() }
    }

    // ------------------------------------------------------------------------------------------------
    // Bridge (§7.6). Calls arrive on the JavaBridge thread; work runs in [scope]; results resolve promise ids.
    // ------------------------------------------------------------------------------------------------

    private inner class Bridge {
        @JavascriptInterface
        fun call(id: String, method: String, args: String) {
            if (destroyed) return
            scope.launch {
                val result = runCatching {
                    val a = runCatching { AppJson.parseToJsonElement(args) }.getOrNull() as? JsonObject ?: JsonObject(emptyMap())
                    handle(method, a)
                }
                if (id.isEmpty()) return@launch
                result.fold(
                    onSuccess = { resolve(id, true, AppJson.encodeToString(JsonElement.serializer(), it)) },
                    onFailure = {
                        val msg = it.message ?: it.javaClass.simpleName
                        AppletKit.log(appletId, "WARN", "$method failed: $msg")
                        resolve(id, false, AppJson.encodeToString(JsonElement.serializer(), buildJsonObject { put("message", msg) }))
                    },
                )
            }
        }

        @JavascriptInterface
        fun confirmShown(token: String, rect: String) {
            val p = confirms[token] ?: return
            runCatching {
                val o = AppJson.parseToJsonElement(rect).jsonObject
                val f = { k: String -> o[k]!!.jsonPrimitive.content.toFloat() }
                p.rect = floatArrayOf(f("x"), f("y"), f("w"), f("h"))
            }
        }

        @JavascriptInterface
        fun confirmResult(token: String, yes: Boolean) {
            val p = confirms[token] ?: return
            if (yes && !realTapInside(p.rect)) {
                AppletKit.log(appletId, "WARN", "Ignored a confirmation that did not come from a real tap")
                return
            }
            p.result.complete(yes)
        }
    }

    private fun realTapInside(r: FloatArray?): Boolean {
        if (r == null) return false
        if (SystemClock.uptimeMillis() - lastUpAt > 1500) return false
        val slop = 12f
        return lastUpX >= r[0] - slop && lastUpX <= r[0] + r[2] + slop && lastUpY >= r[1] - slop && lastUpY <= r[1] + r[3] + slop
    }

    private fun resolve(id: String, ok: Boolean, payload: String) = js("__filmHost.resolve(${q(id)}, $ok, ${q(payload)})")

    /** Kit-drawn confirmation (closed shadow DOM, real-tap verified). One at a time. */
    private suspend fun confirm(title: String, body: String? = null, quote: String? = null, yes: String = "Allow", no: String = "Not now", danger: Boolean = false): Boolean =
        confirmLock.withLock {
            val a = applet
            val token = UUID.randomUUID().toString()
            val p = Pending(CompletableDeferred())
            confirms[token] = p
            val o = buildJsonObject {
                put("who", "${a?.emoji ?: ""} ${a?.name ?: "Applet"}".trim())
                put("title", title); body?.let { put("body", it) }; quote?.let { put("quote", it.take(600)) }
                put("yes", yes); put("no", no); put("danger", danger)
            }
            js("__filmHost.confirm(${q(token)}, ${q(o.toString())})")
            try { withTimeoutOrNull(120_000) { p.result.await() } ?: false } finally { confirms.remove(token) }
        }

    private suspend fun handle(m: String, a: JsonObject): JsonElement {
        val ap = applet ?: throw IllegalStateException("Applet was deleted")
        return when (m) {
            "ready" -> {
                _ready.value = true
                scope.launch { delay(900); captureThumbnail(force = ap.thumbnailPath == null || !File(ap.thumbnailPath).exists()) }
                JsonNull
            }
            "refreshed" -> { scope.launch { delay(600); captureThumbnail() }; JsonNull }
            "error" -> {
                val where = a.s("where")
                AppletKit.recordError(appletId, listOfNotNull(a.s("message"), where?.let { "in $it" }, a.s("stack")?.take(600)).joinToString("\n"))
                JsonNull
            }
            "log" -> {
                val args = (a["args"] as? JsonArray)?.joinToString(" ") { (it as? JsonPrimitive)?.contentOrNull ?: it.toString() }.orEmpty()
                AppletKit.log(appletId, a.s("level")?.uppercase() ?: "INFO", args); JsonNull
            }
            "fetch" -> fetch(ap, a)
            "stocks.quote" -> {
                val syms = (a["symbols"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.uppercase() }.orEmpty().take(50)
                if (syms.isEmpty()) JsonArray(emptyList()) else JsonArray(Graph.web.quotes(syms).map { quoteJson(it) })
            }
            "stocks.history" -> {
                val h = Graph.web.history(a.req("symbol").uppercase(), a.s("range") ?: "1mo", a.s("interval") ?: "1d")
                buildJsonObject {
                    put("symbol", h.symbol); put("currency", h.currency); put("range", h.range); put("interval", h.interval)
                    put("candles", buildJsonArray {
                        for (c in h.candles) add(buildJsonObject { put("t", c.t); put("o", c.o); put("h", c.h); put("l", c.l); put("c", c.c); put("v", c.v) })
                    })
                }
            }
            "stocks.search" -> JsonArray(Graph.web.symbolSearch(a.req("q")).map {
                buildJsonObject { put("symbol", it.symbol); put("name", it.name); put("exchange", it.exchange); put("type", it.type) }
            })
            "news.search" -> newsJson(Graph.web.news(a.req("q"), a.i("days") ?: 7, (a.i("limit") ?: 10).coerceIn(1, 30)))
            "news.forSymbol" -> newsJson(Graph.web.news("${a.req("symbol").uppercase()} stock", a.i("days") ?: 7, (a.i("limit") ?: 10).coerceIn(1, 30)))
            "search" -> JsonArray(Graph.web.search(a.req("q"), (a.i("count") ?: 8).coerceIn(1, 20)).map {
                buildJsonObject { put("title", it.title); put("url", it.url); put("snippet", it.snippet) }
            })
            "state.save" -> {
                val json = a.req("json")
                if (json.length > AppletKit.MAX_STATE_CHARS) throw IOException("Applet state is over 256 KB")
                AppletKit.validJson(json) ?: throw IOException("State is not valid JSON")
                Graph.applets.update(appletId) { if (it.stateJson == json) it else it.copy(stateJson = json) }
                JsonPrimitive(true)
            }
            "refresh" -> {
                _refreshing.value = true
                scope.launch { delay(1200); _refreshing.value = false }
                val userTap = SystemClock.uptimeMillis() - lastUpAt < 3000
                buildJsonObject { put("routine", if (userTap) runLinkedRoutine() else false) }
            }
            "ask" -> ask(ap, a)
            "agent" -> {
                val req = a.req("request").take(4000)
                if (!ap.canRun) throw SecurityException("This applet may not start Fitz runs")
                if (!confirm("Hand this to Fitz?", "Fitz will work on it with your usual Leash.", req, yes = "Ask Fitz")) throw CancelledByUser()
                val conv = Graph.engine.send(req, attachScreen = false, source = RunSource.APPLET)
                buildJsonObject { put("started", true); put("conversationId", conv) }
            }
            "runAction" -> {
                val id = a.req("id")
                if (!ap.canRun) throw SecurityException("This applet may not start Fitz runs")
                val r = Graph.routines.get(id) ?: throw IllegalArgumentException("No Action with id $id")
                if (!confirm("Run ${r.emoji} ${r.name}?", r.description.ifBlank { null }, yes = "Run")) throw CancelledByUser()
                val conv = Graph.engine.runRoutine(id, RunSource.APPLET)
                buildJsonObject { put("started", true); put("conversationId", conv) }
            }
            "ui.haptic" -> { haptic(a.s("kind") ?: "tick"); JsonNull }
            "ui.resize" -> {
                val h = (a.i("height") ?: 0)
                if (h > 0) Graph.applets.update(appletId) { it.copy(heightDp = h.coerceIn(80, 1200)) }
                JsonNull
            }
            "ui.expand" -> { onExpand?.invoke(); JsonNull }
            "ui.open" -> {
                val u = Uri.parse(a.req("url"))
                if (u.scheme != "https" && u.scheme != "http") throw SecurityException("Only web links can be opened")
                Graph.overlay?.dismiss()
                startActivity(Intent(Intent.ACTION_VIEW, u))
                JsonPrimitive(true)
            }
            "ui.copy" -> {
                val cm = appContext.getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText(ap.name, a.req("text").take(100_000)))
                JsonPrimitive(true)
            }
            "ui.share" -> {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.req("text").take(100_000))
                a.s("title")?.takeIf { it.isNotBlank() }?.let { send.putExtra(Intent.EXTRA_SUBJECT, it) }
                Graph.overlay?.dismiss()
                startActivity(Intent.createChooser(send, null))
                JsonPrimitive(true)
            }
            "ui.notify" -> notify(ap, a.req("title"), a.s("body").orEmpty())
            "ui.theme" -> {
                val t = a.s("name")?.lowercase()
                if (t != null && t in AppletKit.themes) { loadedTheme = t; Graph.applets.update(appletId) { it.copy(theme = t) } }
                JsonNull
            }
            "files.read" -> withContext(Dispatchers.IO) {
                val f = file(a.req("path"))
                if (!f.isFile) JsonNull else {
                    if (f.length() > MAX_FILE) throw IOException("File is larger than 2 MB")
                    JsonPrimitive(f.readText())
                }
            }
            "files.write" -> withContext(Dispatchers.IO) {
                val data = a.req("data")
                if (data.length > MAX_FILE) throw IOException("File is larger than 2 MB")
                val f = file(a.req("path")); f.parentFile?.mkdirs(); f.writeText(data)
                JsonPrimitive(true)
            }
            "files.list" -> withContext(Dispatchers.IO) {
                val d = file(a.s("path").orEmpty())
                JsonArray((d.listFiles() ?: emptyArray()).sortedBy { it.name }.map { JsonPrimitive(if (it.isDirectory) it.name + "/" else it.name) })
            }
            else -> throw IllegalArgumentException("Unknown bridge call $m")
        }
    }

    private class CancelledByUser : Exception("Cancelled by the user")

    private suspend fun fetch(ap: Applet, a: JsonObject): JsonElement {
        val url = a.req("url")
        val u = Uri.parse(url)
        if (u.scheme != "https" && u.scheme != "http") throw SecurityException("Only http(s) URLs can be fetched")
        val host = u.host?.lowercase() ?: throw IllegalArgumentException("Bad URL")
        val declared = AppletKit.parseManifest(ap.html).hosts
        val allowed = ap.allowedHosts.any { AppletKit.hostMatches(it, host) }
        if (!allowed) {
            if (declared.none { AppletKit.hostMatches(it, host) }) throw SecurityException("Host $host is not declared. Add it to the manifest: hosts: $host")
            if (!confirm("Let ${ap.name} reach $host?", "It can send and receive data from this site. You can change this in Applets.", yes = "Allow")) throw CancelledByUser()
            Graph.applets.update(appletId) { if (host in it.allowedHosts) it else it.copy(allowedHosts = it.allowedHosts + host) }
        }
        val headers = (a["headers"] as? JsonObject)?.mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
        val r = Graph.web.http(a.s("method")?.uppercase() ?: "GET", url, headers, a.s("body"))
        return buildJsonObject {
            put("status", r.status)
            put("headers", buildJsonObject { r.headers.forEach { (k, v) -> put(k, v) } })
            put("body", r.body)
        }
    }

    private suspend fun ask(ap: Applet, a: JsonObject): JsonElement {
        if (!ap.canAsk) throw SecurityException("This applet may not ask AI")
        val prefs = appContext.getSharedPreferences("applet_ask", Context.MODE_PRIVATE)
        val key = "$appletId:${LocalDate.now()}"
        val used = prefs.getInt(key, 0)
        if (used >= ap.askDailyLimit) throw IOException("Daily AI limit reached (${ap.askDailyLimit}). Try again tomorrow.")
        prefs.edit().putInt(key, used + 1).apply()
        val system = buildString {
            append("You answer inside a small app widget called \"${ap.name}\". Be brief and concrete.")
            a.s("system")?.takeIf { it.isNotBlank() }?.let { append("\n\n").append(it) }
        }
        val text = Graph.llm.quick(a.req("prompt").take(20_000), system, background = true, maxTokens = (a.i("maxTokens") ?: 1500).coerceIn(64, 4000), json = a.b("json") == true)
        return buildJsonObject { put("text", text) }
    }

    private suspend fun notify(ap: Applet, title: String, body: String): JsonElement {
        if (!ap.canNotify) {
            if (!confirm("Allow notifications from ${ap.name}?", "It can post notifications on this phone.", yes = "Allow")) throw CancelledByUser()
            Graph.applets.update(appletId) { it.copy(canNotify = true) }
        }
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Notifications are off for Fitz")
        }
        val nm = appContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Applets", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Notifications posted by your applets" })
        }
        val open = PendingIntent.getActivity(
            appContext, appletId.hashCode(),
            Intent(appContext, HubActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("tab", "applets").putExtra("appletId", appletId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(appContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_fitz)
            .setContentTitle("${ap.emoji} ${title.take(120)}")
            .setContentText(body.take(400))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body.take(2000)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify("applet:$appletId", (title + body).hashCode(), n)
        return JsonPrimitive(true)
    }

    private fun haptic(kind: String) {
        // One gate for every vibration (settings.haptics + rate limit); ticks may be denser (chart scrub).
        val tick = kind == "tick" || kind == "select"
        if (!io.github.rulermaster1.fitz.overlay.HapticGate.allow(if (tick) 40 else 120)) return
        val c = when (kind) {
            "tick", "select" -> HapticFeedbackConstants.CLOCK_TICK
            "light", "tap" -> HapticFeedbackConstants.KEYBOARD_TAP
            "medium", "heavy", "long" -> HapticFeedbackConstants.CONTEXT_CLICK
            "confirm", "success" -> HapticFeedbackConstants.CONFIRM
            "error", "reject", "warn" -> HapticFeedbackConstants.REJECT
            else -> HapticFeedbackConstants.CLOCK_TICK
        }
        @Suppress("DEPRECATION")
        webView.performHapticFeedback(c, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
    }

    private fun startActivity(i: Intent) {
        runCatching { appContext.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { throw IOException("No app can open that") }
    }

    private fun file(path: String): File {
        val base = File(Graph.app.filesDir, "workspace/keep/applets/$appletId").apply { mkdirs() }
        val f = File(base, path.trimStart('/')).canonicalFile
        if (!f.path.startsWith(base.canonicalPath)) throw SecurityException("Path escapes the applet folder")
        return f
    }

    companion object {
        const val HOST = "appassets.fitz"
        const val ORIGIN = "https://$HOST"
        private const val CHANNEL = "applets"
        private const val MAX_IMAGE = 5 * 1024 * 1024
        private const val MAX_FILE = 2 * 1024 * 1024
        const val CSP = "default-src 'none'; script-src 'self' 'unsafe-inline' 'unsafe-eval'; style-src 'self' 'unsafe-inline'; " +
            "font-src 'self'; img-src 'self' data: blob:; media-src 'self' data: blob:; connect-src 'none'; frame-src 'none'; " +
            "worker-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'"

        private fun q(s: String): String = JSONObject.quote(s)

        private fun readCapped(s: java.io.InputStream, cap: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (out.size() < cap) {
                val n = s.read(buf, 0, minOf(buf.size, cap - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        private fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.req(k: String): String = s(k) ?: throw IllegalArgumentException("Missing $k")
        private fun JsonObject.i(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
        private fun JsonObject.b(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull

        private fun quoteJson(x: io.github.rulermaster1.fitz.sandbox.WebTools.Quote) = buildJsonObject {
            put("symbol", x.symbol); put("name", x.name); put("price", x.price); put("change", x.change); put("changePct", x.changePct)
            put("currency", x.currency); put("marketState", x.marketState); put("dayHigh", x.dayHigh); put("dayLow", x.dayLow)
            put("volume", x.volume); put("marketCap", x.marketCap)
        }

        private fun newsJson(items: List<io.github.rulermaster1.fitz.sandbox.WebTools.NewsItem>) = JsonArray(items.map {
            buildJsonObject { put("title", it.title); put("url", it.url); put("source", it.source); put("publishedAt", it.publishedAt) }
        })

        /** Theme a page renders with: the user's pick, else the fragment's own `data-theme`, else the default setting. */
        fun themeFor(a: Applet, default: String): String {
            if (a.theme in AppletKit.themes) return a.theme
            val own = Regex("""^\s*(?:<!--[\s\S]*?-->\s*)?<[a-z-]+[^>]*\sdata-theme=["']?([a-z]+)""", RegexOption.IGNORE_CASE).find(a.html)?.groupValues?.get(1)?.lowercase()
            if (own != null && own in AppletKit.themes) return own
            return default.lowercase().takeIf { it in AppletKit.themes } ?: "film"
        }

        private fun safeJson(s: String, fallback: String): String = AppletKit.validJson(s.ifBlank { null }) ?: fallback

        private fun scriptJson(s: String) = s.replace("</", "<\\/").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")

        /** Strips document wrappers an AI may add despite the rules; the fragment goes inside #f-root. */
        private fun fragment(html: String): String {
            var h = html
            Regex("""<body[^>]*>([\s\S]*)</body>""", RegexOption.IGNORE_CASE).find(h)?.let { h = it.groupValues[1] }
            h = h.replace(Regex("""<!doctype[^>]*>""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""</?(html|head)[^>]*>""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""<script[^>]+src=["']?https?:[^>]*>\s*</script>""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""<link[^>]+href=["']?https?:[^>]*>""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""<meta[^>]+http-equiv[^>]*>""", RegexOption.IGNORE_CASE), "")
            return h
        }

        internal fun buildDocument(a: Applet, theme: String, dark: Boolean, mode: Mode, reduce: Boolean, visible: Boolean): String {
            val stateBytes = a.stateJson.length
            val boot = buildJsonObject {
                put("theme", theme); put("scheme", if (dark) "dark" else "light"); put("mode", mode.js)
                put("reduceMotion", reduce); put("visible", visible); put("themeLocked", a.theme.isNotBlank())
                put("state", AppJson.parseToJsonElement(safeJson(a.stateJson, "{}")).let { if (it is JsonObject) it else JsonObject(emptyMap()) })
                put("input", AppJson.parseToJsonElement(safeJson(a.inputJson, "null")))
                put("params", AppJson.parseToJsonElement(safeJson(a.paramsJson, "{}")))
                put("meta", buildJsonObject {
                    put("id", a.id); put("name", a.name); put("emoji", a.emoji); put("theme", theme); put("draft", a.draft)
                    put("htmlBytes", a.html.length); put("stateBytes", stateBytes); put("inputUpdatedAt", a.inputUpdatedAt)
                    put("refreshMinutes", a.refreshMinutes); put("hasAction", a.refreshRoutineId != null)
                })
            }
            val kit = AppletKit.KIT_VERSION
            return buildString {
                append("<!doctype html><html lang=\"en\" data-theme=\"").append(theme).append("\" data-scheme=\"").append(if (dark) "dark" else "light").append('"')
                if (reduce) append(" class=\"f-reduce\"")
                append("><head><meta charset=\"utf-8\">")
                append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no,viewport-fit=cover\">")
                append("<meta http-equiv=\"Content-Security-Policy\" content=\"").append(CSP).append("\">")
                append("<link rel=\"stylesheet\" href=\"/film/film.css?v=").append(kit).append("\">")
                append("<script>window.__FILM_BOOT=").append(scriptJson(boot.toString())).append(";</script>")
                append("<script src=\"/film/film.js?v=").append(kit).append("\"></script>")
                append("<title>").append(a.name.replace("<", "")).append("</title></head><body")
                if (mode == Mode.CARD) append(" class=\"f-card-mode\"")
                append("><div id=\"f-root\" class=\"f-booting\">")
                append(fragment(a.html))
                append("</div></body></html>")
            }
        }
    }
}
