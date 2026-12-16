import importlib.util
import tempfile
import unittest
from unittest.mock import patch
import urllib.parse
from datetime import date, datetime, timezone
from pathlib import Path

SCRIPT = Path(__file__).parents[1] / "download_history.py"
SPEC = importlib.util.spec_from_file_location("history_export", SCRIPT)
module = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(module)


class HistoryExportTests(unittest.TestCase):
    def test_five_minute_windows_are_fourteen_days(self):
        start = 1_800_000_000_000
        end = start + 31 * 86_400_000
        windows = list(module.chunks(start, end, 14))
        self.assertEqual([14, 14, 3], [(b - a) // 86_400_000 for a, b in windows])
        self.assertEqual(start, windows[0][0])
        self.assertEqual(end, windows[-1][1])

    def test_five_minute_windows_are_ten_days(self):
        start = 1_800_000_000_000
        end = start + 31 * 86_400_000
        windows = list(module.chunks(start, end, module.FRAMES["5m"][2]))
        self.assertEqual([10, 10, 10, 1], [(b - a) // 86_400_000 for a, b in windows])
        self.assertEqual(start, windows[0][0])
        self.assertEqual(end, windows[-1][1])

    def test_fifteen_and_thirty_minute_windows_are_fourteen_days(self):
        start = 1_800_000_000_000
        end = start + 31 * 86_400_000
        for frame in ("15m", "30m"):
            with self.subTest(frame=frame):
                windows = list(module.chunks(start, end, module.FRAMES[frame][2]))
                self.assertEqual([14, 14, 3], [(b - a) // 86_400_000 for a, b in windows])
                self.assertEqual(start, windows[0][0])
                self.assertEqual(end, windows[-1][1])

    def test_month_windows_follow_calendar_boundaries(self):
        start = int(datetime(2026, 1, 15, tzinfo=timezone.utc).timestamp() * 1000)
        end = int(datetime(2026, 4, 15, tzinfo=timezone.utc).timestamp() * 1000)
        windows = list(module.chunks(start, end, 0))
        self.assertEqual(3, len(windows))
        self.assertEqual(
            [datetime(2026, 2, 15, tzinfo=timezone.utc),
             datetime(2026, 3, 15, tzinfo=timezone.utc),
             datetime(2026, 4, 15, tzinfo=timezone.utc)],
            [datetime.fromtimestamp(b / 1000, timezone.utc) for _, b in windows],
        )


    def test_nobitex_fetch_splits_windows_below_api_limit(self):
        for frame, days, expected_requests in (("5m", 10, 7), ("15m", 14, 3), ("30m", 14, 2)):
            with self.subTest(frame=frame):
                interval = module.FRAMES[frame][0]
                start = 1_800_000_000_000
                end = start + days * 86_400_000
                calls = []

                def fake_http(url):
                    query = urllib.parse.parse_qs(urllib.parse.urlparse(url).query)
                    left = int(query["from"][0]) * 1000
                    right = (int(query["to"][0]) + 1) * 1000
                    self.assertEqual(["1"], query["page"])
                    calls.append((left, right))
                    stamps = list(range(left, right, interval))
                    return {
                        "s": "ok",
                        "t": [stamp // 1000 for stamp in stamps],
                        "o": [10.0] * len(stamps),
                        "h": [12.0] * len(stamps),
                        "l": [9.0] * len(stamps),
                        "c": [11.0] * len(stamps),
                        "v": [100.0] * len(stamps),
                    }

                with patch.object(module, "http_json", side_effect=fake_http), patch.object(module.time, "sleep"):
                    rows, requests_made = module.fetch_nobitex("BTCUSDT", frame, start, end)

                expected_rows = (end - start) // interval
                self.assertEqual(expected_requests, requests_made)
                self.assertEqual(expected_requests, len(calls))
                self.assertEqual(expected_rows, len(rows))
                self.assertLessEqual(max((b - a) // interval for a, b in calls),
                                     module.NOBITEX_REQUEST_CANDLES)
                self.assertEqual(start, rows[0][0])
                self.assertEqual(end - interval, rows[-1][0])

    def test_nobitex_rejects_candles_outside_requested_slice(self):
        interval = module.FRAMES["5m"][0]
        start = 1_800_000_000_000
        payload = {
            "s": "ok", "t": [(start - interval) // 1000],
            "o": [10.0], "h": [12.0], "l": [9.0], "c": [11.0], "v": [100.0],
        }
        with patch.object(module, "http_json", return_value=payload):
            with self.assertRaisesRegex(RuntimeError, "outside the requested time slice"):
                module.fetch_nobitex("BTCUSDT", "5m", start, start + interval)

    def test_nobitex_history_ranges_are_timeframe_specific_and_binance_is_unchanged(self):
        day = 86_400_000
        start = 0
        end = 20 * day
        for frame in ("5m", "15m", "30m"):
            self.assertEqual((end - 7 * day, end), module.series_history_range("nobitex", frame, start, end))
        for frame in ("1h", "4h", "1d"):
            self.assertEqual((start, end), module.series_history_range("nobitex", frame, start, end))
        for frame in module.FRAMES:
            self.assertEqual((start, end), module.series_history_range("binance", frame, start, end))

    def test_low_historical_coverage_is_a_failure(self):
        with self.assertRaisesRegex(RuntimeError, "only 3.61%"):
            module.require_minimum_coverage({"coverage_percent": 3.61})
        module.require_minimum_coverage({"coverage_percent": 99.45})

    def test_audit_deduplicates_and_counts_missing_intervals(self):
        interval = 300_000
        rows = [
            (0, interval - 1, 10.0, 12.0, 9.0, 11.0, 100.0),
            (0, interval - 1, 10.0, 12.0, 9.0, 11.0, 100.0),
            (2 * interval, 3 * interval - 1, 11.0, 13.0, 10.0, 12.0, 90.0),
        ]
        with tempfile.TemporaryDirectory() as folder:
            result = module.audit_and_write(
                rows, interval, 0, 3 * interval, Path(folder) / "data.csv",
                now_ms=10 * interval,
            )
        self.assertEqual(1, result["duplicate_rows_removed"])
        self.assertEqual(1, result["missing_intervals_between_rows"])
        self.assertEqual(2, result["actual_closed_valid_candles"])


if __name__ == "__main__":
    unittest.main()
