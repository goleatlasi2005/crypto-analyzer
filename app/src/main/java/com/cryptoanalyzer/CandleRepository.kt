package com.cryptoanalyzer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray

private val candleHttpClient = OkHttpClient()

internal const val NOBITEX_SHORT_LOOKBACK_MILLIS = 7L * 24L * 60L * 60L * 1_000L
internal val NOBITEX_SHORT_TIMEFRAMES = setOf("5m", "15m", "30m")

internal data class NobitexFetchRange(val startMillis: Long, val endMillis: Long)

internal fun buildNobitexFetchRanges(
    historyStartMillis: Long,
    endMillis: Long,
    intervalMillis: Long,
    cachedCandles: List<Candle>
): List<NobitexFetchRange> {
    require(intervalMillis > 0L && endMillis > historyStartMillis)
    val existing = cachedCandles.sortedBy { it.openTime }
        .filter { it.openTime >= historyStartMillis && it.openTime < endMillis }
    val ranges = mutableListOf<NobitexFetchRange>()
    fun appendChunks(from: Long, until: Long) {
        var cursor = from
        val chunkMillis = intervalMillis * 450L
        while (cursor < until) {
            val next = minOf(cursor + chunkMillis, until)
            ranges += NobitexFetchRange(cursor, next)
            cursor = next
        }
    }
    if (existing.isEmpty()) {
        appendChunks(historyStartMillis, endMillis)
    } else {
        val first = existing.first().openTime
        if (first > historyStartMillis + intervalMillis) {
            appendChunks(historyStartMillis, first)
        }
        val last = existing.last().openTime
        appendChunks(maxOf(historyStartMillis, last - intervalMillis), endMillis)
    }
    return ranges
}

/** The analysis request itself fetches the complete timeframe-specific Nobitex history. */
internal fun nobitexHistoryRange(interval: String, nowMillis: Long): HistoricalDateRange {
    require(interval in HistoricalCandleRequest.TIMEFRAME_MILLIS) { "تایم‌فریم پشتیبانی نمی‌شود" }
    val start = if (interval in NOBITEX_SHORT_TIMEFRAMES) {
        nowMillis - NOBITEX_SHORT_LOOKBACK_MILLIS
    } else {
        HistoricalDateRange.lastSixCalendarMonths(nowMillis).startTimeMillis
    }
    return HistoricalDateRange(startTimeMillis = start, endTimeExclusiveMillis = nowMillis)
}

internal fun nobitexResolution(interval: String): String = when (interval) {
    "5m" -> "5"
    "15m" -> "15"
    "30m" -> "30"
    "1h" -> "60"
    "4h" -> "240"
    "1d" -> "D"
    else -> error("تایم‌فریم پشتیبانی نمی‌شود")
}

class CandleRepository {

    private data class CachedRequest(
        @Volatile var completedAt: Long? = null,
        val result: CompletableDeferred<CandleSeries>
    )

    private suspend fun cached(
        key: String,
        forceRefresh: Boolean = false,
        fetch: suspend () -> CandleSeries
    ): CandleSeries {
        if (forceRefresh) {
            while (true) {
                val existing = requestCache[key] ?: break
                if (existing.completedAt == null) return existing.result.await()
                if (requestCache.remove(key, existing)) break
            }
        }
        while (true) {
            val now = System.currentTimeMillis()
            val existing = requestCache[key]
            if (existing != null) {
                val completedAt = existing.completedAt
                if (completedAt == null || now - completedAt < CACHE_TTL_MS) {
                    return existing.result.await()
                }
                requestCache.remove(key, existing)
                continue
            }

            val pending = CachedRequest(result = CompletableDeferred())
            if (requestCache.putIfAbsent(key, pending) == null) {
                try {
                    val value = fetch()
                    pending.completedAt = System.currentTimeMillis()
                    pending.result.complete(value)
                    return value
                } catch (error: Throwable) {
                    pending.result.completeExceptionally(error)
                    requestCache.remove(key, pending)
                    throw error
                }
            }
        }
    }

    suspend fun getBinanceCandles(
        symbol: String,
        interval: String,
        limit: Int = 200,
        forceRefresh: Boolean = false,
        previousSeries: CandleSeries? = null
    ): CandleSeries = cached("binance:${symbol.uppercase()}:$interval:$limit", forceRefresh) {
        fetchBinanceCandles(symbol, interval, limit, previousSeries)
    }

