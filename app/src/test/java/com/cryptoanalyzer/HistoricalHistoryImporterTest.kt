package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoricalHistoryImporterTest {
    @Test
    fun sixMonthPlanContainsEveryExchangeSymbolAndTimeframeCombination() {
        val range = HistoricalDateRange(
            startTimeMillis = 1_000L,
            endTimeExclusiveMillis = 2_000L
        )
        val requests = HistoricalHistoryImporter().buildRequests(range)

        assertEquals(24, requests.size)
        assertEquals(12, requests.count { it.exchange == HistoricalExchange.BINANCE })
        assertEquals(12, requests.count { it.exchange == HistoricalExchange.NOBITEX })
        assertEquals(setOf("BTC", "ETH"), requests.map { it.symbol }.toSet())
        assertEquals(setOf("5m", "15m", "30m", "1h", "4h", "1d"), requests.map { it.timeframe }.toSet())
        assertTrue(requests.all {
            it.startTimeMillis == range.startTimeMillis &&
                it.endTimeExclusiveMillis == range.endTimeExclusiveMillis
        })
        assertEquals(24, requests.map { Triple(it.exchange, it.symbol, it.timeframe) }.toSet().size)
    }
}
