package com.cryptoanalyzer

import kotlin.math.abs

enum class SignalType { BUY, SELL, HOLD }

data class TradingSignal(
    val type: SignalType,
    val score: Int,
    val entryPrice: Double,
    val stopLoss: Double?,
    val takeProfit1: Double?,
    val takeProfit2: Double?,
    val reasons: List<String>
)

object SignalEngine {
    /**
     * Keeps completed, well-formed candles only. Exchange responses are expected
     * to be chronological, but sorting and de-duplicating here makes indicator
     * calculations deterministic when an upstream response is imperfect.
     */
    internal fun closedCandles(
        candles: List<Candle>,
        nowMillis: Long
    ): List<Candle> =
        candles.asSequence()
            .filter { candle ->
                candle.closeTime < nowMillis &&
                    candle.closeTime >= candle.openTime &&
                    candle.open.isFinite() &&
                    candle.high.isFinite() &&
                    candle.low.isFinite() &&
                    candle.close.isFinite() &&
                    candle.volume.isFinite() &&
                    candle.volume >= 0.0 &&
                    candle.high >= maxOf(candle.open, candle.close) &&
                    candle.low <= minOf(candle.open, candle.close) &&
                    candle.high >= candle.low
            }
            .toList()
            .groupBy { it.openTime }
            .values
            .map { duplicates -> duplicates.last() }
            .sortedBy { it.openTime }

    fun analyze(
        candles: List<Candle>,
        nowMillis: Long = System.currentTimeMillis()
    ): TradingSignal? {
        val completedCandles = closedCandles(candles, nowMillis)
        if (completedCandles.size < 60) return null

        val closes = completedCandles.map { it.close }
        val volumes = completedCandles.map { it.volume }
        val rsi = TechnicalIndicators.rsi(closes)
        val ema20 = TechnicalIndicators.ema(closes, 20)
        val ema50 = TechnicalIndicators.ema(closes, 50)
        val macd = TechnicalIndicators.macd(closes)
        val atr = TechnicalIndicators.atr(completedCandles)
        val bands = TechnicalIndicators.bollingerBands(closes)
        val stochastic = TechnicalIndicators.stochastic(completedCandles)
        val ichimoku = AdvancedIndicators.ichimoku(completedCandles)
        val fibonacci = AdvancedIndicators.fibonacci(completedCandles)

        val last = completedCandles.lastIndex
        val currentPrice = closes[last]
        val currentCandle = completedCandles[last]
        val currentRsi = rsi[last] ?: return null
        val shortEma = ema20[last] ?: return null
        val longEma = ema50[last] ?: return null
        val currentMacd = macd[last] ?: return null
        val currentAtr = atr[last] ?: return null
        val currentBands = bands[last] ?: return null
        val currentStochastic = stochastic[last] ?: return null
        val previousStochastic = stochastic[last - 1]
        val currentIchimoku = ichimoku[last]
        if (currentAtr <= 0.0) return null

        var score = 0
        val reasons = mutableListOf<String>()

        when {
            currentRsi in 50.0..70.0 -> {
                score += 10
                reasons.add("RSI مومنتوم صعودی را تأیید می‌کند")
            }
            currentRsi in 30.0..50.0 -> {
                score -= 10
                reasons.add("RSI مومنتوم نزولی را تأیید می‌کند")
            }
        }

        if (shortEma > longEma) {
            score += 12
            reasons.add("روند EMA20 بالاتر از EMA50 است")
        } else {
            score -= 12
            reasons.add("روند EMA20 پایین‌تر از EMA50 است")
        }

        if (currentPrice > shortEma) {
            score += 8
            reasons.add("قیمت بالاتر از EMA20 قرار دارد")
        } else {
            score -= 8
            reasons.add("قیمت پایین‌تر از EMA20 قرار دارد")
        }

        if (currentMacd.macd > currentMacd.signal) {
            score += 12
            reasons.add("MACD سیگنال صعودی دارد")
        } else {
            score -= 12
            reasons.add("MACD سیگنال نزولی دارد")
        }

        if (currentMacd.histogram > 0) {
            score += 6
            reasons.add("هیستوگرام MACD مثبت است")
        } else {
            score -= 6
            reasons.add("هیستوگرام MACD منفی است")
        }

        val tenkan = currentIchimoku.tenkan
        val kijun = currentIchimoku.kijun
        val senkouA = currentIchimoku.senkouA
        val senkouB = currentIchimoku.senkouB

        if (tenkan != null && kijun != null) {
            if (tenkan > kijun) {
                score += 7
                reasons.add("خط تنکان بالاتر از کیجون است")
            } else if (tenkan < kijun) {
                score -= 7
                reasons.add("خط تنکان پایین‌تر از کیجون است")
            }
        }

        if (senkouA != null && senkouB != null) {
            val cloudTop = maxOf(senkouA, senkouB)
            val cloudBottom = minOf(senkouA, senkouB)
            when {
                currentPrice > cloudTop -> {
                    score += 7
                    reasons.add("قیمت بالاتر از ابر ایچیموکو است")
                }
                currentPrice < cloudBottom -> {
                    score -= 7
                    reasons.add("قیمت پایین‌تر از ابر ایچیموکو است")
                }
            }
        }

        when {
            currentPrice > currentBands.upper -> {
                score += 8
                reasons.add("قیمت از باند بالایی بولینگر عبور کرده است")
            }
            currentPrice < currentBands.lower -> {
                score -= 8
                reasons.add("قیمت از باند پایینی بولینگر عبور کرده است")
            }
            currentPrice > currentBands.middle -> {
                score += 4
                reasons.add("قیمت بالاتر از میانگین بولینگر است")
            }
            currentPrice < currentBands.middle -> {
                score -= 4
                reasons.add("قیمت پایین‌تر از میانگین بولینگر است")
            }
        }

        if (previousStochastic != null) {
            when {
                previousStochastic < 20.0 && currentStochastic >= 20.0 -> {
                    score += 8
                    reasons.add("استوکاستیک از ناحیه اشباع فروش خارج شده است")
                }
                previousStochastic > 80.0 && currentStochastic <= 80.0 -> {
                    score -= 8
                    reasons.add("استوکاستیک از ناحیه اشباع خرید خارج شده است")
                }
            }
        }

        if (fibonacci != null) {
            val tolerance = maxOf(currentAtr * 0.35, currentPrice * 0.0025)
            val reaction = fibonacci.levels.values
                .map { level ->
                    fibonacciReactionScore(
                        current = currentCandle,
                        previousClose = completedCandles[last - 1].close,
                        level = level,
                        tolerance = tolerance
                    )
                }
                .maxByOrNull { abs(it) } ?: 0
            if (reaction > 0) {
                score += reaction
                reasons.add("واکنش صعودی قیمت به حمایت فیبوناچی تأیید شد")
            } else if (reaction < 0) {
                score += reaction
                reasons.add("واکنش نزولی قیمت به مقاومت فیبوناچی تأیید شد")
            }
        }

        val previousVolumes = volumes.dropLast(1).takeLast(20)
        if (previousVolumes.size == 20) {
            val averageVolume = previousVolumes.average()
            if (averageVolume > 0.0 && currentCandle.volume > averageVolume * 1.2) {
                if (currentCandle.close > currentCandle.open) {
                    score += 6
                    reasons.add("حجم بالاتر از میانگین و کندل صعودی است")
                } else if (currentCandle.close < currentCandle.open) {
                    score -= 6
                    reasons.add("حجم بالاتر از میانگین و کندل نزولی است")
                }
            }
        }

        score = score.coerceIn(-90, 90)
        val rawType = when {
            score >= 40 -> SignalType.BUY
            score <= -40 -> SignalType.SELL
            else -> SignalType.HOLD
        }
        val regime = classifyMarketRegime(
            candles = completedCandles,
            atr = currentAtr,
            ema20 = shortEma,
            ema50 = longEma,
            previousEma20 = ema20.getOrNull(last - 5)
        )
        val type = when {
            regime == MarketRegime.UPTREND && rawType == SignalType.SELL -> SignalType.HOLD
            regime == MarketRegime.DOWNTREND && rawType == SignalType.BUY -> SignalType.HOLD
            else -> rawType
        }
        if (type != rawType) {
            reasons.add(
                if (regime == MarketRegime.UPTREND)
                    "سیگنال فروش به‌دلیل روند صعودی غالب فیلتر شد"
                else
                    "سیگنال خرید به‌دلیل روند نزولی غالب فیلتر شد"
            )
        }

        val stopLoss = when (type) {
            SignalType.BUY -> currentPrice - currentAtr * 1.5
            SignalType.SELL -> currentPrice + currentAtr * 1.5
            SignalType.HOLD -> null
        }
        val takeProfit1 = when (type) {
            SignalType.BUY -> currentPrice + currentAtr * 2.0
            SignalType.SELL -> currentPrice - currentAtr * 2.0
            SignalType.HOLD -> null
        }
        val takeProfit2 = when (type) {
            SignalType.BUY -> currentPrice + currentAtr * 3.0
            SignalType.SELL -> currentPrice - currentAtr * 3.0
            SignalType.HOLD -> null
        }

        return TradingSignal(type, score, currentPrice, stopLoss, takeProfit1, takeProfit2, reasons)
    }

