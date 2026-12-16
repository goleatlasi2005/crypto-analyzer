package com.cryptoanalyzer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrl

private val candleHttpClient = okhttp3.OkHttpClient()
private const val BITPIN_API_BASE_URL = "https://api.bitpin.ir"

/** Bitpin's daily `time` field is offset by one day; prefer `ts` for every interval. */
internal fun bitpinOpenTimeMillis(item: JSONObject, interval: String): Long {
    val timestamp = item.opt("ts")
    return when (timestamp) {
        is Number -> (timestamp.toDouble() * 1000.0).toLong()
        is String -> ((timestamp.toDoubleOrNull()
            ?: error("زمان نامعتبر Bitpin")) * 1000.0).toLong()
        else -> {
            require(interval != "1d") {
                "فیلد ts برای کندل روزانه Bitpin الزامی است؛ فیلد time قابل اتکا نیست."
            }
            item.optLong("time", 0L).takeIf { it > 0L }
                ?: error("زمان کندل در پاسخ Bitpin وجود ندارد")
        }
    }
}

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

private fun parseBitpinCandles(body: String, symbol: String, interval: String): CandleSeries {
    val array = JSONArray(body)
    val intervalMillis = when (interval) {
        "5m" -> 5 * 60_000L
        "15m" -> 15 * 60_000L
        "30m" -> 30 * 60_000L
        "1h" -> 60 * 60_000L
        "4h" -> 4 * 60 * 60_000L
        "1d" -> 24 * 60 * 60_000L
        else -> error("تایم‌فریم پشتیبانی نمی‌شود")
    }
    val candles = (0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        val openTime = bitpinOpenTimeMillis(item, interval)
        Candle(
            openTime = openTime,
            open = jsonNumber(item, "open"),
            high = jsonNumber(item, "high"),
            low = jsonNumber(item, "low"),
            close = jsonNumber(item, "close"),
            volume = jsonNumber(item, "volume"),
            closeTime = openTime + intervalMillis - 1L
        )
    }.sortedBy { it.openTime }
    return CandleSeries(symbol = symbol.uppercase(), interval = interval, candles = candles)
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
        val url = "$BITPIN_API_BASE_URL/api/v1/mkt/candles/".toHttpUrl().newBuilder()
            .addQueryParameter("symbol", bitpinMarketSymbol(symbol))
            .addQueryParameter("res", bitpinResolution(interval))
            .addQueryParameter("from", start.toString())
            .addQueryParameter("to", end.toString())
            .build()
        val request = okhttp3.Request.Builder().url(url).header("Accept", "application/json").build()
        candleHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("خطای Bitpin: HTTP ${response.code}")
            val parsed = parseBitpinCandles(
                response.body?.string() ?: error("پاسخ خالی از Bitpin"),
                symbol,
                interval
            )
            val startMillis = start * 1000L
            val endMillis = end * 1000L
            val inRange = parsed.candles
                .filter { it.openTime >= startMillis && it.openTime < endMillis }
                .distinctBy { it.openTime }
                .sortedBy { it.openTime }
            parsed.copy(candles = inRange)
        }
    }

    companion object {
        private const val CACHE_TTL_MS = 15_000L
        private val requestCache = ConcurrentHashMap<String, CachedRequest>()
    }
}
