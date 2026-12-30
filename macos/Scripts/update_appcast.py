#!/usr/bin/env python3
"""Generate or update a Sparkle 2 multi-channel appcast.xml for Xmusic macOS."""

from __future__ import annotations

import argparse
import datetime
import email.utils
import html
import pathlib
import re
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass

SPARKLE_NS = "http://www.andymatuschak.org/xml-namespaces/sparkle"
DC_NS = "http://purl.org/dc/elements/1.1/"

FEED_TITLE = "Xmusic for macOS"
FEED_LINK = "https://github.com/startips/Xmusic"
FEED_DESCRIPTION = "Most recent updates to Xmusic for macOS."
FEED_LANGUAGE = "en"


@dataclass
class AppcastEntry:
    title: str
    version: str
    short_version: str
    channel: str  # "stable" or "dev"
    min_system_version: str
    pub_date: str
    enclosure_url: str
    enclosure_length: int
    ed_signature: str
    description_html: str

    @property
    def sort_key(self) -> tuple[int, str]:
        try:
            return (int(self.version), self.short_version)
        except ValueError:
            return (0, self.version)


def markdown_to_html(md_text: str) -> str:
    """Convert lightweight release-note Markdown into safe HTML for Sparkle's WebView."""
    lines = md_text.replace("\r\n", "\n").splitlines()
    out: list[str] = []
    in_list = False
    in_code = False

    def flush_list() -> None:
        nonlocal in_list
        if in_list:
            out.append("</ul>")
            in_list = False

    def format_inline(text: str) -> str:
        escaped = html.escape(text, quote=False)
        escaped = re.sub(r"`([^`]+)`", r"<code>\1</code>", escaped)
        escaped = re.sub(r"\*\*([^*]+)\*\*", r"<strong>\1</strong>", escaped)
        return escaped

    for raw in lines:
        stripped = raw.strip()
        if stripped.startswith("```"):
            flush_list()
            if not in_code:
                out.append("<pre><code>")
                in_code = True
            else:
                out.append("</code></pre>")
                in_code = False
            continue
        if in_code:
            out.append(html.escape(raw, quote=False))
            continue
        if not stripped:
            flush_list()
            continue
        if stripped.startswith("### "):
            flush_list()
            out.append(f"<h4>{format_inline(stripped[4:])}</h4>")
        elif stripped.startswith("## "):
            flush_list()
            out.append(f"<h3>{format_inline(stripped[3:])}</h3>")
        elif stripped.startswith("- ") or stripped.startswith("* "):
            if not in_list:
                out.append("<ul>")
                in_list = True
            out.append(f"<li>{format_inline(stripped[2:])}</li>")
        elif stripped.startswith("> "):
            flush_list()
            out.append(f"<p><em>{format_inline(stripped[2:])}</em></p>")
        else:
            flush_list()
            out.append(f"<p>{format_inline(stripped)}</p>")

    flush_list()
    if in_code:
        out.append("</code></pre>")
    return "\n".join(out)


def parse_existing(path: pathlib.Path) -> list[AppcastEntry]:
    if not path.exists():
        return []
    text = path.read_text(encoding="utf-8").strip()
    if not text:
        return []

    root = ET.fromstring(text)
    channel_el = root.find("channel")
    if channel_el is None:
        return []

    entries: list[AppcastEntry] = []
    for item in channel_el.findall("item"):
        enclosure = item.find("enclosure")
        if enclosure is None:
            continue
        url = enclosure.attrib.get("url", "").strip()
        sig = enclosure.attrib.get(f"{{{SPARKLE_NS}}}edSignature", "").strip()
        try:
            length = int(enclosure.attrib.get("length", "0"))
        except ValueError:
            length = 0

        ver = (item.findtext(f"{{{SPARKLE_NS}}}version") or enclosure.attrib.get(f"{{{SPARKLE_NS}}}version") or "").strip()
        short_ver = (
            item.findtext(f"{{{SPARKLE_NS}}}shortVersionString")
            or enclosure.attrib.get(f"{{{SPARKLE_NS}}}shortVersionString")
            or ver
        ).strip()
        if not ver or not url or not sig:
            continue

        ch_raw = (item.findtext(f"{{{SPARKLE_NS}}}channel") or "").strip().lower()
        ch = "dev" if ch_raw == "dev" else "stable"
        min_sys = (item.findtext(f"{{{SPARKLE_NS}}}minimumSystemVersion") or "26.0").strip()
        pub_date = (item.findtext("pubDate") or "").strip()
        title = (item.findtext("title") or f"Xmusic v{short_ver}").strip()
        desc = (item.findtext("description") or "").strip()

        entries.append(
            AppcastEntry(
                title=title,
                version=ver,
                short_version=short_ver,
                channel=ch,
                min_system_version=min_sys,
                pub_date=pub_date,
                enclosure_url=url,
                enclosure_length=length,
                ed_signature=sig,
                description_html=desc,
            )
        )
    return entries


def xml_escape_text(text: str) -> str:
    return (
        text.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
    )


def xml_escape_attr(text: str) -> str:
    return xml_escape_text(text).replace('"', "&quot;")


