package com.cryptoanalyzer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class NobitexAnalysisSnapshot(
    val series: CandleSeries,
    val signal: TradingSignal?,
    val lastAnalyzedCloseTime: Long?
)

/**
 * Durable per-symbol/timeframe cache. The full candle history and the last
 * completed analysis survive screen recreation and process restarts.
 */
class NobitexAnalysisCache(
    context: Context,
    private val sourceNamespace: String = "nobitex"
) {
    private val directory = File(
        context.applicationContext.filesDir,
        "${sourceNamespace}_analysis_cache"
    )

    @Synchronized
    fun load(symbol: String, timeframe: String): NobitexAnalysisSnapshot? {
        val file = fileFor(symbol, timeframe)
        if (!file.isFile) return null
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            if (root.optInt("version") != CACHE_VERSION) return null
            val candlesJson = root.getJSONArray("candles")
            val candles = (0 until candlesJson.length()).map { index ->
                val item = candlesJson.getJSONObject(index)
                Candle(
                    openTime = item.getLong("openTime"),
                    open = item.getDouble("open"),
                    high = item.getDouble("high"),
                    low = item.getDouble("low"),
                    close = item.getDouble("close"),
                    volume = item.getDouble("volume"),
                    closeTime = item.getLong("closeTime")
                )
            }
            val q = root.optJSONObject("quality") ?: JSONObject()
            val quality = CandleSeriesQuality(
                rawCandlesReceived = q.optInt("rawCandlesReceived"),
                duplicateCandlesRemoved = q.optInt("duplicateCandlesRemoved"),
                invalidCandlesRemoved = q.optInt("invalidCandlesRemoved"),
                outOfRangeCandlesRemoved = q.optInt("outOfRangeCandlesRemoved"),
                missingIntervals = q.optInt("missingIntervals"),
                irregularGaps = q.optInt("irregularGaps")
            )
            val series = CandleSeries(
                symbol = root.getString("symbol"),
                interval = root.getString("timeframe"),
                candles = candles,
                quality = quality
            )
            NobitexAnalysisSnapshot(
                series = series,
                signal = readSignal(root.optJSONObject("signal")),
                lastAnalyzedCloseTime = if (root.isNull("lastAnalyzedCloseTime")) null
                    else root.getLong("lastAnalyzedCloseTime")
            )
        }.getOrNull()
    }

    @Synchronized
    fun save(snapshot: NobitexAnalysisSnapshot) {
        if (!directory.exists() && !directory.mkdirs()) {
            error("پوشه ذخیره تحلیل $sourceNamespace ساخته نشد.")
        }
        val series = snapshot.series
        val candles = JSONArray()
        series.candles.forEach { candle ->
            candles.put(JSONObject()
                .put("openTime", candle.openTime)
                .put("open", candle.open)
                .put("high", candle.high)
                .put("low", candle.low)
                .put("close", candle.close)
                .put("volume", candle.volume)
                .put("closeTime", candle.closeTime))
        }
        val q = series.quality
        val quality = JSONObject()
            .put("rawCandlesReceived", q.rawCandlesReceived)
            .put("duplicateCandlesRemoved", q.duplicateCandlesRemoved)
            .put("invalidCandlesRemoved", q.invalidCandlesRemoved)
            .put("outOfRangeCandlesRemoved", q.outOfRangeCandlesRemoved)
            .put("missingIntervals", q.missingIntervals)
            .put("irregularGaps", q.irregularGaps)
        val root = JSONObject()
            .put("version", CACHE_VERSION)
            .put("symbol", series.symbol)
            .put("timeframe", series.interval)
            .put("candles", candles)
            .put("quality", quality)
            .put("signal", writeSignal(snapshot.signal))
            .put("lastAnalyzedCloseTime", snapshot.lastAnalyzedCloseTime ?: JSONObject.NULL)
        val target = fileFor(series.symbol, series.interval)
        val temporary = File(directory, target.name + ".tmp")
        FileOutputStream(temporary).use { output ->
            output.write(root.toString().toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        try {
            Files.move(
                temporary.toPath(), target.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun fileFor(symbol: String, timeframe: String): File {
        val safeSymbol = symbol.uppercase().replace(Regex("[^A-Z0-9_-]"), "_")
        val safeTimeframe = timeframe.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(directory, "${safeSymbol}_${safeTimeframe}.json")
    }

    private fun writeSignal(signal: TradingSignal?): JSONObject? {
        signal ?: return null
        val reasons = JSONArray()
        signal.reasons.forEach(reasons::put)
        return JSONObject()
            .put("type", signal.type.name)
            .put("score", signal.score)
            .put("entryPrice", signal.entryPrice)
            .put("stopLoss", signal.stopLoss ?: JSONObject.NULL)
            .put("takeProfit1", signal.takeProfit1 ?: JSONObject.NULL)
            .put("takeProfit2", signal.takeProfit2 ?: JSONObject.NULL)
            .put("reasons", reasons)
    }

    private fun readSignal(json: JSONObject?): TradingSignal? {
        json ?: return null
        val reasonsJson = json.optJSONArray("reasons") ?: JSONArray()
        val reasons = (0 until reasonsJson.length()).map { reasonsJson.getString(it) }
        return TradingSignal(
            type = SignalType.valueOf(json.getString("type")),
            score = json.getInt("score"),
            entryPrice = json.getDouble("entryPrice"),
            stopLoss = json.optNullableDouble("stopLoss"),
            takeProfit1 = json.optNullableDouble("takeProfit1"),
            takeProfit2 = json.optNullableDouble("takeProfit2"),
            reasons = reasons
        )
    }

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (isNull(key)) null else getDouble(key)

    private companion object {
        const val CACHE_VERSION = 1
    }
}
