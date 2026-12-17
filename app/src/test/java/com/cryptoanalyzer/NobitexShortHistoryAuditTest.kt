package com.cryptoanalyzer

import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NobitexShortHistoryAuditTest {
    @Test
    fun shortNobitexTimeframesAreAuditedAgainstOneWeekNotSixMonths() = runBlocking {
        val directory = Files.createTempDirectory("nobitex-short-audit").toFile()
        try {
            val report = HistoricalValidationRunner().run(directory)
            val row = report.series.first {
                it.exchange == HistoricalExchange.NOBITEX &&
                    it.symbol == "BTC" && it.timeframe == "5m"
            }
            val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue("5m")
            val start = maxOf(
                report.range.startTimeMillis,
                report.range.endTimeExclusiveMillis - NOBITEX_SHORT_LOOKBACK_MILLIS
            )
            val first = ((start + interval - 1L) / interval) * interval
            val last = ((report.range.endTimeExclusiveMillis - interval) / interval) * interval
            val expected = if (last < first) 0 else ((last - first) / interval + 1L).toInt()

            assertEquals(expected, row.expectedCandles)
            assertTrue(row.expectedCandles in 2_000..2_016)
        } finally {
            directory.deleteRecursively()
        }
    }
}
