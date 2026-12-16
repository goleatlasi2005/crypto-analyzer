# Six-month historical candle ingestion

This feature is an explicit offline data-import path. It does not increase the live
analysis request from 200 candles and does not change the live refresh schedule.

## Range and symbols

Use HistoricalDateRange.lastSixCalendarMonths() to create the requested interval.
The range is calculated in UTC by subtracting six calendar months, not by assuming
that six months always equals 180 days. The end timestamp is exclusive.

HistoricalHistoryImporter runs the BTC/ETH × six-timeframe plan for Binance and Nobitex.
Binance retains six months for all six timeframes. Nobitex uses one week for 5m, 15m,
and 30m, and six calendar months for 1h, 4h, and 1d. It reports per-series
success/failure and page progress, and writes each successful series as soon as it
finishes so a later failure does not erase earlier datasets. Keep Binance and Nobitex
datasets separate. Supported symbols are BTC and
ETH (normalized to BTCUSDT and ETHUSDT); supported intervals are 5m, 15m, 30m, 1h,
4h, and 1d.

## Pagination

- Binance Spot klines use startTime, endTime, and limit=1000. The next page
  starts one interval after the last returned candle's open time. The official API
  documents chronological results and time-window pagination:
  https://developers.binance.com/en/docs/products/spot/rest-api
- Nobitex UDF history uses Unix seconds, a resolution string, and page; the
  documented response limit is 500 candles per page:
  https://github.com/nobitex/docs-api/blob/master/source/includes/_market_data.md
- Requests are sequential and paced. HTTP 429 and server errors use bounded retries
  and backoff. Other HTTP errors fail the import rather than being silently skipped.
- A repeated Nobitex page stops the import with an error so a pagination loop cannot
  silently create a false dataset.

## Time and market-session handling

Crypto markets are generally continuous; the importer does not invent a daily close
or apply stock-market opening/closing hours. It preserves exchange candle open times
as UTC Unix milliseconds. Nobitex timestamps arrive in Unix seconds and are converted
to milliseconds. A candle is included only when its close time is earlier than the
current clock and its open time is inside the requested half-open range.

There is no synthetic candle insertion. Missing intervals, irregular timestamp gaps,
duplicates, malformed OHLCV rows, and unfinished candles are counted in
HistoricalDataQuality. Gaps are retained as gaps for downstream evaluation.
The daily candle's exchange-provided timestamp is preserved; it is not shifted to the
device's local timezone or to European daylight-saving time. Live analysis uses these
same timeframe-specific lookback ranges for Nobitex. Binance's existing live request
and its 200-candle limit are unchanged.

## Storage

HistoricalDatasetStore writes one CSV per exchange/symbol/timeframe under the
directory supplied by the caller. Files use UTC Unix milliseconds and can be
reproduced from the same request range. Saving one dataset never mixes its candles
with another exchange or timeframe.

## Evaluation guardrails

Pass only validated, closed candles to TrendBacktest.evaluate. Report the data
quality counters alongside trend metrics. A dataset with missing intervals or
incomplete pagination must not be presented as complete six-month coverage.
Synthetic unit tests verify code behavior; they are not historical market results.
