import importlib.util
import tempfile
import unittest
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
