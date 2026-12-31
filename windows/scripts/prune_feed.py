#!/usr/bin/env python3
"""Trim Velopack releases.<channel>.json history and list live asset filenames for windows-feed."""

from __future__ import annotations

import argparse
import json
import pathlib
import sys


def trim_feed_manifest(path: pathlib.Path, max_versions: int) -> list[str]:
    if not path.exists():
        return []
    data = json.loads(path.read_text(encoding="utf-8"))
    assets = data.get("Assets", [])
    if not isinstance(assets, list):
        return []

    seen_versions: list[str] = []
    for asset in assets:
        ver = str(asset.get("Version", "")).strip()
        if ver and ver not in seen_versions:
            seen_versions.append(ver)

    keep_versions = set(seen_versions[:max_versions])
    kept_assets = [a for a in assets if str(a.get("Version", "")).strip() in keep_versions]
    data["Assets"] = kept_assets
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

    return [str(a.get("FileName", "")).strip() for a in kept_assets if a.get("FileName")]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Trim Velopack feed manifests and print filenames to retain.")
    parser.add_argument("--manifest", action="append", required=True, help="Path to releases.<channel>.json")
    parser.add_argument("--max-versions", type=int, default=3, help="Max versions per channel to retain")
    args = parser.parse_args(argv)

    keep_files: set[str] = set()
    for raw_path in args.manifest:
        p = pathlib.Path(raw_path)
        if p.exists():
            keep_files.add(p.name)
            keep_files.update(trim_feed_manifest(p, max_versions=args.max_versions))

    for name in sorted(keep_files):
        print(name)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
