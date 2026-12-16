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
        forceRefresh: Boolean = false
    ): CandleSeries = cached("binance:${symbol.uppercase()}:$interval:$limit", forceRefresh) {
        fetchBinanceCandles(symbol, interval, limit)
    }

    private suspend fun fetchBinanceCandles(
        symbol: String,
        interval: String,
        limit: Int = 200
    ): CandleSeries = withContext(Dispatchers.IO) {

        val request = Request.Builder()
            .url(
                "https://api.binance.com/api/v3/klines" +
                "?symbol=${symbol.uppercase()}USDT" +
                "&interval=$interval&limit=$limit"
            )
            .build()

        candleHttpClient.newCall(request).execute().use { response ->

            if (!response.isSuccessful) {
                val responseBody = response.body?.string().orEmpty()
                val apiMessage = runCatching {
                    org.json.JSONObject(responseBody).optString("msg").takeIf { it.isNotBlank() }
                }.getOrNull()
                error("خطای Binance: HTTP ${response.code}${apiMessage?.let { " - $it" } ?: ""}")
            }

            val json = JSONArray(
                response.body?.string() ?: error("پاسخی دریافت نشد")
            )

            val candles = (0 until json.length()).map { index ->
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

            CandleSeries(
                symbol = symbol.uppercase(),
                interval = interval,
                candles = candles
            )
        }
    }

    suspend fun getNobitexCandles(
        symbol: String,
        interval: String,
        forceRefresh: Boolean = false
    ): CandleSeries = cached("nobitex:${symbol.uppercase()}:$interval", forceRefresh) {
        fetchNobitexCandles(symbol, interval)
    }

    // Nobitex UDF history is fetched in bounded windows below its 500-candle response cap.
    private suspend fun fetchNobitexCandles(
        symbol: String,
        interval: String
    ): CandleSeries = withContext(Dispatchers.IO) {
        val intervalMillis = HistoricalCandleRequest.TIMEFRAME_MILLIS[interval]
            ?: error("تایم‌فریم پشتیبانی نمی‌شود")
        val nowMillis = System.currentTimeMillis()
        val historyRange = nobitexHistoryRange(interval, nowMillis)
        val startMillis = historyRange.startTimeMillis
        val sliceMillis = intervalMillis * NOBITEX_REQUEST_CANDLES
        val raw = mutableListOf<Candle>()
        var rawCount = 0
        var outOfRange = 0
        var invalid = 0
        var cursor = startMillis

        while (cursor < nowMillis) {
            val sliceEnd = minOf(cursor + sliceMillis, nowMillis)
            val url = "https://apiv2.nobitex.ir/market/udf/history".toHttpUrl().newBuilder()
                .addQueryParameter("symbol", marketSymbol(symbol))
                .addQueryParameter("resolution", nobitexResolution(interval))
                .addQueryParameter("from", (cursor / 1000L).toString())
                .addQueryParameter("to", ((sliceEnd - 1L) / 1000L).toString())
                .addQueryParameter("page", "1")
                .build()
            val request = Request.Builder().url(url).header("Accept", "application/json").build()
            candleHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("خطای Nobitex: HTTP ${response.code}")
                val json = org.json.JSONObject(response.body?.string() ?: error("پاسخ خالی از Nobitex"))
                when (json.optString("s")) {
                    "no_data" -> Unit
                    "ok" -> {
                        val times = json.getJSONArray("t")
                        val opens = json.getJSONArray("o")
                        val highs = json.getJSONArray("h")
                        val lows = json.getJSONArray("l")
                        val closes = json.getJSONArray("c")
                        val volumes = json.getJSONArray("v")
                        val lengths = listOf(times.length(), opens.length(), highs.length(), lows.length(), closes.length(), volumes.length())
                        if (lengths.distinct().size != 1) error("آرایه‌های OHLCV نوبیتکس طول یکسان ندارند.")
                        if (times.length() > NOBITEX_MAX_RESPONSE_CANDLES) error("نوبیتکس بیش از سقف ۵۰۰ کندل در یک درخواست برگرداند.")
                        rawCount += times.length()
                        for (i in 0 until times.length()) {
                            val openTime = times.getLong(i) * 1000L
                            if (openTime < startMillis || openTime >= nowMillis) {
                                outOfRange++
                                continue
                            }
                            val item = Candle(
                                openTime, opens.getDouble(i), highs.getDouble(i), lows.getDouble(i),
                                closes.getDouble(i), volumes.getDouble(i), openTime + intervalMillis - 1L
                            )
                            val valid = item.open.isFinite() && item.high.isFinite() && item.low.isFinite() &&
                                item.close.isFinite() && item.volume.isFinite() && item.volume >= 0.0 &&
                                item.high >= maxOf(item.open, item.close) &&
                                item.low <= minOf(item.open, item.close) && item.high >= item.low
                            if (valid) raw += item else invalid++
                        }
                    }
                    else -> error("خطای داده Nobitex: " + json.optString("errmsg").ifBlank { json.optString("s") })
                }
            }
            cursor = sliceEnd
            if (cursor < nowMillis) delay(NOBITEX_INTER_PAGE_DELAY_MS)
        }

        val sorted = raw.sortedBy { it.openTime }
        val candles = sorted.groupBy { it.openTime }.values.map { it.last() }.sortedBy { it.openTime }
        val duplicatesRemoved = sorted.size - candles.size
        var missingIntervals = 0
        var irregularGaps = 0
        candles.zipWithNext().forEach { (previous, next) ->
            val delta = next.openTime - previous.openTime
            if (delta > intervalMillis) {
                missingIntervals += ((delta / intervalMillis) - 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                if (delta % intervalMillis != 0L) irregularGaps++
            } else if (delta <= 0L || delta % intervalMillis != 0L) irregularGaps++
        }
        CandleSeries(
            symbol = symbol.uppercase(), interval = interval, candles = candles,
            quality = CandleSeriesQuality(rawCount, duplicatesRemoved, invalid, outOfRange, missingIntervals, irregularGaps)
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

