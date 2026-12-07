package com.cryptoanalyzer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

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
    suspend fun analyze(symbol: String, timeframe: String): List<ExchangeAnalysis> = coroutineScope {
        val binanceTask = async {
            fetch("Binance", symbol, timeframe) {
                candleRepository.getBinanceCandles(symbol, timeframe, 200)
            }
        }
        val nobitexTask = async {
            fetch("Nobitex", symbol, timeframe) {
                candleRepository.getNobitexCandles(symbol, timeframe, 200)
            }
        }
        listOf(binanceTask.await(), nobitexTask.await())
    }

    private suspend fun fetch(
        exchange: String,
        symbol: String,
        timeframe: String,
        load: suspend () -> CandleSeries
    ): ExchangeAnalysis = try {
        val series = load()
        ExchangeAnalysis(
            exchange = exchange,
            symbol = symbol,
            timeframe = timeframe,
            candles = series.candles,
            signal = SignalEngine.analyze(series.candles)
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        ExchangeAnalysis(
            exchange = exchange,
            symbol = symbol,
            timeframe = timeframe,
            candles = emptyList(),
            signal = null,
            error = error.message ?: "خطا در دریافت داده"
        )
    }
}
