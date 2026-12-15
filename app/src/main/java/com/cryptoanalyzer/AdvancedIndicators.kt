package com.cryptoanalyzer

data class IchimokuPoint(
    val tenkan: Double?,
    val kijun: Double?,
    val senkouA: Double?,
    val senkouB: Double?,
    val chikou: Double?
)

data class FibonacciLevels(
    val high: Double,
    val low: Double,
    val levels: Map<Double, Double>
)

object AdvancedIndicators {

    private fun midpoint(candles: List<Candle>, endIndex: Int, period: Int): Double? {
        if (endIndex + 1 < period) return null
        val window = candles.subList(endIndex - period + 1, endIndex + 1)
        return (window.maxOf { it.high } + window.minOf { it.low }) / 2.0
    }

    /**
     * Returns Ichimoku values aligned to the candle index where each line is
     * drawn: Senkou spans are shifted forward by [displacement], while Chikou
     * is the future close shifted backward by the same number of candles.
     */
    fun ichimoku(
        candles: List<Candle>,
        tenkanPeriod: Int = 9,
        kijunPeriod: Int = 26,
        senkouBPeriod: Int = 52,
        displacement: Int = kijunPeriod
    ): List<IchimokuPoint> {
        require(tenkanPeriod > 0)
        require(kijunPeriod > 0)
        require(senkouBPeriod > 0)
        require(displacement >= 0)

        val rawTenkan = candles.indices.map { midpoint(candles, it, tenkanPeriod) }
        val rawKijun = candles.indices.map { midpoint(candles, it, kijunPeriod) }
        val rawSenkouB = candles.indices.map { midpoint(candles, it, senkouBPeriod) }
        val rawSenkouA = candles.indices.map { index ->
            val tenkan = rawTenkan[index]
            val kijun = rawKijun[index]
            if (tenkan != null && kijun != null) (tenkan + kijun) / 2.0 else null
        }

        return candles.indices.map { index ->
            val sourceIndex = index - displacement
            val futureIndex = index + displacement
            IchimokuPoint(
                tenkan = rawTenkan[index],
                kijun = rawKijun[index],
                senkouA = rawSenkouA.getOrNull(sourceIndex),
                senkouB = rawSenkouB.getOrNull(sourceIndex),
                chikou = candles.getOrNull(futureIndex)?.close
            )
        }
    }

    fun fibonacci(candles: List<Candle>, lookback: Int = 100): FibonacciLevels? {
        require(lookback > 0)
        if (candles.size < 2) return null
        val window = candles.takeLast(lookback)
        val high = window.maxOf { it.high }
        val low = window.minOf { it.low }
        val difference = high - low
        if (difference <= 0.0) return null

        val ratios = listOf(0.0, 0.236, 0.382, 0.5, 0.618, 0.786, 1.0)
        val levels = ratios.associateWith { ratio -> high - difference * ratio }
        return FibonacciLevels(high, low, levels)
    }

    fun fibonacciExtensions(candles: List<Candle>, lookback: Int = 100): Map<Double, Double>? {
        val result = fibonacci(candles, lookback) ?: return null
        val range = result.high - result.low
        return listOf(1.272, 1.414, 1.618, 2.0, 2.618).associateWith { ratio ->
            result.high + range * (ratio - 1.0)
        }
    }
}
