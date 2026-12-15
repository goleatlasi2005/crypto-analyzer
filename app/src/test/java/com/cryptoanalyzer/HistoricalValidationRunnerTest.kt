package com.cryptoanalyzer

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoricalValidationRunnerTest {
    @Test
    fun auditsCsvAndRunsBacktestForContiguousHistory() = runBlocking {
        val directory = Files.createTempDirectory("historical-validation").toFile()
        try {
            val now = System.currentTimeMillis()
            val range = HistoricalDateRange.lastSixCalendarMonths(now)
            val request = HistoricalCandleRequest(
                HistoricalExchange.BINANCE, "BTC", "5m",
                range.startTimeMillis, range.endTimeExclusiveMillis
            )
            val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue("5m")
            val first = ((range.endTimeExclusiveMillis - 220L * interval) / interval) * interval
            val file = HistoricalDatasetStore(directory).fileFor(request)
            file.parentFile?.mkdirs()
            file.bufferedWriter().use { writer ->
                writer.appendLine("open_time_utc_ms,close_time_utc_ms,open,high,low,close,volume")
                repeat(220) { index ->
                    val close = 100.0 + index * 0.1
                    val openTime = first + index * interval
                    writer.appendLine(
                        listOf(
                            openTime, openTime + interval - 1L,
                            close, close + 0.5, close - 0.5, close, 100.0
                        ).joinToString(",")
                    )
                }
            }

            val report = HistoricalValidationRunner().run(directory)
            val btc = report.series.first {
                it.exchange == HistoricalExchange.BINANCE &&
                    it.symbol == "BTC" && it.timeframe == "5m"
            }
            assertEquals(220, btc.actualCandles)
            assertEquals(0, btc.missingIntervals)
            assertEquals(0, btc.irregularGaps)
            assertNotNull(btc.backtest)
            assertTrue(btc.backtest!!.evaluatedSamples > 0)
            assertEquals(24, report.series.size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun doesNotBacktestAcrossLargeHistoricalGaps() = runBlocking {
        val directory = Files.createTempDirectory("historical-validation-gap").toFile()
        try {
            val range = HistoricalDateRange.lastSixCalendarMonths(System.currentTimeMillis())
            val request = HistoricalCandleRequest(
                HistoricalExchange.BINANCE, "BTC", "5m",
                range.startTimeMillis, range.endTimeExclusiveMillis
            )
            val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue("5m")
            val first = ((range.endTimeExclusiveMillis - 240L * interval) / interval) * interval
            val file = HistoricalDatasetStore(directory).fileFor(request)
            file.bufferedWriter().use { writer ->
                writer.appendLine("open_time_utc_ms,close_time_utc_ms,open,high,low,close,volume")
                repeat(220) { index ->
                    val adjusted = if (index >= 110) index + 20 else index
                    val close = 100.0 + index * 0.1
                    val openTime = first + adjusted * interval
                    writer.appendLine(
                        listOf(
                            openTime, openTime + interval - 1L,
                            close, close + 0.5, close - 0.5, close, 100.0
                        ).joinToString(",")
                    )
                }
            }

            val report = HistoricalValidationRunner().run(directory)
            val btc = report.series.first {
                it.exchange == HistoricalExchange.BINANCE &&
                    it.symbol == "BTC" && it.timeframe == "5m"
            }
            assertTrue(btc.missingIntervals > 0)
            assertEquals(null, btc.backtest)
        } finally {
            directory.deleteRecursively()
        }
    }
}
