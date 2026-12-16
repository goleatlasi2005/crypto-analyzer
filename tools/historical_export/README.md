# Standalone historical data export

This utility downloads BTCUSDT and ETHUSDT candles from Binance and Nobitex for six calendar months (default), and packages the 24 source/symbol/timeframe CSV datasets plus an audit report into one ZIP.

## Easiest method: GitHub Actions (no local Python installation)

1. Open the repository's **Actions** tab.
2. Select **Download six-month crypto history**.
3. Press **Run workflow** and keep the default **6** months.
4. Open the newly created workflow run.
5. Under **Artifacts**, download `crypto-history-6-months`.
6. Extract the ZIP and keep `audit_report.json` with the CSV files.

The workflow is manually triggered; it does not run on every push.

## Download windows and API pagination

- 5-minute candles are divided into consecutive 10-day logical windows; 15-minute and 30-minute candles use 14-day logical windows.
- 1h, 4h and 1d candles are divided into calendar-month windows.
- For Nobitex, each logical window is further split into API requests containing at most 450 expected candles. This stays below the documented 500-candle response cap and avoids depending on ambiguous page offsets.
- Every Nobitex request uses an explicit UTC `from`/`to` range and `page=1`; any returned candle outside that exact slice fails the series.
- A series with less than 95% candle coverage is marked failed, even if the API returned HTTP-success responses. The CSV and audit metrics are retained in the partial ZIP for diagnosis.
- UTC timestamps are used throughout. The current unfinished candle is excluded.
- Missing candles are never synthesized.

## ZIP contents

- Up to 24 CSV files: one per exchange, symbol and timeframe.
- `audit_report.json`: expected/actual candles, coverage, duplicates, malformed and unfinished rows, gaps, first/last timestamps, page counts, and any errors.

A series that fails is explicitly marked `failed` in the report. If any series fails, the workflow run is marked failed even though the partial ZIP is uploaded for diagnosis.

## Local execution (optional)

Requires Python 3.10+ and internet access; no third-party packages or API keys:

```bash
python tools/historical_export/download_history.py --months 6
```
