package com.cryptoanalyzer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray

private val candleHttpClient = OkHttpClient()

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
        limit: Int = 200,
        forceRefresh: Boolean = false
    ): CandleSeries = cached("nobitex:${symbol.uppercase()}:$interval:$limit", forceRefresh) {
        fetchNobitexCandles(symbol, interval, limit)
    }

    private suspend fun fetchNobitexCandles(
        symbol: String,
        interval: String,
        limit: Int
    ): CandleSeries = withContext(Dispatchers.IO) {

        val resolution = nobitexResolution(interval)
        val resolutionMinutes = when (interval) {
            "5m" -> 5L
            "15m" -> 15L
            "30m" -> 30L
            "1h" -> 60L
            "4h" -> 240L
            "1d" -> 1_440L
            else -> error("تایم‌فریم پشتیبانی نمی‌شود")
        }

        val end = System.currentTimeMillis() / 1000
        val start = end - resolutionMinutes * 60L * limit

        val request = Request.Builder()
            .url(
                "https://apiv2.nobitex.ir/market/udf/history" +
                "?symbol=${symbol.uppercase()}USDT" +
                "&resolution=$resolution" +
                "&from=$start&to=$end"
            )
            .build()

        candleHttpClient.newCall(request).execute().use { response ->

            if (!response.isSuccessful) {
                error("خطای Nobitex: ${response.code}")
            }

            val json = org.json.JSONObject(
                response.body?.string() ?: error("پاسخی دریافت نشد")
            )

            val apiStatus = json.optString("s")
            if (apiStatus != "ok") {
                val apiMessage = json.optString("errmsg").takeIf { it.isNotBlank() }
                error(
                    "خطای داده Nobitex: وضعیت $apiStatus" +
                        (apiMessage?.let { " - $it" } ?: "")
                )
            }

            val times = json.getJSONArray("t")
            if (times.length() == 0) {
                error("Nobitex پاسخ موفق داد اما هیچ کندلی برای $interval برنگرداند.")
            }
            val opens = json.getJSONArray("o")
            val highs = json.getJSONArray("h")
            val lows = json.getJSONArray("l")
            val closes = json.getJSONArray("c")
            val volumes = json.getJSONArray("v")

            val candles = (0 until times.length()).map { index ->
                val openTime = times.getLong(index) * 1000L

                Candle(
                    openTime = openTime,
                    open = opens.getDouble(index),
                    high = highs.getDouble(index),
                    low = lows.getDouble(index),
                    close = closes.getDouble(index),
                    volume = volumes.getDouble(index),
                    closeTime = openTime + resolutionMinutes * 60_000L - 1
                )
            }

            CandleSeries(
                symbol = symbol.uppercase(),
                interval = interval,
                candles = candles
            )
        }
    }
    companion object {
        private const val CACHE_TTL_MS = 15_000L
        private val requestCache = ConcurrentHashMap<String, CachedRequest>()
    }
}

