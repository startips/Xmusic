#!/usr/bin/env python3
"""Unit tests for macos/Scripts/update_appcast.py."""

import pathlib
import tempfile
import unittest
import xml.etree.ElementTree as ET

import update_appcast as ua


class UpdateAppcastTests(unittest.TestCase):
    def test_fresh_and_multi_channel_merge(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            appcast = pathlib.Path(tmp) / "appcast.xml"
            notes = pathlib.Path(tmp) / "notes.md"
            notes.write_text("## Release 0.2.0\n\n- Added `Sparkle` updater\n- **Fast** updates\n", encoding="utf-8")

            # 1. Add stable release build 400
            rc = ua.main([
                "--appcast", str(appcast),
                "--version", "400",
                "--short-version", "0.2.0",
                "--channel", "stable",
                "--url", "https://github.com/startips/Xmusic/releases/download/macos-v0.2.0/Xmusic-macos-v0.2.0-macos-arm64.dmg",
                "--length", "12345678",
                "--ed-signature", "SIG_STABLE_400==",
                "--notes-file", str(notes),
            ])
            self.assertEqual(rc, 0)

            # 2. Add dev release build 410
            rc = ua.main([
                "--appcast", str(appcast),
                "--version", "410",
                "--short-version", "0.2.1-dev.1",
                "--channel", "dev",
                "--url", "https://github.com/startips/Xmusic/releases/download/macos-v0.2.1-dev.1/Xmusic-macos-v0.2.1-dev.1-macos-arm64.dmg",
                "--length", "12349999",
                "--ed-signature", "SIG_DEV_410==",
            ])
            self.assertEqual(rc, 0)

            # 3. Re-add build 410 (idempotent upsert, no duplicates)
            rc = ua.main([
                "--appcast", str(appcast),
                "--version", "410",
                "--short-version", "0.2.1-dev.1",
                "--channel", "dev",
                "--url", "https://github.com/startips/Xmusic/releases/download/macos-v0.2.1-dev.1/Xmusic-macos-v0.2.1-dev.1-macos-arm64.dmg",
                "--length", "12349999",
                "--ed-signature", "SIG_DEV_410_UPDATED==",
            ])
            self.assertEqual(rc, 0)

            root = ET.fromstring(appcast.read_text(encoding="utf-8"))
            items = root.findall("./channel/item")
            self.assertEqual(len(items), 2)

            # Sorted descending by monotonic build version (410 before 400)
            self.assertEqual(items[0].findtext(f"{{{ua.SPARKLE_NS}}}version"), "410")
            self.assertEqual(items[0].findtext(f"{{{ua.SPARKLE_NS}}}channel"), "dev")
            self.assertEqual(
                items[0].find("enclosure").attrib[f"{{{ua.SPARKLE_NS}}}edSignature"],
                "SIG_DEV_410_UPDATED==",
            )

            self.assertEqual(items[1].findtext(f"{{{ua.SPARKLE_NS}}}version"), "400")
            self.assertIsNone(items[1].find(f"{{{ua.SPARKLE_NS}}}channel"))
            desc = items[1].findtext("description") or ""
            self.assertIn("<h3>Release 0.2.0</h3>", desc)
            self.assertIn("<code>Sparkle</code>", desc)

    def test_channel_history_trimming(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            appcast = pathlib.Path(tmp) / "appcast.xml"
            for i in range(1, 8):
                ua.main([
                    "--appcast", str(appcast),
                    "--version", str(500 + i),
                    "--short-version", f"0.2.1-dev.{i}",
                    "--channel", "dev",
                    "--url", f"https://example.com/dev-{i}.dmg",
                    "--length", "1000",
                    "--ed-signature", f"SIG_{i}",
                    "--max-dev", "3",
                ])
            entries = ua.parse_existing(appcast)
            self.assertEqual([e.version for e in entries], ["507", "506", "505"])

    def test_cdata_escape_safety(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            appcast = pathlib.Path(tmp) / "appcast.xml"
            notes = pathlib.Path(tmp) / "notes.md"
            notes.write_text("Handles ]]> safely & <tags>", encoding="utf-8")
            ua.main([
                "--appcast", str(appcast),
                "--version", "600",
                "--short-version", "0.3.0",
                "--channel", "stable",
                "--url", "https://example.com/0.3.0.dmg",
                "--length", "1000",
                "--ed-signature", "SIG_600",
                "--notes-file", str(notes),
            ])
            # Re-parsing verifies XML well-formedness & HTML escaping
            entries = ua.parse_existing(appcast)
            self.assertEqual(len(entries), 1)
            self.assertIn("]]&gt;", entries[0].description_html)

            # Direct CDATA terminator inside raw HTML is also split safely
            raw_entry = ua.AppcastEntry(
                title="Raw",
                version="601",
                short_version="0.3.1",
                channel="stable",
                min_system_version="26.0",
                pub_date="",
                enclosure_url="https://example.com/0.3.1.dmg",
                enclosure_length=1000,
                ed_signature="SIG_601",
                description_html="<p>raw ]]> marker</p>",
            )
            xml_text = ua.render_appcast([raw_entry])
            root = ET.fromstring(xml_text)
            self.assertEqual(root.findtext("./channel/item/description"), "<p>raw ]]> marker</p>")


if __name__ == "__main__":
    unittest.main()
