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
    fun weeklyTimeframeIsNoLongerSupportedByNobitex() {
        val result = runCatching { nobitexResolution("1w") }
        assertEquals(true, result.isFailure)
    }
}
