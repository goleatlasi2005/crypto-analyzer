package com.cryptoanalyzer

internal const val CANDLE_REFRESH_GRACE_PERIOD_MS = 5_000L
internal const val CANDLE_REFRESH_RETRY_DELAY_MS = 30_000L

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
 * Binance and Nobitex candle timestamps are epoch based, so this stays aligned
 * with the exchange candle clock regardless of the device's display timezone.
 */
internal fun nextTimeframeRefreshDelayMillis(
    timeframe: String,
    nowMillis: Long,
    lastCandleOpenTimeMillis: Long? = null
): Long {
    val interval = timeframeDurationMillis(timeframe)
    // Derive the exchange's actual candle alignment from its latest candle.
    // This also handles Nobitex frames whose timestamps are offset from UTC
    // hour/day boundaries, without hard-coding exchange-specific offsets.
    // When a candle timestamp is known, schedule from that exact exchange
    // candle boundary. If the expected refresh time has already passed (for
    // example, startup catch-up took longer than a timeframe), run immediately
    // instead of skipping ahead to the following candle.
    val nextBoundary = lastCandleOpenTimeMillis?.let { it + interval } ?: run {
        val elapsed = nowMillis
        (elapsed / interval + 1L) * interval
    }
    return (nextBoundary + CANDLE_REFRESH_GRACE_PERIOD_MS - nowMillis).coerceAtLeast(1L)
}
