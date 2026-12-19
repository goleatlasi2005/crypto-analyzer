package com.cryptoanalyzer

import kotlin.math.max

enum class TradeExitReason {
    STOP_LOSS,
    TAKE_PROFIT_1_AND_2,
    TAKE_PROFIT_1_THEN_STOP,
    TAKE_PROFIT_1_THEN_TIME,
    TAKE_PROFIT_2,
    TIME_LIMIT,
    DATA_END
}

data class TradeBacktestConfig(
    /** Fee charged on each side, as a fraction of traded notional (e.g. 0.001 = 0.1%). */
    val feeRatePerSide: Double,
    /** Adverse execution slippage on each side (e.g. 0.0005 = 0.05%). */
    val slippageRate: Double,
    val maxHoldingCandles: Int,
    /** Fraction of the position closed at TP1; the remainder is managed to TP2 or stop. */
    val takeProfit1Fraction: Double = 0.5
) {
    init {
        require(feeRatePerSide.isFinite() && feeRatePerSide >= 0.0 && feeRatePerSide < 1.0)
        require(slippageRate.isFinite() && slippageRate >= 0.0 && slippageRate < 1.0)
        require(maxHoldingCandles > 0)
        require(takeProfit1Fraction.isFinite() && takeProfit1Fraction > 0.0 && takeProfit1Fraction < 1.0)
    }
}

data class TradeBacktestTrade(
    val direction: SignalType,
    val signalTime: Long,
    val entryTime: Long,
    val exitTime: Long,
    val entryPrice: Double,
    val exitPrice: Double,
    /** Net return on initial position notional, after both-side fees and slippage. */
    val netReturnPercent: Double,
    val exitReason: TradeExitReason,
    val barsHeld: Int
)

data class TradeBacktestDirectionStats(
    val tradeCount: Int,
    val winningTrades: Int,
    val losingTrades: Int,
    val winRatePercent: Double?,
    val netReturnPercent: Double,
    val profitFactor: Double?,
    val expectancyPercent: Double?,
    val maxDrawdownPercent: Double
)

data class TradeBacktestResult(
    val trades: List<TradeBacktestTrade>,
    val tradeCount: Int,
    val winningTrades: Int,
    val losingTrades: Int,
    val winRatePercent: Double?,
    val netReturnPercent: Double,
    val profitFactor: Double?,
    val expectancyPercent: Double?,
    val maxDrawdownPercent: Double,
    val stopLossCount: Int,
    val takeProfit1Count: Int,
    val takeProfit2Count: Int,
    val timeExitCount: Int,
    val rejectedSignals: Int,
    val buyMetrics: TradeBacktestDirectionStats,
    val sellMetrics: TradeBacktestDirectionStats
)

/**
 * Chronological, single-position trade simulation. Signals are computed from
 * completed candles only; execution begins at the following candle's open.
 * Each contiguous input run is processed independently; no synthetic candles
 * are inserted and no position crosses a data gap.
 */
object TradeSignalBacktest {
    fun evaluate(
        candles: List<Candle>,
        timeframe: String,
        config: TradeBacktestConfig
    ): TradeBacktestResult = evaluateWithSignalProvider(candles, timeframe, config) { prefix, now ->
        SignalEngine.analyze(prefix, now)
    }