    private suspend fun fetchBinanceCandles(
        symbol: String,
        interval: String,
        limit: Int = 200,
        previousSeries: CandleSeries? = null
    ): CandleSeries = withContext(Dispatchers.IO) {
        val intervalMillis = HistoricalCandleRequest.TIMEFRAME_MILLIS[interval]
            ?: error("تایم‌فریم پشتیبانی نمی‌شود")
        val previousCandles = previousSeries?.candles.orEmpty().sortedBy { it.openTime }
        val downloaded = mutableListOf<Candle>()

        if (previousCandles.isEmpty()) {
            // Preserve the existing first-load behavior and 200-candle window.
            val request = Request.Builder()
                .url(
                    "https://api.binance.com/api/v3/klines" +
                        "?symbol=${symbol.uppercase()}USDT&interval=$interval&limit=$limit"
                )
                .build()
            candleHttpClient.newCall(request).awaitResponse().use { response ->
                if (!response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    val apiMessage = runCatching {
                        org.json.JSONObject(body).optString("msg").takeIf { it.isNotBlank() }
                    }.getOrNull()
                    error("خطای Binance: HTTP ${response.code}${apiMessage?.let { " - $it" } ?: ""}")
                }
                val json = JSONArray(response.body?.string() ?: error("پاسخی دریافت نشد"))
                for (index in 0 until json.length()) {
                    val item = json.getJSONArray(index)
                    downloaded += Candle(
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
            return@withContext CandleSeries(
                symbol = symbol.uppercase(),
                interval = interval,
                candles = downloaded
            )
        }

        // Incremental catch-up: overlap the last stored candle by one interval,
        // then paginate forward until Binance has no more candles to return.
        var cursor = (previousCandles.last().openTime - intervalMillis).coerceAtLeast(0L)
        val now = System.currentTimeMillis()
        while (cursor < now) {
            val url = "https://api.binance.com/api/v3/klines".toHttpUrl().newBuilder()
                .addQueryParameter("symbol", "${symbol.uppercase()}USDT")
                .addQueryParameter("interval", interval)
                .addQueryParameter("startTime", cursor.toString())
                .addQueryParameter("limit", "1000")
                .build()
            val request = Request.Builder().url(url).build()
            val page = candleHttpClient.newCall(request).awaitResponse().use { response ->
                if (!response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    val apiMessage = runCatching {
                        org.json.JSONObject(body).optString("msg").takeIf { it.isNotBlank() }
                    }.getOrNull()
                    error("خطای Binance: HTTP ${response.code}${apiMessage?.let { " - $it" } ?: ""}")
                }
                val json = JSONArray(response.body?.string() ?: error("پاسخی دریافت نشد"))
                (0 until json.length()).map { index ->
                    val item = json.getJSONArray(index)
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
            if (page.isEmpty()) break
            downloaded += page
            val nextCursor = page.last().openTime + intervalMillis
            if (nextCursor <= cursor) error("توالی زمانی پاسخ Binance پیشرفت نکرد.")
            cursor = nextCursor
            if (page.size < 1000) break
        }

        val combined = (previousCandles + downloaded).sortedBy { it.openTime }
        val merged = combined.groupBy { it.openTime }.values
            .map { duplicates -> duplicates.last() }
            .sortedBy { it.openTime }
        var missing = 0
        var irregular = 0
        merged.zipWithNext().forEach { (left, right) ->
            val delta = right.openTime - left.openTime
            if (delta > intervalMillis) {
                missing += ((delta / intervalMillis) - 1L)
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                if (delta % intervalMillis != 0L) irregular++
            } else if (delta <= 0L || delta % intervalMillis != 0L) {
                irregular++
            }
        }
        CandleSeries(
            symbol = symbol.uppercase(),
            interval = interval,
            candles = merged,
            quality = CandleSeriesQuality(
                rawCandlesReceived = previousCandles.size + downloaded.size,
                duplicateCandlesRemoved = combined.size - merged.size,
                missingIntervals = missing,
                irregularGaps = irregular
            )
        )
    }

    suspend fun getNobitexCandles(
        symbol: String,
        interval: String,
        previousSeries: CandleSeries? = null,
        forceRefresh: Boolean = false
    ): CandleSeries = cached("nobitex:${symbol.uppercase()}:$interval", forceRefresh) {
        fetchNobitexCandles(symbol, interval, previousSeries)
    }

    /**
     * First request downloads the configured lookback. Later requests fetch only
     * the tail since the last cached candle (with one-candle overlap), while
     * retaining and merging the persisted history.
     */
    private suspend fun fetchNobitexCandles(
        symbol: String,
        interval: String,
        previousSeries: CandleSeries?
    ): CandleSeries = withContext(Dispatchers.IO) {
        val intervalMillis = HistoricalCandleRequest.TIMEFRAME_MILLIS[interval]
            ?: error("تایم‌فریم پشتیبانی نمی‌شود")
        val nowMillis = System.currentTimeMillis()
        val historyStartMillis = nobitexHistoryRange(interval, nowMillis).startTimeMillis
        val cachedCandles = previousSeries?.candles.orEmpty()
            .filter { it.openTime >= historyStartMillis && it.openTime < nowMillis }
        val ranges = buildNobitexFetchRanges(
            historyStartMillis, nowMillis, intervalMillis, cachedCandles
        )
        val downloaded = mutableListOf<Candle>()
        var rawCount = 0
        var outOfRange = 0
        var invalid = 0

        ranges.forEachIndexed { rangeIndex, range ->
            val url = "https://apiv2.nobitex.ir/market/udf/history".toHttpUrl().newBuilder()
                .addQueryParameter("symbol", marketSymbol(symbol))
                .addQueryParameter("resolution", nobitexResolution(interval))
                .addQueryParameter("from", (range.startMillis / 1000L).toString())
                .addQueryParameter("to", ((range.endMillis - 1L) / 1000L).toString())
                .addQueryParameter("page", "1")
                .build()
            val request = Request.Builder().url(url).header("Accept", "application/json").build()
            candleHttpClient.newCall(request).awaitResponse().use { response ->
                if (!response.isSuccessful) error("خطای Nobitex: HTTP ${response.code}")
                val json = org.json.JSONObject(
                    response.body?.string() ?: error("پاسخ خالی از Nobitex")
                )
                when (json.optString("s")) {
                    "no_data" -> Unit
                    "ok" -> {
                        val times = json.getJSONArray("t")
                        val opens = json.getJSONArray("o")
                        val highs = json.getJSONArray("h")
                        val lows = json.getJSONArray("l")
                        val closes = json.getJSONArray("c")
                        val volumes = json.getJSONArray("v")
                        val lengths = listOf(
                            times.length(), opens.length(), highs.length(),
                            lows.length(), closes.length(), volumes.length()
                        )
                        if (lengths.distinct().size != 1) {
                            error("آرایه‌های OHLCV نوبیتکس طول یکسان ندارند.")
                        }
                        if (times.length() > NOBITEX_MAX_RESPONSE_CANDLES) {
                            error("نوبیتکس بیش از سقف ۵۰۰ کندل در یک درخواست برگرداند.")
                        }
                        rawCount += times.length()
                        for (i in 0 until times.length()) {
                            val openTime = times.getLong(i) * 1000L
                            if (openTime < historyStartMillis || openTime >= nowMillis) {
                                outOfRange++
                                continue
                            }
                            val item = Candle(
                                openTime = openTime,
                                open = opens.getDouble(i),
                                high = highs.getDouble(i),
                                low = lows.getDouble(i),
                                close = closes.getDouble(i),
                                volume = volumes.getDouble(i),
                                closeTime = openTime + intervalMillis - 1L
                            )
                            val valid = item.open.isFinite() && item.high.isFinite() &&
                                item.low.isFinite() && item.close.isFinite() &&
                                item.volume.isFinite() && item.volume >= 0.0 &&
                                item.high >= maxOf(item.open, item.close) &&
                                item.low <= minOf(item.open, item.close) &&
                                item.high >= item.low
                            if (valid) downloaded += item else invalid++
                        }
                    }
                    else -> error(
                        "خطای داده Nobitex: " +
                            json.optString("errmsg").ifBlank { json.optString("s") }
                    )
                }
            }
            if (rangeIndex < ranges.lastIndex) delay(NOBITEX_INTER_PAGE_DELAY_MS)
        }

        val combined = (cachedCandles + downloaded).sortedBy { it.openTime }
        val candles = combined.groupBy { it.openTime }.values
            .map { duplicates -> duplicates.last() }
            .sortedBy { it.openTime }
        val duplicatesRemoved = combined.size - candles.size
        var missingIntervals = 0
        var irregularGaps = 0
        candles.zipWithNext().forEach { (previous, next) ->
            val delta = next.openTime - previous.openTime
            if (delta > intervalMillis) {
                missingIntervals += ((delta / intervalMillis) - 1L)
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                if (delta % intervalMillis != 0L) irregularGaps++
            } else if (delta <= 0L || delta % intervalMillis != 0L) {
                irregularGaps++
            }
        }
        CandleSeries(
            symbol = symbol.uppercase(),
            interval = interval,
            candles = candles,
            quality = CandleSeriesQuality(
                rawCandlesReceived = cachedCandles.size + rawCount,
                duplicateCandlesRemoved = duplicatesRemoved,
                invalidCandlesRemoved = invalid,
                outOfRangeCandlesRemoved = outOfRange,
                missingIntervals = missingIntervals,
                irregularGaps = irregularGaps
            )
        )
    }

    private fun marketSymbol(symbol: String): String {
        val normalized = symbol.uppercase().replace("/", "").trim()
        return if (normalized.endsWith("USDT")) normalized else normalized + "USDT"
    }

    companion object {
        private const val CACHE_TTL_MS = 15_000L
        private const val NOBITEX_REQUEST_CANDLES = 450L
        private const val NOBITEX_MAX_RESPONSE_CANDLES = 500
        private const val NOBITEX_INTER_PAGE_DELAY_MS = 1_050L
        private val requestCache = ConcurrentHashMap<String, CachedRequest>()
    }
}

