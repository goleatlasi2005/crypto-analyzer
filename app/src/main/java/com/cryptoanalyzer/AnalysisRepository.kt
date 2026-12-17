package com.cryptoanalyzer

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException

/**
 * Restricts indicator calculations to the latest uninterrupted run of closed
 * candles. Older gaps remain visible in the dataset quality report, but cannot
 * distort rolling indicators as if the missing intervals never happened.
 */
internal fun latestContiguousCandles(candles: List<Candle>, timeframe: String): List<Candle> {
    val intervalMillis = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue(timeframe)
    val sorted = SignalEngine.closedCandles(candles, Long.MAX_VALUE)
    if (sorted.isEmpty()) return emptyList()
    var startIndex = sorted.lastIndex
    while (
        startIndex > 0 &&
        sorted[startIndex].openTime - sorted[startIndex - 1].openTime == intervalMillis
    ) {
        startIndex--
    }
    return sorted.subList(startIndex, sorted.size)
}

data class ExchangeAnalysis(
    val exchange: String,
    val symbol: String,
    val timeframe: String,
    val candles: List<Candle>,
    val signal: TradingSignal?,
    val lastCandleTime: Long? = null,
    val dataQuality: CandleSeriesQuality? = null,
    val error: String? = null
)

class AnalysisRepository(
    private val candleRepository: CandleRepository = CandleRepository(),
    private val nobitexCache: NobitexAnalysisCache? = null,
    private val binanceCache: NobitexAnalysisCache? = null,
    private val binanceSignalEngine: BinanceSignalEngine = BinanceSignalEngine(),
    private val nobitexSignalEngine: NobitexSignalEngine = NobitexSignalEngine(),
    private val historicalCandleRepository: HistoricalCandleRepository = HistoricalCandleRepository()
) {
    suspend fun analyze(
        symbol: String,
        timeframe: String,
        forceRefresh: Boolean = false
    ): List<ExchangeAnalysis> = coroutineScope {
        val binanceTask = async {
            fetchExchange("Binance", symbol, timeframe) { previousSeries ->
                candleRepository.getBinanceCandles(
                    symbol, timeframe, 200, forceRefresh, previousSeries
                )
            }
        }

        val nobitexTask = async {
            fetchNobitex(symbol, timeframe, forceRefresh)
        }

        listOf(binanceTask.await(), nobitexTask.await())
    }

    suspend fun analyzeExchange(
        symbol: String,
        timeframe: String,
        exchange: String,
        forceRefresh: Boolean = false
    ): ExchangeAnalysis = when (exchange) {
        "Binance" -> fetchExchange("Binance", symbol, timeframe) { previousSeries ->
            // The cached production path is bootstrapped in fetchExchange; without a
            // persistent cache, retain the repository's lightweight 200-candle fallback.
            candleRepository.getBinanceCandles(
                symbol, timeframe, 200, forceRefresh, previousSeries
            )
        }
        "Nobitex" -> fetchNobitex(symbol, timeframe, forceRefresh)
        else -> error("صرافی پشتیبانی نمی‌شود: $exchange")
    }

    private suspend fun fetchNobitex(
        symbol: String,
        timeframe: String,
        forceRefresh: Boolean
    ): ExchangeAnalysis {
        val previous = nobitexCache?.load(symbol, timeframe)
        return try {
            val series = candleRepository.getNobitexCandles(
                symbol = symbol,
                interval = timeframe,
                previousSeries = previous?.series,
                forceRefresh = forceRefresh
            )
            val now = System.currentTimeMillis()
            val completed = nobitexSignalEngine.closedCandles(series.candles, now)
            val analysisCandles = latestContiguousCandles(completed, timeframe)
            val previousCompleted = previous?.let {
                latestContiguousCandles(
                    nobitexSignalEngine.closedCandles(it.series.candles, now), timeframe
                )
            }
            val unchanged = previous != null && previousCompleted == analysisCandles
            val signal = if (unchanged) previous?.signal
                else if (analysisCandles.size < 60) null
                else nobitexSignalEngine.analyze(analysisCandles, now)
            val lastCloseTime = completed.lastOrNull()?.closeTime
            val analysisError = when {
                analysisCandles.size < 60 ->
                    "آخرین بخش پیوسته فقط ${analysisCandles.size} کندل بسته‌شده دارد؛ برای تحلیل معتبر حداقل ۶۰ کندل پیوسته لازم است."
                series.quality.missingIntervals > 0 || series.quality.irregularGaps > 0 ->
                    "در تاریخچه گپ وجود دارد؛ سیگنال فقط با آخرین بخش پیوسته داده محاسبه شده است."
                signal == null ->
                    "۶۰ کندل یا بیشتر دریافت شد، اما محاسبه یکی از اندیکاتورها نتیجه معتبر نداد."
                else -> null
            }
            val result = ExchangeAnalysis(
                exchange = "Nobitex",
                symbol = symbol,
                timeframe = timeframe,
                candles = series.candles,
                signal = signal,
                lastCandleTime = lastCloseTime,
                dataQuality = series.quality,
                error = analysisError
            )
            nobitexCache?.save(
                NobitexAnalysisSnapshot(
                    series = series,
                    signal = signal,
                    lastAnalyzedCloseTime = lastCloseTime
                )
            )
            result
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            if (previous != null) {
                ExchangeAnalysis(
                    exchange = "Nobitex",
                    symbol = symbol,
                    timeframe = timeframe,
                    candles = previous.series.candles,
                    signal = previous.signal,
                    lastCandleTime = previous.lastAnalyzedCloseTime,
                    dataQuality = previous.series.quality,
                    error = "به‌روزرسانی جدید انجام نشد؛ آخرین تحلیل ذخیره‌شده نمایش داده می‌شود. ${error.message.orEmpty()}"
                )
            } else {
                ExchangeAnalysis(
                    exchange = "Nobitex",
                    symbol = symbol,
                    timeframe = timeframe,
                    candles = emptyList(),
                    signal = null,
                    lastCandleTime = null,
                    error = error.message ?: "خطای نامشخص در دریافت داده"
                )
            }
        }
    }

    private suspend fun fetchExchange(
        exchange: String,
        symbol: String,
        timeframe: String,
        fetch: suspend (CandleSeries?) -> CandleSeries
    ): ExchangeAnalysis {
        // Binance owns a separate persisted series and signal snapshot.
        val previous = if (exchange == "Binance") binanceCache?.load(symbol, timeframe) else null
        return try {
            // Bootstrap not only an empty cache but also an older cache created by
            // the former 200-candle first-load behavior. A cache that already covers the
            // six-month window continues through the normal incremental update path.
            val bootstrapRequest = if (binanceCache != null) {
                buildBinanceInitialHistoryRequest(
                    symbol = symbol,
                    timeframe = timeframe,
                    nowMillis = System.currentTimeMillis()
                )
            } else null
            val needsBootstrap = bootstrapRequest != null &&
                shouldBootstrapBinanceHistory(previous?.series, bootstrapRequest)
            val series = if (needsBootstrap) {
                historicalCandleRepository.fetch(bootstrapRequest!!).toBinanceCandleSeries()
            } else {
                fetch(previous?.series)
            }
            val now = System.currentTimeMillis()
            val completedCandles = binanceSignalEngine.closedCandles(series.candles, now)
            val analysisCandles = latestContiguousCandles(completedCandles, timeframe)
            val previousCompleted = previous?.let {
                latestContiguousCandles(
                    binanceSignalEngine.closedCandles(it.series.candles, now), timeframe
                )
            }
            val unchanged = previous != null && previousCompleted == analysisCandles
            val signal = if (unchanged) previous?.signal
                else if (analysisCandles.size < 60) null
                else binanceSignalEngine.analyze(analysisCandles, now)
            val analysisError = when {
                analysisCandles.size < 60 ->
                    "آخرین بخش پیوسته فقط ${analysisCandles.size} کندل بسته‌شده دارد؛ برای تحلیل معتبر حداقل ۶۰ کندل پیوسته لازم است."
                series.quality.missingIntervals > 0 || series.quality.irregularGaps > 0 ->
                    "در تاریخچه گپ وجود دارد؛ سیگنال فقط با آخرین بخش پیوسته داده محاسبه شده است."
                signal == null ->
                    "۶۰ کندل یا بیشتر دریافت شد، اما محاسبه یکی از اندیکاتورها نتیجه معتبر نداد."
                else -> null
            }
            val result = ExchangeAnalysis(
                exchange = exchange,
                symbol = symbol,
                timeframe = timeframe,
                candles = series.candles,
                signal = signal,
                lastCandleTime = completedCandles.lastOrNull()?.closeTime,
                dataQuality = series.quality,
                error = analysisError
            )
            if (exchange == "Binance") {
                binanceCache?.save(
                    NobitexAnalysisSnapshot(
                        series = series,
                        signal = signal,
                        lastAnalyzedCloseTime = completedCandles.lastOrNull()?.closeTime
                    )
                )
            }
            result
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            if (previous != null) {
                ExchangeAnalysis(
                    exchange = exchange,
                    symbol = symbol,
                    timeframe = timeframe,
                    candles = previous.series.candles,
                    signal = previous.signal,
                    lastCandleTime = previous.lastAnalyzedCloseTime,
                    dataQuality = previous.series.quality,
                    error = "به‌روزرسانی جدید انجام نشد؛ آخرین تحلیل ذخیره‌شده نمایش داده می‌شود. ${error.message.orEmpty()}"
                )
            } else {
                ExchangeAnalysis(
                    exchange = exchange,
                    symbol = symbol,
                    timeframe = timeframe,
                    candles = emptyList(),
                    signal = null,
                    lastCandleTime = null,
                    error = error.message ?: "خطای نامشخص در دریافت داده"
                )
            }
        }
    }
}
