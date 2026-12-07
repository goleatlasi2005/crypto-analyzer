package com.cryptoanalyzer

import kotlin.math.roundToInt

/** BUY and SELL represent directional setups; HOLD is displayed to users as "صبر". */
enum class SignalType {
    BUY,
    SELL,
    HOLD
}

data class TradingSignal(
    val type: SignalType,
    val score: Int,
    val entryPrice: Double,
    val stopLoss: Double,
    val takeProfit1: Double,
    val takeProfit2: Double,
    val reasons: List<String>
)

object SignalEngine {
    private const val SCORE_SCALE = 90.0
    private const val MAX_RAW_SCORE = 48.0

    fun analyze(candles: List<Candle>, nowMillis: Long = System.currentTimeMillis()): TradingSignal? {
        // Ignore the still-forming candle so the result does not fluctuate during a timeframe.
        val closedCandles = candles
            .asSequence()
            .filter { candle ->
                candle.closeTime < nowMillis &&
                    candle.open.isFinite() && candle.high.isFinite() &&
                    candle.low.isFinite() && candle.close.isFinite() &&
                    candle.volume.isFinite() && candle.volume >= 0.0 &&
                    candle.low > 0.0 && candle.high >= candle.low &&
                    candle.open in candle.low..candle.high &&
                    candle.close in candle.low..candle.high
            }
            .distinctBy { it.openTime }
            .sortedBy { it.openTime }
            .toList()

        if (closedCandles.size < 60) return null

        val closes = closedCandles.map { it.close }
        val rsi = TechnicalIndicators.rsi(closes)
        val ema20 = TechnicalIndicators.ema(closes, 20)
        val ema50 = TechnicalIndicators.ema(closes, 50)
        val macd = TechnicalIndicators.macd(closes)
        val atr = TechnicalIndicators.atr(closedCandles)
        val bands = TechnicalIndicators.bollingerBands(closes)
        val stochastic = TechnicalIndicators.stochastic(closedCandles)
        val ichimoku = AdvancedIndicators.ichimoku(closedCandles)

        val last = closedCandles.lastIndex
        val currentPrice = closes[last]
        val currentCandle = closedCandles[last]
        val currentRsi = rsi[last] ?: return null
        val shortEma = ema20[last] ?: return null
        val longEma = ema50[last] ?: return null
        val currentMacd = macd[last] ?: return null
        val currentAtr = atr[last] ?: return null
        val currentBands = bands[last] ?: return null
        val currentStochastic = stochastic[last] ?: return null
        val previousStochastic = stochastic.getOrNull(last - 1)
        if (currentAtr <= 0.0) return null

        var rawScore = 0
        val reasons = mutableListOf<String>()

        // Trend group: EMA trend and price position (maximum 12 points).
        if (shortEma > longEma) {
            rawScore += 8
            reasons += "روند EMA20 بالاتر از EMA50 است"
        } else if (shortEma < longEma) {
            rawScore -= 8
            reasons += "روند EMA20 پایین‌تر از EMA50 است"
        }
        when {
            currentPrice > shortEma -> {
                rawScore += 4
                reasons += "قیمت بالاتر از EMA20 بسته شده است"
            }
            currentPrice < shortEma -> {
                rawScore -= 4
                reasons += "قیمت پایین‌تر از EMA20 بسته شده است"
            }
        }

        // Momentum group: RSI (8) and MACD as one combined vote (10).
        when {
            currentRsi in 52.0..68.0 -> {
                rawScore += 8
                reasons += "RSI مومنتوم صعودی را تأیید می‌کند"
            }
            currentRsi in 32.0..48.0 -> {
                rawScore -= 8
                reasons += "RSI مومنتوم نزولی را تأیید می‌کند"
            }
        }
        when {
            currentMacd.macd > currentMacd.signal && currentMacd.histogram > 0.0 -> {
                rawScore += 10
                reasons += "خط و هیستوگرام MACD هر دو صعودی‌اند"
            }
            currentMacd.macd < currentMacd.signal && currentMacd.histogram < 0.0 -> {
                rawScore -= 10
                reasons += "خط و هیستوگرام MACD هر دو نزولی‌اند"
            }
            currentMacd.macd > currentMacd.signal -> {
                rawScore += 5
                reasons += "خط MACD بالاتر از خط سیگنال است"
            }
            currentMacd.macd < currentMacd.signal -> {
                rawScore -= 5
                reasons += "خط MACD پایین‌تر از خط سیگنال است"
            }
        }

        // Ichimoku: current conversion/base lines, and the cloud aligned to its 26-bar displacement.
        val currentIchimoku = ichimoku[last]
        val tenkan = currentIchimoku.tenkan
        val kijun = currentIchimoku.kijun
        if (tenkan != null && kijun != null) {
            when {
                tenkan > kijun -> {
                    rawScore += 3
                    reasons += "تنکان بالاتر از کیجون است"
                }
                tenkan < kijun -> {
                    rawScore -= 3
                    reasons += "تنکان پایین‌تر از کیجون است"
                }
            }
        }
        val cloudPoint = ichimoku.getOrNull(last - 26)
        val senkouA = cloudPoint?.senkouA
        val senkouB = cloudPoint?.senkouB
        if (senkouA != null && senkouB != null) {
            when {
                currentPrice > maxOf(senkouA, senkouB) -> {
                    rawScore += 3
                    reasons += "قیمت بالاتر از ابر ایچیموکو قرار دارد"
                }
                currentPrice < minOf(senkouA, senkouB) -> {
                    rawScore -= 3
                    reasons += "قیمت پایین‌تر از ابر ایچیموکو قرار دارد"
                }
            }
        }

        // Bollinger is only counted as a confirmed breakout, never as an automatic reversal.
        when {
            currentPrice > currentBands.upper && currentCandle.close > currentCandle.open && shortEma > longEma -> {
                rawScore += 4
                reasons += "بسته‌شدن بالای باند بولینگر با روند صعودی تأیید شد"
            }
            currentPrice < currentBands.lower && currentCandle.close < currentCandle.open && shortEma < longEma -> {
                rawScore -= 4
                reasons += "بسته‌شدن زیر باند بولینگر با روند نزولی تأیید شد"
            }
        }

        if (previousStochastic != null) {
            when {
                previousStochastic < 20.0 && currentStochastic >= 20.0 -> {
                    rawScore += 4
                    reasons += "استوکاستیک از ناحیهٔ اشباع فروش خارج شده است"
                }
                previousStochastic > 80.0 && currentStochastic <= 80.0 -> {
                    rawScore -= 4
                    reasons += "استوکاستیک از ناحیهٔ اشباع خرید خارج شده است"
                }
            }
        }

        // Volume is a confirmation, not a directional signal by itself.
        val previousVolumes = closedCandles.dropLast(1).takeLast(20).map { it.volume }
        if (previousVolumes.size == 20) {
            val averageVolume = previousVolumes.average()
            if (averageVolume > 0.0 && currentCandle.volume > averageVolume * 1.2) {
                when {
                    currentCandle.close > currentCandle.open -> {
                        rawScore += 4
                        reasons += "حجم بالاتر از میانگین، کندل صعودی را تأیید می‌کند"
                    }
                    currentCandle.close < currentCandle.open -> {
                        rawScore -= 4
                        reasons += "حجم بالاتر از میانگین، کندل نزولی را تأیید می‌کند"
                    }
                }
            }
        }

        // Scale the grouped score to the existing -90..90 display range.
        val score = (rawScore.coerceIn(-MAX_RAW_SCORE.toInt(), MAX_RAW_SCORE.toInt()) *
            SCORE_SCALE / MAX_RAW_SCORE).roundToInt().coerceIn(-90, 90)
        val type = when {
            score >= 40 -> SignalType.BUY
            score <= -40 -> SignalType.SELL
            else -> SignalType.HOLD
        }

        val stopLoss = when (type) {
            SignalType.BUY -> currentPrice - currentAtr * 1.5
            SignalType.SELL -> currentPrice + currentAtr * 1.5
            SignalType.HOLD -> currentPrice
        }
        val takeProfit1 = when (type) {
            SignalType.BUY -> currentPrice + currentAtr * 2.0
            SignalType.SELL -> currentPrice - currentAtr * 2.0
            SignalType.HOLD -> currentPrice
        }
        val takeProfit2 = when (type) {
            SignalType.BUY -> currentPrice + currentAtr * 3.0
            SignalType.SELL -> currentPrice - currentAtr * 3.0
            SignalType.HOLD -> currentPrice
        }

        if (type == SignalType.HOLD) reasons += "تأیید کافی و هم‌جهت وجود ندارد؛ صبر"

        return TradingSignal(
            type = type,
            score = score,
            entryPrice = currentPrice,
            stopLoss = stopLoss,
            takeProfit1 = takeProfit1,
            takeProfit2 = takeProfit2,
            reasons = reasons
        )
    }
}
