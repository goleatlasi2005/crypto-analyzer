import importlib.util
import tempfile
import unittest
import zipfile
from pathlib import Path

SCRIPT = Path(__file__).parents[1] / "manifest.py"
SPEC = importlib.util.spec_from_file_location("archive_manifest", SCRIPT)
module = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(module)


class ArchiveManifestTests(unittest.TestCase):
    def test_records_hash_size_and_zip_members(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder) / "archives"
            root.mkdir()
            archive_path = root / "sample.zip"
            with zipfile.ZipFile(archive_path, "w") as archive:
                archive.writestr("data.csv", "a,b\\n1,2\\n")
            manifest = module.build_manifest(root)
            self.assertEqual(1, manifest["file_count"])
            item = manifest["files"][0]
            self.assertEqual("sample.zip", item["path"])
            self.assertEqual("zip", item["container"])
            self.assertEqual("ok", item["zip_integrity"])
            self.assertEqual(["data.csv"], [entry["path"] for entry in item["entries"]])
            self.assertEqual(64, len(item["sha256"]))
            self.assertGreater(item["size_bytes"], 0)

    def test_output_file_is_excluded_from_inventory(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder) / "archives"
            root.mkdir()
            (root / "one.csv").write_text("a,b\\n", encoding="utf-8")
            output = root / "manifest.json"
            manifest = module.build_manifest(root, output)
            self.assertEqual(["one.csv"], [item["path"] for item in manifest["files"]])

    def test_missing_directory_is_rejected(self):
        with tempfile.TemporaryDirectory() as folder:
            with self.assertRaises(ValueError):
                module.build_manifest(Path(folder) / "missing")


if __name__ == "__main__":
    unittest.main()
