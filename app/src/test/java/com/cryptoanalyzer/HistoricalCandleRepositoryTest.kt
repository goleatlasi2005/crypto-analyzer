package com.cryptoanalyzer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HistoricalCandleRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val interval = 5 * 60_000L

    private fun candle(
        index: Int,
        close: Double = 100.0,
        closeTime: Long = (index + 1) * interval - 1L
    ) = Candle(
        openTime = index * interval,
        open = close,
        high = close + 1.0,
        low = close - 1.0,
        close = close,
        volume = 10.0,
        closeTime = closeTime
    )

    @Test
    fun sixMonthRangeUsesCalendarMonthsInUtc() {
        val now = 1_767_000_000_000L
        val range = HistoricalDateRange.lastSixCalendarMonths(now)
        val expected = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = now
            add(java.util.Calendar.MONTH, -6)
        }.timeInMillis

        assertEquals(expected, range.startTimeMillis)
        assertEquals(now, range.endTimeExclusiveMillis)
    }

    @Test
    fun validationRemovesDuplicatesInvalidAndUnfinishedCandlesAndCountsGaps() {
        val request = HistoricalCandleRequest(
            exchange = HistoricalExchange.BINANCE,
            symbol = "BTC",
            timeframe = "5m",
            startTimeMillis = 0L,
            endTimeExclusiveMillis = 10 * interval
        )
        val duplicate = candle(0, close = 100.2)
        val invalid = candle(3).copy(high = 90.0)
        val unfinished = candle(4, closeTime = 10_000_000L)
        val raw = listOf(
            candle(0), duplicate, candle(1), candle(3), invalid, unfinished
        )

        val dataset = HistoricalCandleRepository(
            nowMillis = { 5_000_000L },
            interPageDelayMillis = 0L
        ).buildDataset(request, raw, pages = 2, now = 5_000_000L)

        assertEquals(listOf(0L, interval, 3 * interval), dataset.candles.map { it.openTime })
        assertEquals(100.2, dataset.candles.first().close, 0.0)
        assertEquals(1, dataset.quality.duplicateCandlesRemoved)
        assertEquals(1, dataset.quality.invalidCandlesRemoved)
        assertEquals(1, dataset.quality.unfinishedCandlesRemoved)
        assertEquals(1, dataset.quality.missingIntervals)
        assertEquals(2, dataset.quality.pagesFetched)
    }

    @Test
    fun datasetsAreSavedSeparatelyByExchangeAndTimeframe() {
        val request = HistoricalCandleRequest(
            exchange = HistoricalExchange.NOBITEX,
            symbol = "ETH",
            timeframe = "1h",
            startTimeMillis = 0L,
            endTimeExclusiveMillis = 60 * 60_000L
        )
        val item = Candle(
            openTime = 0L,
            open = 10.0,
            high = 11.0,
            low = 9.0,
            close = 10.5,
            volume = 20.0,
            closeTime = 60 * 60_000L - 1L
        )
        val dataset = HistoricalCandleDataset(
            request = request,
            candles = listOf(item),
            quality = HistoricalDataQuality(1, 0, 0, 0, 0, 0, 1, 0L, 0L)
        )

        val file = HistoricalDatasetStore(temporaryFolder.root).save(dataset)

        assertTrue(file.exists())
        assertEquals("nobitex_ETH_1h.csv", file.name)
        assertTrue(file.readText().contains("open_time_utc_ms,close_time_utc_ms"))
        assertTrue(file.readText().contains("0,3599999,10.0,11.0,9.0,10.5,20.0"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedTimeframe() {
        HistoricalCandleRequest(
            exchange = HistoricalExchange.BINANCE,
            symbol = "BTC",
            timeframe = "2m",
            startTimeMillis = 0L,
            endTimeExclusiveMillis = interval
        )
    }
}
