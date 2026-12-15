package com.cryptoanalyzer

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs

data class TimeframeSignal(val timeframe: String, val signal: TradingSignal?, val error: String? = null)

data class TimeframeGroupAnalysis(
    val timeframes: List<String>,
    val finalType: SignalType,
    val averageScore: Int,
    val agreementPercent: Int,
    val referenceSignal: TradingSignal?
)

data class ExchangeMultiTimeframeAnalysis(
    val exchange: String,
    val symbol: String,
    val timeframeSignals: List<TimeframeSignal>,
    val shortTerm: TimeframeGroupAnalysis,
    val mediumTerm: TimeframeGroupAnalysis
)

class MultiTimeframeAnalysisRepository(
    private val analysisRepository: AnalysisRepository = AnalysisRepository()
) {
    companion object {
        internal val supportedTimeframes = listOf("5m", "15m", "30m", "1h", "4h", "1d")
        internal val shortTermTimeframes = listOf("5m", "15m", "30m")
        internal val mediumTermTimeframes = listOf("1h", "4h", "1d")
    }

    private val timeframeWeights = linkedMapOf(
        "5m" to 0.5, "15m" to 0.75, "30m" to 0.9,
        "1h" to 1.0, "4h" to 1.5, "1d" to 2.0
    )

    internal fun aggregateGroup(
        frames: List<TimeframeSignal>,
        groupTimeframes: List<String>
    ): TimeframeGroupAnalysis {
        val validSignals = frames.mapNotNull { frame ->
            val signal = frame.signal ?: return@mapNotNull null
            val weight = timeframeWeights[frame.timeframe] ?: 0.0
            if (frame.timeframe !in groupTimeframes || weight <= 0.0) null
            else Triple(frame.timeframe, signal, weight)
        }

        if (validSignals.isEmpty()) return TimeframeGroupAnalysis(
            groupTimeframes, SignalType.HOLD, 0, 0, null
        )

        val totalWeight = validSignals.sumOf { it.third }
        val weightedRawScore = validSignals.sumOf { (_, signal, weight) ->
            signal.score * weight
        } / totalWeight
        val normalizedScore = (weightedRawScore / 90.0 * 100.0)
            .toInt().coerceIn(-100, 100)

        val buyWeight = validSignals.filter { it.second.type == SignalType.BUY }.sumOf { it.third }
        val sellWeight = validSignals.filter { it.second.type == SignalType.SELL }.sumOf { it.third }
        val directionalWeight = buyWeight + sellWeight
        val finalType = when {
            normalizedScore >= 45 -> SignalType.BUY
            normalizedScore <= -45 -> SignalType.SELL
            else -> SignalType.HOLD
        }
        val agreement = if (directionalWeight == 0.0) 0 else
            (maxOf(buyWeight, sellWeight) * 100.0 / directionalWeight).toInt()
        val reference = if (finalType == SignalType.HOLD) null else {
            validSignals.filter { it.second.type == finalType }
                .maxByOrNull { (_, signal, weight) -> abs(signal.score) * weight }?.second
        }

        return TimeframeGroupAnalysis(groupTimeframes, finalType, normalizedScore, agreement, reference)
    }

    suspend fun analyze(symbol: String): List<ExchangeMultiTimeframeAnalysis> = coroutineScope {
        val tasks = supportedTimeframes.map { timeframe ->
            async { timeframe to analysisRepository.analyze(symbol, timeframe) }
        }
        val results = tasks.map { it.await() }
        val exchanges = results.flatMap { (_, list) -> list.map { it.exchange } }.distinct()

        exchanges.map { exchange ->
            val frameSignals = results.map { (timeframe, list) ->
                TimeframeSignal(\n                    timeframe,\n                    list.firstOrNull { it.exchange == exchange }?.signal,\n                    list.firstOrNull { it.exchange == exchange }?.error\n                )
            }
            ExchangeMultiTimeframeAnalysis(
                exchange = exchange,
                symbol = symbol,
                timeframeSignals = frameSignals,
                shortTerm = aggregateGroup(frameSignals, shortTermTimeframes),
                mediumTerm = aggregateGroup(frameSignals, mediumTermTimeframes)
            )
        }
    }
}
