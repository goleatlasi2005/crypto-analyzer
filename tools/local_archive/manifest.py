#!/usr/bin/env python3
"""Create an offline inventory and integrity manifest for local files.

This utility never downloads data, parses CSV rows, or connects to an analysis
or signal component. It records file hashes and ZIP container integrity only.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from datetime import datetime, timezone
from pathlib import Path
import zipfile


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def describe_file(path: Path, root: Path) -> dict:
    stat = path.stat()
    record = {
        "path": path.relative_to(root).as_posix(),
        "size_bytes": stat.st_size,
        "modified_utc": datetime.fromtimestamp(
            stat.st_mtime, timezone.utc
        ).isoformat(),
        "sha256": sha256_file(path),
        "container": "zip" if zipfile.is_zipfile(path) else "file",
    }
    if record["container"] == "zip":
        with zipfile.ZipFile(path) as archive:
            bad_member = archive.testzip()
            record["zip_integrity"] = "ok" if bad_member is None else "failed"
            record["bad_member"] = bad_member
            record["entries"] = [
                {"path": item.filename, "size_bytes": item.file_size}
                for item in archive.infolist()
                if not item.is_dir()
            ]
    return record


def build_manifest(root: Path, output: Path | None = None) -> dict:
    root = root.resolve()
    if not root.is_dir():
        raise ValueError(f"Not a directory: {root}")
    output_resolved = output.resolve() if output else None
    files = []
    for path in sorted(p for p in root.rglob("*") if p.is_file()):
        if output_resolved == path.resolve():
            continue
        files.append(describe_file(path, root))
    return {
        "schema_version": 1,
        "created_utc": datetime.now(timezone.utc).isoformat(),
        "root_name": root.name,
        "file_count": len(files),
        "files": files,
    }


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Inventory local files and verify ZIP container integrity."
    )
    parser.add_argument("directory", type=Path, help="Directory to inventory")
    parser.add_argument(
        "--output", type=Path, default=Path("archive-manifest.json"),
        help="Manifest JSON destination (default: ./archive-manifest.json)",
    )
    args = parser.parse_args()
    manifest = build_manifest(args.directory, args.output)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\\n",
        encoding="utf-8",
    )
    print(f"Inventoried {manifest['file_count']} file(s): {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
