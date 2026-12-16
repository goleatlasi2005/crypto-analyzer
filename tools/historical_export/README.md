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

- 5-minute candles are divided into consecutive 10-day logical windows.
- 15-minute and 30-minute candles are divided into consecutive 14-day logical windows.\n- 1h, 4h and 1d candles are divided into calendar-month windows.
- Every logical window is still paginated: Binance uses at most 1,000 candles per API page and Nobitex at most 500 per page.
- A repeated Nobitex page or exhausted safety limit is reported as a failed series; the tool does not silently mark it complete.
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
