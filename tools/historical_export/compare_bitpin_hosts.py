#!/usr/bin/env python3
"""Compare Bitpin public API hosts using identical live requests.

This diagnostic intentionally performs read-only public market-data requests.
"""
import json
import time
import urllib.error
import urllib.parse
import urllib.request

HOSTS = ("https://api.bitpin.ir", "https://api.bitpin.org")
SYMBOLS = ("BTC_USDT", "ETH_USDT")
FRAMES = ("5m", "15m", "1h", "1d")
USER_AGENT = "CryptoAnalyzerBitpinHostCheck/1.0"


def request_json(url):
    request = urllib.request.Request(
        url, headers={"Accept": "application/json", "User-Agent": USER_AGENT}
    )
    started = time.monotonic()
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            body = response.read().decode("utf-8")
            status = response.status
        payload = json.loads(body)
        return {
            "status": status,
            "latency_ms": round((time.monotonic() - started) * 1000),
            "type": type(payload).__name__,
            "count": len(payload) if isinstance(payload, list) else None,
            "resolution_values": sorted({
                str(row.get("resolution")) for row in payload
                if isinstance(row, dict) and row.get("resolution") is not None
            }) if isinstance(payload, list) else [],
            "first_ts": payload[0].get("ts") if isinstance(payload, list) and payload else None,
            "error": None,
        }
    except (urllib.error.URLError, TimeoutError, ValueError) as exc:
        return {
            "status": getattr(getattr(exc, "code", None), "real", None)
                      or getattr(exc, "code", None),
            "latency_ms": round((time.monotonic() - started) * 1000),
            "type": None, "count": None, "resolution_values": [],
            "first_ts": None, "error": str(exc),
        }


def main():
    end = int(time.time())
    start = end - 24 * 60 * 60
    report = {}
    for host in HOSTS:
        results = {}
        for symbol in SYMBOLS:
            for frame in FRAMES:
                query = urllib.parse.urlencode({
                    "symbol": symbol, "res": frame, "from": start, "to": end
                })
                key = f"candles:{symbol}:{frame}"
                results[key] = request_json(
                    f"{host}/api/v1/mkt/candles/?{query}"
                )
        results["tickers"] = request_json(f"{host}/api/v1/mkt/tickers/")
        report[host] = results
    print(json.dumps(report, indent=2, ensure_ascii=False))
    with open("bitpin-host-comparison.json", "w", encoding="utf-8") as output:
        json.dump(report, output, indent=2, ensure_ascii=False)
    print("\nInterpretation: compare HTTP status, response type, candle count, "
          "resolution values and latency for the same symbol/timeframe/range.")


if __name__ == "__main__":
    main()
