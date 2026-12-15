package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class TrendEngineTest {
    private fun series(size: Int, closeAt: (Int) -> Double): List<Candle> =
        (0 until size).map { index ->
            val close = closeAt(index)
            Candle(
                openTime = index * 60_000L,
                open = close,
                high = close + 1.0,
                low = close - 1.0,
                close = close,
                volume = 100.0,
                closeTime = (index + 1) * 60_000L
            )
        }

    @Test
    fun sustainedRisingMarketIsClassifiedBullish() {
        val result = TrendEngine.analyze(series(200) { 100.0 + it * 0.5 })
        assertEquals(TrendDirection.BULLISH, result.direction)
        assertTrue(result.score > 0)
    }

    @Test
    fun sustainedFallingMarketIsClassifiedBearish() {
        val result = TrendEngine.analyze(series(200) { 200.0 - it * 0.5 })
        assertEquals(TrendDirection.BEARISH, result.direction)
        assertTrue(result.score < 0)
    }

    @Test
    fun flatRangeIsClassifiedNeutral() {
        val result = TrendEngine.analyze(series(200) { 100.0 + sin(it / 4.0) * 0.15 })
        assertEquals(TrendDirection.NEUTRAL, result.direction)
    }

    @Test
    fun insufficientHistoryIsNotMisreportedAsNeutral() {
        val result = TrendEngine.analyze(series(99) { 100.0 + it })
        assertEquals(TrendDirection.INSUFFICIENT_DATA, result.direction)
        assertEquals(TrendStrength.NOT_AVAILABLE, result.strength)
    }

    @Test
    fun analysisTimestampComesFromLatestClosedCandle() {
        val candles = series(150) { 100.0 + it * 0.1 }
        val result = TrendEngine.analyze(candles)
        assertEquals(candles.last().closeTime, result.lastCandleTime)
    }
}
