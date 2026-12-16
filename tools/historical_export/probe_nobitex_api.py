#!/usr/bin/env python3
"""Read-only public Nobitex UDF history probe; no authentication or trading."""
import json
import time
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

URL = "https://apiv2.nobitex.ir/market/udf/history"
SYMBOLS = ("BTCUSDT", "ETHUSDT")
FRAMES = {"5m": (300, "5"), "15m": (900, "15"), "30m": (1800, "30")}
OLD = int(datetime(2026, 6, 16, tzinfo=timezone.utc).timestamp())
RECENT = int(datetime(2026, 12, 9, tzinfo=timezone.utc).timestamp())


def probe(symbol, frame, resolution, start, end, page, case):
    params = {"symbol": symbol, "resolution": resolution, "to": end, "page": page}
    if start is not None:
        params["from"] = start
    query = urllib.parse.urlencode(params)
    request = urllib.request.Request(
        URL + "?" + query,
        headers={"Accept": "application/json", "User-Agent": "TraderBot/HistoryDiagnostic"},
    )
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            payload = json.loads(response.read().decode("utf-8"))
        stamps = payload.get("t") or []
        return {
            "symbol": symbol, "timeframe": frame, "case": case,
            "from": start, "to": end, "page": page,
            "status": payload.get("s"), "error": payload.get("errmsg"),
            "count": len(stamps),
            "first_utc": datetime.fromtimestamp(stamps[0], timezone.utc).isoformat() if stamps else None,
            "last_utc": datetime.fromtimestamp(stamps[-1], timezone.utc).isoformat() if stamps else None,
            "first_ts": stamps[0] if stamps else None, "last_ts": stamps[-1] if stamps else None,
            "in_range": all((start is None or start <= stamp) and stamp <= end for stamp in stamps),
            "increasing": all(a < b for a, b in zip(stamps, stamps[1:])),
        }
    except Exception as exc:
        return {
            "symbol": symbol, "timeframe": frame, "case": case,
            "from": start, "to": end, "page": page,
            "error": f"{type(exc).__name__}: {exc}",
        }


def main():
    report = {"generated_utc": datetime.now(timezone.utc).isoformat(), "probes": []}
    symbol = "BTCUSDT"
    now_ts = int(datetime.now(timezone.utc).timestamp())
    for frame, (seconds, resolution) in FRAMES.items():
        # First establish the recent bounded-window baseline.
        recent_start = now_ts - 450 * seconds
        cases = [
            ("recent_bounded_page1", recent_start, now_ts, 1),
            ("to_only_page1", None, now_ts, 1),
            ("to_only_page2", None, now_ts, 2),
            ("to_only_page3", None, now_ts, 3),
        ]
        # Test pagination over the entire requested six-month interval.
        # If page=1/2/... is the intended cursor, successive pages should
        # return older timestamp ranges rather than no_data or repeats.
        page_numbers = {
            "5m": (1, 2, 3, 10, 50, 100, 106),
            "15m": (1, 2, 3, 10, 20, 36),
            "30m": (1, 2, 3, 10, 18),
        }[frame]
        for page in page_numbers:
            cases.append(("six_month_range_page", OLD, now_ts, page))
        for case, start, end, page in cases:
            item = probe(symbol, frame, resolution, start, end, page, case)
            report["probes"].append(item)
            print(json.dumps(item, sort_keys=True))
            time.sleep(1.05)
    Path("nobitex-history-probe.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
    )

if __name__ == "__main__":
    main()
