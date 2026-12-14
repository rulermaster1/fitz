package io.github.rulermaster1.fitz.sandbox

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.MainThread
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.llm.LlmJson
import io.github.rulermaster1.fitz.llm.a
import io.github.rulermaster1.fitz.llm.b
import io.github.rulermaster1.fitz.llm.o
import io.github.rulermaster1.fitz.llm.obj
import io.github.rulermaster1.fitz.llm.prim
import io.github.rulermaster1.fitz.llm.s
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Download/readiness of the Python runtime (Pyodide). */
enum class PyStatus { NOT_DOWNLOADED, DOWNLOADING, READY, ERROR }

/**
 * Code execution for the agent: JavaScript and Python (Pyodide) in one lazily created, headless WebView.
 *
 * - The page is served from a synthetic https origin ([ORIGIN]) with assets from `assets/sandbox/`, which gives it
 *   a real origin for Blob workers and CORS fetches. Code runs inside Web Workers, so timeouts can kill it.
 * - Pyodide is fetched from jsDelivr on first Python use and persisted under `noBackupFilesDir/pyodide/`
 *   (requests are intercepted and cached by the app; the WebView HTTP cache is a second layer).
 * - The conversation's workspace (≤ 5 MB) is mirrored in before each run; new/changed files are copied back.
 * - Battery: the WebView is destroyed after [IDLE_MS] without runs, or on [release].
 */
class Sandbox(context: Context) {
    /** Lets callers write either `PyStatus` or `Sandbox.PyStatus`. */
    typealias PyStatus = io.github.rulermaster1.fitz.sandbox.PyStatus

    data class ExecResult(
        val ok: Boolean,
        val stdout: String,
        val stderr: String,
        val result: String?,
        val images: List<String>, // base64 PNG
        val durationMs: Long,
    )

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("fitz_sandbox", Context.MODE_PRIVATE)
    private val pyCacheDir = File(app.noBackupFilesDir, "pyodide/$PYODIDE_VERSION")

    private val _pythonReady = MutableStateFlow(if (prefs.getBoolean(KEY_PY_READY, false)) PyStatus.READY else PyStatus.NOT_DOWNLOADED)
    val pythonReady: StateFlow<PyStatus> = _pythonReady.asStateFlow()

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val runLock = Mutex()

    // Main-thread state.
    private var webView: WebView? = null
    private var idleJob: Job? = null
    @Volatile private var generation = 0
    @Volatile private var pageReady = CompletableDeferred<Unit>()

    // Touched from the JavaBridge thread.
    private val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val inputs = ConcurrentHashMap<String, String>()
    private val downloadLocks = ConcurrentHashMap<String, Any>()

    private val downloader: OkHttpClient by lazy {
        Graph.http.newBuilder().readTimeout(60, TimeUnit.SECONDS).callTimeout(10, TimeUnit.MINUTES).build()
    }

    suspend fun runJs(code: String, workDir: File, timeoutMs: Long = 30_000): ExecResult = exec("js", code, workDir, timeoutMs)

    suspend fun runPython(code: String, workDir: File, timeoutMs: Long = 30_000): ExecResult {
        val enabled = runCatching { Graph.settings.value.pythonEnabled }.getOrDefault(true)
        if (!enabled) return ExecResult(false, "", "Python is turned off (Hub › System › Tools).", null, emptyList(), 0)
        return exec("python", code, workDir, timeoutMs)
    }

    /** Destroys the headless WebView now (it is recreated on the next run). */
    fun release() {
        mainScope.launch { teardown("Sandbox released") }
    }

    /** Bytes used by the persisted Pyodide download. */
    fun pythonCacheBytes(): Long = pyCacheDir.parentFile?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    /** Deletes the persisted Pyodide download (it is fetched again on next use). */
    fun clearPythonCache() {
        pyCacheDir.parentFile?.deleteRecursively()
        prefs.edit().putBoolean(KEY_PY_READY, false).apply()
        _pythonReady.value = PyStatus.NOT_DOWNLOADED
        release()
    }

