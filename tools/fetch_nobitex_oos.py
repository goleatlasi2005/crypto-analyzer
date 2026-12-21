#!/usr/bin/env python3
"""Fetch a fresh Nobitex-only out-of-sample window for Kotlin BUY-filter validation."""
import csv, json, os, sys, time, urllib.parse, urllib.request
from pathlib import Path

BASE = "https://apiv2.nobitex.ir/market/udf/history"
CUTOFF = 1797465600  # 2026-12-17T00:00:00Z; prior archive ends 2026-12-16
SHORT = {"5m": "5", "15m": "15", "30m": "30"}
RES = {"5m": "5", "15m": "15", "30m": "30", "1h": "60", "4h": "240", "1d": "D"}
SYMBOLS = ("BTCUSDT", "ETHUSDT")

def fetch(symbol, tf, now):
    start = max(CUTOFF - 7 * 86400, now - 7 * 86400) if tf in SHORT else now - 183 * 86400
    rows = {}
    for page in range(1, 21):
        params = urllib.parse.urlencode({
            "symbol": symbol, "resolution": RES[tf],
            "from": start, "to": now, "page": page
        })
        req = urllib.request.Request(BASE + "?" + params, headers={"User-Agent": "crypto-analyzer-oos-validation/1.0"})
        with urllib.request.urlopen(req, timeout=30) as response:
            data = json.loads(response.read().decode("utf-8"))
        status = data.get("s")
        if status == "no_data":
            break
        if status != "ok":
            raise RuntimeError(f"{symbol} {tf} page {page}: API status={status}, error={data.get('errmsg')}")
        arrays = [data.get(k, []) for k in ("t", "o", "h", "l", "c", "v")]
        if len({len(a) for a in arrays}) != 1:
            raise RuntimeError(f"{symbol} {tf}: mismatched UDF arrays")
        if not arrays[0]:
            break
        for values in zip(*arrays):
            ts = int(values[0])
            rows[ts] = (ts, *[float(x) for x in values[1:]])
        if len(arrays[0]) < 500:
            break
        time.sleep(0.25)
    ordered = [rows[k] for k in sorted(rows)]
    if not ordered:
        raise RuntimeError(f"No Nobitex candles returned for {symbol} {tf}")
    # Basic integrity validation: unique timestamps and valid OHLC bounds.
    for r in ordered:
        _, o, h, l, c, v = r
        if min(o, h, l, c, v) < 0 or h < max(o, c, l) or l > min(o, c):
            raise RuntimeError(f"Invalid OHLCV row in {symbol} {tf}: {r}")
    split = next((i for i, r in enumerate(ordered) if r[0] >= CUTOFF), None)
    if split is None or split < 61 or split >= len(ordered):
        raise RuntimeError(f"Insufficient pre-cutoff warmup or post-cutoff test candles: {symbol} {tf}, n={len(ordered)}, split={split}")
    out = Path("diagnostics/nobitex_oos") / f"{symbol}_{tf}.csv"
    out.parent.mkdir(parents=True, exist_ok=True)
    with out.open("w", newline="") as f:
        w = csv.writer(f)
        w.writerow(("ts", "open", "high", "low", "close", "volume"))
        w.writerows(ordered)
    print(f"OOS_DATASET symbol={symbol} timeframe={tf} candles={len(ordered)} split={split} test={len(ordered)-split} first={ordered[0][0]} cutoff={CUTOFF} last={ordered[-1][0]} file={out}")
    return out, split

def main():
    now = int(time.time())
    manifest = []
    for symbol in SYMBOLS:
        for tf in RES:
            path, split = fetch(symbol, tf, now)
            manifest.append({"path": str(path), "symbol": symbol, "timeframe": tf, "split_index": split})
    Path("diagnostics/nobitex_oos/manifest.json").write_text(json.dumps({
        "source": "Nobitex official UDF OHLC API only",
        "cutoff_unix": CUTOFF,
        "retrieved_at_unix": now,
        "datasets": manifest
    }, indent=2))
    print(f"Fetched and validated {len(manifest)} fresh Nobitex datasets.")
if __name__ == "__main__":
    main()
