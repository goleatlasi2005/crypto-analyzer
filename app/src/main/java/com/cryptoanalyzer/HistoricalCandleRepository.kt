package com.cryptoanalyzer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.AtomicMoveNotSupportedException
import java.util.concurrent.TimeUnit

enum class HistoricalExchange { BINANCE, NOBITEX }

data class HistoricalCandleRequest(
    val exchange: HistoricalExchange,
    val symbol: String,
    val timeframe: String,
    val startTimeMillis: Long,
    /** Exclusive upper bound. The current, unfinished candle is never included. */
    val endTimeExclusiveMillis: Long
) {
    init {
        require(symbol.isNotBlank()) { "symbol must not be blank" }
        require(timeframe in TIMEFRAME_MILLIS) { "تایم‌فریم پشتیبانی نمی‌شود" }
        require(startTimeMillis >= 0L && endTimeExclusiveMillis > startTimeMillis) {
            "بازه زمانی تاریخچه معتبر نیست"
        }
    }

    companion object {
        val TIMEFRAME_MILLIS = mapOf(
            "5m" to 5 * 60_000L,
            "15m" to 15 * 60_000L,
            "30m" to 30 * 60_000L,
            "1h" to 60 * 60_000L,
            "4h" to 4 * 60 * 60_000L,
            "1d" to 24 * 60 * 60_000L
        )
    }
}

data class HistoricalFetchProgress(
    val page: Int,
    val pagesFetched: Int,
    val rawCandlesReceived: Int
)

data class HistoricalDataQuality(
    val rawCandlesReceived: Int,
    val duplicateCandlesRemoved: Int,
    val invalidCandlesRemoved: Int,
    val unfinishedCandlesRemoved: Int,
    val missingIntervals: Int,
    val irregularGaps: Int,
    val pagesFetched: Int,
    val firstCandleOpenTime: Long?,
    val lastCandleOpenTime: Long?
)

data class HistoricalCandleDataset(
    val request: HistoricalCandleRequest,
    val candles: List<Candle>,
    val quality: HistoricalDataQuality
)

/**
 * Explicit, offline-history ingestion. It does not change the live 200-candle
 * refresh path and never creates synthetic candles to fill gaps.
 */
