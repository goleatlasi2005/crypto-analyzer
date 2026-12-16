#!/usr/bin/env python3
"""Download six months of BTC/ETH candles from Binance and Nobitex into one ZIP.

Python 3.10+, standard library only. No API keys are required.
"""
from __future__ import annotations

import argparse
import calendar
import csv
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from datetime import date, datetime, time as dtime, timezone
from pathlib import Path

SYMBOLS = ("BTCUSDT", "ETHUSDT")
FRAMES = {
    "5m": (300_000, "5", 10),
    "15m": (900_000, "15", 14),
    "30m": (1_800_000, "30", 14),
    "1h": (3_600_000, "60", 0),
    "4h": (14_400_000, "240", 0),
    "1d": (86_400_000, "D", 0),
}
BINANCE_LIMIT = 1000
NOBITEX_LIMIT = 500
NOBITEX_REQUEST_CANDLES = 450
MIN_COVERAGE_PERCENT = 95.0
NOBITEX_SHORT_LOOKBACK_MS = 7 * 86_400_000
NOBITEX_SHORT_TIMEFRAMES = {"5m", "15m", "30m"}
USER_AGENT = "CryptoAnalyzerHistoricalExport/1.0"


def shift_month(day: date, months: int) -> date:
    index = day.year * 12 + day.month - 1 + months
    year, month0 = divmod(index, 12)
    month = month0 + 1
    return date(year, month, min(day.day, calendar.monthrange(year, month)[1]))


def subtract_months(day: date, months: int) -> date:
    return shift_month(day, -months)


def chunks(start_ms: int, end_ms: int, days: int):
    cursor = start_ms
    while cursor < end_ms:
        current = datetime.fromtimestamp(cursor / 1000, timezone.utc)
        if days:
            stop = min(cursor + days * 86_400_000, end_ms)
        else:
            next_day = shift_month(current.date(), 1)
            next_dt = datetime.combine(next_day, current.timetz())
            stop = min(int(next_dt.timestamp() * 1000), end_ms)
        if stop <= cursor:
            raise RuntimeError("Date chunking did not advance")
        yield cursor, stop
        cursor = stop


def http_json(url: str):
    for attempt in range(5):
        req = urllib.request.Request(url, headers={"Accept": "application/json", "User-Agent": USER_AGENT})
        try:
            with urllib.request.urlopen(req, timeout=35) as response:
                return json.loads(response.read().decode("utf-8"))
        except urllib.error.HTTPError as exc:
            if exc.code not in (429, 500, 502, 503, 504) or attempt == 4:
                raise RuntimeError(f"HTTP {exc.code}: {url}") from exc
            retry = exc.headers.get("Retry-After")
            time.sleep(min(float(retry) if retry and retry.isdigit() else 2 ** attempt, 30))
        except (urllib.error.URLError, TimeoutError) as exc:
            if attempt == 4:
                raise RuntimeError(f"Network error: {exc}") from exc
            time.sleep(min(2 ** attempt, 30))
    raise RuntimeError("Network retries exhausted")


def fetch_binance(symbol: str, frame: str, start: int, end: int):
    interval = FRAMES[frame][0]
    result = []
    cursor = start
    pages = 0
    while cursor < end:
        query = urllib.parse.urlencode({
            "symbol": symbol, "interval": frame, "startTime": cursor,
            "endTime": end - 1, "limit": BINANCE_LIMIT,
        })
        rows = http_json("https://api.binance.com/api/v3/klines?" + query)
        pages += 1
        if not rows:
            break
        for row in rows:
            result.append((int(row[0]), int(row[6]), float(row[1]), float(row[2]),
                           float(row[3]), float(row[4]), float(row[5])))
        next_cursor = max(int(row[0]) for row in rows) + interval
        if next_cursor <= cursor:
            raise RuntimeError("Binance pagination did not advance")
        cursor = next_cursor
        if len(rows) < BINANCE_LIMIT:
            break
        time.sleep(0.15)
    return result, pages


