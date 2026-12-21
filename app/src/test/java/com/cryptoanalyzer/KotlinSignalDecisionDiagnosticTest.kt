package com.cryptoanalyzer

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Exports the actual Kotlin SignalEngine decision context for each completed
 * holdout candle. This is diagnostic-only and does not change app behavior.
 */
class KotlinSignalDecisionDiagnosticTest {
    @Test
    fun exportSignalDecisionContext() {
        val csvPath = System.getenv("BACKTEST_CSV")
        assumeTrue("Set BACKTEST_CSV to enable the offline diagnostic", !csvPath.isNullOrBlank())

        val splitIndex = System.getenv("BACKTEST_SPLIT_INDEX")?.toIntOrNull() ?: 1393
        val timeframe = System.getenv("BACKTEST_TIMEFRAME") ?: "5m"
        val datasetName = System.getenv("BACKTEST_DATASET_NAME") ?: File(csvPath!!).nameWithoutExtension
        val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS.getValue(timeframe)
        val lines = File(csvPath!!).readLines().filter { it.isNotBlank() }
        require(lines.first().trim().equals("ts,open,high,low,close,volume", ignoreCase = true)) {
            "Unexpected CSV header"
        }
        val candles = lines.drop(1).map { line ->
            val fields = line.split(',')
            require(fields.size >= 6) { "Malformed candle row: $line" }
            val openTime = fields[0].toLong() * 1_000L
            Candle(
                openTime = openTime,
                open = fields[1].toDouble(),
                high = fields[2].toDouble(),
                low = fields[3].toDouble(),
                close = fields[4].toDouble(),
                volume = fields[5].toDouble(),
                closeTime = openTime + interval - 1L
            )
        }
        require(splitIndex in 61 until candles.size) { "Invalid split index: $splitIndex" }

        fun csv(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
        val outputDir = File("build/diagnostics").apply { mkdirs() }
        val safeName = datasetName.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val output = File(outputDir, "${safeName}_signal_decisions_kotlin.csv")
        output.writeText(buildString {
            appendLine("signal_time_ms,type,score,close,open,high,low,volume,reasons")
            for (lastIndex in (splitIndex - 1) until candles.size) {
                val prefix = candles.subList(0, lastIndex + 1)
                val now = candles[lastIndex].closeTime + 1L
                val signal = SignalEngine.analyze(prefix, now) ?: continue
                val candle = candles[lastIndex]
                appendLine(listOf(
                    candle.closeTime.toString(),
                    signal.type.name,
                    signal.score.toString(),
                    signal.entryPrice.toString(),
                    candle.open.toString(),
                    candle.high.toString(),
                    candle.low.toString(),
                    candle.volume.toString(),
                    csv(signal.reasons.joinToString(" | "))
                ).joinToString(","))
            }
        })
        println("SIGNAL_DECISION_DIAGNOSTIC_FILE=${output.absolutePath}")
    }
}
