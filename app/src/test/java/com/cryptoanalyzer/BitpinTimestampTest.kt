package com.cryptoanalyzer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class BitpinTimestampTest {
    @Test
    fun dailyCandleUsesTsInsteadOfOffsetTimeField() {
        val item = JSONObject()
            .put("ts", 1_796_761_800.0)
            .put("time", 1_796_848_200_000L)

        assertEquals(1_796_761_800_000L, bitpinOpenTimeMillis(item, "1d"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun dailyCandleWithoutTsRejectsUnreliableTimeFallback() {
        val item = JSONObject().put("time", 1_796_848_200_000L)
        bitpinOpenTimeMillis(item, "1d")
    }

    @Test
    fun intradayCandleCanUseMillisecondTimeFallbackWhenTsIsAbsent() {
        val item = JSONObject().put("time", 1_796_761_800_000L)
        assertEquals(1_796_761_800_000L, bitpinOpenTimeMillis(item, "5m"))
    }
}
