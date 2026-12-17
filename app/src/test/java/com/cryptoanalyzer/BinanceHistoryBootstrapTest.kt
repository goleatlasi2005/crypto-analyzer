package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BinanceHistoryBootstrapTest {
    @Test
    fun initialRequestUsesSixCalendarMonthsAndBinanceOnly() {
        val now = 1_797_000_000_000L
        val request = buildBinanceInitialHistoryRequest("BTC", "5m", now)
        val expected = HistoricalDateRange.lastSixCalendarMonths(now)

        assertEquals(HistoricalExchange.BINANCE, request.exchange)
        assertEquals("BTC", request.symbol)
        assertEquals("5m", request.timeframe)
        val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue("5m")
        assertEquals((expected.startTimeMillis / interval) * interval, request.startTimeMillis)
        assertEquals(now, request.endTimeExclusiveMillis)
    }

    @Test
    fun datasetIsConvertedToPersistableCandleSeriesWithQuality() {
        val request = buildBinanceInitialHistoryRequest("ETH", "1h", 1_797_000_000_000L)
        val candle = Candle(
            openTime = request.startTimeMillis,
            open = 100.0,
            high = 105.0,
            low = 95.0,
            close = 102.0,
            volume = 12.0,
            closeTime = request.startTimeMillis + 3_599_999L
        )
        val dataset = HistoricalCandleDataset(
            request = request,
            candles = listOf(candle),
            quality = HistoricalDataQuality(
                rawCandlesReceived = 3,
                duplicateCandlesRemoved = 1,
                invalidCandlesRemoved = 1,
                unfinishedCandlesRemoved = 0,
                missingIntervals = 2,
                irregularGaps = 1,
                pagesFetched = 2,
                firstCandleOpenTime = candle.openTime,
                lastCandleOpenTime = candle.openTime
            )
        )

        val series = dataset.toBinanceCandleSeries()

        assertEquals("ETH", series.symbol)
        assertEquals("1h", series.interval)
        assertEquals(listOf(candle), series.candles)
        assertEquals(3, series.quality.rawCandlesReceived)
        assertEquals(1, series.quality.duplicateCandlesRemoved)
        assertEquals(1, series.quality.invalidCandlesRemoved)
        assertEquals(2, series.quality.missingIntervals)
        assertEquals(1, series.quality.irregularGaps)
    }

    @Test
    fun nobitexDatasetCannotEnterBinanceSeries() {
        val request = HistoricalCandleRequest(
            exchange = HistoricalExchange.NOBITEX,
            symbol = "BTC",
            timeframe = "1h",
            startTimeMillis = 0L,
            endTimeExclusiveMillis = 3_600_000L
        )
        val dataset = HistoricalCandleDataset(
            request = request,
            candles = emptyList(),
            quality = HistoricalDataQuality(0, 0, 0, 0, 0, 0, 0, null, null)
        )

        assertThrows(IllegalArgumentException::class.java) {
            dataset.toBinanceCandleSeries()
        }
    }
    @Test
    fun shortLegacyCacheRequiresSixMonthBootstrap() {
        val request = buildBinanceInitialHistoryRequest("BTC", "5m", 1_797_000_000_000L)
        val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue("5m")
        val legacy = CandleSeries(
            symbol = "BTC",
            interval = "5m",
            candles = listOf(
                Candle(
                    openTime = request.endTimeExclusiveMillis - 200L * interval,
                    open = 100.0,
                    high = 101.0,
                    low = 99.0,
                    close = 100.0,
                    volume = 1.0,
                    closeTime = request.endTimeExclusiveMillis - 199L * interval - 1L
                )
            )
        )

        assertTrue(shouldBootstrapBinanceHistory(legacy, request))
    }

    @Test
    fun completeSixMonthCacheUsesIncrementalPath() {
        val request = buildBinanceInitialHistoryRequest("ETH", "1h", 1_797_000_000_000L)
        val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue("1h")
        val complete = CandleSeries(
            symbol = "ETH",
            interval = "1h",
            candles = listOf(
                Candle(
                    openTime = request.startTimeMillis,
                    open = 100.0,
                    high = 101.0,
                    low = 99.0,
                    close = 100.0,
                    volume = 1.0,
                    closeTime = request.startTimeMillis + interval - 1L
                )
            )
        )

        assertFalse(shouldBootstrapBinanceHistory(complete, request))
    }

}