    internal fun evaluateWithSignalProvider(
        candles: List<Candle>,
        timeframe: String,
        config: TradeBacktestConfig,
        signalProvider: (List<Candle>, Long) -> TradingSignal?
    ): TradeBacktestResult {
        val interval = HistoricalCandleRequest.TIMEFRAME_MILLIS[timeframe]
            ?: error("تایم‌فریم پشتیبانی نمی‌شود: $timeframe")
        val valid = SignalEngine.closedCandles(candles, Long.MAX_VALUE)
        val runs = mutableListOf<List<Candle>>()
        var run = mutableListOf<Candle>()
        for (candle in valid) {
            if (run.isNotEmpty() && candle.openTime - run.last().openTime != interval) {
                if (run.isNotEmpty()) runs += run.toList()
                run = mutableListOf()
            }
            run += candle
        }
        if (run.isNotEmpty()) runs += run.toList()

        val allTrades = mutableListOf<TradeBacktestTrade>()
        var rejected = 0
        runs.forEach { segment ->
            if (segment.size < 61) return@forEach
            var signalIndex = 59
            while (signalIndex < segment.lastIndex) {
                val prefix = segment.subList(0, signalIndex + 1)
                val signalCandle = segment[signalIndex]
                val signal = signalProvider(prefix, signalCandle.closeTime + 1L)
                if (signal == null || signal.type == SignalType.HOLD) {
                    signalIndex++
                    continue
                }
                val stop = signal.stopLoss
                val tp1 = signal.takeProfit1
                val tp2 = signal.takeProfit2
                if (stop == null || tp1 == null || tp2 == null) {
                    rejected++
                    signalIndex++
                    continue
                }
                val entryCandle = segment[signalIndex + 1]
                val long = signal.type == SignalType.BUY
                val entry = if (long) entryCandle.open * (1.0 + config.slippageRate)
                    else entryCandle.open * (1.0 - config.slippageRate)
                val levelsValid = if (long) stop < entry && tp1 > entry && tp2 > tp1
                    else stop > entry && tp1 < entry && tp2 < tp1
                if (!entry.isFinite() || entry <= 0.0 || !levelsValid) {
                    rejected++
                    signalIndex++
                    continue
                }

                val outcome = simulateExit(
                    segment = segment,
                    entryIndex = signalIndex + 1,
                    entry = entry,
                    stop = stop,
                    tp1 = tp1,
                    tp2 = tp2,
                    long = long,
                    config = config
                )
                allTrades += TradeBacktestTrade(
                    direction = signal.type,
                    signalTime = signalCandle.closeTime,
                    entryTime = entryCandle.openTime,
                    exitTime = segment[outcome.exitIndex].closeTime,
                    entryPrice = entry,
                    exitPrice = outcome.averageExitPrice,
                    netReturnPercent = outcome.netReturn * 100.0,
                    exitReason = outcome.reason,
                    barsHeld = outcome.exitIndex - (signalIndex + 1) + 1
                )
                signalIndex = outcome.exitIndex
            }
        }
        return summarize(allTrades, rejected)
    }

    private data class ExitOutcome(
        val exitIndex: Int,
        val averageExitPrice: Double,
        val netReturn: Double,
        val reason: TradeExitReason
    )

    private fun simulateExit(
        segment: List<Candle>,
        entryIndex: Int,
        entry: Double,
        stop: Double,
        tp1: Double,
        tp2: Double,
        long: Boolean,
        config: TradeBacktestConfig
    ): ExitOutcome {
        val direction = if (long) 1.0 else -1.0
        val entryFee = config.feeRatePerSide
        val firstFraction = config.takeProfit1Fraction
        var realizedGross = 0.0
        var exitFees = 0.0
        var remaining = 1.0
        var tp1Hit = false
        var averageExit = 0.0
        val lastIndex = minOf(segment.lastIndex, entryIndex + config.maxHoldingCandles - 1)
        var reason = TradeExitReason.DATA_END
        var exitIndex = lastIndex

        fun execute(rawPrice: Double, fraction: Double) {
            val executionPrice = if (long) rawPrice * (1.0 - config.slippageRate)
                else rawPrice * (1.0 + config.slippageRate)
            realizedGross += fraction * direction * (executionPrice - entry) / entry
            exitFees += fraction * config.feeRatePerSide * executionPrice / entry
            averageExit += fraction * executionPrice
        }

        for (index in entryIndex..lastIndex) {
            val candle = segment[index]
            val stopTouched = if (long) candle.low <= stop else candle.high >= stop
            val tp1Touched = if (long) candle.high >= tp1 else candle.low <= tp1
            val tp2Touched = if (long) candle.high >= tp2 else candle.low <= tp2

            // If stop and a target are both inside one candle, assume stop first.
            if (stopTouched) {
                val stopFill = if (long) minOf(stop, candle.open) else maxOf(stop, candle.open)
                execute(stopFill, remaining)
                remaining = 0.0
                reason = when {
                    tp1Hit -> TradeExitReason.TAKE_PROFIT_1_THEN_STOP
                    else -> TradeExitReason.STOP_LOSS
                }
                exitIndex = index
                break
            }
            if (!tp1Hit && tp1Touched) {
                execute(tp1, firstFraction)
                remaining -= firstFraction
                tp1Hit = true
            }
            if (tp1Hit && tp2Touched && remaining > 0.0) {
                execute(tp2, remaining)
                remaining = 0.0
                reason = if (index == entryIndex && tp1Touched) {
                    TradeExitReason.TAKE_PROFIT_1_AND_2
                } else TradeExitReason.TAKE_PROFIT_2
                exitIndex = index
                break
            }
            if (index == lastIndex) {
                val rawClose = candle.close
                execute(rawClose, remaining)
                remaining = 0.0
                reason = if (lastIndex == segment.lastIndex &&
                    entryIndex + config.maxHoldingCandles - 1 > segment.lastIndex
                ) TradeExitReason.DATA_END
                else if (tp1Hit) TradeExitReason.TAKE_PROFIT_1_THEN_TIME
                else TradeExitReason.TIME_LIMIT
                exitIndex = index
            }
        }

        val net = realizedGross - entryFee - exitFees
        return ExitOutcome(exitIndex, averageExit, net, reason)
    }