    // ---- Execution ------------------------------------------------------------------------------------------

    private suspend fun exec(lang: String, code: String, workDir: File, timeoutMs: Long): ExecResult = runLock.withLock {
        val started = SystemClock.elapsedRealtime()
        fun elapsed() = SystemClock.elapsedRealtime() - started
        withContext(Dispatchers.Main.immediate) { idleJob?.cancel() }

        val mount = withContext(Dispatchers.IO) { collectFiles(workDir) }
        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<String>()
        pending[id] = deferred
        inputs[id] = buildJsonObject {
            put("lang", lang)
            put("code", code)
            put("timeoutMs", timeoutMs)
            put("loadTimeoutMs", LOAD_TIMEOUT_MS)
            put("indexURL", PYODIDE_INDEX)
            put("files", JsonObject(mount.files.mapValues { JsonPrimitive(it.value) }))
        }.toString()

        var finished = false
        try {
            val ready = withContext(Dispatchers.Main.immediate) { ensureWebView(); pageReady }
            if (withTimeoutOrNull(PAGE_TIMEOUT_MS) { ready.await() } == null) {
                withContext(Dispatchers.Main.immediate) { teardown("Sandbox page did not load") }
                finished = true
                return@withLock ExecResult(false, "", "The code sandbox failed to start.", null, emptyList(), elapsed())
            }
            withContext(Dispatchers.Main.immediate) {
                webView?.evaluateJavascript("window.FitzRunner && FitzRunner.run(${jsString(id)})", null)
            }
            // The page enforces the real timeout; this cap only catches a wedged page.
            val cap = timeoutMs + 15_000 + if (lang == "python") LOAD_TIMEOUT_MS else 0
            val raw = withTimeoutOrNull(cap) { deferred.await() }
            finished = true
            if (raw == null) {
                withContext(Dispatchers.Main.immediate) { teardown("Sandbox unresponsive") }
                return@withLock ExecResult(false, "", "Timed out after ${timeoutMs / 1000} s; the sandbox was reset.", null, emptyList(), elapsed())
            }
            val res = LlmJson.parse(raw).obj()
                ?: return@withLock ExecResult(false, "", "Malformed sandbox result", null, emptyList(), elapsed())

            val writeErrors = withContext(Dispatchers.IO) { writeBack(workDir, res.o("files"), res.a("deleted")?.mapNotNull { it.prim()?.content }, mount.files.keys) }
            var stderr = res.s("stderr").orEmpty()
            if (mount.skipped > 0) stderr = "[workspace] ${mount.skipped} file(s) not mounted (5 MB limit)\n$stderr"
            if (writeErrors.isNotEmpty()) stderr += "\n[workspace] " + writeErrors.joinToString("; ")
            ExecResult(
                ok = res.b("ok") == true,
                stdout = res.s("stdout").orEmpty(),
                stderr = stderr.trimEnd(),
                result = res.s("result"),
                images = res.a("images")?.mapNotNull { it.prim()?.content }.orEmpty(),
                durationMs = elapsed(),
            )
        } finally {
            pending.remove(id)
            inputs.remove(id)
            if (!finished) {
                // Cancelled by the caller: stop the code in the page as well.
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    webView?.evaluateJavascript("window.FitzRunner && FitzRunner.cancel(${jsString(id)})", null)
                }
            }
            withContext(NonCancellable + Dispatchers.Main.immediate) { scheduleIdle() }
        }
    }

    @MainThread
    private fun scheduleIdle() {
        idleJob?.cancel()
        idleJob = mainScope.launch {
            delay(IDLE_MS)
            if (pending.isEmpty()) teardown(null)
        }
    }

    // ---- Workspace mirroring ----------------------------------------------------------------------------------

    private class Mount(val files: Map<String, String>, val skipped: Int)

    private fun collectFiles(workDir: File): Mount {
        if (!workDir.isDirectory) return Mount(emptyMap(), 0)
        val out = LinkedHashMap<String, String>()
        var total = 0L
        var skipped = 0
        workDir.walkTopDown()
            .onEnter { it == workDir || it.name !in SKIP_DIRS }
            .maxDepth(8)
            .filter { it.isFile }
            .sortedBy { it.length() } // small files first so a single huge file doesn't crowd out the rest
            .forEach { f ->
                val len = f.length()
                if (total + len > MOUNT_LIMIT) { skipped++; return@forEach }
                val rel = f.relativeTo(workDir).invariantSeparatorsPath
                runCatching { Base64.encodeToString(f.readBytes(), Base64.NO_WRAP) }.onSuccess {
                    out[rel] = it
                    total += len
                }
            }
        return Mount(out, skipped)
    }

    private fun writeBack(workDir: File, files: JsonObject?, deleted: List<String>?, mounted: Set<String>): List<String> {
        val errors = ArrayList<String>()
        val root = workDir.canonicalFile
        fun resolve(rel: String): File? {
            if (rel.isBlank() || rel.startsWith("/") || rel.split('/').any { it == ".." }) return null
            val f = File(root, rel).canonicalFile
            return if (f.path.startsWith(root.path + File.separator)) f else null
        }
        files?.forEach { (rel, v) ->
            val target = resolve(rel)
            if (target == null) { errors += "skipped unsafe path $rel"; return@forEach }
            runCatching {
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, ".${target.name}.tmp")
                tmp.writeBytes(Base64.decode(v.prim()?.content.orEmpty(), Base64.DEFAULT))
                if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
            }.onFailure { errors += "couldn't write $rel: ${it.message}" }
        }
        deleted?.forEach { rel ->
            if (rel in mounted) resolve(rel)?.delete()
        }
        return errors
    }

    // ---- WebView -------------------------------------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    @MainThread
    private fun ensureWebView(): WebView {
        webView?.let { return it }
        val gen = ++generation
        pageReady = CompletableDeferred()
        val wv = WebView(app)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
        }
        wv.addJavascriptInterface(Bridge(gen), "FitzBridge")
        wv.webViewClient = Client()
        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                Log.d(TAG, "${msg.messageLevel()}: ${msg.message()} (${msg.sourceId()}:${msg.lineNumber()})")
                return true
            }
        }
        val html = app.assets.open("sandbox/runner.html").bufferedReader().use { it.readText() }
        wv.loadDataWithBaseURL(ORIGIN, html, "text/html", "utf-8", null)
        webView = wv
        return wv
    }

    @MainThread
    private fun teardown(reason: String?) {
        idleJob?.cancel()
        idleJob = null
        val wv = webView ?: return
        webView = null
        generation++
        runCatching {
            wv.stopLoading()
            wv.removeJavascriptInterface("FitzBridge")
            wv.destroy()
        }
        if (reason != null) Log.i(TAG, "WebView destroyed: $reason")
        // Any run still waiting gets a failure instead of hanging until its cap.
        val err = buildJsonObject { put("ok", false); put("stderr", reason ?: "Sandbox reset") }.toString()
        pending.values.forEach { it.complete(err) }
        // The Pyodide instance died with the page; READY now means "downloaded".
        if (_pythonReady.value == PyStatus.DOWNLOADING) {
            _pythonReady.value = if (prefs.getBoolean(KEY_PY_READY, false)) PyStatus.READY else PyStatus.NOT_DOWNLOADED
        }
    }

    private inner class Bridge(private val gen: Int) {
        private fun live() = gen == generation

        @JavascriptInterface
        fun ready() {
            if (live()) pageReady.complete(Unit)
        }

        @JavascriptInterface
        fun input(id: String): String = if (live()) inputs[id] ?: "{}" else "{}"

        @JavascriptInterface
        fun result(id: String, json: String) {
            if (live()) pending[id]?.complete(json)
        }

        @JavascriptInterface
        fun status(state: String, message: String) {
            if (!live()) return
            when (state) {
                "loading" -> _pythonReady.value = PyStatus.DOWNLOADING
                "ready" -> {
                    prefs.edit().putBoolean(KEY_PY_READY, true).apply()
                    _pythonReady.value = PyStatus.READY
                }
                "error" -> {
                    Log.w(TAG, "Pyodide failed to load: $message")
                    _pythonReady.value = PyStatus.ERROR
                }
                "unloaded" -> _pythonReady.value =
                    if (prefs.getBoolean(KEY_PY_READY, false)) PyStatus.READY else PyStatus.NOT_DOWNLOADED
            }
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            return when {
                url.startsWith(ORIGIN) -> serveAsset(url.removePrefix(ORIGIN).substringBefore('?').substringBefore('#'))
                url.startsWith(PYODIDE_INDEX) && request.method.equals("GET", ignoreCase = true) ->
                    servePyodide(url.removePrefix(PYODIDE_INDEX).substringBefore('?').substringBefore('#'))
                else -> null
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Log.w(TAG, "Renderer gone (crash=${detail.didCrash()})")
            if (view === webView) teardown("Sandbox renderer stopped") else runCatching { view.destroy() }
            return true // handled: don't take the app down
        }
    }

    private fun serveAsset(path: String): WebResourceResponse {
        val name = path.ifEmpty { "runner.html" }
        val headers = mapOf("Cache-Control" to "no-store", "Access-Control-Allow-Origin" to "*")
        if (!SAFE_NAME.matches(name)) return notFound()
        return runCatching {
            WebResourceResponse(mimeFor(name), "utf-8", 200, "OK", headers, app.assets.open("sandbox/$name"))
        }.getOrElse { notFound() }
    }

    /** Serves a Pyodide file from the persistent cache, downloading it on first request. Runs off the main thread. */
    private fun servePyodide(rel: String): WebResourceResponse? {
        if (!SAFE_NAME.matches(rel)) return null
        val file = File(pyCacheDir, rel)
        if (!file.isFile) {
            val lock = downloadLocks.getOrPut(rel) { Any() }
            synchronized(lock) {
                if (!file.isFile && !download(PYODIDE_INDEX + rel, file)) return null // let the WebView try the network
            }
        }
        val headers = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "public, max-age=31536000, immutable")
        return runCatching {
            WebResourceResponse(mimeFor(rel), null, 200, "OK", headers, FileInputStream(file))
        }.getOrNull()
    }

    private fun download(url: String, target: File): Boolean = runCatching {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")
        downloader.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) return false
            resp.body.byteStream().use { input -> tmp.outputStream().use { input.copyTo(it, 64 * 1024) } }
        }
        if (!tmp.renameTo(target)) { tmp.delete(); return false }
        true
    }.getOrElse {
        Log.w(TAG, "Pyodide download failed for $url: ${it.message}")
        false
    }

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun mimeFor(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
        "html" -> "text/html"
        "js", "mjs" -> "application/javascript"
        "wasm" -> "application/wasm"
        "json" -> "application/json"
        "zip", "whl" -> "application/zip"
        "tar" -> "application/x-tar"
        "css" -> "text/css"
        else -> "application/octet-stream"
    }

    private fun jsString(s: String) = JsonPrimitive(s).toString()

    companion object {
        private const val TAG = "FitzSandbox"
        const val PYODIDE_VERSION = "v0.27.2"
        const val PYODIDE_INDEX = "https://cdn.jsdelivr.net/pyodide/$PYODIDE_VERSION/full/"
        /** Synthetic origin for the sandbox page (".invalid" can never resolve on the real network). */
        private const val ORIGIN = "https://sandbox.fitz.invalid/"
        private const val KEY_PY_READY = "pyodide_ready"
        private const val IDLE_MS = 60_000L
        private const val PAGE_TIMEOUT_MS = 15_000L
        private const val LOAD_TIMEOUT_MS = 240_000L
        private const val MOUNT_LIMIT = 5L * 1024 * 1024
        private val SKIP_DIRS = setOf(".git", "node_modules", "__pycache__", ".cache")
        private val SAFE_NAME = Regex("^[A-Za-z0-9._+-]+$")
    }
}