class HistoricalCandleRepository(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val interPageDelayMillis: Long = 1_050L
) {
    suspend fun fetch(
        request: HistoricalCandleRequest,
        onProgress: suspend (HistoricalFetchProgress) -> Unit = {}
    ): HistoricalCandleDataset = withContext(Dispatchers.IO) {
        val raw = mutableListOf<Candle>()
        var pages = 0
        when (request.exchange) {
            HistoricalExchange.BINANCE -> {
                var cursor = request.startTimeMillis
                val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue(request.timeframe)
                while (cursor < request.endTimeExclusiveMillis) {
                    val page = fetchBinancePage(request, cursor)
                    pages++
                    raw += page
                    onProgress(HistoricalFetchProgress(pages, pages, raw.size))
                    if (page.isEmpty()) break
                    val next = page.maxOf { it.openTime } + interval
                    if (next <= cursor) error("صفحه‌بندی Binance جلو نرفت؛ دریافت متوقف شد.")
                    cursor = next
                    if (page.size < BINANCE_PAGE_SIZE) break
                    delayBetweenPages()
                }
            }
            HistoricalExchange.NOBITEX -> {
                val expected = (
                    (request.endTimeExclusiveMillis - request.startTimeMillis) /
                        HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue(request.timeframe)
                    ).toInt().coerceAtLeast(1)
                val maxPages = (expected + NOBITEX_PAGE_SIZE - 1) / NOBITEX_PAGE_SIZE + 2
                var previousPageKeys: Set<Long>? = null
                var paginationExhausted = false
                for (pageNumber in 1..maxPages) {
                    val page = fetchNobitexPage(request, pageNumber)
                    pages++
                    if (page.isEmpty()) {
                        paginationExhausted = true
                        break
                    }
                    val pageKeys = page.map { it.openTime }.toSet()
                    if (pageKeys.isEmpty() || pageKeys == previousPageKeys) {
                        error("صفحه‌بندی Nobitex داده تکراری برگرداند؛ برای جلوگیری از حلقه متوقف شد.")
                    }
                    previousPageKeys = pageKeys
                    raw += page
                    onProgress(HistoricalFetchProgress(pageNumber, pages, raw.size))
                    if (page.size < NOBITEX_PAGE_SIZE) {
                        paginationExhausted = true
                        break
                    }
                    if (pageNumber == maxPages) {
                        error("محدودیت ایمنی صفحه‌بندی Nobitex رسید؛ کامل بودن تاریخچه قابل تأیید نیست.")
                    }
                    delayBetweenPages()
                }
                if (!paginationExhausted && raw.isEmpty()) {
                    error("دریافت تاریخچه Nobitex کامل نشد.")
                }
            }
        }
        buildDataset(request, raw, pages, nowMillis())
    }

    private fun fetchBinancePage(request: HistoricalCandleRequest, cursor: Long): List<Candle> {
        val url = "https://api.binance.com/api/v3/klines".toHttpUrl().newBuilder()
            .addQueryParameter("symbol", marketSymbol(request.symbol))
            .addQueryParameter("interval", request.timeframe)
            .addQueryParameter("startTime", cursor.toString())
            .addQueryParameter("endTime", (request.endTimeExclusiveMillis - 1L).toString())
            .addQueryParameter("limit", BINANCE_PAGE_SIZE.toString())
            .build()
        val body = getBody(url.toString(), HistoricalExchange.BINANCE) ?: return emptyList()
        val array = JSONArray(body)
        return (0 until array.length()).map { index ->
            val item = array.getJSONArray(index)
            Candle(
                openTime = item.getLong(0),
                open = item.getString(1).toDouble(),
                high = item.getString(2).toDouble(),
                low = item.getString(3).toDouble(),
                close = item.getString(4).toDouble(),
                volume = item.getString(5).toDouble(),
                closeTime = item.getLong(6)
            )
        }
    }

    private fun fetchNobitexPage(
        request: HistoricalCandleRequest,
        pageNumber: Int
    ): List<Candle> {
        val resolution = when (request.timeframe) {
            "5m" -> "5"
            "15m" -> "15"
            "30m" -> "30"
            "1h" -> "60"
            "4h" -> "240"
            "1d" -> "D"
            else -> error("تایم‌فریم Nobitex پشتیبانی نمی‌شود")
        }
        val url = "https://apiv2.nobitex.ir/market/udf/history".toHttpUrl().newBuilder()
            .addQueryParameter("symbol", marketSymbol(request.symbol))
            .addQueryParameter("resolution", resolution)
            .addQueryParameter("from", (request.startTimeMillis / 1000L).toString())
            .addQueryParameter("to", (request.endTimeExclusiveMillis / 1000L).toString())
            .addQueryParameter("page", pageNumber.toString())
            .build()
        val body = getBody(url.toString(), HistoricalExchange.NOBITEX) ?: return emptyList()
        val json = JSONObject(body)
        when (json.optString("s")) {
            "no_data" -> return emptyList()
            "ok" -> Unit
            else -> error(
                "خطای داده Nobitex: " +
                    (json.optString("errmsg").ifBlank { "وضعیت " + json.optString("s") })
            )
        }
        val times = json.getJSONArray("t")
        val opens = json.getJSONArray("o")
        val highs = json.getJSONArray("h")
        val lows = json.getJSONArray("l")
        val closes = json.getJSONArray("c")
        val volumes = json.getJSONArray("v")
        val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue(request.timeframe)
        return (0 until times.length()).map { index ->
            val openTime = times.getLong(index) * 1000L
            Candle(
                openTime = openTime,
                open = opens.getDouble(index),
                high = highs.getDouble(index),
                low = lows.getDouble(index),
                close = closes.getDouble(index),
                volume = volumes.getDouble(index),
                closeTime = openTime + interval - 1L
            )
        }
    }

    private fun getBody(url: String, exchange: HistoricalExchange): String? {
        var lastNetworkError: java.io.IOException? = null
        for (attempt in 0 until MAX_RETRIES) {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "CryptoAnalyzerHistoricalData/1.0")
                .build()
            val response = try {
                httpClient.newCall(request).execute()
            } catch (error: java.io.IOException) {
                lastNetworkError = error
                if (attempt == MAX_RETRIES - 1) throw error
                Thread.sleep((1_000L shl attempt).coerceAtMost(30_000L))
                continue
            }
            response.use {
                if (response.code == 429 || response.code in 500..599) {
                    val retryAfter = response.header("Retry-After")?.toLongOrNull()
                    val waitMillis = (retryAfter?.times(1_000L)
                        ?: (1_000L shl attempt)).coerceAtMost(30_000L)
                    if (attempt == MAX_RETRIES - 1) {
                        error("خطای موقت " + exchange + " پس از تلاش مجدد: HTTP " + response.code)
                    }
                    Thread.sleep(waitMillis)
                    return@use null
                }
                if (!response.isSuccessful) {
                    error("خطای " + exchange + ": HTTP " + response.code)
                }
                response.body?.string() ?: error("پاسخ خالی از " + exchange)
            }?.let { return it }
        }
        throw lastNetworkError ?: IllegalStateException("دریافت تاریخچه ناموفق بود.")
    }

    private suspend fun delayBetweenPages() {
        if (interPageDelayMillis > 0L) kotlinx.coroutines.delay(interPageDelayMillis)
    }

    private fun marketSymbol(symbol: String): String {
        val normalized = symbol.uppercase().replace("/", "").trim()
        return if (normalized.endsWith("USDT")) normalized else normalized + "USDT"
    }

    internal fun buildDataset(
        request: HistoricalCandleRequest,
        raw: List<Candle>,
        pages: Int,
        now: Long
    ): HistoricalCandleDataset {
        val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue(request.timeframe)
        val inRange = raw.filter {
            it.openTime >= request.startTimeMillis &&
                it.openTime < request.endTimeExclusiveMillis
        }
        var invalidCount = 0
        val structurallyValid = inRange.filter { candle ->
            val validOhlc = candle.closeTime >= candle.openTime &&
                candle.open.isFinite() && candle.high.isFinite() &&
                candle.low.isFinite() && candle.close.isFinite() &&
                candle.volume.isFinite() && candle.volume >= 0.0 &&
                candle.high >= maxOf(candle.open, candle.close) &&
                candle.low <= minOf(candle.open, candle.close) &&
                candle.high >= candle.low
            if (!validOhlc) invalidCount++
            validOhlc
        }
        var unfinishedCount = 0
        val closed = structurallyValid.filter { candle ->
            if (candle.closeTime >= now) {
                unfinishedCount++
                false
            } else true
        }
        // A malformed or unfinished duplicate must not overwrite a valid closed candle.
        val valid = closed.groupBy { it.openTime }.values
            .map { duplicates -> duplicates.last() }
            .sortedBy { it.openTime }
        val duplicateCount = closed.size - valid.size
        var missingIntervals = 0
        var irregularGaps = 0
        valid.zipWithNext().forEach { (previous, next) ->
            val delta = next.openTime - previous.openTime
            if (delta > interval) {
                missingIntervals += ((delta / interval) - 1L)
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                if (delta % interval != 0L) irregularGaps++
            } else if (delta <= 0L || delta % interval != 0L) {
                irregularGaps++
            }
        }
        return HistoricalCandleDataset(
            request = request,
            candles = valid,
            quality = HistoricalDataQuality(
                rawCandlesReceived = raw.size,
                duplicateCandlesRemoved = duplicateCount,
                invalidCandlesRemoved = invalidCount,
                unfinishedCandlesRemoved = unfinishedCount,
                missingIntervals = missingIntervals,
                irregularGaps = irregularGaps,
                pagesFetched = pages,
                firstCandleOpenTime = valid.firstOrNull()?.openTime,
                lastCandleOpenTime = valid.lastOrNull()?.openTime
            )
        )
    }

    companion object {
        private const val BINANCE_PAGE_SIZE = 1_000
        private const val NOBITEX_PAGE_SIZE = 500
        private const val MAX_RETRIES = 4
    }
}