def fetch_nobitex(symbol: str, frame: str, start: int, end: int):
    """Fetch bounded time slices so no request depends on ambiguous page offsets.

    Nobitex documents a 500-candle response cap and a page parameter for older
    candles. Keeping each from/to slice below that cap makes page=1 sufficient
    and prevents a server that ignores/reshapes page offsets from silently
    returning only the newest portion of a much larger requested window.
    """
    interval, resolution, _ = FRAMES[frame]
    result = []
    requests_made = 0
    slice_ms = interval * NOBITEX_REQUEST_CANDLES
    cursor = start
    while cursor < end:
        slice_end = min(cursor + slice_ms, end)
        query = urllib.parse.urlencode({
            "symbol": symbol, "resolution": resolution,
            "from": cursor // 1000, "to": (slice_end - 1) // 1000, "page": 1,
        })
        payload = http_json("https://apiv2.nobitex.ir/market/udf/history?" + query)
        requests_made += 1
        status = payload.get("s")
        if status == "no_data":
            cursor = slice_end
            continue
        if status != "ok":
            raise RuntimeError("Nobitex response: " + str(payload.get("errmsg") or status))
        arrays = [payload.get(k, []) for k in ("t", "o", "h", "l", "c", "v")]
        if len({len(a) for a in arrays}) != 1:
            raise RuntimeError("Nobitex returned arrays with inconsistent lengths")
        if len(arrays[0]) > NOBITEX_LIMIT:
            raise RuntimeError("Nobitex exceeded its documented 500-candle response limit")
        for i, stamp in enumerate(arrays[0]):
            open_ms = int(stamp) * 1000
            if not cursor <= open_ms < slice_end:
                raise RuntimeError(
                    "Nobitex returned a candle outside the requested time slice; "
                    "refusing to count it as coverage"
                )
            result.append((open_ms, open_ms + interval - 1, float(arrays[1][i]),
                           float(arrays[2][i]), float(arrays[3][i]), float(arrays[4][i]),
                           float(arrays[5][i])))
        cursor = slice_end
        if cursor < end:
            time.sleep(1.05)
    return result, requests_made


def series_history_range(exchange: str, frame: str, start_ms: int, end_ms: int):
    if exchange == "nobitex" and frame in NOBITEX_SHORT_TIMEFRAMES:
        return max(start_ms, end_ms - NOBITEX_SHORT_LOOKBACK_MS), end_ms
    return start_ms, end_ms


def require_minimum_coverage(metrics, minimum=MIN_COVERAGE_PERCENT):
    coverage = metrics["coverage_percent"]
    if coverage < minimum:
        raise RuntimeError(
            f"Historical coverage is only {coverage:.2f}% "
            f"(minimum required: {minimum:.2f}%); series is incomplete"
        )


