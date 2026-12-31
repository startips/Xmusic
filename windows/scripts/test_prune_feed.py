#!/usr/bin/env python3
"""Unit tests for windows/scripts/prune_feed.py."""

import json
import pathlib
import tempfile
import unittest

import prune_feed as pf


class PruneFeedTests(unittest.TestCase):
    def test_trims_to_max_versions_and_keeps_full_and_delta(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            manifest = pathlib.Path(tmp) / "releases.win-x64-dev.json"
            payload = {
                "Assets": [
                    {"PackageId": "Xmusic", "Version": "0.1.1-dev.4", "Type": "Full", "FileName": "Xmusic-0.1.1-dev.4-full.nupkg"},
                    {"PackageId": "Xmusic", "Version": "0.1.1-dev.4", "Type": "Delta", "FileName": "Xmusic-0.1.1-dev.4-delta.nupkg"},
                    {"PackageId": "Xmusic", "Version": "0.1.1-dev.3", "Type": "Full", "FileName": "Xmusic-0.1.1-dev.3-full.nupkg"},
                    {"PackageId": "Xmusic", "Version": "0.1.1-dev.2", "Type": "Full", "FileName": "Xmusic-0.1.1-dev.2-full.nupkg"},
                    {"PackageId": "Xmusic", "Version": "0.1.1-dev.1", "Type": "Full", "FileName": "Xmusic-0.1.1-dev.1-full.nupkg"},
                ]
            }
            manifest.write_text(json.dumps(payload), encoding="utf-8")

            kept = pf.trim_feed_manifest(manifest, max_versions=2)
            self.assertEqual(
                kept,
                [
                    "Xmusic-0.1.1-dev.4-full.nupkg",
                    "Xmusic-0.1.1-dev.4-delta.nupkg",
                    "Xmusic-0.1.1-dev.3-full.nupkg",
                ],
            )
            reloaded = json.loads(manifest.read_text(encoding="utf-8"))
            self.assertEqual(len(reloaded["Assets"]), 3)


if __name__ == "__main__":
    unittest.main()
