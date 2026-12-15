# Historical trend validation

The app's current exchange fetch path requests 200 candles per symbol/timeframe. That is
enough for the live trend widget's current minimum, but it is not a defensible historical
validation dataset. Do not describe synthetic tests as historical market validation.

## Offline evaluator

`TrendBacktest.evaluate(candles, config)` replays a chronological candle series:

- At each sample, the trend engine receives only candles up to that sample.
- The future label uses the close after `horizonCandles`.
- The label threshold is ATR at the sample multiplied by `neutralThresholdAtr`.
- It reports a three-class confusion matrix, per-class precision/recall, accuracy,
  balanced accuracy, and sample coverage.
- Invalid, duplicate, or unfinished candles are normalized with the same candle
  validation helper used by the live analysis.

Defaults: 200 warm-up candles, 12-candle forward horizon, ATR(14), and a 1.0 ATR
neutral band. These are evaluation settings, not optimized trading parameters.

## Required real-data protocol

Before claiming BTC/ETH accuracy, collect timestamped OHLCV history independently for
Binance and Nobitex for each supported timeframe (5m, 15m, 30m, 1h, 4h, 1d).
Keep exchange datasets separate; verify chronological order, duplicate timestamps,
missing intervals, OHLC validity, and that each candle is closed.

Use multiple market regimes and a chronological split:
1. Earlier period for exploratory calibration only.
2. Later, untouched period for final reporting.
3. Report each exchange, symbol, and timeframe separately, plus aggregate metrics.
4. Include class support and coverage; do not report accuracy alone.
5. Avoid tuning thresholds on the final evaluation period.

The current repository fetcher requests only 200 candles. This evaluator intentionally
does not silently expand API calls or change live app traffic. A separate data-ingestion
step is needed to retrieve larger historical ranges and persist reproducible datasets.
