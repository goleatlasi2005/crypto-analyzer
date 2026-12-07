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
        val serverTime = series.serverTimeMillis
        ExchangeAnalysis(
            exchange = exchange,
            symbol = symbol,
            timeframe = timeframe,
            candles = series.candles,
            signal = serverTime?.let { SignalEngine.analyze(series.candles, it) },
            error = if (serverTime == null) "زمان سرور دریافت نشد؛ سیگنال برای جلوگیری از خطای زمانی غیرفعال شد" else null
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
