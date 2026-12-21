package com.cryptoanalyzer

import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Controlled BUY-entry filter experiment. Each variant reruns the real Kotlin
 * TradeSignalBacktest; rejected BUYs become HOLD, while SELLs are unchanged.
 * This is diagnostic-only and never changes production SignalEngine behavior.
 */
class KotlinBuyFilterExperimentTest {
    private data class Variant(val name: String, val acceptsBuy: (TradingSignal) -> Boolean)

    @Test
    fun replayBuyFiltersOnAllHoldoutDatasets() {
        val csvPath = System.getenv("BACKTEST_CSV")
        assumeTrue("Set BACKTEST_CSV to enable the offline experiment", !csvPath.isNullOrBlank())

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

        fun has(signal: TradingSignal, phrase: String) = signal.reasons.any { it.contains(phrase) }
        val emaUp = "روند EMA20 بالاتر از EMA50 است"
        val rsiUp = "RSI مومنتوم صعودی را تأیید می‌کند"
        val macdUp = "MACD سیگنال صعودی دارد"
        val histogramUp = "هیستوگرام MACD مثبت است"
        val tenkanUp = "خط تنکان بالاتر از کیجون است"
        val aboveCloud = "قیمت بالاتر از ابر ایچیموکو است"

        val variants = listOf(
            Variant("BASELINE") { true },
            Variant("EMA_ALIGNMENT") { has(it, emaUp) },
            Variant("RSI_CONFIRM") { has(it, rsiUp) },
            Variant("MACD_AND_HISTOGRAM") { has(it, macdUp) && has(it, histogramUp) },
            Variant("ICHIMOKU_CONFIRM") { has(it, tenkanUp) && has(it, aboveCloud) },
            Variant("SCORE_GE_50") { it.score >= 50 },
            Variant("SCORE_GE_60") { it.score >= 60 },
            Variant("EMA_PLUS_MACD") { has(it, emaUp) && has(it, macdUp) && has(it, histogramUp) },
            Variant("EMA_RSI_MACD") { has(it, emaUp) && has(it, rsiUp) && has(it, macdUp) && has(it, histogramUp) }
        )

        val outputDir = File("build/diagnostics").apply { mkdirs() }
        val safeName = datasetName.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val summary = File(outputDir, "${safeName}_buy_filter_summary.csv")
        summary.writeText("dataset,timeframe,variant,trades,wins,losses,win_rate_pct,net_return_pct,profit_factor,expectancy_pct,max_drawdown_pct,rejected_signals\n")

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
                    val signal = SignalEngine.analyze(prefix, now)
                    if (signal != null && signal.type == SignalType.BUY && !variant.acceptsBuy(signal)) {
                        signal.copy(
                            type = SignalType.HOLD,
                            stopLoss = null,
                            takeProfit1 = null,
                            takeProfit2 = null
                        )
                    } else signal
                }
            }

            val tradesFile = File(outputDir, "${safeName}_${variant.name.lowercase()}_filter_trades.csv")
            tradesFile.writeText(buildString {
                appendLine("direction,signal_time_ms,entry_time_ms,exit_time_ms,entry_price,exit_price,net_return_pct,exit_reason,bars_held")
                result.trades.forEach { trade ->
                    appendLine(listOf(
                        trade.direction.name, trade.signalTime, trade.entryTime, trade.exitTime,
                        trade.entryPrice, trade.exitPrice, trade.netReturnPercent,
                        trade.exitReason.name, trade.barsHeld
                    ).joinToString(","))
                }
            })

            val pf = result.profitFactor?.toString() ?: ""
            summary.appendText(listOf(
                datasetName, timeframe, variant.name, result.tradeCount, result.winningTrades,
                result.losingTrades, result.winRatePercent ?: "", result.netReturnPercent,
                pf, result.expectancyPercent ?: "", result.maxDrawdownPercent, result.rejectedSignals
            ).joinToString(",") + "\n")

            println(
                "BUY_FILTER_RESULT dataset=$datasetName variant=${variant.name} trades=${result.tradeCount} " +
                    "wins=${result.winningTrades} losses=${result.losingTrades} " +
                    "winRate=${result.winRatePercent} compoundedReturn=${result.netReturnPercent} " +
                    "profitFactor=${result.profitFactor} expectancy=${result.expectancyPercent} " +
                    "maxDrawdown=${result.maxDrawdownPercent} rejected=${result.rejectedSignals}"
            )
        }
        assertTrue("CSV must contain enough candles for a holdout replay", candles.size > splitIndex)
    }
}
