package com.cryptoanalyzer

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs

data class TimeframeSignal(
    val timeframe: String,
    val signal: TradingSignal?,
    val error: String? = null
)

data class CombinedSignal(
    val timeframes: List<String>,
    val finalType: SignalType,
    val averageScore: Int,
    val agreementPercent: Int,
    val referenceSignal: TradingSignal?,
    val timeframeSignals: List<TimeframeSignal>,
    val buyCount: Int,
    val sellCount: Int,
    val waitCount: Int,
    val validTimeframeCount: Int
)

data class ExchangeMultiTimeframeAnalysis(
    val exchange: String,
    val symbol: String,
    val timeframeSignals: List<TimeframeSignal>,
    val finalType: SignalType,
    val averageScore: Int,
    val agreementPercent: Int,
    val referenceSignal: TradingSignal?,
    val shortTermSignal: CombinedSignal,
    val mediumTermSignal: CombinedSignal
)

class MultiTimeframeAnalysisRepository(
    private val analysisRepository: AnalysisRepository = AnalysisRepository()
) {
    private val timeframeWeights = linkedMapOf(
        "5m" to 0.5,
        "15m" to 0.75,
        "30m" to 0.9,
        "1h" to 1.0,
        "4h" to 1.5,
        "1d" to 2.0
    )
    private val shortTermFrames = listOf("5m", "15m", "30m")
    private val mediumTermFrames = listOf("1h", "4h", "1d")
    private val timeframes = shortTermFrames + mediumTermFrames

    suspend fun analyze(symbol: String): List<ExchangeMultiTimeframeAnalysis> = coroutineScope {
        val resultsByTimeframe = timeframes.map { timeframe ->
            async { timeframe to analysisRepository.analyze(symbol, timeframe) }
        }.map { it.await() }

        val exchanges = resultsByTimeframe
            .flatMap { (_, results) -> results.map { it.exchange } }
            .distinct()

        exchanges.map { exchange ->
            val frameSignals = resultsByTimeframe.map { (timeframe, results) ->
                val result = results.firstOrNull { it.exchange == exchange }
                TimeframeSignal(timeframe, result?.signal, result?.error)
            }
            val shortTerm = combine(shortTermFrames, frameSignals)
            val mediumTerm = combine(mediumTermFrames, frameSignals)

            // Keep legacy summary properties, but make them consistently represent medium-term analysis.
            ExchangeMultiTimeframeAnalysis(
                exchange = exchange,
                symbol = symbol,
                timeframeSignals = frameSignals,
                finalType = mediumTerm.finalType,
                averageScore = mediumTerm.averageScore,
                agreementPercent = mediumTerm.agreementPercent,
                referenceSignal = mediumTerm.referenceSignal,
                shortTermSignal = shortTerm,
                mediumTermSignal = mediumTerm
            )
        }
    }

    private fun combine(frames: List<String>, allSignals: List<TimeframeSignal>): CombinedSignal {
        val selected = allSignals.filter { it.timeframe in frames }
        val validSignals = selected.mapNotNull { frame ->
            val signal = frame.signal ?: return@mapNotNull null
            val weight = timeframeWeights[frame.timeframe] ?: return@mapNotNull null
            Triple(frame.timeframe, signal, weight)
        }

        val buyCount = validSignals.count { it.second.type == SignalType.BUY }
        val sellCount = validSignals.count { it.second.type == SignalType.SELL }
        val waitCount = validSignals.count { it.second.type == SignalType.HOLD }
        if (validSignals.isEmpty()) {
            return CombinedSignal(
                timeframes = frames,
                finalType = SignalType.HOLD,
                averageScore = 0,
                agreementPercent = 0,
                referenceSignal = null,
                timeframeSignals = selected,
                buyCount = 0,
                sellCount = 0,
                waitCount = 0,
                validTimeframeCount = 0
            )
        }

        val totalWeight = validSignals.sumOf { it.third }
        val weightedRawScore = validSignals.sumOf { (_, signal, weight) -> signal.score * weight } / totalWeight
        val normalizedScore = (weightedRawScore / 90.0 * 100.0).toInt().coerceIn(-100, 100)
        val finalType = when {
            normalizedScore >= 45 -> SignalType.BUY
            normalizedScore <= -45 -> SignalType.SELL
            else -> SignalType.HOLD
        }

        val winningWeight = when (finalType) {
            SignalType.BUY -> validSignals.filter { it.second.type == SignalType.BUY }.sumOf { it.third }
            SignalType.SELL -> validSignals.filter { it.second.type == SignalType.SELL }.sumOf { it.third }
            SignalType.HOLD -> validSignals.filter { it.second.type == SignalType.HOLD }.sumOf { it.third }
        }
        // Denominator includes HOLD signals so mixed/neutral results cannot appear overly unanimous.
        val agreementPercent = (winningWeight * 100.0 / totalWeight).toInt()

        val referenceSignal = if (finalType == SignalType.HOLD) null else {
            validSignals
                .filter { it.second.type == finalType }
                .maxByOrNull { (_, signal, weight) -> abs(signal.score) * weight }
                ?.second
        }

        return CombinedSignal(
            timeframes = frames,
            finalType = finalType,
            averageScore = normalizedScore,
            agreementPercent = agreementPercent,
            referenceSignal = referenceSignal,
            timeframeSignals = selected,
            buyCount = buyCount,
            sellCount = sellCount,
            waitCount = waitCount,
            validTimeframeCount = validSignals.size
        )
    }
}
