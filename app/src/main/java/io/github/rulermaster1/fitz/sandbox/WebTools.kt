package io.github.rulermaster1.fitz.sandbox

import io.github.rulermaster1.fitz.data.SearchEngine
import io.github.rulermaster1.fitz.data.SecretStore
import io.github.rulermaster1.fitz.data.SettingsStore
import io.github.rulermaster1.fitz.llm.LlmJson
import io.github.rulermaster1.fitz.llm.a
import io.github.rulermaster1.fitz.llm.d
import io.github.rulermaster1.fitz.llm.execute
import io.github.rulermaster1.fitz.llm.l
import io.github.rulermaster1.fitz.llm.o
import io.github.rulermaster1.fitz.llm.obj
import io.github.rulermaster1.fitz.llm.s
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The agent's "local dev environment" network tools: web search, readable page fetch, raw HTTP, news and stock
 * data. Every call runs on [Dispatchers.IO], is cancellable, and fails with an [IOException] carrying a
 * message fit to show the model.
 */
class WebTools(
    http: OkHttpClient,
    private val settings: SettingsStore,
    private val secrets: SecretStore,
) {
    data class SearchResult(val title: String, val url: String, val snippet: String)
    data class Page(val url: String, val title: String, val markdown: String, val status: Int)
    data class HttpResult(val status: Int, val headers: Map<String, String>, val body: String)
    data class NewsItem(val title: String, val url: String, val source: String, val publishedAt: Long?)
    data class Quote(
        val symbol: String, val name: String, val price: Double, val change: Double, val changePct: Double, val currency: String,
        val marketState: String, val dayHigh: Double?, val dayLow: Double?, val volume: Long?, val marketCap: Double?,
    )
    data class Candle(val t: Long, val o: Double, val h: Double, val l: Double, val c: Double, val v: Long)
    data class History(val symbol: String, val currency: String, val range: String, val interval: String, val candles: List<Candle>)
    data class SymbolMatch(val symbol: String, val name: String, val exchange: String, val type: String)

    /** Tools get shorter timeouts than LLM streaming. */
    private val http: OkHttpClient = http.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    private val searchCache = TtlCache<String, List<SearchResult>>(5 * 60_000L)
    private val pageCache = TtlCache<String, Page>(2 * 60_000L, maxSize = 32)
    private val newsCache = TtlCache<String, List<NewsItem>>(10 * 60_000L)
    private val quoteCache = TtlCache<String, Quote>(30_000L, maxSize = 256)
    private val historyCache = TtlCache<String, History>(5 * 60_000L)
    private val symbolCache = TtlCache<String, List<SymbolMatch>>(60 * 60_000L)

    // ---- Search -------------------------------------------------------------------------------------------

    suspend fun search(query: String, count: Int = 8): List<SearchResult> = io {
        val q = query.trim()
        if (q.isEmpty()) throw IOException("Empty search query")
        val n = count.coerceIn(1, 20)
        val engine = settings.value.searchEngine
        val key = if (engine == SearchEngine.DUCKDUCKGO) null else secrets.get(SecretStore.searchKey(engine))?.takeIf { it.isNotBlank() }
        val effective = if (key == null) SearchEngine.DUCKDUCKGO else engine
        searchCache.getOrPut("$effective|$n|$q") {
            when (effective) {
                SearchEngine.DUCKDUCKGO -> duckDuckGo(q, n)
                // A keyed engine failing (quota, outage) falls back to DuckDuckGo rather than failing the step.
                SearchEngine.BRAVE -> fallback({ brave(q, n, key!!) }) { duckDuckGo(q, n) }
                SearchEngine.TAVILY -> fallback({ tavily(q, n, key!!) }) { duckDuckGo(q, n) }
            }
        }
    }

    private suspend fun <T> fallback(primary: suspend () -> T, secondary: suspend () -> T): T = try {
        primary()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        secondary()
    }

    private suspend fun duckDuckGo(q: String, n: Int): List<SearchResult> {
        val req = Request.Builder().url("https://html.duckduckgo.com/html/")
            .header("User-Agent", UA).header("Accept-Language", "en-US,en;q=0.9")
            .header("Referer", "https://html.duckduckgo.com/")
            .post(FormBody.Builder().add("q", q).add("b", "").add("kl", "").build())
            .build()
        val html = call(req, "DuckDuckGo") { it.body.string() }
        val doc = Jsoup.parse(html, "https://html.duckduckgo.com/html/")
        if (doc.selectFirst(".anomaly-modal, #challenge-form, .challenge-form") != null) {
            throw IOException("DuckDuckGo is rate-limiting searches right now. Try again shortly, or add a Brave or Tavily key in Hub › System › Tools.")
        }
        val out = ArrayList<SearchResult>()
        for (r in doc.select("div.result, div.web-result")) {
            if (r.hasClass("result--ad") || r.selectFirst(".badge--ad") != null) continue
            val a = r.selectFirst("a.result__a") ?: continue
            val url = decodeDdgLink(a.attr("href")) ?: continue
            if (url.contains("duckduckgo.com/y.js")) continue
            val snippet = r.selectFirst(".result__snippet")?.text().orEmpty()
            out += SearchResult(a.text(), url, snippet)
            if (out.size >= n) break
        }
        if (out.isEmpty() && doc.selectFirst(".no-results") == null && html.length < 2000) {
            throw IOException("DuckDuckGo returned an unexpected page")
        }
        return out
    }

    private fun decodeDdgLink(href: String): String? {
        if (href.isBlank()) return null
        val abs = if (href.startsWith("//")) "https:$href" else href
        val parsed = abs.toHttpUrlOrNull() ?: return abs.takeIf { it.startsWith("http") }
        parsed.queryParameter("uddg")?.let { return it }
        return abs.takeIf { it.startsWith("http") }
    }

    private suspend fun brave(q: String, n: Int, key: String): List<SearchResult> {
        val url = "https://api.search.brave.com/res/v1/web/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", q).addQueryParameter("count", n.toString()).build()
        val req = Request.Builder().url(url).header("Accept", "application/json").header("X-Subscription-Token", key).build()
        val root = call(req, "Brave Search") { LlmJson.parse(it.body.string()).obj() }
        return root.o("web").a("results")?.mapNotNull { el ->
            val r = el.obj() ?: return@mapNotNull null
            SearchResult(
                Jsoup.parse(r.s("title").orEmpty()).text(),
                r.s("url") ?: return@mapNotNull null,
                Jsoup.parse(r.s("description").orEmpty()).text(),
            )
        }.orEmpty().take(n)
    }

    private suspend fun tavily(q: String, n: Int, key: String): List<SearchResult> {
        val body = buildJsonObject {
            put("query", q)
            put("max_results", n)
            put("search_depth", "basic")
        }
        val req = Request.Builder().url("https://api.tavily.com/search")
            .header("Authorization", "Bearer $key")
            .post(LlmJson.body(body)).build()
        val root = call(req, "Tavily") { LlmJson.parse(it.body.string()).obj() }
        return root.a("results")?.mapNotNull { el ->
            val r = el.obj() ?: return@mapNotNull null
            SearchResult(r.s("title").orEmpty(), r.s("url") ?: return@mapNotNull null, r.s("content").orEmpty().take(500))
        }.orEmpty().take(n)
    }

    // ---- Pages & raw HTTP --------------------------------------------------------------------------------------

    suspend fun fetchPage(url: String, maxChars: Int = 20_000): Page = io {
        val target = normalizeUrl(url)
        pageCache.getOrPut("$maxChars|$target") {
            val req = Request.Builder().url(target)
                .header("User-Agent", UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,text/plain;q=0.8,*/*;q=0.5")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            http.execute(req) { resp ->
                if (resp.code >= 400) throw IOException("HTTP ${resp.code} ${resp.message.ifBlank { statusText(resp.code) }} for $target")
                val finalUrl = resp.request.url.toString()
                val type = resp.body.contentType()
                val mime = type?.let { "${it.type}/${it.subtype}" }.orEmpty().lowercase()
                val bytes = readLimited(resp, MAX_PAGE_BYTES)
                when {
                    mime.isEmpty() || mime.contains("html") || mime.contains("xml") && !mime.contains("rss") -> {
                        val doc = Jsoup.parse(ByteArrayInputStream(bytes), type?.charset()?.name(), finalUrl)
                        val title = doc.title().ifBlank { doc.selectFirst("h1")?.text().orEmpty() }
                        Page(finalUrl, title, truncate(HtmlMarkdown.convert(doc), maxChars), resp.code)
                    }
                    mime.startsWith("text/") || mime.contains("json") || mime.contains("rss") || mime.contains("javascript") -> {
                        val text = String(bytes, type?.charset() ?: Charsets.UTF_8)
                        Page(finalUrl, finalUrl.substringAfterLast('/'), truncate(text, maxChars), resp.code)
                    }
                    else -> Page(
                        finalUrl, finalUrl.substringAfterLast('/'),
                        "[Binary content: $mime, ${resp.body.contentLength().takeIf { it >= 0 } ?: bytes.size} bytes — not readable as text]",
                        resp.code,
                    )
                }
            }
        }
    }

    suspend fun http(
        method: String, url: String, headers: Map<String, String> = emptyMap(), body: String? = null, maxChars: Int = 50_000,
    ): HttpResult = io {
        val m = method.trim().uppercase().ifEmpty { "GET" }
        val target = normalizeUrl(url)
        val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
            ?: body?.trimStart()?.let { if (it.startsWith("{") || it.startsWith("[")) "application/json; charset=utf-8" else "text/plain; charset=utf-8" }
        val reqBody = when {
            body != null -> body.toRequestBody(contentType?.toMediaTypeOrNull())
            m in setOf("POST", "PUT", "PATCH") -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        val req = Request.Builder().url(target).apply {
            header("User-Agent", UA)
            headers.forEach { (k, v) -> if (!k.equals("Content-Type", true)) header(k, v) }
            method(m, reqBody)
        }.build()
        http.execute(req) { resp ->
            val mime = resp.body.contentType()?.let { "${it.type}/${it.subtype}" }.orEmpty().lowercase()
            val bytes = readLimited(resp, MAX_HTTP_BYTES)
            val textual = mime.isEmpty() || mime.startsWith("text/") || mime.contains("json") || mime.contains("xml") ||
                mime.contains("javascript") || mime.contains("x-www-form-urlencoded")
            val text = if (textual) String(bytes, resp.body.contentType()?.charset() ?: Charsets.UTF_8)
            else "[binary ${resp.body.contentLength().takeIf { it >= 0 } ?: bytes.size} bytes, $mime]"
            HttpResult(resp.code, resp.headers.toMultimap().mapValues { it.value.joinToString(", ") }, truncate(text, maxChars))
        }
    }

    // ---- News -------------------------------------------------------------------------------------------------

    suspend fun news(query: String, days: Int = 7, limit: Int = 10): List<NewsItem> = io {
        val q = query.trim()
        val d = days.coerceIn(1, 365)
        newsCache.getOrPut("$d|$limit|$q") {
            val url = (if (q.isEmpty()) "https://news.google.com/rss" else "https://news.google.com/rss/search").toHttpUrl().newBuilder().apply {
                if (q.isNotEmpty()) addQueryParameter("q", "$q when:${d}d")
                addQueryParameter("hl", "en-US")
                addQueryParameter("gl", "US")
                addQueryParameter("ceid", "US:en")
            }.build()
            val xml = call(Request.Builder().url(url).header("User-Agent", UA).build(), "Google News") { it.body.string() }
            val doc = Jsoup.parse(xml, "", Parser.xmlParser())
            doc.select("item").take(limit.coerceIn(1, 50)).map { item ->
                val source = item.selectFirst("source")?.text().orEmpty()
                var title = item.selectFirst("title")?.text().orEmpty()
                if (source.isNotEmpty() && title.endsWith(" - $source")) title = title.removeSuffix(" - $source")
                NewsItem(
                    title = title,
                    url = item.selectFirst("link")?.text().orEmpty(),
                    source = source,
                    publishedAt = item.selectFirst("pubDate")?.text()?.let { parseRfc1123(it) },
                )
            }
        }
    }

    private fun parseRfc1123(s: String): Long? =
        runCatching { ZonedDateTime.parse(s.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()

    // ---- Stocks (Yahoo Finance public chart/search endpoints) -------------------------------------------------

    suspend fun quotes(symbols: List<String>): List<Quote> = io {
        val syms = symbols.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct().take(25)
        if (syms.isEmpty()) throw IOException("No symbols given")
        val errors = ConcurrentHashMap<String, String>()
        val results = coroutineScope {
            syms.map { sym ->
                async {
                    try {
                        quoteCache.getOrPut(sym) { quoteFromChart(sym) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        errors[sym] = e.message ?: "failed"
                        null
                    }
                }
            }.awaitAll()
        }.filterNotNull()
        if (results.isEmpty()) throw IOException(errors.entries.joinToString("; ") { "${it.key}: ${it.value}" })
        results
    }

    private suspend fun quoteFromChart(sym: String): Quote {
        val result = chart(sym, "1d", "1d")
        val meta = result.o("meta") ?: throw IOException("No data for $sym")
        val price = meta.d("regularMarketPrice") ?: throw IOException("No price for $sym")
        val prev = meta.d("chartPreviousClose") ?: meta.d("previousClose") ?: price
        val change = price - prev
        return Quote(
            symbol = meta.s("symbol") ?: sym,
            name = meta.s("longName") ?: meta.s("shortName") ?: sym,
            price = price,
            change = change,
            changePct = if (prev != 0.0) change / prev * 100.0 else 0.0,
            currency = meta.s("currency") ?: "USD",
            marketState = marketState(meta),
            dayHigh = meta.d("regularMarketDayHigh"),
            dayLow = meta.d("regularMarketDayLow"),
            volume = meta.l("regularMarketVolume"),
            marketCap = meta.d("marketCap"),
        )
    }

    /** Derives PRE / REGULAR / POST / CLOSED from the chart meta's current trading periods. */
    private fun marketState(meta: JsonObject): String {
        val now = System.currentTimeMillis() / 1000
        val periods = meta.o("currentTradingPeriod") ?: return "UNKNOWN"
        fun inside(name: String): Boolean {
            val p = periods.o(name) ?: return false
            val start = p.l("start") ?: return false
            val end = p.l("end") ?: return false
            return now in start until end
        }
        return when {
            inside("regular") -> "REGULAR"
            inside("pre") -> "PRE"
            inside("post") -> "POST"
            else -> "CLOSED"
        }
    }

    suspend fun history(symbol: String, range: String = "1mo", interval: String = "1d"): History = io {
        val sym = symbol.trim().uppercase()
        if (sym.isEmpty()) throw IOException("No symbol given")
        val r = normalizeRange(range)
        val i = fitInterval(r, normalizeInterval(interval, r))
        historyCache.getOrPut("$sym|$r|$i") {
            val result = chart(sym, r, i)
            val meta = result.o("meta")
            val ts = result.a("timestamp")?.map { it.toString().toLongOrNull() } ?: emptyList()
            val q = result.o("indicators")?.a("quote")?.firstOrNull().obj()
            fun series(name: String) = q.a(name)?.map { it.toString().toDoubleOrNull() } ?: emptyList()
            val o = series("open"); val h = series("high"); val l = series("low"); val c = series("close"); val v = series("volume")
            val candles = ts.indices.mapNotNull { idx ->
                val t = ts[idx] ?: return@mapNotNull null
                val close = c.getOrNull(idx) ?: return@mapNotNull null
                Candle(
                    t = t * 1000,
                    o = o.getOrNull(idx) ?: close,
                    h = h.getOrNull(idx) ?: close,
                    l = l.getOrNull(idx) ?: close,
                    c = close,
                    v = v.getOrNull(idx)?.toLong() ?: 0L,
                )
            }
            History(meta.s("symbol") ?: sym, meta.s("currency") ?: "USD", r, i, candles)
        }
    }

    suspend fun symbolSearch(q: String): List<SymbolMatch> = io {
        val query = q.trim()
        if (query.isEmpty()) return@io emptyList()
        symbolCache.getOrPut(query.lowercase()) {
            val root = yahoo("/v1/finance/search") {
                addQueryParameter("q", query)
                addQueryParameter("quotesCount", "10")
                addQueryParameter("newsCount", "0")
                addQueryParameter("listsCount", "0")
            }
            root.a("quotes")?.mapNotNull { el ->
                val m = el.obj() ?: return@mapNotNull null
                val sym = m.s("symbol") ?: return@mapNotNull null
                SymbolMatch(
                    symbol = sym,
                    name = m.s("longname") ?: m.s("shortname") ?: sym,
                    exchange = m.s("exchDisp") ?: m.s("exchange").orEmpty(),
                    type = m.s("typeDisp") ?: m.s("quoteType").orEmpty(),
                )
            }.orEmpty()
        }
    }

    private suspend fun chart(sym: String, range: String, interval: String): JsonObject {
        val root = yahoo("/v8/finance/chart/${java.net.URLEncoder.encode(sym, "UTF-8")}") {
            addQueryParameter("range", range)
            addQueryParameter("interval", interval)
            addQueryParameter("includePrePost", "false")
        }
        val chart = root.o("chart")
        chart.o("error")?.let { e -> throw IOException(e.s("description") ?: e.s("code") ?: "Unknown symbol $sym") }
        return chart.a("result")?.firstOrNull().obj() ?: throw IOException("No data for $sym")
    }

    /** GET a Yahoo Finance JSON endpoint, trying query2 when query1 refuses (it rate-limits per host). */
    private suspend fun yahoo(path: String, params: okhttp3.HttpUrl.Builder.() -> Unit): JsonObject {
        var last: IOException? = null
        for (host in listOf("query1", "query2")) {
            val url = "https://$host.finance.yahoo.com$path".toHttpUrl().newBuilder().apply(params).build()
            val req = Request.Builder().url(url).header("User-Agent", UA).header("Accept", "application/json").build()
            try {
                return http.execute(req) { resp ->
                    val text = resp.body.string()
                    val json = LlmJson.parse(text).obj()
                    // Yahoo answers unknown symbols with 404 + a JSON error body; surface that message.
                    if (!resp.isSuccessful && json?.o("chart")?.o("error") == null && json?.o("finance")?.o("error") == null) {
                        throw IOException("Yahoo Finance HTTP ${resp.code}")
                    }
                    json?.o("finance")?.o("error")?.let { throw IOException(it.s("description") ?: "Yahoo Finance error") }
                    json ?: throw IOException("Yahoo Finance returned no data")
                }
            } catch (e: IOException) {
                if (e.message?.startsWith("Yahoo Finance HTTP") != true) throw e
                last = e
            }
        }
        throw last ?: IOException("Yahoo Finance unavailable")
    }

    private fun normalizeRange(range: String): String = when (val r = range.trim()) {
        "1D", "1d", "" -> "1d"
        "5D", "5d", "1W", "1w", "1wk" -> "5d"
        "1M", "1mo" -> "1mo"
        "3M", "3mo" -> "3mo"
        "6M", "6mo" -> "6mo"
        "YTD", "ytd" -> "ytd"
        "1Y", "1y" -> "1y"
        "2Y", "2y" -> "2y"
        "5Y", "5y" -> "5y"
        "10Y", "10y" -> "10y"
        "MAX", "max", "Max", "ALL", "all" -> "max"
        else -> r.lowercase()
    }

    private fun normalizeInterval(interval: String, range: String): String {
        val i = interval.trim()
        if (i.isEmpty() || i.equals("auto", true)) return defaultInterval(range)
        return when (i) {
            "1H", "1h", "60m" -> "60m"
            "1D", "1d" -> "1d"
            "1W", "1w", "1wk", "5d" -> "1wk"
            "1M", "1mo" -> "1mo"
            "3M", "3mo" -> "3mo"
            else -> i.lowercase()
        }
    }

    private fun defaultInterval(range: String) = when (range) {
        "1d" -> "5m"
        "5d" -> "30m"
        "1mo", "3mo", "6mo", "ytd", "1y" -> "1d"
        "2y", "5y" -> "1wk"
        else -> "1mo"
    }

    /** Yahoo limits intraday intervals by range; pick something that returns data instead of an error. */
    private fun fitInterval(range: String, interval: String): String {
        val days = when (range) {
            "1d" -> 1; "5d" -> 5; "1mo" -> 31; "3mo" -> 92; "6mo" -> 183; "ytd" -> 366; "1y" -> 366; "2y" -> 731
            else -> 10_000
        }
        return when (interval) {
            "1m" -> if (days <= 5) interval else fitInterval(range, "5m")
            "2m", "5m", "15m", "30m", "90m" -> if (days <= 31) interval else fitInterval(range, "60m")
            "60m" -> if (days <= 366) interval else "1d"
            // A daily (or coarser) bar on a one-day range is a single point; give an intraday series instead.
            "1d", "5d", "1wk", "1mo", "3mo" -> if (range == "1d") "5m" else interval
            else -> interval
        }
    }

    // ---- Helpers ------------------------------------------------------------------------------------------------

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw IOException(e.message ?: "Invalid request", e)
        } catch (e: Exception) {
            throw IOException(e.message ?: e.javaClass.simpleName, e)
        }
    }

    private suspend fun <T> call(req: Request, label: String, read: (Response) -> T): T = http.execute(req) { resp ->
        if (!resp.isSuccessful) {
            val detail = runCatching { resp.body.string() }.getOrDefault("").let { io.github.rulermaster1.fitz.llm.errorMessageFrom(it) }?.take(200)
            throw IOException("$label: HTTP ${resp.code}${detail?.let { " — $it" } ?: ""}")
        }
        read(resp)
    }

    private fun normalizeUrl(url: String): String {
        val u = url.trim()
        val withScheme = if (u.startsWith("http://") || u.startsWith("https://")) u else "https://$u"
        withScheme.toHttpUrlOrNull() ?: throw IOException("Invalid URL: $url")
        return withScheme
    }

    private fun readLimited(resp: Response, max: Long): ByteArray {
        val src = resp.body.source()
        src.request(max)
        val n = minOf(src.buffer.size, max)
        return src.buffer.readByteArray(n)
    }

    private fun truncate(s: String, max: Int): String =
        if (s.length <= max) s else s.take(max) + "\n\n… [truncated ${s.length - max} more characters]"

    private fun statusText(code: Int) = when (code) {
        400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"; 410 -> "Gone"
        429 -> "Too Many Requests"; 500 -> "Server Error"; 502 -> "Bad Gateway"; 503 -> "Service Unavailable"
        else -> ""
    }

    companion object {
        const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36"
        private const val MAX_PAGE_BYTES = 5L * 1024 * 1024
        private const val MAX_HTTP_BYTES = 10L * 1024 * 1024
    }
}

/** Tiny thread-safe TTL cache. Concurrent misses for the same key may both compute; that's acceptable here. */
internal class TtlCache<K : Any, V : Any>(private val ttlMs: Long, private val maxSize: Int = 128) {
    private data class Entry<V>(val value: V, val at: Long)
    private val map = ConcurrentHashMap<K, Entry<V>>()

    suspend fun getOrPut(key: K, compute: suspend () -> V): V {
        val now = System.currentTimeMillis()
        map[key]?.let { if (now - it.at < ttlMs) return it.value }
        val v = compute()
        if (map.size >= maxSize) {
            map.entries.filter { now - it.value.at >= ttlMs }.forEach { map.remove(it.key) }
            if (map.size >= maxSize) map.entries.minByOrNull { it.value.at }?.let { map.remove(it.key) }
        }
        map[key] = Entry(v, now)
        return v
    }
}
