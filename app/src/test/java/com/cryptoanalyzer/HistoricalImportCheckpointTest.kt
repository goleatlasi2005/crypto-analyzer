package com.cryptoanalyzer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoricalImportCheckpointTest {
    @Test
    fun completedSeriesAndOriginalDateRangeSurviveReload() {
        val root = File.createTempFile("history-checkpoint", "test")
        assertTrue(root.delete())
        assertTrue(root.mkdirs())
        try {
            val first = HistoricalImportCheckpoint.loadOrCreate(root, 1_800_000_000_000L)
            val request = HistoricalCandleRequest(
                exchange = HistoricalExchange.BINANCE,
                symbol = "BTC",
                timeframe = "5m",
                startTimeMillis = first.range.startTimeMillis,
                endTimeExclusiveMillis = first.range.endTimeExclusiveMillis
            )
            assertFalse(first.isCompleted(request))
            first.markCompleted(request)

            val restored = HistoricalImportCheckpoint.loadOrCreate(root, 1_900_000_000_000L)
            assertEquals(first.range, restored.range)
            assertTrue(restored.isCompleted(request))
        } finally {
            root.deleteRecursively()
        }
    }
}
