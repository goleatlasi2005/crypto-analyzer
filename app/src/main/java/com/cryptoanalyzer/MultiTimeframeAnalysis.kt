package com.cryptoanalyzer

import android.content.Context
import kotlin.math.abs

data class TimeframeSignal(
    val timeframe: String,
    val signal: TradingSignal?,
    val error: String? = null,
    val lastCandleTime: Long? = null,
    val candles: List<Candle> = emptyList(),
    val trend: TrendAssessment? = null
)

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
    constructor(context: Context) : this(
        AnalysisRepository(
            nobitexCache = NobitexAnalysisCache(context.applicationContext, "nobitex"),
            binanceCache = NobitexAnalysisCache(context.applicationContext, "binance")
        )
    )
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

    suspend fun analyzeExchangeTimeframe(
        symbol: String,
        timeframe: String,
        exchange: String,
        forceRefresh: Boolean = false
    ): List<ExchangeMultiTimeframeAnalysis> {
        require(timeframe in supportedTimeframes) { "تایم‌فریم پشتیبانی نمی‌شود: $timeframe" }
        val result = analysisRepository.analyzeExchange(symbol, timeframe, exchange, forceRefresh)
        return listOf(
            buildExchangeResult(
                result.exchange,
                symbol,
                listOf(
                    TimeframeSignal(
                        timeframe = timeframe,
                        signal = result.signal,
                        error = result.error,
                        lastCandleTime = result.lastCandleTime,
                        candles = result.candles
                    )
                )
            )
        )
    }

    suspend fun analyzeTimeframe(
        symbol: String,
        timeframe: String,
        forceRefresh: Boolean = false
    ): List<ExchangeMultiTimeframeAnalysis> {
        require(timeframe in supportedTimeframes) { "تایم‌فریم پشتیبانی نمی‌شود: $timeframe" }
        val results = analysisRepository.analyze(symbol, timeframe, forceRefresh)
        return results.map { result ->
            buildExchangeResult(
                result.exchange,
                symbol,
                listOf(
                    TimeframeSignal(
                        timeframe = timeframe,
                        signal = result.signal,
                        error = result.error,
                        lastCandleTime = result.lastCandleTime,
                        candles = result.candles
                    )
                )
            )
        }
    }

    suspend fun analyze(
        symbol: String,
        forceRefresh: Boolean = false
    ): List<ExchangeMultiTimeframeAnalysis> {
        // Historical bootstrap can involve dozens of paginated requests per
        // timeframe. Run frames sequentially to avoid twelve simultaneous
        // exchange downloads and the resulting CPU/memory pressure at startup.
        var accumulated = emptyList<ExchangeMultiTimeframeAnalysis>()
        for (timeframe in supportedTimeframes) {
            val next = analyzeTimeframe(symbol, timeframe, forceRefresh)
            accumulated = mergeTimeframeResults(accumulated, next)
        }
        return accumulated
    }

    fun mergeTimeframeResults(
        current: List<ExchangeMultiTimeframeAnalysis>,
        incoming: List<ExchangeMultiTimeframeAnalysis>
    ): List<ExchangeMultiTimeframeAnalysis> {
        val exchanges = (current.map { it.exchange } + incoming.map { it.exchange }).distinct()
        val symbol = incoming.firstOrNull()?.symbol ?: current.firstOrNull()?.symbol.orEmpty()
        return exchanges.map { exchange ->
            val existingFrames = current.firstOrNull { it.exchange == exchange }
                ?.timeframeSignals.orEmpty()
            val updatedFrames = incoming.firstOrNull { it.exchange == exchange }
                ?.timeframeSignals.orEmpty()
            val mergedFrames = supportedTimeframes.map { timeframe ->
                updatedFrames.firstOrNull { it.timeframe == timeframe }
                    ?: existingFrames.firstOrNull { it.timeframe == timeframe }
                    ?: TimeframeSignal(timeframe, null)
            }
            buildExchangeResult(exchange, symbol, mergedFrames)
        }
    }

    private fun buildExchangeResult(
        exchange: String,
        symbol: String,
        frames: List<TimeframeSignal>
    ) = ExchangeMultiTimeframeAnalysis(
        exchange = exchange,
        symbol = symbol,
        timeframeSignals = frames.map { frame ->
            val closed = SignalEngine.closedCandles(frame.candles, System.currentTimeMillis())
            frame.copy(trend = TrendEngine.analyze(closed))
        },
        shortTerm = aggregateGroup(frames, shortTermTimeframes),
        mediumTerm = aggregateGroup(frames, mediumTermTimeframes)
    )
}
