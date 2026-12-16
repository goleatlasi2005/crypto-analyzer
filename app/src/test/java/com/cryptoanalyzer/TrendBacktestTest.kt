package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrendBacktestTest {
    private fun candles(size: Int, closeAt: (Int) -> Double): List<Candle> =
        (0 until size).map { index ->
            val close = closeAt(index)
            Candle(
                openTime = index * 60_000L,
                open = close,
                high = close + 0.8,
                low = close - 0.8,
                close = close,
                volume = 100.0,
                closeTime = (index + 1) * 60_000L - 1
            )
        }

    @Test
    fun evaluatesDeterministicUpwardHistoryAndReportsMetrics() {
        val history = candles(420) { 100.0 + it * 0.25 }
        val result = TrendBacktest.evaluate(
            history,
            TrendBacktestConfig(warmupCandles = 200, horizonCandles = 8)
        )

        assertTrue(result.candidateSamples > 0)
        assertEquals(result.candidateSamples, result.evaluatedSamples)
        assertNotNull(result.accuracy)
        assertEquals(1.0, result.coverage, 0.0)
        assertEquals(
            result.evaluatedSamples,
            result.confusionMatrix.values.sumOf { it.values.sum() }
        )
    }

    @Test
    fun sampledBacktestEvaluatesRegularPointsAndReportsSampledCoverage() {
        val history = candles(420) { 100.0 + it * 0.25 }
        val result = TrendBacktest.evaluate(
            history,
            TrendBacktestConfig(
                warmupCandles = 200,
                horizonCandles = 8,
                evaluationStepCandles = 10
            )
        )

        assertEquals(22, result.candidateSamples)
        assertEquals(result.candidateSamples, result.evaluatedSamples)
        assertEquals(1.0, result.coverage, 0.0)
    }

    @Test
    fun changingCandlesAfterAnEvaluationPointCannotChangeItsPrediction() {
        val original = candles(260) { 100.0 + it * 0.1 }
        val pointInTime = original.take(220)
        val changedFuture = original.take(220) +
            candles(40) { 500.0 - it * 3.0 }.mapIndexed { index, candle ->
                candle.copy(
                    openTime = (220 + index) * 60_000L,
                    closeTime = (221 + index) * 60_000L - 1
                )
            }

        val first = TrendBacktest.predictAt(original, 219)
        val second = TrendBacktest.predictAt(changedFuture, 219)
        assertEquals(first, second)
    }

    @Test
    fun shortHistoryReturnsEmptyMetricsInsteadOfInventingAccuracy() {
        val result = TrendBacktest.evaluate(
            candles(150) { 100.0 + it },
            TrendBacktestConfig(warmupCandles = 200, horizonCandles = 12)
        )

        assertEquals(0, result.evaluatedSamples)
        assertEquals(null, result.accuracy)
        assertEquals(0.0, result.coverage, 0.0)
    }

    @Test
    fun invalidConfigurationIsRejected() {
        val error = runCatching {
            TrendBacktestConfig(warmupCandles = 99)
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }
}
