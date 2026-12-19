package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TradeSignalBacktestTest {
    private val interval = 5L * 60L * 1_000L
    private val config = TradeBacktestConfig(
        feeRatePerSide = 0.0,
        slippageRate = 0.0,
        maxHoldingCandles = 10
    )

    private fun candle(index: Int, high: Double = 100.5, low: Double = 99.5, open: Double = 100.0): Candle {
        val time = index * interval
        return Candle(
            openTime = time,
            closeTime = time + interval - 1L,
            open = open,
            high = maxOf(high, open),
            low = minOf(low, open),
            close = 100.0,
            volume = 10.0
        )
    }

    private fun buySignal(): TradingSignal = TradingSignal(
        type = SignalType.BUY,
        score = 50,
        entryPrice = 100.0,
        stopLoss = 99.0,
        takeProfit1 = 101.0,
        takeProfit2 = 102.0,
        reasons = emptyList()
    )

    private fun run(candles: List<Candle>): TradeBacktestResult =
        TradeSignalBacktest.evaluateWithSignalProvider(
            candles = candles,
            timeframe = "5m",
            config = config
        ) { prefix, _ ->
            if (prefix.size == 60) buySignal() else null
        }

    @Test
    fun entersAtNextCandleOpenAndClosesHalfAtEachTarget() {
        val candles = (0 until 60).map { candle(it) } +
            candle(60, high = 103.0, low = 99.5) +
            candle(61)

        val result = run(candles)

        assertEquals(1, result.tradeCount)
        assertEquals(100.0, result.trades.single().entryPrice, 0.000001)
        assertEquals(TradeExitReason.TAKE_PROFIT_1_AND_2, result.trades.single().exitReason)
        assertEquals(1.5, result.trades.single().netReturnPercent, 0.000001)
        assertEquals(1, result.takeProfit1Count)
        assertEquals(1, result.takeProfit2Count)
    }

    @Test
    fun stopIsAssumedBeforeTargetsWhenBothAreTouchedInOneCandle() {
        val candles = (0 until 60).map(::candle) +
            candle(60, high = 103.0, low = 98.0) +
            candle(61)

        val result = run(candles)

        assertEquals(1, result.tradeCount)
        assertEquals(TradeExitReason.STOP_LOSS, result.trades.single().exitReason)
        assertEquals(-1.0, result.trades.single().netReturnPercent, 0.000001)
    }

    @Test
    fun stopGapUsesWorseOpeningPriceRatherThanStopLevel() {
        val candles = (0 until 60).map(::candle) +
            candle(60) +
            candle(61, high = 100.5, low = 97.0, open = 98.0) +
            candle(62)

        val result = run(candles)

        assertEquals(1, result.tradeCount)
        assertEquals(-2.0, result.trades.single().netReturnPercent, 0.000001)
    }

    @Test
    fun aTradeDoesNotCrossAnUnfilledCandleGap() {
        val firstRun = (0 until 60).map(::candle)
        val secondRun = (61 until 122).map(::candle)
        val result = run(firstRun + secondRun)

        assertEquals(1, result.tradeCount)
        assertEquals(121L * interval, result.trades.single().entryTime)
    }

    @Test
    fun reportsBuyAndSellMetricsSeparately() {
        val sellSignal = TradingSignal(
            type = SignalType.SELL,
            score = 50,
            entryPrice = 100.0,
            stopLoss = 101.0,
            takeProfit1 = 99.0,
            takeProfit2 = 98.0,
            reasons = emptyList()
        )
        val candles = (0 until 60).map(::candle) +
            candle(60, high = 103.0, low = 99.5) +
            candle(61) + candle(62) +
            candle(63, high = 100.5, low = 97.0)

        val result = TradeSignalBacktest.evaluateWithSignalProvider(
            candles = candles,
            timeframe = "5m",
            config = config
        ) { prefix, _ ->
            when (prefix.size) {
                60 -> buySignal()
                63 -> sellSignal
                else -> null
            }
        }

        assertEquals(2, result.tradeCount)
        assertEquals(1, result.buyMetrics.tradeCount)
        assertEquals(100.0, result.buyMetrics.winRatePercent!!, 0.000001)
        assertEquals(1.5, result.buyMetrics.netReturnPercent, 0.000001)
        assertEquals(1, result.sellMetrics.tradeCount)
        assertEquals(100.0, result.sellMetrics.winRatePercent!!, 0.000001)
        assertEquals(1.5, result.sellMetrics.netReturnPercent, 0.000001)
    }

    @Test
    fun costsReduceNetReturn() {
        val withCosts = TradeSignalBacktest.evaluateWithSignalProvider(
            candles = (0 until 60).map(::candle) + candle(60, high = 103.0, low = 99.5) + candle(61),
            timeframe = "5m",
            config = TradeBacktestConfig(
                feeRatePerSide = 0.001,
                slippageRate = 0.001,
                maxHoldingCandles = 10
            )
        ) { prefix, _ -> if (prefix.size == 60) buySignal() else null }

        assertTrue(withCosts.trades.single().netReturnPercent < 1.5)
    }
}
