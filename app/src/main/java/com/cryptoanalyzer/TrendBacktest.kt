package com.cryptoanalyzer

/**
 * Offline, point-in-time evaluation of TrendEngine.
 *
 * At each sample, TrendEngine sees candles only through that sample.
 * The label is assigned from a configurable forward close return normalized
 * by ATR measured at the sample, never from information passed to the engine.
 */
data class TrendBacktestConfig(
    val warmupCandles: Int = 200,
    val horizonCandles: Int = 12,
    val atrPeriod: Int = 14,
    val neutralThresholdAtr: Double = 1.0,
    /** Evaluate every Nth candle to bound the cost of long historical replays. */
    val evaluationStepCandles: Int = 1
) {
    init {
        require(warmupCandles >= 100) { "warmupCandles must be at least 100" }
        require(horizonCandles > 0) { "horizonCandles must be positive" }
        require(atrPeriod > 0) { "atrPeriod must be positive" }
        require(evaluationStepCandles > 0) { "evaluationStepCandles must be positive" }
        require(neutralThresholdAtr > 0.0 && neutralThresholdAtr.isFinite()) {
            "neutralThresholdAtr must be finite and positive"
        }
    }
}

data class TrendClassMetrics(
    val precision: Double?,
    val recall: Double?,
    val support: Int
)

data class TrendBacktestResult(
    val candidateSamples: Int,
    val evaluatedSamples: Int,
    val correctSamples: Int,
    val accuracy: Double?,
    val balancedAccuracy: Double?,
    val coverage: Double,
    /** Rows are actual labels; columns are predicted directions. */
    val confusionMatrix: Map<TrendDirection, Map<TrendDirection, Int>>,
    val perClass: Map<TrendDirection, TrendClassMetrics>
)

object TrendBacktest {
    private val classes = listOf(
        TrendDirection.BULLISH,
        TrendDirection.BEARISH,
        TrendDirection.NEUTRAL
    )

    fun evaluate(
        input: List<Candle>,
        config: TrendBacktestConfig = TrendBacktestConfig()
    ): TrendBacktestResult {
        // This method expects a complete historical series. Normalize it once,
        // without relying on wall-clock time, so replay is deterministic.
        val candles = SignalEngine.closedCandles(input, Long.MAX_VALUE)
        val availableSamples = (candles.size - config.warmupCandles - config.horizonCandles + 1)
            .coerceAtLeast(0)
        val candidateCount = if (availableSamples == 0) 0 else
            (availableSamples + config.evaluationStepCandles - 1) / config.evaluationStepCandles
        val matrix = classes.associateWith {
            classes.associateWith { 0 }.toMutableMap()
        }.toMutableMap()

        if (candidateCount == 0) {
            return result(candidateCount, 0, 0, matrix)
        }

        for (index in (config.warmupCandles - 1) until (candles.size - config.horizonCandles)
            step config.evaluationStepCandles) {
            val history = candles.subList(0, index + 1)
            val atr = TechnicalIndicators.atr(history, config.atrPeriod).lastOrNull()
                ?: continue
            if (!atr.isFinite() || atr <= 0.0) continue

            // Crucial anti-lookahead boundary: future candles are not supplied here.
            val prediction = predictAt(candles, index)
            if (prediction !in classes) continue

            val futureClose = candles[index + config.horizonCandles].close
            val move = futureClose - candles[index].close
            val threshold = atr * config.neutralThresholdAtr
            val actual = when {
                move > threshold -> TrendDirection.BULLISH
                move < -threshold -> TrendDirection.BEARISH
                else -> TrendDirection.NEUTRAL
            }
            matrix.getValue(actual)[prediction] =
                matrix.getValue(actual).getValue(prediction) + 1
        }

        val evaluated = matrix.values.sumOf { row -> row.values.sum() }
        val correct = classes.sumOf { matrix.getValue(it).getValue(it) }
        return result(candidateCount, evaluated, correct, matrix)
    }

    /** Predicts at [index] while deliberately excluding all later candles. */
    internal fun predictAt(candles: List<Candle>, index: Int): TrendDirection {
        require(index in candles.indices) { "index must refer to an existing candle" }
        return TrendEngine.analyze(candles.subList(0, index + 1)).direction
    }

    private fun result(
        candidateCount: Int,
        evaluated: Int,
        correct: Int,
        matrix: Map<TrendDirection, Map<TrendDirection, Int>>
    ): TrendBacktestResult {
        val perClass = classes.associateWith { direction ->
            val truePositive = matrix.getValue(direction).getValue(direction)
            val actualSupport = matrix.getValue(direction).values.sum()
            val predictedCount = classes.sumOf { actual ->
                matrix.getValue(actual).getValue(direction)
            }
            TrendClassMetrics(
                precision = if (predictedCount == 0) null else truePositive.toDouble() / predictedCount,
                recall = if (actualSupport == 0) null else truePositive.toDouble() / actualSupport,
                support = actualSupport
            )
        }
        val recalls = perClass.values.mapNotNull { it.recall }
        return TrendBacktestResult(
            candidateSamples = candidateCount,
            evaluatedSamples = evaluated,
            correctSamples = correct,
            accuracy = if (evaluated == 0) null else correct.toDouble() / evaluated,
            balancedAccuracy = if (recalls.size != classes.size) null else recalls.average(),
            coverage = if (candidateCount == 0) 0.0 else evaluated.toDouble() / candidateCount,
            confusionMatrix = matrix.mapValues { it.value.toMap() },
            perClass = perClass
        )
    }
}
