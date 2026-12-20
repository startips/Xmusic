#!/usr/bin/env python3
"""Verify 100% zh-Hans and en localization parity in Localizable.xcstrings."""

import json
import pathlib
import sys


def main() -> int:
    catalog_path = pathlib.Path(__file__).resolve().parent.parent / "App" / "Resources" / "Localizable.xcstrings"
    data = json.loads(catalog_path.read_text(encoding="utf-8"))
    strings = data.get("strings", {})
    if not strings:
        print(f"ERROR: No strings found in {catalog_path}", file=sys.stderr)
        return 1

    required_locales = ("en", "zh-Hans")
    missing = []
    for key, entry in sorted(strings.items()):
        locs = entry.get("localizations", {})
        for loc in required_locales:
            val = locs.get(loc, {}).get("stringUnit", {}).get("value", "")
            if not isinstance(val, str) or not val.strip():
                missing.append((key, loc))

    if missing:
        print("ERROR: Missing/empty localizations:", file=sys.stderr)
        for key, loc in missing:
            print(f"  - {key} [{loc}]", file=sys.stderr)
        return 1

    print(f"Localization parity OK ({len(strings)} keys × {', '.join(required_locales)})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
