package com.cryptoanalyzer

import org.junit.Assert.assertEquals
import org.junit.Test

class TimeframeRestorationTest {
    @Test
    fun thirtyMinuteTimeframeIsPartOfMultiTimeframeAnalysis() {
        assertEquals(
            listOf("5m", "15m", "30m", "1h", "4h", "1d"),
            MultiTimeframeAnalysisRepository.supportedTimeframes
        )
    }

    @Test
    fun nobitexUsesThirtyMinuteResolution() {
        assertEquals(30, nobitexResolution("30m"))
    }

    @Test
    fun shortAndMediumTermGroupsContainTheRequestedFrames() {
        assertEquals(listOf("5m", "15m", "30m"), MultiTimeframeAnalysisRepository.shortTermTimeframes)
        assertEquals(listOf("1h", "4h", "1d"), MultiTimeframeAnalysisRepository.mediumTermTimeframes)
    }

    @Test
    fun shortAndMediumTermAggregatesAreCalculatedIndependently() {
        fun signal(type: SignalType, score: Int) = TradingSignal(
            type = type,
            score = score,
            entryPrice = 100.0,
            stopLoss = null,
            takeProfit1 = null,
            takeProfit2 = null,
            reasons = emptyList()
        )

        val repository = MultiTimeframeAnalysisRepository()
        val frames = listOf(
            TimeframeSignal("5m", signal(SignalType.BUY, 45)),
            TimeframeSignal("15m", signal(SignalType.BUY, 45)),
            TimeframeSignal("30m", signal(SignalType.BUY, 45)),
            TimeframeSignal("1h", signal(SignalType.SELL, -45)),
            TimeframeSignal("4h", signal(SignalType.SELL, -45)),
            TimeframeSignal("1d", signal(SignalType.SELL, -45))
        )

        val short = repository.aggregateGroup(frames, MultiTimeframeAnalysisRepository.shortTermTimeframes)
        val medium = repository.aggregateGroup(frames, MultiTimeframeAnalysisRepository.mediumTermTimeframes)

        assertEquals(SignalType.BUY, short.finalType)
        assertEquals(SignalType.SELL, medium.finalType)
        assertEquals(50, short.averageScore)
        assertEquals(-50, medium.averageScore)
    }

    @Test
    fun weeklyTimeframeIsNoLongerSupportedByNobitex() {
        val result = runCatching { nobitexResolution("1w") }
        assertEquals(true, result.isFailure)
    }
}
