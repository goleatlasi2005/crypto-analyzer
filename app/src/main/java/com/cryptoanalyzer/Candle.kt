package com.cryptoanalyzer

/** One Bitpin API host is shared by live ticker, live candles and history. */
internal const val BITPIN_API_BASE_URL = "https://api.bitpin.ir"

data class Candle(
    val openTime: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val closeTime: Long
)

data class CandleSeriesQuality(
    val rawCandlesReceived: Int = 0,
    val duplicateCandlesRemoved: Int = 0,
    val invalidCandlesRemoved: Int = 0,
    val outOfRangeCandlesRemoved: Int = 0,
    val missingIntervals: Int = 0,
    val irregularGaps: Int = 0
)

data class CandleSeries(
    val symbol: String,
    val interval: String,
    val candles: List<Candle>,
    val quality: CandleSeriesQuality = CandleSeriesQuality()
)
