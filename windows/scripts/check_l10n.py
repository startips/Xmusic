#!/usr/bin/env python3
"""Verify 100% zh-CN and en-US localization parity in WinUI 3 Resources.resw files."""

import pathlib
import sys
import xml.etree.ElementTree as ET


def load_resw_keys(path: pathlib.Path) -> dict[str, str]:
    root = ET.parse(path).getroot()
    out: dict[str, str] = {}
    for data in root.findall("data"):
        name = data.attrib.get("name", "").strip()
        val = (data.findtext("value") or "").strip()
        if name:
            out[name] = val
    return out


def main() -> int:
    strings_dir = pathlib.Path(__file__).resolve().parent.parent / "src" / "Xmusic.App" / "Strings"
    locales = ("en-US", "zh-CN")
    maps: dict[str, dict[str, str]] = {}

    for loc in locales:
        resw = strings_dir / loc / "Resources.resw"
        if not resw.exists():
            print(f"ERROR: Missing localization file: {resw}", file=sys.stderr)
            return 1
        maps[loc] = load_resw_keys(resw)

    all_keys = sorted(set().union(*(m.keys() for m in maps.values())))
    if not all_keys:
        print("ERROR: No localization keys found", file=sys.stderr)
        return 1

    missing: list[tuple[str, str]] = []
    for key in all_keys:
        for loc in locales:
            if not maps[loc].get(key):
                missing.append((key, loc))

    if missing:
        print("ERROR: Missing/empty Windows localizations:", file=sys.stderr)
        for key, loc in missing:
            print(f"  - {key} [{loc}]", file=sys.stderr)
        return 1

    print(f"Windows localization parity OK ({len(all_keys)} keys × {', '.join(locales)})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
