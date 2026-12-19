package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Test

class SignalEngineRegimeTest {
    private fun candle(
        index: Int,
        open: Double = 100.0,
        high: Double = 101.0,
        low: Double = 99.0,
        close: Double = 100.0
    ) = Candle(
        openTime = index * 60_000L,
        open = open,
        high = high,
        low = low,
        close = close,
        volume = 10.0,
        closeTime = (index + 1) * 60_000L - 1L
    )

    @Test
    fun fibonacciAddsBullishScoreOnlyAfterSupportRejection() {
        val reaction = SignalEngine.fibonacciReactionScore(
            current = candle(10, open = 100.0, high = 102.0, low = 98.8, close = 101.2),
            previousClose = 100.5,
            level = 99.0,
            tolerance = 0.5
        )
        assertEquals(6, reaction)
    }

    @Test
    fun fibonacciDoesNotScoreMereProximityWithoutRejection() {
        val reaction = SignalEngine.fibonacciReactionScore(
            current = candle(10, open = 100.0, high = 101.2, low = 100.6, close = 100.8),
            previousClose = 100.5,
            level = 100.0,
            tolerance = 0.5
        )
        assertEquals(0, reaction)
    }

    @Test
    fun fibonacciAddsBearishScoreOnlyAfterResistanceRejection() {
        val reaction = SignalEngine.fibonacciReactionScore(
            current = candle(10, open = 100.8, high = 101.2, low = 98.8, close = 99.0),
            previousClose = 100.2,
            level = 101.0,
            tolerance = 0.5
        )
        assertEquals(-6, reaction)
    }

    @Test
    fun marketRegimeRequiresEmaAlignmentAndMeaningfulSlope() {
        val candles = (0 until 10).map { candle(it) }
        assertEquals(
            SignalEngine.MarketRegime.UPTREND,
            SignalEngine.classifyMarketRegime(
                candles = candles,
                atr = 2.0,
                ema20 = 105.0,
                ema50 = 103.0,
                previousEma20 = 104.0
            )
        )
        assertEquals(
            SignalEngine.MarketRegime.DOWNTREND,
            SignalEngine.classifyMarketRegime(
                candles = candles,
                atr = 2.0,
                ema20 = 95.0,
                ema50 = 97.0,
                previousEma20 = 96.0
            )
        )
        assertEquals(
            SignalEngine.MarketRegime.RANGE,
            SignalEngine.classifyMarketRegime(
                candles = candles,
                atr = 2.0,
                ema20 = 100.2,
                ema50 = 100.0,
                previousEma20 = 100.1
            )
        )
    }
}
