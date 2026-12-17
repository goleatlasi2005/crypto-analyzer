package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Test

class TimeframeRefreshSchedulerTest {
    @Test
    fun overdueRefreshRunsImmediatelyInsteadOfSkippingTheMissedCandle() {
        val interval = 5L * 60L * 1_000L
        val lastCandleOpen = 12L * 60L * 60_000L
        val now = lastCandleOpen + interval + 8_000L
        assertEquals(
            1L,
            nextTimeframeRefreshDelayMillis("5m", now, lastCandleOpen)
        )
    }

    @Test
    fun refreshStillWaitsUntilFiveSecondsAfterKnownCandleBoundary() {
        val interval = 5L * 60L * 1_000L
        val lastCandleOpen = 12L * 60L * 60_000L
        val now = lastCandleOpen + interval - 2_000L
        assertEquals(
            7_000L,
            nextTimeframeRefreshDelayMillis("5m", now, lastCandleOpen)
        )
    }

    @Test
    fun fiveMinuteRefreshRunsFiveSecondsAfterNextBoundary() {
        val now = 12L * 60L * 60_000L
        assertEquals(
            5L * 60_000L + 5_000L,
            nextTimeframeRefreshDelayMillis("5m", now)
        )
    }

    @Test
    fun fifteenMinuteRefreshRunsFiveSecondsAfterNextBoundary() {
        val now = 10L * 60L * 60_000L
        assertEquals(
            15L * 60_000L + 5_000L,
            nextTimeframeRefreshDelayMillis("15m", now)
        )
    }

    @Test
    fun exchangeCandleOffsetIsPreservedForRefreshScheduling() {
        val hour = 60L * 60_000L
        val now = 10L * hour + 31L * 60_000L
        val lastCandleOpen = 10L * hour + 30L * 60_000L
        assertEquals(
            59L * 60_000L + 5_000L,
            nextTimeframeRefreshDelayMillis("1h", now, lastCandleOpen)
        )
    }

    @Test
    fun dailyExchangeOffsetIsPreservedForRefreshScheduling() {
        val day = 24L * 60L * 60_000L
        val offset = 20L * 60L * 60_000L + 30L * 60_000L
        val now = day + offset + 10_000L
        val lastCandleOpen = offset
        assertEquals(
            day - 10_000L + 5_000L,
            nextTimeframeRefreshDelayMillis("1d", now, lastCandleOpen)
        )
    }
}
