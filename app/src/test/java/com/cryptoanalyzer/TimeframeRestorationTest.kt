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
    fun bitpinUsesSupportedTimeframeResolutionStrings() {
        assertEquals("5m", bitpinResolution("5m"))
        assertEquals("15m", bitpinResolution("15m"))
        assertEquals("30m", bitpinResolution("30m"))
        assertEquals("1h", bitpinResolution("1h"))
        assertEquals("4h", bitpinResolution("4h"))
        assertEquals("1d", bitpinResolution("1d"))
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
    fun weeklyTimeframeIsNotSupportedByBitpinImporter() {
        val result = runCatching { bitpinResolution("1w") }
        assertEquals(true, result.isFailure)
    }
    @Test
    fun timeframeRefreshWaitsUntilFiveSecondsAfterNextCandleBoundary() {
        assertEquals(305_000L, nextTimeframeRefreshDelayMillis("5m", 0L))
        assertEquals(905_000L, nextTimeframeRefreshDelayMillis("15m", 0L))
        assertEquals(904_000L, nextTimeframeRefreshDelayMillis("15m", 901_000L))
        assertEquals(3_605_000L, nextTimeframeRefreshDelayMillis("1h", 0L))
    }

    @Test
    fun mergingOneTimeframeKeepsOtherDedicatedSignals() {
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
        val previousFiveMinute = signal(SignalType.BUY, 60)
        val refreshedFiveMinute = signal(SignalType.SELL, -60)
        val existingFrames = MultiTimeframeAnalysisRepository.supportedTimeframes.map { frame ->
            TimeframeSignal(
                timeframe = frame,
                signal = if (frame == "5m") previousFiveMinute else null,
                lastCandleTime = if (frame == "5m") 1000L else null
            )
        }
        val incomingFrames = listOf(
            TimeframeSignal("5m", refreshedFiveMinute, lastCandleTime = 2000L)
        )
        val current = listOf(
            ExchangeMultiTimeframeAnalysis(
                "Binance", "BTC",
                existingFrames,
                repository.aggregateGroup(existingFrames, MultiTimeframeAnalysisRepository.shortTermTimeframes),
                repository.aggregateGroup(existingFrames, MultiTimeframeAnalysisRepository.mediumTermTimeframes)
            )
        )
        val incoming = listOf(
            ExchangeMultiTimeframeAnalysis(
                "Binance", "BTC",
                incomingFrames,
                repository.aggregateGroup(incomingFrames, MultiTimeframeAnalysisRepository.shortTermTimeframes),
                repository.aggregateGroup(incomingFrames, MultiTimeframeAnalysisRepository.mediumTermTimeframes)
            )
        )

        val merged = repository.mergeTimeframeResults(current, incoming).single()
        assertEquals(refreshedFiveMinute, merged.timeframeSignals.first { it.timeframe == "5m" }.signal)
        assertEquals(2000L, merged.timeframeSignals.first { it.timeframe == "5m" }.lastCandleTime)
        assertEquals(previousFiveMinute, current.single().timeframeSignals.first { it.timeframe == "5m" }.signal)
        assertEquals(SignalType.SELL, merged.shortTerm.finalType)
    }

}
