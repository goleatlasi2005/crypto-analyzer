package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IndicatorCorrectionsTest {
    private fun candle(
        index: Int,
        high: Double,
        low: Double,
        close: Double,
        closeTime: Long = index.toLong()
    ) = Candle(
        openTime = closeTime - 1,
        open = close,
        high = high,
        low = low,
        close = close,
        volume = 1.0,
        closeTime = closeTime
    )

    @Test
    fun atrUsesWilderSmoothingAfterInitialAverage() {
        val candles = listOf(
            candle(0, 2.0, 0.0, 1.0),
            candle(1, 5.0, 1.0, 4.0),
            candle(2, 8.0, 3.0, 7.0)
        )
        val atr = TechnicalIndicators.atr(candles, period = 2)
        assertNull(atr[0])
        assertEquals(3.0, atr[1]!!, 1e-9)
        assertEquals(4.0, atr[2]!!, 1e-9)
    }

    @Test
    fun ichimokuShiftsCloudForwardAndChikouBackward() {
        val candles = (0..5).map { index ->
            candle(index, index * 2.0 + 2.0, index * 2.0, index + 0.5)
        }
        val points = AdvancedIndicators.ichimoku(
            candles = candles,
            tenkanPeriod = 1,
            kijunPeriod = 2,
            senkouBPeriod = 3,
            displacement = 2
        )
        assertNull(points[1].senkouA)
        assertEquals(4.5, points[4].senkouA!!, 1e-9)
        assertEquals(3.0, points[4].senkouB!!, 1e-9)
        assertEquals(3.5, points[1].chikou!!, 1e-9)
        assertNull(points[4].chikou)
    }

    @Test
    fun signalInputExcludesStillOpenCandles() {
        val candles = listOf(
            candle(0, 2.0, 0.0, 1.0, closeTime = 100),
            candle(1, 3.0, 1.0, 2.0, closeTime = 200),
            candle(2, 4.0, 2.0, 3.0, closeTime = 300)
        )
        val closed = SignalEngine.closedCandles(candles, nowMillis = 250)
        assertEquals(listOf(100L, 200L), closed.map { it.closeTime })
    }

    @Test
    fun signalDoesNotRunWithFewerThanSixtyClosedCandles() {
        val candles = (0 until 60).map { index ->
            candle(index, index + 2.0, index.toDouble(), index + 1.0, closeTime = index + 1L)
        }
        assertNull(SignalEngine.analyze(candles, nowMillis = 60L))
    }

    @Test
    fun closedCandlesAreSortedDeduplicatedAndValidated() {
        val later = candle(2, 5.0, 2.0, 4.0, closeTime = 30)
        val earlier = candle(1, 4.0, 1.0, 3.0, closeTime = 20)
        val duplicate = later.copy(close = 4.5, open = 4.5)
        val malformed = candle(3, 2.0, 4.0, 3.0, closeTime = 40)

        val result = SignalEngine.closedCandles(
            listOf(later, malformed, earlier, duplicate),
            nowMillis = 100L
        )

        assertEquals(listOf(20L, 30L), result.map { it.closeTime })
        assertEquals(4.5, result.last().close, 1e-9)
    }

    @Test
    fun supportResistanceIgnoresTheStillOpenLastCandle() {
        val candles = (0 until 80).map { index ->
            candle(
                index = index,
                high = index + 3.0,
                low = index + 1.0,
                close = index + 2.0,
                closeTime = index + 1L
            )
        }

        val withOpenCandle = SupportResistanceEngine.analyze(candles, nowMillis = 80L)
        val withoutOpenCandle = SupportResistanceEngine.analyze(candles.dropLast(1), nowMillis = 80L)

        assertEquals(withoutOpenCandle, withOpenCandle)
    }
}
