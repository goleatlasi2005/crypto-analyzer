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
            "in_range": all(start <= stamp <= end for stamp in stamps),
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
    for symbol in SYMBOLS:
        for frame, (seconds, resolution) in FRAMES.items():
            old_end = OLD + 450 * seconds
            recent_end = RECENT + 450 * seconds
            cases = [
                ("old_bounded", OLD, old_end, 1),
                ("old_bounded_page2", OLD, old_end, 2),
                ("recent_bounded", RECENT, recent_end, 1),
            ]
            wide_end = OLD + 1200 * seconds
            cases.extend(("wide_window", OLD, wide_end, page) for page in (1, 2, 3))
            for case, start, end, page in cases:
                item = probe(symbol, frame, resolution, start, end, page, case)
                report["probes"].append(item)
                print(json.dumps(item, sort_keys=True))
                time.sleep(1.05)

        # Verify the documented older-page mode with only "to" (no "from").
        # Probe representative page numbers up to the six-month page estimate.
        now_ts = int(datetime.now(timezone.utc).timestamp())
        page_sets = {
            "5m": (1, 2, 3, 10, 50, 100, 106),
            "15m": (1, 2, 3, 10, 20, 36),
            "30m": (1, 2, 3, 10, 18),
        }
        for page in page_sets[frame]:
            item = probe(symbol, frame, resolution, None, now_ts, page, "to_only_pagination")
            report["probes"].append(item)
            print(json.dumps(item, sort_keys=True))
            time.sleep(1.05)
    Path("nobitex-history-probe.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
    )


if __name__ == "__main__":
    main()
