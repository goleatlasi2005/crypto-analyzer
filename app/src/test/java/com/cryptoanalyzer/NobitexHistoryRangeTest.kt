package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Test

class NobitexHistoryRangeTest {
    @Test
    fun shortTimeframesUseOneWeekDirectlyForAnalysis() {
        val now = 1_800_000_000_000L
        listOf("5m", "15m", "30m").forEach { timeframe ->
            val range = nobitexHistoryRange(timeframe, now)
            assertEquals(now - 7L * 24L * 60L * 60L * 1_000L, range.startTimeMillis)
            assertEquals(now, range.endTimeExclusiveMillis)
        }
    }

    @Test
    fun longTimeframesUseSixCalendarMonthsDirectlyForAnalysis() {
        val now = 1_800_000_000_000L
        listOf("1h", "4h", "1d").forEach { timeframe ->
            val range = nobitexHistoryRange(timeframe, now)
            val expected = HistoricalDateRange.lastSixCalendarMonths(now)
            assertEquals(expected.startTimeMillis, range.startTimeMillis)
            assertEquals(now, range.endTimeExclusiveMillis)
        }
    }
}