    internal enum class MarketRegime { UPTREND, DOWNTREND, RANGE }

    /**
     * A Fibonacci level contributes only after a directional rejection:
     * support must be tested and reclaimed by a bullish candle; resistance
     * must be tested and rejected by a bearish candle. Mere proximity is neutral.
     */
    internal fun fibonacciReactionScore(
        current: Candle,
        previousClose: Double,
        level: Double,
        tolerance: Double
    ): Int {
        if (!level.isFinite() || !tolerance.isFinite() || tolerance < 0.0) return 0
        val bullishSupportRejection =
            level <= current.close &&
                current.low <= level + tolerance &&
                current.close > level &&
                current.close > current.open &&
                current.close >= previousClose
        if (bullishSupportRejection) return 6

        val bearishResistanceRejection =
            level >= current.close &&
                current.high >= level - tolerance &&
                current.close < level &&
                current.close < current.open &&
                current.close <= previousClose
        return if (bearishResistanceRejection) -6 else 0
    }

    /**
     * Conservative trend filter based on EMA alignment, EMA20's five-bar
     * slope and ATR-normalized separation. Weak/ambiguous conditions are RANGE.
     */
    internal fun classifyMarketRegime(
        candles: List<Candle>,
        atr: Double,
        ema20: Double,
        ema50: Double,
        previousEma20: Double?
    ): MarketRegime {
        if (candles.size < 6 || !atr.isFinite() || atr <= 0.0 ||
            !ema20.isFinite() || !ema50.isFinite() ||
            previousEma20 == null || !previousEma20.isFinite()
        ) return MarketRegime.RANGE

        val separation = ema20 - ema50
        val slope = ema20 - previousEma20
        val strongSeparation = abs(separation) >= atr * 0.25
        val strongSlope = abs(slope) >= atr * 0.10

        return when {
            strongSeparation && strongSlope && separation > 0.0 && slope > 0.0 ->
                MarketRegime.UPTREND
            strongSeparation && strongSlope && separation < 0.0 && slope < 0.0 ->
                MarketRegime.DOWNTREND
            else -> MarketRegime.RANGE
        }
    }
}
