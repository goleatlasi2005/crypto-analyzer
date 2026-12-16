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
PRIMARY_HOST = "https://api.bitpin.ir"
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

    failures = []
    warnings = []
    for host, results in report.items():
        for key, result in results.items():
            issues = []
            if result["status"] != 200:
                issues.append(f"HTTP {result['status']} ({result['error']})")
            elif result["type"] != "list":
                issues.append(f"expected list payload, got {result['type']}")
            elif key.startswith("candles:"):
                expected_resolution = key.rsplit(":", 1)[-1]
                if not result["count"]:
                    issues.append("empty candle response")
                if result["resolution_values"] != [expected_resolution]:
                    issues.append(f"unexpected resolutions {result['resolution_values']}")
            elif key == "tickers" and not result["count"]:
                issues.append("empty ticker response")
            if issues:
                message = f"{host} {key}: " + "; ".join(issues)
                if host == PRIMARY_HOST:
                    failures.append(message)
                else:
                    warnings.append(message)

    print("\\nPrimary host: " + PRIMARY_HOST)
    if warnings:
        print("\\nAlternative-host warnings (diagnostic only):")
        for warning in warnings:
            print(f"- {warning}")
    if failures:
        print("\\nPRIMARY BITPIN HOST VALIDATION FAILED:")
        for failure in failures:
            print(f"- {failure}")
        raise SystemExit(1)
    print("\\nPRIMARY BITPIN HOST VALIDATION PASSED: all required endpoints returned valid data.")



if __name__ == "__main__":
    main()
