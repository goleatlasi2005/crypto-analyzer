package com.cryptoanalyzer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrl

private val candleHttpClient = okhttp3.OkHttpClient()

private fun bitpinMarketSymbol(symbol: String): String {
    val base = symbol.uppercase().replace("/", "").removeSuffix("USDT").removeSuffix("_IRT")
    return "${base}_USDT"
}

private fun jsonNumber(item: JSONObject, key: String): Double {
    val value = item.opt(key) ?: error("فیلد $key در پاسخ Bitpin وجود ندارد")
    return when (value) {
        is Number -> value.toDouble()
        is String -> value.toDoubleOrNull() ?: error("مقدار نامعتبر $key از Bitpin")
        else -> error("نوع نامعتبر برای $key در پاسخ Bitpin")
    }
}

internal fun parseBitpinCandles(
    body: String,
    symbol: String,
    interval: String,
    startTimeMillis: Long,
    endTimeExclusiveMillis: Long
): CandleSeries {
    require(endTimeExclusiveMillis > startTimeMillis) { "بازه زمانی دریافت کندل معتبر نیست" }
    val intervalMillis = HistoricalCandleRequest.TIMEFRAME_MILLIS[interval]
        ?: error("تایم‌فریم پشتیبانی نمی‌شود")
    val array = JSONArray(body)
    var outOfRange = 0
    var invalid = 0
    val inRange = (0 until array.length()).mapNotNull { index ->
        val item = array.getJSONObject(index)
        val ts = item.opt("ts")
        val openTime = when (ts) {
            is Number -> (ts.toDouble() * 1000.0).toLong()
            is String -> ((ts.toDoubleOrNull() ?: error("زمان نامعتبر Bitpin")) * 1000.0).toLong()
            else -> {
                // Bitpin's daily 'time' field was observed one day ahead of 'ts'.
                if (interval == "1d") error("فیلد ts برای کندل روزانه Bitpin الزامی است")
                item.optLong("time", 0L).takeIf { it > 0L }
                    ?: error("زمان کندل در پاسخ Bitpin وجود ندارد")
            }
        }
        if (openTime < startTimeMillis || openTime >= endTimeExclusiveMillis) {
            outOfRange++
            return@mapNotNull null
        }
        val candle = Candle(
            openTime = openTime,
            open = jsonNumber(item, "open"),
            high = jsonNumber(item, "high"),
            low = jsonNumber(item, "low"),
            close = jsonNumber(item, "close"),
            volume = jsonNumber(item, "volume"),
            closeTime = openTime + intervalMillis - 1L
        )
        val valid = candle.open.isFinite() && candle.high.isFinite() &&
            candle.low.isFinite() && candle.close.isFinite() &&
            candle.volume.isFinite() && candle.volume >= 0.0 &&
            candle.high >= maxOf(candle.open, candle.close) &&
            candle.low <= minOf(candle.open, candle.close) && candle.high >= candle.low
        if (!valid) { invalid++; null } else candle
    }.sortedBy { it.openTime }
    val candles = inRange.groupBy { it.openTime }.values
        .map { duplicates -> duplicates.last() }.sortedBy { it.openTime }
    val duplicatesRemoved = inRange.size - candles.size
    var missingIntervals = 0
    var irregularGaps = 0
    candles.zipWithNext().forEach { (previous, next) ->
        val delta = next.openTime - previous.openTime
        if (delta > intervalMillis) {
            missingIntervals += ((delta / intervalMillis) - 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (delta % intervalMillis != 0L) irregularGaps++
        } else if (delta <= 0L || delta % intervalMillis != 0L) irregularGaps++
    }
    return CandleSeries(
        symbol = symbol.uppercase(), interval = interval, candles = candles,
        quality = CandleSeriesQuality(
            rawCandlesReceived = array.length(), duplicateCandlesRemoved = duplicatesRemoved,
            invalidCandlesRemoved = invalid, outOfRangeCandlesRemoved = outOfRange,
            missingIntervals = missingIntervals, irregularGaps = irregularGaps
        )
    )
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
        val request = okhttp3.Request.Builder()
            .url(
                "https://api.binance.com/api/v3/klines" +
                    "?symbol=${symbol.uppercase()}USDT&interval=$interval&limit=$limit"
            )
            .build()
        candleHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val responseBody = response.body?.string().orEmpty()
                val apiMessage = runCatching {
                    JSONObject(responseBody).optString("msg").takeIf { it.isNotBlank() }
                }.getOrNull()
                error("خطای Binance: HTTP ${response.code}${apiMessage?.let { " - $it" } ?: ""}")
            }
            val json = JSONArray(response.body?.string() ?: error("پاسخی دریافت نشد"))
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
            CandleSeries(symbol = symbol.uppercase(), interval = interval, candles = candles)
        }
    }

    suspend fun getBitpinCandles(
        symbol: String,
        interval: String,
        limit: Int = 200,
        forceRefresh: Boolean = false
    ): CandleSeries = cached("bitpin:${symbol.uppercase()}:$interval:$limit", forceRefresh) {
        fetchBitpinCandles(symbol, interval, limit)
    }

    private suspend fun fetchBitpinCandles(
        symbol: String,
        interval: String,
        limit: Int
    ): CandleSeries = withContext(Dispatchers.IO) {
        val intervalMillis = HistoricalCandleRequest.TIMEFRAME_MILLIS[interval]
            ?: error("تایم‌فریم پشتیبانی نمی‌شود")
        val end = System.currentTimeMillis() / 1000L
        val start = end - (intervalMillis / 1000L) * limit
        val url = (BITPIN_API_BASE_URL + "/api/v1/mkt/candles/").toHttpUrl().newBuilder()
            .addQueryParameter("symbol", bitpinMarketSymbol(symbol))
            .addQueryParameter("res", bitpinResolution(interval))
            .addQueryParameter("from", start.toString())
            .addQueryParameter("to", end.toString())
            .build()
        val request = okhttp3.Request.Builder().url(url).header("Accept", "application/json").build()
        candleHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("خطای Bitpin: HTTP ${response.code}")
            parseBitpinCandles(
                response.body?.string() ?: error("پاسخ خالی از Bitpin"),
                symbol,
                interval,
                start * 1000L,
                end * 1000L
            )
        }
    }

    companion object {
        private const val CACHE_TTL_MS = 15_000L
        private val requestCache = ConcurrentHashMap<String, CachedRequest>()
    }
}
