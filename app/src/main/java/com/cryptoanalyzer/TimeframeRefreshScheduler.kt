package com.cryptoanalyzer

internal const val CANDLE_REFRESH_GRACE_PERIOD_MS = 5_000L

internal fun bitpinResolution(timeframe: String): String = when (timeframe) {
    "5m" -> "5m"
    "15m" -> "15m"
    "30m" -> "30m"
    "1h" -> "1h"
    "4h" -> "4h"
    "1d" -> "1d"
    else -> error("تایم‌فریم در Bitpin پشتیبانی نمی‌شود: $timeframe")
}


internal fun timeframeDurationMillis(timeframe: String): Long = when (timeframe) {
    "5m" -> 5 * 60_000L
    "15m" -> 15 * 60_000L
    "30m" -> 30 * 60_000L
    "1h" -> 60 * 60_000L
    "4h" -> 4 * 60 * 60_000L
    "1d" -> 24 * 60 * 60_000L
    else -> error("تایم‌فریم پشتیبانی نمی‌شود: $timeframe")
}

/**
 * Schedules a refresh five seconds after the next UTC candle boundary.
 * Binance and Bitpin candle timestamps are epoch based, so this stays aligned
 * with the exchange candle clock regardless of the device's display timezone.
 */
internal fun nextTimeframeRefreshDelayMillis(
    timeframe: String,
    nowMillis: Long
): Long {
    val interval = timeframeDurationMillis(timeframe)
    val nextBoundary = (nowMillis / interval + 1) * interval
    return (nextBoundary + CANDLE_REFRESH_GRACE_PERIOD_MS - nowMillis).coerceAtLeast(1L)
}
