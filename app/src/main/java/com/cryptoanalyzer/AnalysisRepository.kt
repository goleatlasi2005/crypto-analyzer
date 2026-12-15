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
        ExchangeAnalysis(
            exchange = exchange,
            symbol = symbol,
            timeframe = timeframe,
            candles = series.candles,
            signal = SignalEngine.analyze(series.candles, now),
            lastCandleTime = completedCandles.lastOrNull()?.closeTime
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