/** Writes a complete dataset atomically, without mixing exchanges or timeframes. */
class HistoricalDatasetStore(private val directory: File) {
    fun fileFor(request: HistoricalCandleRequest): File {
        val symbol = request.symbol.uppercase().replace("/", "")
            .replace(Regex("[^A-Z0-9_-]"), "")
        val name = request.exchange.name.lowercase() + "_" + symbol + "_" +
            request.timeframe + ".csv"
        return File(directory, name)
    }

    fun save(dataset: HistoricalCandleDataset): File {
        if (!directory.exists() && !directory.mkdirs()) {
            error("پوشه ذخیره تاریخچه ساخته نشد.")
        }
        val target = fileFor(dataset.request)
        val temporary = File(directory, "${target.name}.tmp")
        temporary.bufferedWriter().use { writer ->
            writer.appendLine("open_time_utc_ms,close_time_utc_ms,open,high,low,close,volume")
            dataset.candles.forEach { candle ->
                writer.append(candle.openTime.toString()).append(',')
                    .append(candle.closeTime.toString()).append(',')
                    .append(candle.open.toString()).append(',')
                    .append(candle.high.toString()).append(',')
                    .append(candle.low.toString()).append(',')
                    .append(candle.close.toString()).append(',')
                    .append(candle.volume.toString()).appendLine()
            }
        }
        try {
            Files.move(
                temporary.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return target
    }
}
