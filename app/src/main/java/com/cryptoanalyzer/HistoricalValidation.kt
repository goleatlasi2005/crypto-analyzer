package com.cryptoanalyzer

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class HistoricalSeriesValidation(
    val exchange: HistoricalExchange,
    val symbol: String,
    val timeframe: String,
    val expectedCandles: Int,
    val actualCandles: Int,
    val coveragePercent: Double,
    val malformedRows: Int,
    val duplicateRows: Int,
    val missingIntervals: Int,
    val irregularGaps: Int,
    val firstOpenTime: Long?,
    val lastOpenTime: Long?,
    val backtest: TrendBacktestResult?,
    val warning: String?
)

data class HistoricalValidationReport(
    val range: HistoricalDateRange,
    val series: List<HistoricalSeriesValidation>
) {
    val totalExpected: Int get() = series.sumOf { it.expectedCandles }
    val totalActual: Int get() = series.sumOf { it.actualCandles }
    val evaluatedSeries: Int get() = series.count { it.backtest != null && it.backtest.evaluatedSamples > 0 }
}

/**
 * Audits the locally imported CSVs and evaluates trend predictions only inside
 * contiguous candle runs. Gaps therefore cannot silently shorten the
 * backtest's forward horizon.
 */
class HistoricalValidationRunner {
    suspend fun run(directory: File): HistoricalValidationReport = withContext(Dispatchers.IO) {
        val checkpoint = HistoricalImportCheckpoint.loadOrCreate(directory, System.currentTimeMillis())
        val range = checkpoint.range
        val rows = mutableListOf<HistoricalSeriesValidation>()
        HistoricalExchange.values().forEach { exchange ->
            listOf("BTC", "ETH").forEach { symbol ->
                listOf("5m", "15m", "30m", "1h", "4h", "1d").forEach { timeframe ->
                    rows += auditOne(directory, range, exchange, symbol, timeframe)
                }
            }
        }
        HistoricalValidationReport(range, rows)
    }

