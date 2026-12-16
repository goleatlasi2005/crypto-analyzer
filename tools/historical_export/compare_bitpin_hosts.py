#!/usr/bin/env python3
"""Verify six months of Bitpin candle history for BTC and ETH.

Requests are split into bounded time windows so the 5-minute timeframe does
not exceed the exchange's per-request candle limit. This is read-only.
"""
import concurrent.futures
import json
import time
import urllib.error
import urllib.parse
import urllib.request

HOSTS = ("https://api.bitpin.ir", "https://api.bitpin.org")
PRIMARY_HOST = "https://api.bitpin.ir"
SYMBOLS = ("BTC_USDT", "ETH_USDT")
FRAMES = {"5m": 300, "15m": 900, "30m": 1800, "1h": 3600, "4h": 14400, "1d": 86400}
HISTORY_DAYS = 183
MAX_CANDLES_PER_REQUEST = 9000
USER_AGENT = "CryptoAnalyzerBitpinHistoryCheck/1.0"


def request_json(host, symbol, frame, start, end):
    query = urllib.parse.urlencode({
        "symbol": symbol, "res": frame, "from": start, "to": end
    })
    url = f"{host}/api/v1/mkt/candles/?{query}"
    request = urllib.request.Request(
        url, headers={"Accept": "application/json", "User-Agent": USER_AGENT}
    )
    started = time.monotonic()
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            payload = json.loads(response.read().decode("utf-8"))
            status = response.status
        if not isinstance(payload, list):
            raise ValueError(f"Expected list payload, got {type(payload).__name__}")
        return {
            "status": status, "latency_ms": round((time.monotonic() - started) * 1000),
            "rows": payload, "error": None,
        }
    except (urllib.error.URLError, TimeoutError, ValueError) as exc:
        return {
            "status": getattr(exc, "code", None),
            "latency_ms": round((time.monotonic() - started) * 1000),
            "rows": [], "error": str(exc),
        }


def check_series(host, symbol, frame, now):
    interval = FRAMES[frame]
    end = (now // interval) * interval
    start = ((now - HISTORY_DAYS * 86400) // interval) * interval
    chunk_seconds = MAX_CANDLES_PER_REQUEST * interval
    windows = []
    cursor = start
    while cursor < end:
        window_end = min(cursor + chunk_seconds, end)
        windows.append((cursor, window_end))
        cursor = window_end

    all_rows = []
    errors = []
    statuses = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
        futures = [
            pool.submit(request_json, host, symbol, frame, left, right)
            for left, right in windows
        ]
        for (left, right), future in zip(windows, futures):
            result = future.result()
            statuses.append(result["status"])
            if result["error"]:
                errors.append(f"{left}-{right}: {result['error']}")
            all_rows.extend(result["rows"])

    valid = []
    invalid = 0
    resolutions = set()
    for row in all_rows:
        if not isinstance(row, dict):
            invalid += 1
            continue
        try:
            ts = float(row["ts"])
            values = [float(row[k]) for k in ("open", "high", "low", "close", "volume")]
            if not (start <= ts < end) or not all(map(lambda x: x == x and abs(x) != float("inf"), values)):
                invalid += 1
                continue
            if values[1] < max(values[0], values[2], values[3]) or values[2] > min(values[0], values[1], values[3]) or values[4] < 0:
                invalid += 1
                continue
            valid.append((int(ts), row))
            if row.get("resolution") is not None:
                resolutions.add(str(row["resolution"]))
        except (KeyError, TypeError, ValueError, OverflowError):
            invalid += 1

    by_ts = {}
    duplicates = 0
    for ts, row in valid:
        if ts in by_ts:
            duplicates += 1
        else:
            by_ts[ts] = row

    timestamps = sorted(by_ts)
    expected_resolution = frame
    resolution_ok = sorted(resolutions) == [expected_resolution]
    gaps = sum(
        max(0, (timestamps[i] - timestamps[i - 1]) // interval - 1)
        for i in range(1, len(timestamps))
    )
    return {
        "http_statuses": statuses,
        "requests": len(windows),
        "raw_candles": len(all_rows),
        "unique_valid_candles": len(timestamps),
        "invalid_candles": invalid,
        "duplicate_candles": duplicates,
        "missing_intervals_between_returned_candles": gaps,
        "first_candle_utc": time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(timestamps[0])) if timestamps else None,
        "last_candle_utc": time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(timestamps[-1])) if timestamps else None,
        "requested_start_utc": time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(start)),
        "requested_end_exclusive_utc": time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(end)),
        "resolution_values": sorted(resolutions),
        "resolution_ok": resolution_ok,
        "errors": errors,
    }


def main():
    now = int(time.time())
    report = {
        "history_days": HISTORY_DAYS,
        "symbols": list(SYMBOLS),
        "timeframes": list(FRAMES),
        "hosts": {},
    }
    for host in HOSTS:
        host_result = {}
        for symbol in SYMBOLS:
            for frame in FRAMES:
                key = f"{symbol}:{frame}"
                host_result[key] = check_series(host, symbol, frame, now)
        report["hosts"][host] = host_result

    print(json.dumps(report, indent=2, ensure_ascii=False))
    with open("bitpin-host-comparison.json", "w", encoding="utf-8") as output:
        json.dump(report, output, indent=2, ensure_ascii=False)

    failures = []
    warnings = []
    for host, results in report["hosts"].items():
        for key, result in results.items():
            issues = []
            if result["errors"] or not result["http_statuses"] or any(s != 200 for s in result["http_statuses"]):
                issues.append(f"request errors/statuses: {result['errors']} / {result['http_statuses']}")
            if result["unique_valid_candles"] == 0:
                issues.append("no valid historical candles returned")
            if not result["resolution_ok"]:
                issues.append(f"unexpected resolutions: {result['resolution_values']}")
            if result["invalid_candles"]:
                issues.append(f"{result['invalid_candles']} invalid candles")
            if issues:
                message = f"{host} {key}: " + "; ".join(issues)
                (failures if host == PRIMARY_HOST else warnings).append(message)

    print("\nPrimary host: " + PRIMARY_HOST)
    if warnings:
        print("\nAlternative-host warnings (diagnostic only):")
        for warning in warnings:
            print(f"- {warning}")
    if failures:
        print("\nPRIMARY BITPIN SIX-MONTH HISTORY VALIDATION FAILED:")
        for failure in failures:
            print(f"- {failure}")
        raise SystemExit(1)
    print("\nPRIMARY BITPIN SIX-MONTH HISTORY VALIDATION PASSED.")


if __name__ == "__main__":
    main()
