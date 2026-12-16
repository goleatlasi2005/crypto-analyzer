package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoricalHistoryImporterTest {
    @Test
    fun binanceKeepsSixMonthsAndNobitexUsesRequestedPerTimeframeRanges() {
        val day = 24L * 60L * 60L * 1_000L
        val range = HistoricalDateRange(0L, 20L * day)
        val requests = HistoricalHistoryImporter().buildRequests(range)

        assertEquals(24, requests.size)
        assertEquals(12, requests.count { it.exchange == HistoricalExchange.BINANCE })
        assertEquals(12, requests.count { it.exchange == HistoricalExchange.NOBITEX })
        assertEquals(setOf("BTC", "ETH"), requests.map { it.symbol }.toSet())
        assertEquals(setOf("5m", "15m", "30m", "1h", "4h", "1d"), requests.map { it.timeframe }.toSet())
        assertEquals(24, requests.map { Triple(it.exchange, it.symbol, it.timeframe) }.toSet().size)

        val binance = requests.filter { it.exchange == HistoricalExchange.BINANCE }
        assertTrue(binance.all { it.startTimeMillis == range.startTimeMillis })
        assertTrue(binance.all { it.endTimeExclusiveMillis == range.endTimeExclusiveMillis })

        val nobitexShort = requests.filter {
            it.exchange == HistoricalExchange.NOBITEX && it.timeframe in NOBITEX_SHORT_TIMEFRAMES
        }
        assertEquals(6, nobitexShort.size)
        assertTrue(nobitexShort.all { it.startTimeMillis == range.endTimeExclusiveMillis - 7L * day })
        assertTrue(nobitexShort.all { it.endTimeExclusiveMillis == range.endTimeExclusiveMillis })

        val nobitexLong = requests.filter {
            it.exchange == HistoricalExchange.NOBITEX && it.timeframe !in NOBITEX_SHORT_TIMEFRAMES
        }
        assertEquals(6, nobitexLong.size)
        assertTrue(nobitexLong.all { it.startTimeMillis == range.startTimeMillis })
        assertTrue(nobitexLong.all { it.endTimeExclusiveMillis == range.endTimeExclusiveMillis })
    }
}
