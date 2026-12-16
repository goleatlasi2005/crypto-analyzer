#!/usr/bin/env python3
"""Read-only diagnostic of official Binance public market-data access.

Tests the repository's existing REST host and Binance's documented
market-data-only host. It checks recent and historical klines for BTC/ETH,
plus the official public monthly archive. No API key or account is used.
"""
from __future__ import annotations

import json
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone

REST_HOSTS = (
    "https://api.binance.com",
    "https://data-api.binance.vision",
)
SYMBOLS = ("BTCUSDT", "ETHUSDT")
HISTORICAL_START_MS = int(datetime(2026, 6, 16, tzinfo=timezone.utc).timestamp() * 1000)


def request(url: str, method: str = "GET") -> dict:
    req = urllib.request.Request(
        url,
        method=method,
        headers={"Accept": "application/json", "User-Agent": "crypto-analyzer-readonly-diagnostic"},
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as response:
            body = response.read(1_000_000) if method != "HEAD" else b""
            result = {
                "http_status": response.status,
                "content_type": response.headers.get("Content-Type"),
                "body_preview": body.decode("utf-8", errors="replace")[:500] if body else "",
                "body_text": body.decode("utf-8", errors="replace") if body else "",
            }
    except urllib.error.HTTPError as exc:
        body = exc.read(1_000_000)
        result = {
            "http_status": exc.code,
            "reason": str(exc.reason),
            "content_type": exc.headers.get("Content-Type") if exc.headers else None,
            "body_preview": body.decode("utf-8", errors="replace")[:500],
        }
    except Exception as exc:
        result = {"error": f"{type(exc).__name__}: {exc}"}
    return result


def main() -> None:
    report = {
        "generated_utc": datetime.now(timezone.utc).isoformat(),
        "purpose": "Read-only public market data diagnostics; no credentials or trading.",
        "results": [],
    }

    for host in REST_HOSTS:
        for path, label in (
            ("/api/v3/ping", "ping"),
            ("/api/v3/time", "server_time"),
        ):
            report["results"].append({
                "host": host, "case": label, "url": host + path,
                **request(host + path),
            })
            time.sleep(0.4)

        for symbol in SYMBOLS:
            recent_url = (
                f"{host}/api/v3/klines?symbol={symbol}&interval=5m&limit=2"
            )
            historical_url = (
                f"{host}/api/v3/klines?symbol={symbol}&interval=5m"
                f"&startTime={HISTORICAL_START_MS}&limit=3"
            )
            for label, url in (
                ("recent_5m_klines", recent_url),
                ("historical_2026_06_16_5m_klines", historical_url),
            ):
                result = request(url)
                body_text = result.pop("body_text", "")
                if result.get("http_status") == 200:
                    try:
                        payload = json.loads(body_text)
                        if isinstance(payload, list):
                            result["candle_count"] = len(payload)
                            if payload:
                                result["first_open_time_ms"] = payload[0][0]
                                result["last_open_time_ms"] = payload[-1][0]
                    except Exception as exc:
                        result["json_parse_error"] = f"{type(exc).__name__}: {exc}"
                report["results"].append({
                    "host": host, "symbol": symbol, "case": label, "url": url,
                    **result,
                })
                time.sleep(0.4)

    # Official Binance public monthly archive: HEAD only, no archive download.
    archive_url = (
        "https://data.binance.vision/data/spot/monthly/klines/"
        "BTCUSDT/5m/BTCUSDT-5m-2026-06.zip"
    )
    report["results"].append({
        "host": "https://data.binance.vision",
        "case": "official_public_archive_head",
        "url": archive_url,
        **request(archive_url, method="HEAD"),
    })

    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
