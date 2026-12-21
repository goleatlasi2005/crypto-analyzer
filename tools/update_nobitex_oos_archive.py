#!/usr/bin/env python3
"""Incrementally persist Nobitex BTC/ETH candles for a 30-day untouched OOS window.

Short timeframes are bootstrapped from the API's currently available rolling window,
then accumulated locally each day. The repository's diagnostic branch is the durable
store; no third-party market-data source is used.
"""
import csv
import json
import os
import time
import urllib.parse
import urllib.request
from pathlib import Path

BASE_URL = "https://apiv2.nobitex.ir/market/udf/history"
CUTOFF = 1797811200  # 2026-12-21 00:00:00 UTC; start of the fresh 30-day OOS window
DATA_DIR = Path(os.environ.get("NOBITEX_DATA_DIR", "diagnostics/nobitex_oos_30d"))
TIMEFRAMES = {
    "5m": ("5", 300),
    "15m": ("15", 900),
    "30m": ("30", 1800),
    "1h": ("60", 3600),
    "4h": ("240", 14400),
    "1d": ("D", 86400),
}
SYMBOLS = ("BTCUSDT", "ETHUSDT")
HEADER = ("ts", "open", "high", "low", "close", "volume")
USER_AGENT = "crypto-analyzer-nobitex-oos-archive/1.0"


def request_page(symbol, resolution, start, end, page):
    query = urllib.parse.urlencode({
        "symbol": symbol, "resolution": resolution,
        "from": int(start), "to": int(end), "page": int(page)
    })
    url = BASE_URL + "?" + query
    last_error = None
    for attempt in range(4):
        try:
            req = urllib.request.Request(url, headers={
                "User-Agent": USER_AGENT, "Accept": "application/json"
            })
            with urllib.request.urlopen(req, timeout=35) as response:
                payload = json.loads(response.read().decode("utf-8"))
            status = payload.get("s")
            if status == "no_data":
                return []
            if status != "ok":
                raise RuntimeError(f"UDF status={status}: {payload.get('errmsg', '')}")
            arrays = [payload.get(k, []) for k in ("t", "o", "h", "l", "c", "v")]
            lengths = {len(a) for a in arrays}
            if len(lengths) != 1:
                raise RuntimeError("UDF response arrays have different lengths")
            return [
                (int(t), float(o), float(h), float(l), float(c), float(v))
                for t, o, h, l, c, v in zip(*arrays)
            ]
        except Exception as exc:
            last_error = exc
            if attempt < 3:
                time.sleep(2 ** attempt)
    raise RuntimeError(f"Request failed for {symbol} resolution={resolution} page={page}: {last_error}")


def read_existing(path):
    if not path.exists():
        return {}
    result = {}
    with path.open(newline="") as f:
        reader = csv.DictReader(f)
        if tuple(reader.fieldnames or ()) != HEADER:
            raise RuntimeError(f"Unexpected CSV schema in {path}")
        for row in reader:
            ts = int(row["ts"])
            result[ts] = (ts, float(row["open"]), float(row["high"]),
                          float(row["low"]), float(row["close"]), float(row["volume"]))
    return result


def validate(rows, interval, label):
    previous = None
    gaps = []
    for row in rows:
        ts, o, h, low, c, v = row
        if min(o, h, low, c, v) < 0 or h < max(o, low, c) or low > min(o, c):
            raise RuntimeError(f"Invalid OHLCV in {label}: {row}")
        if previous is not None:
            delta = ts - previous
            if delta <= 0:
                raise RuntimeError(f"Non-increasing timestamps in {label}")
            if delta > interval * 1.5:
                gaps.append({"from": previous, "to": ts, "missing_intervals": max(1, round(delta / interval) - 1)})
        previous = ts
    return gaps


def update_dataset(symbol, timeframe, now):
    resolution, interval = TIMEFRAMES[timeframe]
    name = f"{symbol}_{timeframe}.csv"
    path = DATA_DIR / name
    existing = read_existing(path)

    # First bootstrap: minute frames are intentionally limited to the currently
    # available week; higher frames start with six months for indicator warm-up.
    if existing:
        start = max(0, max(existing) - 2 * interval)
    else:
        lookback = 7 * 86400 if timeframe in ("5m", "15m", "30m") else 183 * 86400
        start = now - lookback

    fetched = {}
    page = 1
    while page <= 30:
        batch = request_page(symbol, resolution, start, now, page)
        if not batch:
            break
        for row in batch:
            fetched[row[0]] = row
        if len(batch) < 500:
            break
        page += 1
        time.sleep(0.25)

    merged = dict(existing)
    merged.update(fetched)

    # Exclude the currently forming candle; only closed candles enter the test set.
    last_closed_open = (now // interval) * interval - interval
    merged = {ts: row for ts, row in merged.items() if ts <= last_closed_open}
    rows = [merged[k] for k in sorted(merged)]
    if not rows:
        raise RuntimeError(f"No closed candles available for {symbol} {timeframe}")

    gaps = validate(rows, interval, f"{symbol}_{timeframe}")
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="") as f:
        writer = csv.writer(f)
        writer.writerow(HEADER)
        writer.writerows(rows)

    warmup = sum(1 for r in rows if r[0] < CUTOFF)
    oos = len(rows) - warmup
    if warmup < 60:
        raise RuntimeError(f"Insufficient pre-cutoff warm-up candles for {symbol} {timeframe}: {warmup}")
    print(
        f"ARCHIVE_DATASET symbol={symbol} timeframe={timeframe} total={len(rows)} "
        f"warmup={warmup} oos={oos} first={rows[0][0]} last={rows[-1][0]} "
        f"new_or_refreshed={len(fetched)} gaps={len(gaps)} file={path}"
    )
    return {
        "symbol": symbol, "timeframe": timeframe, "file": str(path),
        "candles_total": len(rows), "warmup_before_cutoff": warmup,
        "oos_after_cutoff": oos, "first_timestamp": rows[0][0],
        "last_closed_timestamp": rows[-1][0], "new_or_refreshed_rows": len(fetched),
        "gap_count": len(gaps), "gaps": gaps
    }


def main():
    now = int(time.time())
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    results = []
    for symbol in SYMBOLS:
        for timeframe in TIMEFRAMES:
            results.append(update_dataset(symbol, timeframe, now))
            time.sleep(0.25)

    manifest = {
        "source": "Nobitex official /market/udf/history only",
        "api_base": BASE_URL,
        "collection_started_at_utc": "2026-12-21T00:00:00Z",
        "oos_cutoff_unix": CUTOFF,
        "oos_cutoff_utc": "2026-12-21T00:00:00Z",
        "target_days": 30,
        "target_end_unix": CUTOFF + 30 * 86400,
        "last_updated_unix": now,
        "last_updated_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(now)),
        "datasets": results
    }
    (DATA_DIR / "manifest.json").write_text(json.dumps(manifest, indent=2))
    print("ARCHIVE_UPDATE_OK datasets=12 target_oos_days=30")
    for item in results:
        print(
            f"ARCHIVE_SUMMARY {item['symbol']} {item['timeframe']}: "
            f"{item['candles_total']} total, {item['oos_after_cutoff']} OOS, "
            f"{item['gap_count']} gaps"
        )


if __name__ == "__main__":
    main()