    private fun auditOne(
        directory: File,
        range: HistoricalDateRange,
        exchange: HistoricalExchange,
        symbol: String,
        timeframe: String
    ): HistoricalSeriesValidation {
        val seriesStartTimeMillis = if (
            exchange == HistoricalExchange.NOBITEX && timeframe in NOBITEX_SHORT_TIMEFRAMES
        ) {
            maxOf(range.startTimeMillis, range.endTimeExclusiveMillis - NOBITEX_SHORT_LOOKBACK_MILLIS)
        } else {
            range.startTimeMillis
        }
        val seriesRange = HistoricalDateRange(
            startTimeMillis = seriesStartTimeMillis,
            endTimeExclusiveMillis = range.endTimeExclusiveMillis
        )
        val request = HistoricalCandleRequest(
            exchange, symbol, timeframe, seriesRange.startTimeMillis, seriesRange.endTimeExclusiveMillis
        )
        val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue(timeframe)
        val firstExpected = ((seriesRange.startTimeMillis + interval - 1L) / interval) * interval
        val lastExpected = ((seriesRange.endTimeExclusiveMillis - interval) / interval) * interval
        val expected = if (lastExpected < firstExpected) 0 else
            ((lastExpected - firstExpected) / interval + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val file = HistoricalDatasetStore(directory).fileFor(request)
        if (!file.isFile) {
            return HistoricalSeriesValidation(
                exchange, symbol, timeframe, expected, 0, 0.0, 0, 0, 0, 0,
                null, null, null, "فایل تاریخچه پیدا نشد"
            )
        }

        val candles = mutableListOf<Candle>()
        var malformed = 0
        file.useLines { lines ->
            lines.drop(1).forEach { line ->
                val values = line.split(',')
                val candle = runCatching {
                    require(values.size == 7)
                    Candle(
                        openTime = values[0].toLong(),
                        closeTime = values[1].toLong(),
                        open = values[2].toDouble(),
                        high = values[3].toDouble(),
                        low = values[4].toDouble(),
                        close = values[5].toDouble(),
                        volume = values[6].toDouble()
                    )
                }.getOrNull()
                if (candle == null || !valid(candle) ||
                    candle.openTime < seriesRange.startTimeMillis ||
                    candle.openTime >= seriesRange.endTimeExclusiveMillis ||
                    candle.closeTime >= seriesRange.endTimeExclusiveMillis
                ) {
                    malformed++
                } else {
                    candles += candle
                }
            }
        }
        val sorted = candles.distinctBy { it.openTime }.sortedBy { it.openTime }
        val duplicateRows = candles.size - sorted.size
        var missing = 0
        var irregular = 0
        sorted.zipWithNext().forEach { (a, b) ->
            val delta = b.openTime - a.openTime
            if (delta > interval && delta % interval == 0L) {
                missing += ((delta / interval) - 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            } else if (delta != interval) {
                irregular++
            }
        }

        val contiguousRuns = mutableListOf<List<Candle>>()
        var current = mutableListOf<Candle>()
        sorted.forEach { candle ->
            if (current.isNotEmpty() && candle.openTime - current.last().openTime != interval) {
                if (current.isNotEmpty()) contiguousRuns += current.toList()
                current = mutableListOf()
            }
            current += candle
        }
        if (current.isNotEmpty()) contiguousRuns += current.toList()

        val matrices = listOf(TrendDirection.BULLISH, TrendDirection.BEARISH, TrendDirection.NEUTRAL)
            .associateWith { actual ->
                listOf(TrendDirection.BULLISH, TrendDirection.BEARISH, TrendDirection.NEUTRAL)
                    .associateWith { 0 }.toMutableMap()
            }.toMutableMap()
        var candidates = 0
        var evaluated = 0
        var correct = 0
        contiguousRuns.forEach { run ->
            val result = TrendBacktest.evaluate(
                run,
                TrendBacktestConfig(
                    warmupCandles = 200,
                    horizonCandles = 12,
                    evaluationStepCandles = 100
                )
            )
            candidates += result.candidateSamples
            evaluated += result.evaluatedSamples
            correct += result.correctSamples
            result.confusionMatrix.forEach { (actual, predictions) ->
                predictions.forEach { (predicted, count) ->
                    matrices[actual]?.set(predicted, (matrices[actual]?.get(predicted) ?: 0) + count)
                }
            }
        }
        val backtest = if (evaluated == 0) null else aggregateBacktest(candidates, evaluated, correct, matrices)
        val coverage = if (expected == 0) 0.0 else sorted.size.toDouble() * 100.0 / expected
        val warning = when {
            sorted.size < expected -> "پوشش ناقص تاریخچه"
            malformed > 0 -> "ردیف نامعتبر در CSV وجود دارد"
            missing > 0 || irregular > 0 -> "در سری زمانی شکاف وجود دارد"
            backtest == null -> "داده پیوسته کافی برای بک‌تست وجود ندارد"
            else -> null
        }
        return HistoricalSeriesValidation(
            exchange, symbol, timeframe, expected, sorted.size, coverage,
            malformed, duplicateRows, missing, irregular, sorted.firstOrNull()?.openTime,
            sorted.lastOrNull()?.openTime, backtest, warning
        )
    }

    private fun valid(c: Candle): Boolean =
        c.open.isFinite() && c.high.isFinite() && c.low.isFinite() &&
            c.close.isFinite() && c.volume.isFinite() && c.volume >= 0.0 &&
            c.closeTime >= c.openTime &&
            c.high >= maxOf(c.open, c.close) &&
            c.low <= minOf(c.open, c.close) && c.high >= c.low

    private fun aggregateBacktest(
        candidates: Int,
        evaluated: Int,
        correct: Int,
        matrix: Map<TrendDirection, Map<TrendDirection, Int>>
    ): TrendBacktestResult {
        val classes = listOf(TrendDirection.BULLISH, TrendDirection.BEARISH, TrendDirection.NEUTRAL)
        val perClass = classes.associateWith { direction ->
            val tp = matrix.getValue(direction).getValue(direction)
            val support = matrix.getValue(direction).values.sum()
            val predicted = classes.sumOf { actual -> matrix.getValue(actual).getValue(direction) }
            TrendClassMetrics(
                precision = if (predicted == 0) null else tp.toDouble() / predicted,
                recall = if (support == 0) null else tp.toDouble() / support,
                support = support
            )
        }
        val recalls = perClass.values.mapNotNull { it.recall }
        return TrendBacktestResult(
            candidateSamples = candidates,
            evaluatedSamples = evaluated,
            correctSamples = correct,
            accuracy = correct.toDouble() / evaluated,
            balancedAccuracy = if (recalls.size == classes.size) recalls.average() else null,
            coverage = if (candidates == 0) 0.0 else evaluated.toDouble() / candidates,
            confusionMatrix = matrix.mapValues { it.value.toMap() },
            perClass = perClass
        )
    }
}
