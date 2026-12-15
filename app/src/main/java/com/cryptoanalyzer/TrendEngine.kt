package com.cryptoanalyzer

import kotlin.math.abs

enum class TrendDirection { BULLISH, BEARISH, NEUTRAL, INSUFFICIENT_DATA }
enum class TrendStrength { WEAK, MEDIUM, STRONG, NOT_AVAILABLE }

data class TrendAssessment(
    val direction: TrendDirection,
    val strength: TrendStrength,
    val score: Int,
    val reasons: List<String>,
    val lastCandleTime: Long?
)

/**
 * Trend classification is deliberately independent from TradingSignal.
 * All inputs must be completed candles; confirmed pivots use right-side
 * candles and therefore cannot repaint before confirmation.
 */
object TrendEngine {
    private const val MIN_CANDLES = 100
    private const val PIVOT_SIDE = 3

    fun analyze(candles: List<Candle>): TrendAssessment {
        if (candles.size < MIN_CANDLES) return insufficient(candles.lastOrNull()?.closeTime)
        if (candles.any { !it.close.isFinite() || !it.high.isFinite() || !it.low.isFinite() }) {
            return insufficient(candles.lastOrNull()?.closeTime)
        }

        val closes = candles.map { it.close }
        val ema20 = TechnicalIndicators.ema(closes, 20)
        val ema50 = TechnicalIndicators.ema(closes, 50)
        val ema100 = TechnicalIndicators.ema(closes, 100)
        val last = candles.lastIndex
        val e20 = ema20[last] ?: return insufficient(candles.lastOrNull()?.closeTime)
        val e50 = ema50[last] ?: return insufficient(candles.lastOrNull()?.closeTime)
        val e100 = ema100[last] ?: return insufficient(candles.lastOrNull()?.closeTime)
        val adx = directionalMovement(candles, 14)
        val currentAdx = adx ?: return insufficient(candles.lastOrNull()?.closeTime)

        var score = 0
        val reasons = mutableListOf<String>()

        // EMA alignment and medium-term slope: maximum contribution ±35.
        val emaScore = when {
            closes[last] > e20 && e20 > e50 && e50 > e100 -> 35
            closes[last] < e20 && e20 < e50 && e50 < e100 -> -35
            closes[last] > e50 && e20 > e50 -> 18
            closes[last] < e50 && e20 < e50 -> -18
            else -> 0
        }
        score += emaScore
        reasons += when {
            emaScore == 35 -> "چیدمان EMA20، EMA50 و EMA100 صعودی است"
            emaScore == -35 -> "چیدمان EMA20، EMA50 و EMA100 نزولی است"
            emaScore > 0 -> "موقعیت قیمت و میانگین‌ها تمایل صعودی دارد"
            emaScore < 0 -> "موقعیت قیمت و میانگین‌ها تمایل نزولی دارد"
            else -> "میانگین‌های نمایی هم‌جهت نیستند"
        }

        // Two confirmed swing highs and lows; only pivots with 3 right bars count.
        val pivots = confirmedPivots(candles)
        val highs = pivots.first.takeLast(2)
        val lows = pivots.second.takeLast(2)
        val structureScore = when {
            highs.size == 2 && lows.size == 2 &&
                highs[1].second > highs[0].second && lows[1].second > lows[0].second -> 35
            highs.size == 2 && lows.size == 2 &&
                highs[1].second < highs[0].second && lows[1].second < lows[0].second -> -35
            else -> 0
        }
        score += structureScore
        reasons += when (structureScore) {
            35 -> "ساختار سقف‌ها و کف‌های تأییدشده صعودی است"
            -35 -> "ساختار سقف‌ها و کف‌های تأییدشده نزولی است"
            else -> "ساختار سقف و کف‌ها جهت روشنی ندارد"
        }

        // ADX measures strength; +DI/-DI determine direction.
        val adxScore = if (currentAdx.adx >= 18.0) {
            when {
                currentAdx.plusDi > currentAdx.minusDi -> 20
                currentAdx.minusDi > currentAdx.plusDi -> -20
                else -> 0
            }
        } else 0
        score += adxScore
        reasons += when {
            currentAdx.adx < 18.0 -> "قدرت روند طبق ADX پایین است"
            adxScore > 0 -> "DI مثبت بر DI منفی برتری دارد"
            adxScore < 0 -> "DI منفی بر DI مثبت برتری دارد"
            else -> "شاخص‌های جهت‌دار برتری مشخصی ندارند"
        }

        // ATR-normalized short slope and price location: maximum ±10.
        val atr = TechnicalIndicators.atr(candles, 14)[last]
        val priorEma = ema20[last - 5]
        val slopeAtr = if (atr != null && atr > 0.0 && priorEma != null) {
            (e20 - priorEma) / atr
        } else 0.0
        val locationScore = when {
            closes[last] > e20 && slopeAtr >= 0.15 -> 10
            closes[last] < e20 && slopeAtr <= -0.15 -> -10
            else -> 0
        }
        score += locationScore
        reasons += when (locationScore) {
            10 -> "قیمت بالای EMA20 و شیب آن مثبت است"
            -10 -> "قیمت زیر EMA20 و شیب آن منفی است"
            else -> "موقعیت قیمت و شیب کوتاه‌مدت تأیید قوی نمی‌دهند"
        }

        val boundedScore = score.coerceIn(-100, 100)
        val direction = when {
            boundedScore >= 25 -> TrendDirection.BULLISH
            boundedScore <= -25 -> TrendDirection.BEARISH
            else -> TrendDirection.NEUTRAL
        }
        val strength = when {
            currentAdx.adx >= 30.0 && abs(boundedScore) >= 60 -> TrendStrength.STRONG
            currentAdx.adx >= 22.0 && abs(boundedScore) >= 40 -> TrendStrength.MEDIUM
            else -> TrendStrength.WEAK
        }
        return TrendAssessment(direction, strength, boundedScore, reasons, candles.last().closeTime)
    }

