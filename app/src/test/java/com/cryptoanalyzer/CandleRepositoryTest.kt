package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandleRepositoryTest {
    @Test
    fun liveParserFiltersHalfOpenRangeDeduplicatesAndReportsGaps() {
        val json = """[
            {"ts":0,"open":"10","high":"12","low":"9","close":"11","volume":"5"},
            {"ts":0,"open":"10","high":"13","low":"9","close":"12","volume":"6"},
            {"ts":300,"open":"12","high":"13","low":"11","close":"12.5","volume":"4"},
            {"ts":600,"open":"13","high":"12","low":"12","close":"13.5","volume":"3"},
            {"ts":900,"open":"15","high":"16","low":"14","close":"15","volume":"1"}
        ]"""
        val result = parseBitpinCandles(
            json, "BTC", "5m", startTimeMillis = 0L, endTimeExclusiveMillis = 900_000L
        )
        assertEquals(listOf(0L, 300_000L), result.candles.map { it.openTime })
        assertEquals(1, result.quality.duplicateCandlesRemoved)
        assertEquals(1, result.quality.invalidCandlesRemoved)
        assertEquals(1, result.quality.outOfRangeCandlesRemoved)
        assertEquals(0, result.quality.missingIntervals)
    }

    @Test
    fun liveParserCountsMissingIntervalsWithoutCreatingCandles() {
        val json = """[
            {"ts":0,"open":"10","high":"12","low":"9","close":"11","volume":"5"},
            {"ts":600,"open":"12","high":"13","low":"11","close":"12.5","volume":"4"}
        ]"""
        val result = parseBitpinCandles(
            json, "ETH", "5m", startTimeMillis = 0L, endTimeExclusiveMillis = 900_000L
        )
        assertEquals(2, result.candles.size)
        assertEquals(1, result.quality.missingIntervals)
        assertEquals(0, result.quality.irregularGaps)
    }

    @Test
    fun dailyParserRejectsAmbiguousTimeFallbackWhenTsIsMissing() {
        val json = """[{"time":1796848200000,"open":"10","high":"12","low":"9","close":"11","volume":"5"}]"""
        val result = runCatching {
            parseBitpinCandles(
                json, "BTC", "1d", startTimeMillis = 0L, endTimeExclusiveMillis = Long.MAX_VALUE
            )
        }
        assertTrue(result.isFailure)
    }
}