def audit_and_write(rows, interval, start, end, output: Path, now_ms: int):
    in_range = [r for r in rows if start <= r[0] < end]
    valid = []
    invalid = unfinished = 0
    for r in in_range:
        ot, ct, op, hi, lo, cl, vol = r
        good = (ct >= ot and all(map(lambda x: x == x and abs(x) != float("inf"), (op, hi, lo, cl, vol)))
                and vol >= 0 and hi >= max(op, cl) and lo <= min(op, cl) and hi >= lo)
        if not good:
            invalid += 1
        elif ct >= now_ms:
            unfinished += 1
        else:
            valid.append(r)
    by_time = {row[0]: row for row in valid}
    ordered = [by_time[k] for k in sorted(by_time)]
    duplicates = len(valid) - len(ordered)
    missing = irregular = 0
    for a, b in zip(ordered, ordered[1:]):
        delta = b[0] - a[0]
        if delta > interval:
            missing += max(0, delta // interval - 1)
            if delta % interval:
                irregular += 1
        elif delta <= 0 or delta % interval:
            irregular += 1
    with output.open("w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f)
        writer.writerow(["open_time_utc_ms", "close_time_utc_ms", "open", "high", "low", "close", "volume"])
        writer.writerows(ordered)
    expected = max(0, (end - start) // interval)
    return {
        "expected_candles": expected, "actual_closed_valid_candles": len(ordered),
        "coverage_percent": round(100 * len(ordered) / expected, 2) if expected else 0,
        "raw_rows_received": len(rows), "duplicate_rows_removed": duplicates,
        "invalid_rows_removed": invalid, "unfinished_rows_removed": unfinished,
        "missing_intervals_between_rows": missing, "irregular_gaps": irregular,
        "first_open_time_utc": datetime.fromtimestamp(ordered[0][0] / 1000, timezone.utc).isoformat() if ordered else None,
        "last_open_time_utc": datetime.fromtimestamp(ordered[-1][0] / 1000, timezone.utc).isoformat() if ordered else None,
    }


def main():
    parser = argparse.ArgumentParser(description="Download six months of BTC/ETH OHLCV history.")
    parser.add_argument("--months", type=int, default=6)
    parser.add_argument("--output", default="crypto-history-six-months.zip")
    args = parser.parse_args()
    if not 1 <= args.months <= 24:
        parser.error("--months must be between 1 and 24")

    today = datetime.now(timezone.utc).date()
    start_day = subtract_months(today, args.months)
    start_ms = int(datetime.combine(start_day, dtime.min, timezone.utc).timestamp() * 1000)
    end_ms = int(datetime.combine(today, dtime.min, timezone.utc).timestamp() * 1000)
    now_ms = int(datetime.now(timezone.utc).timestamp() * 1000)
    if end_ms <= start_ms:
        raise SystemExit("Date range is empty")

    output = Path(args.output).resolve()
    work = output.parent / (output.stem + "_files")
    work.mkdir(parents=True, exist_ok=True)
    report = {
        "generated_utc": datetime.now(timezone.utc).isoformat(),
        "range_start_utc": datetime.fromtimestamp(start_ms / 1000, timezone.utc).isoformat(),
        "range_end_exclusive_utc": datetime.fromtimestamp(end_ms / 1000, timezone.utc).isoformat(),
        "months": args.months, "symbols": list(SYMBOLS), "timeframes": list(FRAMES),
        "notes": [
            "All timestamps are UTC milliseconds.",
            "5m data is partitioned into 10-day logical windows; Nobitex requests are subdivided to at most 450 expected candles per request.",
            "15m and 30m data are partitioned into 14-day logical windows; Nobitex requests are subdivided to at most 450 expected candles per request.",
            "1h, 4h and 1d data are partitioned into calendar-month windows; Nobitex requests remain below its 500-candle response cap.",
            "Nobitex uses one week for 5m/15m/30m and six months for 1h/4h/1d; Binance retains six months for all frames.",
            "No candles are synthesized to fill gaps. Coverage is measured against each series requested range.",
            "A series with an API error is marked failed; the report never treats it as complete."
        ],
        "series": []
    }
    total = len(SYMBOLS) * 2 * len(FRAMES)
    done = 0
    for exchange in ("binance", "nobitex"):
        for symbol in SYMBOLS:
            for frame, (interval, _, window_days) in FRAMES.items():
                done += 1
                print(f"[{done}/{total}] {exchange} {symbol} {frame}", flush=True)
                all_rows = []
                pages = 0
                filename = None
                metrics = {}
                series_start_ms, series_end_ms = series_history_range(exchange, frame, start_ms, end_ms)
                try:
                    for part_start, part_end in chunks(series_start_ms, series_end_ms, window_days):
                        if exchange == "binance":
                            rows, count = fetch_binance(symbol, frame, part_start, part_end)
                        else:
                            rows, count = fetch_nobitex(symbol, frame, part_start, part_end)
                        all_rows.extend(rows)
                        pages += count
                    filename = f"{exchange}_{symbol}_{frame}.csv"
                    metrics = audit_and_write(all_rows, interval, series_start_ms, series_end_ms,
                                               work / filename, now_ms)
                    require_minimum_coverage(metrics)
                    status = "success"
                    errors = []
                except Exception as exc:
                    errors = [str(exc)]
                    status = "failed"
                    print(f"  ERROR: {exc}", file=sys.stderr, flush=True)
                report["series"].append({
                    "exchange": exchange, "symbol": symbol, "timeframe": frame,
                    "status": status, "api_pages": pages, "csv_file": filename,
                    "history_start_utc": datetime.fromtimestamp(series_start_ms / 1000, timezone.utc).isoformat(),
                    "history_end_exclusive_utc": datetime.fromtimestamp(series_end_ms / 1000, timezone.utc).isoformat(),
                    "errors": errors, **metrics
                })
    (work / "audit_report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        for path in sorted(work.iterdir()):
            if path.is_file():
                archive.write(path, path.name)
    successes = sum(x["status"] == "success" for x in report["series"])
    failures = total - successes
    print(f"\nZIP: {output}")
    print(f"Successful series: {successes}/{total}; failed: {failures}")
    print("Inspect audit_report.json inside the ZIP before using the data.")
    if failures:
        raise SystemExit(2)


if __name__ == "__main__":
    main()