    private fun insufficient(timestamp: Long?) = TrendAssessment(
        TrendDirection.INSUFFICIENT_DATA,
        TrendStrength.NOT_AVAILABLE,
        0,
        listOf("برای تشخیص روند حداقل ۱۰۰ کندل بسته‌شده معتبر لازم است"),
        timestamp
    )

    private data class Pivot(val index: Int, val value: Double)
    private fun confirmedPivots(candles: List<Candle>): Pair<List<Pivot>, List<Pivot>> {
        val highs = mutableListOf<Pivot>()
        val lows = mutableListOf<Pivot>()
        for (i in PIVOT_SIDE until candles.size - PIVOT_SIDE) {
            val window = candles.subList(i - PIVOT_SIDE, i + PIVOT_SIDE + 1)
            val high = candles[i].high
            val low = candles[i].low
            // Strict comparisons prevent flat plateaus from creating duplicate pivots.
            if (window.all { it.high <= high } &&
                window.filterIndexed { index, _ -> index != PIVOT_SIDE }.all { it.high < high }) {
                highs += Pivot(i, high)
            }
            if (window.all { it.low >= low } &&
                window.filterIndexed { index, _ -> index != PIVOT_SIDE }.all { it.low > low }) {
                lows += Pivot(i, low)
            }
        }
        return highs to lows
    }

    private data class Dmi(val adx: Double, val plusDi: Double, val minusDi: Double)

    private fun directionalMovement(candles: List<Candle>, period: Int): Dmi? {
        if (candles.size < period * 2 + 1) return null
        val tr = MutableList(candles.size) { 0.0 }
        val plus = MutableList(candles.size) { 0.0 }
        val minus = MutableList(candles.size) { 0.0 }
        for (i in 1 until candles.size) {
            val current = candles[i]
            val previous = candles[i - 1]
            tr[i] = maxOf(
                current.high - current.low,
                abs(current.high - previous.close),
                abs(current.low - previous.close)
            )
            val up = current.high - previous.high
            val down = previous.low - current.low
            plus[i] = if (up > down && up > 0.0) up else 0.0
            minus[i] = if (down > up && down > 0.0) down else 0.0
        }

        var trSmooth = tr.subList(1, period + 1).sum()
        var plusSmooth = plus.subList(1, period + 1).sum()
        var minusSmooth = minus.subList(1, period + 1).sum()
        val dx = mutableListOf<Double>()
        var lastPlusDi = 0.0
        var lastMinusDi = 0.0
        for (i in period until candles.size) {
            if (i > period) {
                trSmooth = trSmooth - trSmooth / period + tr[i]
                plusSmooth = plusSmooth - plusSmooth / period + plus[i]
                minusSmooth = minusSmooth - minusSmooth / period + minus[i]
            }
            if (trSmooth <= 0.0) continue
            lastPlusDi = 100.0 * plusSmooth / trSmooth
            lastMinusDi = 100.0 * minusSmooth / trSmooth
            val sum = lastPlusDi + lastMinusDi
            dx += if (sum > 0.0) abs(lastPlusDi - lastMinusDi) / sum * 100.0 else 0.0
        }
        if (dx.size < period) return null
        var adx = dx.take(period).average()
        for (i in period until dx.size) adx = (adx * (period - 1) + dx[i]) / period
        return Dmi(adx, lastPlusDi, lastMinusDi)
    }
}