def render_appcast(entries: list[AppcastEntry]) -> str:
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        f'<rss version="2.0" xmlns:sparkle="{SPARKLE_NS}" xmlns:dc="{DC_NS}">',
        "  <channel>",
        f"    <title>{xml_escape_text(FEED_TITLE)}</title>",
        f"    <link>{xml_escape_text(FEED_LINK)}</link>",
        f"    <description>{xml_escape_text(FEED_DESCRIPTION)}</description>",
        f"    <language>{xml_escape_text(FEED_LANGUAGE)}</language>",
    ]

    for entry in entries:
        lines.append("    <item>")
        lines.append(f"      <title>{xml_escape_text(entry.title)}</title>")
        if entry.pub_date:
            lines.append(f"      <pubDate>{xml_escape_text(entry.pub_date)}</pubDate>")
        lines.append(f"      <sparkle:version>{xml_escape_text(entry.version)}</sparkle:version>")
        lines.append(
            f"      <sparkle:shortVersionString>{xml_escape_text(entry.short_version)}</sparkle:shortVersionString>"
        )
        lines.append(
            f"      <sparkle:minimumSystemVersion>{xml_escape_text(entry.min_system_version)}</sparkle:minimumSystemVersion>"
        )
        if entry.channel == "dev":
            lines.append("      <sparkle:channel>dev</sparkle:channel>")
        if entry.description_html:
            safe_cdata = entry.description_html.replace("]]>", "]]]]><![CDATA[>")
            lines.append(f"      <description><![CDATA[{safe_cdata}]]></description>")
        lines.append(
            "      <enclosure "
            f'url="{xml_escape_attr(entry.enclosure_url)}" '
            f'length="{entry.enclosure_length}" '
            'type="application/octet-stream" '
            f'sparkle:edSignature="{xml_escape_attr(entry.ed_signature)}"/>'
        )
        lines.append("    </item>")

    lines.extend([
        "  </channel>",
        "</rss>",
        "",
    ])
    return "\n".join(lines)


def merge_entries(
    existing: list[AppcastEntry],
    new_entry: AppcastEntry,
    max_stable: int,
    max_dev: int,
) -> list[AppcastEntry]:
    deduped = [
        e
        for e in existing
        if not (e.channel == new_entry.channel and e.version == new_entry.version)
    ]
    deduped.append(new_entry)

    stable = sorted((e for e in deduped if e.channel == "stable"), key=lambda e: e.sort_key, reverse=True)[:max_stable]
    dev = sorted((e for e in deduped if e.channel == "dev"), key=lambda e: e.sort_key, reverse=True)[:max_dev]

    combined = stable + dev
    combined.sort(key=lambda e: e.sort_key, reverse=True)
    return combined


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Update Sparkle 2 appcast.xml for Xmusic macOS.")
    parser.add_argument("--appcast", required=True, help="Path to existing or output appcast.xml")
    parser.add_argument("--version", required=True, help="Monotonic CFBundleVersion (sparkle:version)")
    parser.add_argument("--short-version", required=True, help="Display CFBundleShortVersionString")
    parser.add_argument("--channel", choices=("stable", "dev"), required=True, help="Release channel")
    parser.add_argument("--url", required=True, help="Direct download URL for DMG")
    parser.add_argument("--length", type=int, required=True, help="Byte size of DMG")
    parser.add_argument("--ed-signature", required=True, help="Base64 Sparkle EdDSA signature")
    parser.add_argument("--min-system-version", default="26.0", help="Minimum macOS version")
    parser.add_argument("--notes-file", help="Optional Markdown release notes file")
    parser.add_argument("--pub-date", help="Optional RFC 2822 pubDate (defaults to current UTC)")
    parser.add_argument("--max-stable", type=int, default=10, help="Max stable items to retain")
    parser.add_argument("--max-dev", type=int, default=5, help="Max dev items to retain")
    args = parser.parse_args(argv)

    appcast_path = pathlib.Path(args.appcast)
    existing = parse_existing(appcast_path)

    notes_html = ""
    if args.notes_file:
        notes_path = pathlib.Path(args.notes_file)
        if notes_path.exists():
            notes_html = markdown_to_html(notes_path.read_text(encoding="utf-8"))

    pub_date = args.pub_date or email.utils.format_datetime(datetime.datetime.now(datetime.timezone.utc))
    title = f"Xmusic v{args.short_version}" + (" (Dev)" if args.channel == "dev" else "")

    new_entry = AppcastEntry(
        title=title,
        version=str(args.version).strip(),
        short_version=args.short_version.strip(),
        channel=args.channel,
        min_system_version=args.min_system_version.strip(),
        pub_date=pub_date,
        enclosure_url=args.url.strip(),
        enclosure_length=args.length,
        ed_signature=args.ed_signature.strip(),
        description_html=notes_html,
    )

    merged = merge_entries(existing, new_entry, max_stable=args.max_stable, max_dev=args.max_dev)
    xml_out = render_appcast(merged)
    # Validate generated XML is strictly well-formed before writing
    ET.fromstring(xml_out)

    appcast_path.parent.mkdir(parents=True, exist_ok=True)
    appcast_path.write_text(xml_out, encoding="utf-8")
    print(f"Updated {appcast_path} ({len(merged)} items; latest={new_entry.short_version} build {new_entry.version} [{new_entry.channel}])")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
