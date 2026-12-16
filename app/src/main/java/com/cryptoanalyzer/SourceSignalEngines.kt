package com.cryptoanalyzer

/**
 * Each exchange gets its own engine facade and receives only that exchange's
 * candle series. SignalEngine contains the stateless indicator/scoring formula;
 * no candles, indicators, scores, or signal state are shared between sources.
 */
internal class BinanceSignalEngine {
    fun closedCandles(candles: List<Candle>, nowMillis: Long): List<Candle> =
        SignalEngine.closedCandles(candles, nowMillis)

    fun analyze(candles: List<Candle>, nowMillis: Long): TradingSignal? =
        SignalEngine.analyze(candles, nowMillis)
}

internal class NobitexSignalEngine {
    fun closedCandles(candles: List<Candle>, nowMillis: Long): List<Candle> =
        SignalEngine.closedCandles(candles, nowMillis)

    fun analyze(candles: List<Candle>, nowMillis: Long): TradingSignal? =
        SignalEngine.analyze(candles, nowMillis)
}
