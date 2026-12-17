package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Test

class SignalGapIsolationTest {
    private val interval = 5L * 60L * 1_000L

    private fun candle(index: Int): Candle {
        val price = 100.0 + index * 0.1
        val openTime = index * interval
        return Candle(
            openTime = openTime,
            open = price,
            high = price + 1.0,
            low = price - 1.0,
            close = price,
            volume = 10.0,
            closeTime = openTime + interval - 1L
        )
    }

    @Test
    fun latestContiguousCandlesStopsAtTheMostRecentGap() {
        val history = (0 until 40).map(::candle) +
            (41 until 111).map(::candle)

        val latestRun = latestContiguousCandles(history, "5m")

        assertEquals(70, latestRun.size)
        assertEquals(41L * interval, latestRun.first().openTime)
        assertEquals(110L * interval, latestRun.last().openTime)
    }

    @Test
    fun fewerThanSixtyCandlesAfterGapCannotPassSignalWarmup() {
        val history = (0 until 100).map(::candle) +
            (102 until 150).map(::candle)

        val latestRun = latestContiguousCandles(history, "5m")

        assertEquals(48, latestRun.size)
        // AnalysisRepository checks this threshold before invoking either engine.
        assertEquals(false, latestRun.size >= 60)
    }
}
