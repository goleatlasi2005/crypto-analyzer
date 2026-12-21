# Controlled BUY filter experiment

Diagnostic-only experiment on the 12 Nobitex datasets. Each candidate filter is evaluated independently and in combination by replaying the Kotlin TradeSignalBacktest engine on the existing chronological 70/30 holdout split. BUY signals failing a filter are converted to HOLD; SELL signals are unchanged. Costs: 0.1% fee and 0.05% slippage per side. No production strategy or main-branch code is changed.

Variants: baseline, EMA alignment, RSI confirmation, MACD plus histogram confirmation, Ichimoku confirmation, score >= 50, score >= 60, EMA plus MACD, and EMA + RSI + MACD.