    private fun summarize(
        trades: List<TradeBacktestTrade>,
        rejected: Int
    ): TradeBacktestResult {
        val wins = trades.count { it.netReturnPercent > 0.0 }
        val losses = trades.count { it.netReturnPercent < 0.0 }
        val grossProfit = trades.filter { it.netReturnPercent > 0.0 }.sumOf { it.netReturnPercent }
        val grossLoss = -trades.filter { it.netReturnPercent < 0.0 }.sumOf { it.netReturnPercent }
        var equity = 1.0
        var peak = 1.0
        var maxDrawdown = 0.0
        trades.forEach { trade ->
            equity *= max(0.0, 1.0 + trade.netReturnPercent / 100.0)
            peak = max(peak, equity)
            if (peak > 0.0) maxDrawdown = max(maxDrawdown, (peak - equity) / peak)
        }
        return TradeBacktestResult(
            trades = trades,
            tradeCount = trades.size,
            winningTrades = wins,
            losingTrades = losses,
            winRatePercent = if (trades.isEmpty()) null else wins * 100.0 / trades.size,
            netReturnPercent = (equity - 1.0) * 100.0,
            profitFactor = when {
                grossLoss > 0.0 -> grossProfit / grossLoss
                grossProfit > 0.0 -> Double.POSITIVE_INFINITY
                else -> null
            },
            expectancyPercent = if (trades.isEmpty()) null else trades.sumOf { it.netReturnPercent } / trades.size,
            maxDrawdownPercent = maxDrawdown * 100.0,
            stopLossCount = trades.count { it.exitReason == TradeExitReason.STOP_LOSS ||
                it.exitReason == TradeExitReason.TAKE_PROFIT_1_THEN_STOP },
            takeProfit1Count = trades.count { it.exitReason == TradeExitReason.TAKE_PROFIT_1_AND_2 ||
                it.exitReason == TradeExitReason.TAKE_PROFIT_1_THEN_STOP ||
                it.exitReason == TradeExitReason.TAKE_PROFIT_1_THEN_TIME ||
                it.exitReason == TradeExitReason.TAKE_PROFIT_2 },
            takeProfit2Count = trades.count { it.exitReason == TradeExitReason.TAKE_PROFIT_1_AND_2 ||
                it.exitReason == TradeExitReason.TAKE_PROFIT_2 },
            timeExitCount = trades.count { it.exitReason == TradeExitReason.TIME_LIMIT ||
                it.exitReason == TradeExitReason.TAKE_PROFIT_1_THEN_TIME ||
                it.exitReason == TradeExitReason.DATA_END },
            rejectedSignals = rejected,
            buyMetrics = summarizeDirection(trades.filter { it.direction == SignalType.BUY }),
            sellMetrics = summarizeDirection(trades.filter { it.direction == SignalType.SELL })
        )
    }

    private fun summarizeDirection(trades: List<TradeBacktestTrade>): TradeBacktestDirectionStats {
        val wins = trades.count { it.netReturnPercent > 0.0 }
        val losses = trades.count { it.netReturnPercent < 0.0 }
        val grossProfit = trades.filter { it.netReturnPercent > 0.0 }.sumOf { it.netReturnPercent }
        val grossLoss = -trades.filter { it.netReturnPercent < 0.0 }.sumOf { it.netReturnPercent }
        var equity = 1.0
        var peak = 1.0
        var maxDrawdown = 0.0
        trades.forEach { trade ->
            equity *= max(0.0, 1.0 + trade.netReturnPercent / 100.0)
            peak = max(peak, equity)
            if (peak > 0.0) maxDrawdown = max(maxDrawdown, (peak - equity) / peak)
        }
        return TradeBacktestDirectionStats(
            tradeCount = trades.size,
            winningTrades = wins,
            losingTrades = losses,
            winRatePercent = if (trades.isEmpty()) null else wins * 100.0 / trades.size,
            netReturnPercent = (equity - 1.0) * 100.0,
            profitFactor = when {
                grossLoss > 0.0 -> grossProfit / grossLoss
                grossProfit > 0.0 -> Double.POSITIVE_INFINITY
                else -> null
            },
            expectancyPercent = if (trades.isEmpty()) null else trades.sumOf { it.netReturnPercent } / trades.size,
            maxDrawdownPercent = maxDrawdown * 100.0
        )
    }
}
