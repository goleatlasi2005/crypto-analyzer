package com.cryptoanalyzer

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException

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
    private val candleRepository: CandleRepository = CandleRepository()
) {
    suspend fun analyze(
        symbol: String,
        timeframe: String,
        forceRefresh: Boolean = false
    ): List<ExchangeAnalysis> = coroutineScope {
        val binanceTask = async {
            fetchExchange("Binance", symbol, timeframe) {
                candleRepository.getBinanceCandles(symbol, timeframe, 200, forceRefresh)
            }
        }

        val nobitexTask = async {
            fetchExchange("Nobitex", symbol, timeframe) {
                candleRepository.getNobitexCandles(symbol, timeframe, 200, forceRefresh)
            }
        }

        listOf(binanceTask.await(), nobitexTask.await())
    }

    private suspend fun fetchExchange(
        exchange: String,
        symbol: String,
        timeframe: String,
        fetch: suspend () -> CandleSeries
    ): ExchangeAnalysis = try {
        val series = fetch()
        val now = System.currentTimeMillis()
        val completedCandles = SignalEngine.closedCandles(series.candles, now)
        val signal = SignalEngine.analyze(series.candles, now)
        val analysisError = when {
            completedCandles.size < 60 ->
                "داده دریافت شد، اما فقط ${completedCandles.size} کندل بسته‌شده معتبر وجود دارد؛ حداقل ۶۰ کندل لازم است."
            signal == null ->
                "۶۰ کندل یا بیشتر دریافت شد، اما محاسبه یکی از اندیکاتورها نتیجه معتبر نداد."
            else -> null
        }
        ExchangeAnalysis(
            exchange = exchange,
            symbol = symbol,
            timeframe = timeframe,
            candles = series.candles,
            signal = signal,
            lastCandleTime = completedCandles.lastOrNull()?.closeTime,
            dataQuality = series.quality,
            error = analysisError
        )
    } catch (error: Throwable) {
        if (error is CancellationException) throw error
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
