package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NobitexIncrementalFetchTest {
    private val interval = 60_000L

    @Test
    fun firstFetchCoversEntireRequestedRangeInSafeChunks() {
        val ranges = buildNobitexFetchRanges(0L, interval * 1_000L, interval, emptyList())
        assertEquals(3, ranges.size)
        assertEquals(0L, ranges.first().startMillis)
        assertEquals(interval * 1_000L, ranges.last().endMillis)
        assertTrue(ranges.all { (it.endMillis - it.startMillis) / interval <= 450L })
    }

    @Test
    fun refreshFetchesOnlyTheTailWithOneCandleOverlap() {
        val cached = listOf(
            Candle(100L * interval, 1.0, 1.0, 1.0, 1.0, 1.0, 101L * interval - 1L),
            Candle(101L * interval, 1.0, 1.0, 1.0, 1.0, 1.0, 102L * interval - 1L)
        )
        val ranges = buildNobitexFetchRanges(99L * interval, 103L * interval, interval, cached)
        assertEquals(1, ranges.size)
        assertEquals(100L * interval, ranges.single().startMillis)
        assertEquals(103L * interval, ranges.single().endMillis)
    }

    @Test
    fun olderMissingPrefixIsBackfilledAndTailIsRefreshed() {
        val cached = listOf(
            Candle(20L * interval, 1.0, 1.0, 1.0, 1.0, 1.0, 21L * interval - 1L),
            Candle(21L * interval, 1.0, 1.0, 1.0, 1.0, 1.0, 22L * interval - 1L)
        )
        val ranges = buildNobitexFetchRanges(0L, 23L * interval, interval, cached)
        assertEquals(2, ranges.size)
        assertEquals(NobitexFetchRange(0L, 20L * interval), ranges.first())
        assertEquals(NobitexFetchRange(20L * interval, 23L * interval), ranges.last())
    }
}
