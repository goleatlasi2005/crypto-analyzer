package com.cryptoanalyzer

import java.util.Calendar
import java.util.TimeZone

data class HistoricalDateRange(
    val startTimeMillis: Long,
    val endTimeExclusiveMillis: Long
) {
    init {
        require(startTimeMillis >= 0L)
        require(endTimeExclusiveMillis > startTimeMillis)
    }

    companion object {
        /** Six calendar months, calculated in UTC rather than as a fixed 180-day span. */
        fun lastSixCalendarMonths(nowMillis: Long = System.currentTimeMillis()): HistoricalDateRange {
            val end = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                timeInMillis = nowMillis
            }
            val start = end.clone() as Calendar
            start.add(Calendar.MONTH, -6)
            return HistoricalDateRange(
                startTimeMillis = start.timeInMillis,
                endTimeExclusiveMillis = end.timeInMillis
            )
        }
    }
}
