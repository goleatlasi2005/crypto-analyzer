package com.cryptoanalyzer

/**
 * Defines the initial Binance history window used by the signal engine.
 * Binance timestamps are normalized to UTC milliseconds by the repository
 * before they are represented as Candle values.
 */
internal fun buildBinanceInitialHistoryRequest(
    symbol: String,
    timeframe: String,
    nowMillis: Long
): HistoricalCandleRequest {
    val range = HistoricalDateRange.lastSixCalendarMonths(nowMillis)
    val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue(timeframe)
    // Include the candle that contains the six-month boundary, even when its
    // open time is slightly earlier than the exact calendar boundary.
    val alignedStart = (range.startTimeMillis / interval) * interval
    return HistoricalCandleRequest(
        exchange = HistoricalExchange.BINANCE,
        symbol = symbol,
        timeframe = timeframe,
        startTimeMillis = alignedStart,
        endTimeExclusiveMillis = range.endTimeExclusiveMillis
    )
}

internal fun HistoricalCandleDataset.toBinanceCandleSeries(): CandleSeries {
    require(request.exchange == HistoricalExchange.BINANCE) {
        "فقط تاریخچه Binance می‌تواند وارد موتور Binance شود."
    }
    return CandleSeries(
        symbol = request.symbol.uppercase(),
        interval = request.timeframe,
        candles = candles,
        quality = CandleSeriesQuality(
            rawCandlesReceived = quality.rawCandlesReceived,
            duplicateCandlesRemoved = quality.duplicateCandlesRemoved,
            invalidCandlesRemoved = quality.invalidCandlesRemoved,
            missingIntervals = quality.missingIntervals,
            irregularGaps = quality.irregularGaps
        )
    )
}

/**
 * Existing caches created by the 200-candle bootstrap are not considered
 * complete six-month histories. Known gaps also trigger a one-time rebuild.
 */
internal fun shouldBootstrapBinanceHistory(
    existing: CandleSeries?,
    request: HistoricalCandleRequest
): Boolean {
    if (existing == null) return true
    val oldestOpenTime = existing.candles.minOfOrNull { it.openTime } ?: return true
    val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue(request.timeframe)
    val coversRequestedWindow = oldestOpenTime <= request.startTimeMillis + interval
    val hasKnownGaps = existing.quality.missingIntervals > 0 ||
        existing.quality.irregularGaps > 0
    return !coversRequestedWindow || hasKnownGaps
}
