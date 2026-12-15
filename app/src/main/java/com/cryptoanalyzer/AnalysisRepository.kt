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
    val error: String? = null
)

class AnalysisRepository(
    private val candleRepository: CandleRepository = CandleRepository()
) {
    suspend fun analyze(
        symbol: String,
        timeframe: String
    ): List<ExchangeAnalysis> = coroutineScope {
        val binanceTask = async {
            runCatching {
                val series = candleRepository.getBinanceCandles(symbol, timeframe, 200)
                ExchangeAnalysis(
                    exchange = "Binance",
                    symbol = symbol,
                    timeframe = timeframe,
                    candles = series.candles,
                    signal = SignalEngine.analyze(series.candles)
                )
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                ExchangeAnalysis(
                    exchange = "Binance",
                    symbol = symbol,
                    timeframe = timeframe,
                    candles = emptyList(),
                    signal = null,
                    error = error.message ?: "خطای نامشخص در دریافت داده"
                )
            }
        }

        val nobitexTask = async {
            runCatching {
                val series = candleRepository.getNobitexCandles(symbol, timeframe, 200)
                ExchangeAnalysis(
                    exchange = "Nobitex",
                    symbol = symbol,
                    timeframe = timeframe,
                    candles = series.candles,
                    signal = SignalEngine.analyze(series.candles)
                )
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                ExchangeAnalysis(
                    exchange = "Nobitex",
                    symbol = symbol,
                    timeframe = timeframe,
                    candles = emptyList(),
                    signal = null,
                    error = error.message ?: "خطای نامشخص در دریافت داده"
                )
            }
        }

        listOf(binanceTask.await(), nobitexTask.await())
    }
}
