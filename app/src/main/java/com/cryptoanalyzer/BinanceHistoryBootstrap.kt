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
    return HistoricalCandleRequest(
        exchange = HistoricalExchange.BINANCE,
        symbol = symbol,
        timeframe = timeframe,
        startTimeMillis = range.startTimeMillis,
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
