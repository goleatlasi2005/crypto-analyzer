package com.cryptoanalyzer

import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Opt-in parity diagnostic. This test compiles with the regular unit suite and
 * is skipped unless BACKTEST_CSV points to a local Nobitex CSV file.
 * Run with:
 * BACKTEST_CSV=/absolute/path/BTCUSDT_5m.csv \
 * BACKTEST_SPLIT_INDEX=1393 gradle :app:testDebugUnitTest
 *
 * The same source history is passed directly to SignalEngine and
 * TradeSignalBacktest; no Python reimplementation is involved.
 */
class KotlinBacktestParityDiagnosticTest {
    @Test
    fun exportExactKotlinTradesForComparison() {
        val csvPath = System.getenv("BACKTEST_CSV")
        assumeTrue("Set BACKTEST_CSV to enable the offline diagnostic", !csvPath.isNullOrBlank())

        val splitIndex = System.getenv("BACKTEST_SPLIT_INDEX")?.toIntOrNull() ?: 1393
        val fee = System.getenv("BACKTEST_FEE_RATE")?.toDoubleOrNull() ?: 0.001
        val slippage = System.getenv("BACKTEST_SLIPPAGE_RATE")?.toDoubleOrNull() ?: 0.0005
        val maxHolding = System.getenv("BACKTEST_MAX_HOLDING")?.toIntOrNull() ?: 48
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
        val variants = listOf("BASELINE", "BLOCK_BUY", "BLOCK_SELL")
        val outputDir = File("build/diagnostics").apply { mkdirs() }
        val safeDatasetName = datasetName.replace(Regex("[^A-Za-z0-9_-]"), "_")

        variants.forEach { variant ->
            val result = TradeSignalBacktest.evaluateWithSignalProvider(
                candles = candles,
                timeframe = timeframe,
                config = TradeBacktestConfig(
                    feeRatePerSide = fee,
                    slippageRate = slippage,
                    maxHoldingCandles = maxHolding
                )
            ) { prefix, now ->
                if (prefix.size < splitIndex) {
                    null
                } else {
                    val original = SignalEngine.analyze(prefix, now)
                    when {
                        original == null -> null
                        variant == "BLOCK_BUY" && original.type == SignalType.BUY ->
                            original.copy(type = SignalType.HOLD, stopLoss = null, takeProfit1 = null, takeProfit2 = null)
                        variant == "BLOCK_SELL" && original.type == SignalType.SELL ->
                            original.copy(type = SignalType.HOLD, stopLoss = null, takeProfit1 = null, takeProfit2 = null)
                        else -> original
                    }
                }
            }

            val output = File(outputDir, "${safeDatasetName}_${variant.lowercase()}_kotlin_trades.csv")
            output.writeText(buildString {
                appendLine("direction,signal_time_ms,entry_time_ms,exit_time_ms,entry_price,exit_price,net_return_pct,exit_reason,bars_held")
                result.trades.forEach { trade ->
                    appendLine(listOf(
                        trade.direction.name,
                        trade.signalTime,
                        trade.entryTime,
                        trade.exitTime,
                        trade.entryPrice,
                        trade.exitPrice,
                        trade.netReturnPercent,
                        trade.exitReason.name,
                        trade.barsHeld
                    ).joinToString(","))
                }
            })

            println("DIRECTION_FILTER_RESULT variant=$variant trades=${result.tradeCount} wins=${result.winningTrades} losses=${result.losingTrades} winRate=${result.winRatePercent} compoundedReturn=${result.netReturnPercent} profitFactor=${result.profitFactor} expectancy=${result.expectancyPercent} maxDrawdown=${result.maxDrawdownPercent} rejected=${result.rejectedSignals}")
            println("DIRECTION_FILTER_CONFIG dataset=$datasetName timeframe=$timeframe splitIndex=$splitIndex fee=$fee slippage=$slippage maxHolding=$maxHolding")
            println("DIRECTION_FILTER_TRADES_FILE=${output.absolutePath}")
        }
        assertTrue("CSV must contain enough candles for a holdout replay", candles.size > splitIndex)
    }
}
