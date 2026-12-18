#!/usr/bin/env python3
"""
Xmusic Compose v4 Multi-DP Bilingual Automated UI Test Runner.
Runs over ADB against Redroid Android 15, imports an online custom source script,
verifies live playback + PlayDetail UI + bilingual switching + dark theme + cold restart,
collects dumpsys gfxinfo frame stats, and audits every screen across Android dp profiles.
"""

from __future__ import annotations

import argparse
import datetime as dt
import html
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zlib
from dataclasses import dataclass, field
from pathlib import Path
from typing import Callable, Dict, List, Optional, Tuple

PKG = "com.startips.xmusic"
ACTIVITY = "com.startips.xmusic/com.startips.xmusic.MainActivity"
DEFAULT_SOURCE_URL = os.environ.get("XMUSIC_TEST_SOURCE_URL", "")
TIME_RE = re.compile(r"^(\d{2}):(\d{2})$")
BOUNDS_RE = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
BILINGUAL_PROFILES = {"compact_360dp", "flagship_411dp", "landscape_851dp"}


@dataclass
class Profile:
    id: str
    name: str
    width: int
    height: int
    density: int
    description: str

    @property
    def is_landscape(self) -> bool:
        return (self.width / self.height) > 1.2

    @property
    def dp_label(self) -> str:
        w_dp = round(self.width * 160 / self.density)
        h_dp = round(self.height * 160 / self.density)
        return f"{w_dp}x{h_dp}dp"


PROFILES: List[Profile] = [
    Profile("compact_360dp", "Compact 360dp", 1080, 2400, 480, "360x800dp 竖屏 (窄屏小机身)"),
    Profile("standard_393dp", "Standard 393dp", 1080, 2340, 440, "393x851dp 竖屏 (主流 19.5:9 机型)"),
    Profile("flagship_411dp", "Flagship 411dp", 1080, 2400, 420, "411x914dp 竖屏 (Pixel 10 / 主流 20:9 旗舰机)"),
    Profile("xiaomi14u_2k", "Xiaomi 14 Ultra 2K", 1440, 3200, 560, "411x914dp 竖屏 (小米 14 Ultra 2K WQHD+ @ 560dpi)"),
    Profile("ultra_430dp", "Ultra 430dp", 1290, 2796, 480, "430x932dp 竖屏 (大屏 Ultra/Pro Max)"),
    Profile("landscape_851dp", "Landscape 851dp", 2340, 1080, 440, "851x393dp 横屏 (折叠屏/横屏侧边栏)"),
]


@dataclass
class Node:
    idx: int
    cls: str
    text: str
    desc: str
    res_id: str
    clickable: bool
    scrollable: bool
    enabled: bool
    bounds: Tuple[int, int, int, int]
    parent_idx: Optional[int]
    in_scrollable: bool

    @property
    def cx(self) -> int:
        return (self.bounds[0] + self.bounds[2]) // 2

    @property
    def cy(self) -> int:
        return (self.bounds[1] + self.bounds[3]) // 2

    @property
    def w(self) -> int:
        return self.bounds[2] - self.bounds[0]

    @property
    def h(self) -> int:
        return self.bounds[3] - self.bounds[1]


@dataclass
class StepResult:
    profile_id: str
    case_id: str
    title: str
    status: str  # PASS, WARN, FAIL, SKIP
    reached: bool
    duration_s: float
    screenshot: str = ""
    xml_path: str = ""
    notes: List[str] = field(default_factory=list)
    warnings: List[str] = field(default_factory=list)
    errors: List[str] = field(default_factory=list)


class AdbClient:
    def __init__(self, serial: str = "127.0.0.1:5555"):
        self.serial = serial

    def run(
        self,
        args: List[str],
        timeout: int = 45,
        check: bool = True,
        binary: bool = False,
    ) -> subprocess.CompletedProcess:
        cmd = ["adb", "-s", self.serial] + args
        try:
            res = subprocess.run(
                cmd,
                stdin=subprocess.DEVNULL,
                capture_output=True,
                timeout=timeout,
                text=not binary,
            )
        except subprocess.TimeoutExpired as exc:
            raise RuntimeError(f"ADB command timed out after {timeout}s ({' '.join(cmd)})") from exc
        if check and res.returncode != 0:
            err = res.stderr if isinstance(res.stderr, str) else res.stderr.decode("utf-8", errors="replace")
            raise RuntimeError(f"ADB command failed ({' '.join(cmd)}): {err.strip()}")
        return res

    def shell(self, cmd_str: str, timeout: int = 30, check: bool = False) -> str:
        res = self.run(["shell", cmd_str], timeout=timeout, check=check)
        return res.stdout.strip()

    def connect(self) -> None:
        subprocess.run(["adb", "connect", self.serial], stdin=subprocess.DEVNULL, capture_output=True, timeout=15)
        self.run(["wait-for-device"], timeout=30)

    def set_display(self, width: int, height: int, density: int) -> None:
        self.shell(f"wm size {width}x{height}", check=True)
        self.shell(f"wm density {density}", check=True)
        time.sleep(0.8)

    def reset_display(self) -> None:
        self.shell("wm size reset", check=False)
        self.shell("wm density reset", check=False)

    def force_stop(self) -> None:
        self.shell(f"am force-stop {PKG}", check=False)

    def launch_app(self) -> None:
        self.shell(f"am start -W -n {ACTIVITY}", timeout=30, check=True)

    def tap(self, x: int, y: int) -> None:
        self.shell(f"input tap {int(x)} {int(y)}", check=False)

    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration_ms: int = 320) -> None:
        self.shell(f"input swipe {int(x1)} {int(y1)} {int(x2)} {int(y2)} {int(duration_ms)}", check=False)

    def key(self, keycode: int) -> None:
        self.shell(f"input keyevent {int(keycode)}", check=False)

    def text(self, s: str) -> None:
        safe = s.replace(" ", "%s")
        self.shell(f"input text '{safe}'", check=False)

    def pid(self) -> str:
        return self.shell(f"pidof {PKG}", check=False)

    def clear_logcat(self) -> None:
        self.shell("logcat -c", check=False)

    def reset_gfxinfo(self) -> None:
        self.shell(f"dumpsys gfxinfo {PKG} reset", check=False)

    def collect_gfxinfo(self) -> Dict[str, str]:
        out = self.shell(f"dumpsys gfxinfo {PKG}", timeout=15, check=False)
        stats: Dict[str, str] = {}
        patterns = {
            "total_frames": r"Total frames rendered:\s*(\d+)",
            "janky_frames": r"Janky frames:\s*([^\n\r]+)",
            "p50_ms": r"50th percentile:\s*([^\n\r]+)",
            "p90_ms": r"90th percentile:\s*([^\n\r]+)",
            "p95_ms": r"95th percentile:\s*([^\n\r]+)",
            "p99_ms": r"99th percentile:\s*([^\n\r]+)",
        }
        for k, pat in patterns.items():
            m = re.search(pat, out)
            if m:
                stats[k] = m.group(1).strip()
        return stats

    def check_fatal_logcat(self) -> List[str]:
        out = self.shell("logcat -d -t 140 *:E", timeout=15, check=False)
        app_fatals = []
        lines = out.splitlines()
        for idx, line in enumerate(lines):
            if "FATAL EXCEPTION" in line or f"ANR in {PKG}" in line:
                ctx = "\n".join(lines[idx : idx + 6])
                if PKG in ctx:
                    app_fatals.append(ctx)
        return app_fatals

    def screencap(self, dest: Path) -> bytes:
        res = self.run(["exec-out", "screencap", "-p"], timeout=20, check=True, binary=True)
        data = res.stdout
        dest.write_bytes(data)
        return data

    def dump_ui(self, dest: Path, retries: int = 2) -> Tuple[str, List[Node]]:
        last_err = ""
        for attempt in range(retries + 1):
            try:
                out = self.shell("uiautomator dump /sdcard/ui_v4_dump.xml", timeout=45, check=False)
                xml_res = self.run(["exec-out", "cat", "/sdcard/ui_v4_dump.xml"], timeout=20, check=False, binary=True)
            except RuntimeError as exc:
                last_err = f"attempt={attempt} {exc}"
                time.sleep(0.8)
                continue
            raw = xml_res.stdout.decode("utf-8", errors="replace")
            pos = raw.find("<hierarchy")
            if pos >= 0:
                xml_text = raw[pos:]
                dest.write_text(xml_text, encoding="utf-8")
                return xml_text, parse_nodes(xml_text)
            last_err = f"attempt={attempt} dump_out={out!r} raw_head={raw[:120]!r}"
            time.sleep(0.8)
        dest.write_text("", encoding="utf-8")
        raise RuntimeError(f"Failed to dump UI XML: {last_err}")


def parse_bounds(b_str: str) -> Tuple[int, int, int, int]:
    m = BOUNDS_RE.match(b_str or "")
    if not m:
        return (0, 0, 0, 0)
    return tuple(int(g) for g in m.groups())  # type: ignore


def parse_nodes(xml_text: str) -> List[Node]:
    root = ET.fromstring(xml_text)
    nodes: List[Node] = []

    def walk(el: ET.Element, parent_idx: Optional[int], in_scrollable: bool) -> None:
        if el.tag == "node":
            idx = len(nodes)
            scr = el.attrib.get("scrollable") == "true"
            node = Node(
                idx=idx,
                cls=el.attrib.get("class", ""),
                text=el.attrib.get("text", ""),
                desc=el.attrib.get("content-desc", ""),
                res_id=el.attrib.get("resource-id", ""),
                clickable=el.attrib.get("clickable") == "true",
                scrollable=scr,
                enabled=el.attrib.get("enabled") == "true",
                bounds=parse_bounds(el.attrib.get("bounds", "")),
                parent_idx=parent_idx,
                in_scrollable=in_scrollable,
            )
            nodes.append(node)
            next_parent = idx
            next_scr = in_scrollable or scr
        else:
            next_parent = parent_idx
            next_scr = in_scrollable

        for child in el:
            walk(child, next_parent, next_scr)

    walk(root, None, False)
    return nodes


def verify_png(data: bytes, expected_w: int, expected_h: int) -> Tuple[bool, str]:
    if len(data) < 64 or data[:8] != b"\x89PNG\r\n\x1a\n":
        return False, f"Invalid PNG header (len={len(data)})"
    pos = 8
    w = h = color_type = 0
    idat_chunks: List[bytes] = []
    while pos + 8 <= len(data):
        length = struct.unpack(">I", data[pos : pos + 4])[0]
        ctype = data[pos + 4 : pos + 8]
        chunk_data = data[pos + 8 : pos + 8 + length]
        pos += 12 + length
        if ctype == b"IHDR" and len(chunk_data) >= 13:
            w, h, _, color_type = struct.unpack(">IIBB", chunk_data[:10])
        elif ctype == b"IDAT":
            idat_chunks.append(chunk_data)
        elif ctype == b"IEND":
            break
    if w != expected_w or h != expected_h:
        return False, f"PNG size {w}x{h} != expected {expected_w}x{expected_h}"
    try:
        raw = zlib.decompress(b"".join(idat_chunks))
        bpp = 4 if color_type == 6 else (3 if color_type == 2 else 1)
        stride = 1 + w * bpp
        samples: List[int] = []
        step_y = max(1, h // 24)
        step_x = max(1, w // 24)
        for y in range(0, h, step_y):
            row_start = y * stride + 1
            for x in range(0, w, step_x):
                p = row_start + x * bpp
                if p + bpp <= len(raw):
                    samples.append(raw[p])
        if not samples:
            return False, "No PNG pixel samples decoded"
        if len(set(samples)) <= 1:
            return False, f"PNG appears solid single-color (sample={samples[0]})"
        return True, f"PNG {w}x{h} valid ({len(data)//1024}KB, unique_samples={len(set(samples))})"
    except Exception as exc:
        return False, f"PNG decode error: {exc}"


def is_ancestor(nodes: List[Node], a_idx: int, b_idx: int) -> bool:
    cur = nodes[b_idx].parent_idx
    while cur is not None:
        if cur == a_idx:
            return True
        cur = nodes[cur].parent_idx
    return False


def boxes_overlap(a: Tuple[int, int, int, int], b: Tuple[int, int, int, int], pad: int = 2) -> bool:
    ax1, ay1, ax2, ay2 = a
    bx1, by1, bx2, by2 = b
    return (ax1 + pad < bx2) and (ax2 - pad > bx1) and (ay1 + pad < by2) and (ay2 - pad > by1)


def audit_geometry(nodes: List[Node], w: int, h: int) -> List[str]:
    warnings: List[str] = []
    for n in nodes:
        if n.w <= 0 or n.h <= 0:
            continue
        if not (n.text or n.clickable or n.res_id):
            continue
        x1, y1, x2, y2 = n.bounds
        if n.in_scrollable:
            continue
        if x1 >= w - 4 or x2 <= 4 or y1 >= h - 4 or y2 <= 4:
            continue
        if x1 < -6 or y1 < -6 or x2 > w + 6 or y2 > h + 6:
            label = n.res_id or n.text[:24] or n.cls.split(".")[-1]
            warnings.append(f"Element clipped outside screen [{x1},{y1}][{x2},{y2}] ({label!r})")
            if len(warnings) >= 5:
                break

    visible_texts = [
        n for n in nodes
        if "TextView" in n.cls and n.text.strip() and n.w > 4 and n.h > 4
        and n.bounds[0] >= 0 and n.bounds[2] <= w and n.bounds[1] >= 0 and n.bounds[3] <= h
    ]
    overlap_count = 0
    for i in range(len(visible_texts)):
        a = visible_texts[i]
        for j in range(i + 1, len(visible_texts)):
            b = visible_texts[j]
            if is_ancestor(nodes, a.idx, b.idx) or is_ancestor(nodes, b.idx, a.idx):
                continue
            if boxes_overlap(a.bounds, b.bounds, pad=4):
                warnings.append(f"Text overlap: {a.text[:18]!r}{a.bounds} vs {b.text[:18]!r}{b.bounds}")
                overlap_count += 1
                if overlap_count >= 4:
                    break
        if overlap_count >= 4:
            break
    return warnings


def find_by_res_id(nodes: List[Node], tag: str) -> Optional[Node]:
    suffix = f"/{tag}"
    for n in nodes:
        if n.w <= 0 or n.h <= 0:
            continue
        if n.res_id == tag or n.res_id.endswith(suffix):
            return n
    return None


def find_all_by_res_id(nodes: List[Node], tag: str) -> List[Node]:
    suffix = f"/{tag}"
    return [
        n for n in nodes
        if n.w > 0 and n.h > 0 and (n.res_id == tag or n.res_id.endswith(suffix))
    ]


def collect_descendant_texts(nodes: List[Node], root_idx: int) -> List[str]:
    texts: List[str] = []
    if nodes[root_idx].text.strip():
        texts.append(nodes[root_idx].text.strip())
    for n in nodes:
        if n.idx != root_idx and is_ancestor(nodes, root_idx, n.idx) and n.text.strip():
            texts.append(n.text.strip())
    return texts


def find_by_texts(
    nodes: List[Node],
    candidates: List[str],
    exact: bool = True,
) -> Optional[Node]:
    for n in nodes:
        if n.w <= 0 or n.h <= 0:
            continue
        val = n.text.strip()
        desc = n.desc.strip()
        for c in candidates:
            if exact:
                if val == c or desc == c:
                    return n
            else:
                if c in val or c in desc:
                    return n
    return None


def has_any_text(nodes: List[Node], candidates: List[str], exact: bool = False) -> bool:
    return find_by_texts(nodes, candidates, exact=exact) is not None


def find_clickable_ancestor(nodes: List[Node], node: Node) -> Node:
    cur: Optional[Node] = node
    while cur is not None:
        if cur.clickable and cur.w > 0 and cur.h > 0:
            return cur
        cur = nodes[cur.parent_idx] if cur.parent_idx is not None else None
    return node


def parse_mmss(txt: str) -> Optional[int]:
    m = TIME_RE.match(txt.strip())
    if not m:
        return None
    return int(m.group(1)) * 60 + int(m.group(2))


class UiTestRunnerV4:
    def __init__(
        self,
        adb: AdbClient,
        out_dir: Path,
        profiles: List[Profile],
        source_url: str = DEFAULT_SOURCE_URL,
    ):
        self.adb = adb
        self.out_dir = out_dir
        self.profiles = profiles
        self.source_url = source_url.strip() or DEFAULT_SOURCE_URL
        self.results: List[StepResult] = []
        self.gfx_stats: Dict[str, Dict[str, str]] = {}
        self.favorited_once = False
        self.pre_restart_quality_flac = False

    def dump_nodes(self, profile: Profile, step_key: str) -> Tuple[Path, List[Node]]:
        p_dir = self.out_dir / profile.id
        p_dir.mkdir(parents=True, exist_ok=True)
        xml_path = p_dir / f"{step_key}.xml"
        _, nodes = self.adb.dump_ui(xml_path)
        return xml_path, nodes

    def wait_until(
        self,
        profile: Profile,
        step_key: str,
        predicate: Callable[[List[Node]], Optional[Node]],
        timeout_s: float = 10.0,
        interval_s: float = 0.7,
    ) -> Tuple[Optional[Node], List[Node], Path]:
        deadline = time.time() + timeout_s
        last_nodes: List[Node] = []
        last_xml = self.out_dir / profile.id / f"{step_key}.xml"
        while True:
            last_xml, last_nodes = self.dump_nodes(profile, step_key)
            hit = predicate(last_nodes)
            if hit is not None:
                return hit, last_nodes, last_xml
            if time.time() >= deadline:
                return None, last_nodes, last_xml
            time.sleep(interval_s)

    def capture_and_audit(
        self,
        profile: Profile,
        case_id: str,
        title: str,
        reached: bool,
        start_time: float,
        notes: Optional[List[str]] = None,
        extra_errors: Optional[List[str]] = None,
        nodes_override: Optional[List[Node]] = None,
    ) -> StepResult:
        p_dir = self.out_dir / profile.id
        p_dir.mkdir(parents=True, exist_ok=True)
        png_path = p_dir / f"{case_id}.png"
        xml_path = p_dir / f"{case_id}.xml"

        errors: List[str] = list(extra_errors or [])
        warnings: List[str] = []
        step_notes: List[str] = list(notes or [])

        try:
            png_bytes = self.adb.screencap(png_path)
            ok_png, png_msg = verify_png(png_bytes, profile.width, profile.height)
            step_notes.append(png_msg)
            if not ok_png:
                errors.append(png_msg)
        except Exception as exc:
            errors.append(f"Screencap error: {exc}")

        nodes: List[Node] = list(nodes_override or [])
        if not nodes:
            try:
                _, nodes = self.adb.dump_ui(xml_path)
            except Exception as exc:
                errors.append(f"UI dump error: {exc}")
        elif xml_path.exists() is False:
            # Ensure XML saved on disk for the step
            try:
                _, _ = self.adb.dump_ui(xml_path)
            except Exception:
                pass

        if nodes:
            warnings.extend(audit_geometry(nodes, profile.width, profile.height))

        if not reached:
            errors.append(f"Failed verification for {case_id}")

        fatals = self.adb.check_fatal_logcat()
        if fatals:
            errors.append(f"App fatal in logcat: {fatals[0].splitlines()[0]}")
            self.adb.clear_logcat()

        if not self.adb.pid():
            errors.append("App process is not running")

        if errors:
            status = "FAIL"
        elif warnings:
            status = "WARN"
        else:
            status = "PASS"

        res = StepResult(
            profile_id=profile.id,
            case_id=case_id,
            title=title,
            status=status,
            reached=reached,
            duration_s=round(time.time() - start_time, 2),
            screenshot=str(png_path.relative_to(self.out_dir)) if png_path.exists() else "",
            xml_path=str(xml_path.relative_to(self.out_dir)) if xml_path.exists() else "",
            notes=step_notes,
            warnings=warnings,
            errors=errors,
        )
        self.results.append(res)
        print(f"[{profile.id}] {case_id} ({title}) -> {status} ({res.duration_s}s) | {'; '.join(errors or warnings or step_notes[:1])}")
        return res

    def open_settings(self, profile: Profile, prefix: str = "_open_set") -> Tuple[bool, List[Node]]:
        _, hn = self.dump_nodes(profile, f"{prefix}_before")
        if find_by_res_id(hn, "settings_sheet") is not None:
            return True, hn
        btn = find_by_res_id(hn, "btn_settings")
        if not btn:
            return False, hn
        target = find_clickable_ancestor(hn, btn)
        self.adb.tap(target.cx, target.cy)
        hit, sn, _ = self.wait_until(
            profile,
            f"{prefix}_wait",
            lambda ns: find_by_res_id(ns, "settings_sheet"),
            timeout_s=5.0,
            interval_s=0.5,
        )
        return hit is not None, sn

    def close_settings(self, profile: Profile, nodes: Optional[List[Node]] = None) -> None:
        cur_nodes = nodes
        for idx in range(4):
            if cur_nodes is None:
                _, cur_nodes = self.dump_nodes(profile, f"_close_set_{idx}")
            if find_by_res_id(cur_nodes, "settings_sheet") is None and find_by_res_id(cur_nodes, "nav_search") is not None:
                return
            close_btn = find_by_res_id(cur_nodes, "settings_close")
            if close_btn and 40 <= close_btn.cy <= profile.height - 60:
                t = find_clickable_ancestor(cur_nodes, close_btn)
                self.adb.tap(t.cx, t.cy)
            else:
                self.adb.key(4)
            time.sleep(0.6)
            cur_nodes = None
        self.wait_until(
            profile,
            "_wait_set_closed",
            lambda ns: find_by_res_id(ns, "nav_search") if find_by_res_id(ns, "settings_sheet") is None else None,
            timeout_s=4.0,
            interval_s=0.4,
        )

    def scroll_settings_until(
        self,
        profile: Profile,
        target_tag: str,
        direction: str = "down",
        max_swipes: int = 12,
    ) -> Tuple[Optional[Node], List[Node]]:
        safe_bottom = profile.height - max(80, int(profile.density * 68 / 160))
        for i in range(max_swipes + 1):
            _, ns = self.dump_nodes(profile, f"_scroll_set_{target_tag}_{i}")
            hit = find_by_res_id(ns, target_tag)
            if hit is not None and 40 <= hit.cy <= safe_bottom:
                return hit, ns
            sheet = find_by_res_id(ns, "settings_sheet")
            if sheet is None:
                return None, ns
            sx = sheet.cx
            top_y = max(sheet.bounds[1] + int(sheet.h * 0.25), int(profile.height * 0.38))
            bot_y = min(sheet.bounds[3] - int(sheet.h * 0.15), int(profile.height * 0.72))
            if bot_y <= top_y + 40:
                top_y, bot_y = int(profile.height * 0.40), int(profile.height * 0.72)
            if direction == "down":
                self.adb.swipe(sx, bot_y, sx, top_y, 650)
            else:
                self.adb.swipe(sx, top_y, sx, bot_y, 650)
            time.sleep(0.45)
        _, ns = self.dump_nodes(profile, f"_scroll_set_{target_tag}_final")
        return find_by_res_id(ns, target_tag), ns

    def ensure_on_home(self, profile: Profile) -> None:
        for i in range(4):
            _, ns = self.dump_nodes(profile, f"_home_chk_{i}")
            if find_by_res_id(ns, "settings_sheet") is not None:
                self.close_settings(profile, ns)
                continue
            if (
                find_by_res_id(ns, "play_detail_queue_sheet") is not None
                or find_by_res_id(ns, "songlist_detail_sheet") is not None
                or find_by_res_id(ns, "track_action_sheet") is not None
                or find_by_res_id(ns, "comments_sheet") is not None
                or find_by_res_id(ns, "sleep_timer_sheet") is not None
                or find_by_res_id(ns, "add_to_playlist_sheet") is not None
                or find_by_res_id(ns, "tag_editor_sheet") is not None
                or find_by_res_id(ns, "library_sort_sheet") is not None
                or find_by_res_id(ns, "playlist_manage_sheet") is not None
            ):
                self.adb.key(4)
                time.sleep(0.5)
                continue
            pd_close = find_by_res_id(ns, "play_detail_close")
            if pd_close is not None and find_by_res_id(ns, "play_detail_root") is not None:
                t = find_clickable_ancestor(ns, pd_close)
                self.adb.tap(t.cx, t.cy)
                time.sleep(0.6)
                continue
            if find_by_res_id(ns, "nav_search") is not None:
                return
            self.adb.key(4)
            time.sleep(0.6)

    def tap_nav(self, profile: Profile, tag: str) -> bool:
        self.ensure_on_home(profile)
        _, hn = self.dump_nodes(profile, f"_nav_{tag}")
        btn = find_by_res_id(hn, tag)
        if not btn:
            return False
        t = find_clickable_ancestor(hn, btn)
        self.adb.tap(t.cx, t.cy)
        time.sleep(0.7)
        return True

    def run_profile(self, profile: Profile) -> None:
        print(f"\n=== Running Compose v4 Profile: {profile.id} ({profile.dp_label}, {profile.description}) ===")
        self.adb.set_display(profile.width, profile.height, profile.density)
        self.adb.force_stop()
        self.adb.clear_logcat()
        time.sleep(0.6)

        # V4-01: Launch & Home shell
        t0 = time.time()
        self.adb.launch_app()
        self.adb.reset_gfxinfo()
        hit, hn, _ = self.wait_until(profile, "V4-01_wait", lambda ns: find_by_res_id(ns, "nav_search"), timeout_s=12.0)
        pbar = find_by_res_id(hn, "player_bar")
        no_top_api_pill = find_by_res_id(hn, "api_status_pill") is None
        self.capture_and_audit(
            profile,
            "V4-01_launch_home",
            "启动与 Compose 首页",
            hit is not None and pbar is not None and no_top_api_pill,
            t0,
            notes=[f"pid={self.adb.pid()}", f"dp={profile.dp_label}", f"no_top_api_pill={no_top_api_pill}"],
        )

        # V4-02: Import & initialize custom music source
        t0 = time.time()
        set_ok, sn = self.open_settings(profile, "V4-02")
        ready_ok = False
        api_notes: List[str] = []
        if set_ok:
            st_node = find_by_res_id(sn, "settings_api_status")
            st_text = st_node.text if st_node else ""
            # If currently initializing from saved storage, give it a brief moment first
            if "初始化中" in st_text or "Initializing" in st_text:
                for _ in range(4):
                    time.sleep(0.8)
                    _, sn = self.dump_nodes(profile, "_V4-02_init_wait")
                    st_node = find_by_res_id(sn, "settings_api_status")
                    st_text = st_node.text if st_node else ""
                    if "初始化成功" in st_text or "Successfully initialized" in st_text:
                        break
            if "初始化成功" in st_text or "Successfully initialized" in st_text:
                ready_ok = True
                api_notes.append(f"Already initialized: {st_text}")
            else:
                url_box = find_by_res_id(sn, "settings_url_input")
                imp_btn = find_by_res_id(sn, "btn_import_source")
                local_btn = find_by_res_id(sn, "btn_import_local_source")
                if local_btn is not None:
                    api_notes.append("local_import_btn=ok")
                if url_box and imp_btn and local_btn:
                    self.adb.tap(url_box.cx, url_box.cy)
                    time.sleep(0.6)
                    self.adb.text(self.source_url)
                    time.sleep(0.5)
                    _, sn_typed = self.dump_nodes(profile, "_V4-02_typed")
                    imp_btn2 = find_by_res_id(sn_typed, "btn_import_source") or imp_btn
                    t_imp = find_clickable_ancestor(sn_typed, imp_btn2) if find_by_res_id(sn_typed, "btn_import_source") else find_clickable_ancestor(sn, imp_btn)
                    self.adb.tap(t_imp.cx, t_imp.cy)
                    api_notes.append(f"Submitted online URL: {self.source_url}")

                # Poll settings_api_status up to 15s
                deadline = time.time() + 15.0
                while time.time() < deadline:
                    _, sn = self.dump_nodes(profile, "_V4-02_poll")
                    st_node = find_by_res_id(sn, "settings_api_status")
                    st_text = st_node.text if st_node else ""
                    if "初始化成功" in st_text or "Successfully initialized" in st_text:
                        ready_ok = True
                        api_notes.append(f"Status: {st_text}")
                        break
                    if "初始化失败" in st_text or "Failed to initialize" in st_text:
                        api_notes.append(f"Failed status: {st_text}")
                        break
                    time.sleep(1.0)
                if not ready_ok and not api_notes:
                    api_notes.append(f"Timeout waiting UserApi ready (last={st_text!r})")

        self.capture_and_audit(profile, "V4-02_import_user_api", "导入与初始化自定义源", set_ok and ready_ok, t0, notes=api_notes)
        self.close_settings(profile)

        # V4-03: Bilingual switch (en_us <-> zh_cn) on key DP profiles
        if profile.id in BILINGUAL_PROFILES:
            t0 = time.time()
            s_ok, _ = self.open_settings(profile, "V4-03_en")
            en_node, sn = self.scroll_settings_until(profile, "lang_en_us", direction="down")
            en_ok = False
            if s_ok and en_node:
                t = find_clickable_ancestor(sn, en_node)
                self.adb.tap(t.cx, t.cy)
                time.sleep(0.8)
                _, after_en_sheet = self.dump_nodes(profile, "_V4-03A_sheet_stay")
                sheet_stayed_en = find_by_res_id(after_en_sheet, "settings_sheet") is not None and has_any_text(after_en_sheet, ["Settings", "Language"], exact=True)
                self.close_settings(profile)
                hit_en, en_home, _ = self.wait_until(
                    profile,
                    "V4-03A_wait",
                    lambda ns: find_by_texts(ns, ["Search"], exact=True),
                    timeout_s=6.0,
                )
                labels = [
                    has_any_text(en_home, ["Search"], exact=True),
                    has_any_text(en_home, ["Playlists"], exact=True),
                    has_any_text(en_home, ["Charts"], exact=True),
                    has_any_text(en_home, ["Your Library"], exact=True),
                ]
                en_ok = sheet_stayed_en and hit_en is not None and all(labels)
            self.capture_and_audit(profile, "V4-03A_locale_en_us", "英文界面切换验证 (en_us)", en_ok, t0)

            t0 = time.time()
            s_ok2, _ = self.open_settings(profile, "V4-03_zh")
            zh_node, sn2 = self.scroll_settings_until(profile, "lang_zh_cn", direction="down")
            zh_ok = False
            if s_ok2 and zh_node:
                t = find_clickable_ancestor(sn2, zh_node)
                self.adb.tap(t.cx, t.cy)
                time.sleep(0.8)
                _, after_zh_sheet = self.dump_nodes(profile, "_V4-03B_sheet_stay")
                sheet_stayed_zh = find_by_res_id(after_zh_sheet, "settings_sheet") is not None and has_any_text(after_zh_sheet, ["设置", "语言"], exact=True)
                self.close_settings(profile)
                hit_zh, zh_home, _ = self.wait_until(
                    profile,
                    "V4-03B_wait",
                    lambda ns: find_by_texts(ns, ["搜索"], exact=True),
                    timeout_s=6.0,
                )
                labels_zh = [
                    has_any_text(zh_home, ["搜索"], exact=True),
                    has_any_text(zh_home, ["歌单"], exact=True),
                    has_any_text(zh_home, ["排行榜"], exact=True),
                    has_any_text(zh_home, ["我的列表"], exact=True),
                ]
                zh_ok = sheet_stayed_zh and hit_zh is not None and all(labels_zh)
            self.capture_and_audit(profile, "V4-03B_locale_zh_cn", "中文界面切换验证 (zh_cn)", zh_ok, t0)

        # V4-04: Search hot words
        t0 = time.time()
        nav_ok = self.tap_nav(profile, "nav_search")
        _, sn = self.dump_nodes(profile, "_V4-04_chk")
        clr = find_by_res_id(sn, "search_clear_btn")
        if clr:
            t = find_clickable_ancestor(sn, clr)
            self.adb.tap(t.cx, t.cy)
            time.sleep(0.5)
        hot_hit, hot_nodes, _ = self.wait_until(
            profile,
            "V4-04_hot",
            lambda ns: find_by_res_id(ns, "search_hot_word_0"),
            timeout_s=8.0,
        )
        if hot_hit is None:
            lst = find_by_res_id(hot_nodes, "search_results_list")
            if lst is not None:
                for i in range(2):
                    start_y = max(lst.bounds[1] + 30, lst.bounds[3] - 30)
                    end_y = lst.bounds[1] + 20
                    self.adb.swipe(lst.cx, start_y, lst.cx, end_y, 300)
                    time.sleep(0.8)
                    _, hot_nodes = self.dump_nodes(profile, f"_V4-04_scroll_{i}")
                    hot_hit = find_by_res_id(hot_nodes, "search_hot_word_0")
                    if hot_hit is not None:
                        break
        chip_all = find_by_res_id(hot_nodes, "source_chip_all")
        chip_wy = find_by_res_id(hot_nodes, "source_chip_wy")
        hot_texts = collect_descendant_texts(hot_nodes, hot_hit.idx) if hot_hit else []
        self.capture_and_audit(
            profile,
            "V4-04_search_hot",
            "首页 - 搜索与热搜",
            nav_ok and hot_hit is not None and chip_all is not None and chip_wy is not None,
            t0,
            notes=[
                f"hot0={hot_texts[0]!r}" if hot_texts else "hot0 missing",
                f"source_chips={'ok' if (chip_all and chip_wy) else 'missing'}",
            ],
        )

        # V4-05: Search keyword 'Mojito' & trigger playback
        t0 = time.time()
        _, sn = self.dump_nodes(profile, "_V4-05_input")
        inp = find_by_res_id(sn, "search_input")
        play_started_ok = False
        search_notes: List[str] = []
        if inp:
            self.adb.tap(inp.cx, inp.cy)
            time.sleep(0.4)
            self.adb.text("Mojito")
            time.sleep(0.4)
            _, sn_after_type = self.dump_nodes(profile, "_V4-05_typed")
            submit_btn = find_by_res_id(sn_after_type, "search_submit_btn")
            if submit_btn:
                t_sub = find_clickable_ancestor(sn_after_type, submit_btn)
                self.adb.tap(t_sub.cx, t_sub.cy)
            else:
                self.adb.key(66)
            first_track, res_nodes, _ = self.wait_until(
                profile,
                "V4-05_results",
                lambda ns: find_by_res_id(ns, "track_item_0"),
                timeout_s=12.0,
            )
            if first_track:
                if not self.favorited_once:
                    fav0 = find_by_res_id(res_nodes, "track_fav_0")
                    if fav0:
                        tf = find_clickable_ancestor(res_nodes, fav0)
                        self.adb.tap(tf.cx, tf.cy)
                        self.favorited_once = True
                        time.sleep(0.4)
                tt = find_clickable_ancestor(res_nodes, first_track)
                self.adb.tap(tt.cx, tt.cy)
                time.sleep(2.5)
                _, post_play = self.dump_nodes(profile, "_V4-05_after_play")
                pbar = find_by_res_id(post_play, "player_bar")
                pbar_prog = find_by_res_id(post_play, "player_bar_progress")
                pbar_texts = collect_descendant_texts(post_play, pbar.idx) if pbar else []
                play_started_ok = (
                    pbar is not None
                    and pbar_prog is not None
                    and any(t and t != "Xmusic" for t in pbar_texts)
                )
                search_notes.append(f"player_bar_texts={pbar_texts[:3]}")
                search_notes.append(f"player_bar_progress={pbar_prog is not None}")
        self.capture_and_audit(
            profile,
            "V4-05_search_and_play",
            "首页 - 搜索结果与点播",
            play_started_ok,
            t0,
            notes=search_notes,
        )

        # V4-05B: TrackActionSheet & CommentsSheet (on compact_360dp and flagship_411dp)
        if profile.id in {"compact_360dp", "flagship_411dp"}:
            t0_ac = time.time()
            action_ok = False
            comments_ok = False
            ac_notes: List[str] = []
            _, sr_nodes = self.dump_nodes(profile, "_V4-05B_src")
            more0 = find_by_res_id(sr_nodes, "track_more_0")
            if more0:
                tm = find_clickable_ancestor(sr_nodes, more0)
                self.adb.tap(tm.cx, tm.cy)
                act_sheet, act_nodes, _ = self.wait_until(
                    profile,
                    "V4-05B_action",
                    lambda ns: find_by_res_id(ns, "track_action_sheet"),
                    timeout_s=6.0,
                )
                if act_sheet is not None:
                    has_next = find_by_res_id(act_nodes, "action_play_next") is not None
                    has_src = find_by_res_id(act_nodes, "action_toggle_source") is not None
                    cmt_btn = find_by_res_id(act_nodes, "action_comments")
                    action_ok = has_next and has_src and cmt_btn is not None
                    if cmt_btn is not None:
                        tc = find_clickable_ancestor(act_nodes, cmt_btn)
                        self.adb.tap(tc.cx, tc.cy)
                        cmt_sheet, cmt_nodes, _ = self.wait_until(
                            profile,
                            "V4-05B_cmt",
                            lambda ns: find_by_res_id(ns, "comments_sheet"),
                            timeout_s=6.0,
                        )
                        if cmt_sheet is not None:
                            hit_body, cmt_body_nodes, _ = self.wait_until(
                                profile,
                                "V4-05B_cmt_body",
                                lambda ns: find_by_res_id(ns, "comments_list") or find_by_texts(ns, ["暂时无法获取该歌曲的评论", "Unable to get comments", "暂无内容", "No item"], exact=False),
                                timeout_s=10.0,
                            )
                            comments_ok = hit_body is not None and find_by_res_id(cmt_body_nodes, "comments_tab_hot") is not None
                            ac_notes.append(f"comments_list={find_by_res_id(cmt_body_nodes, 'comments_list') is not None}")
            self.capture_and_audit(
                profile,
                "V4-05B_track_action_and_comments",
                "弹窗 - 单曲菜单与评论",
                action_ok and comments_ok,
                t0_ac,
                notes=ac_notes,
            )
            self.ensure_on_home(profile)

        # V4-05C / V4-05D: Kw (小蜗音乐) & Kg (小枸音乐) search results cover rendering check
        if profile.id in {"compact_360dp", "xiaomi14u_2k"}:
            if profile.id == "compact_360dp":
                t0_kw = time.time()
                kw_cov_ok = False
                _, sr_kw_init = self.dump_nodes(profile, "_V4-05C_pre")
                kw_chip = find_by_res_id(sr_kw_init, "source_chip_kw")
                if kw_chip is not None:
                    tkw = find_clickable_ancestor(sr_kw_init, kw_chip)
                    self.adb.tap(tkw.cx, tkw.cy)
                    tr0_kw, _, _ = self.wait_until(
                        profile,
                        "V4-05C_kw",
                        lambda ns: find_by_res_id(ns, "track_item_0"),
                        timeout_s=10.0,
                    )
                    time.sleep(1.8)
                    kw_cov_ok = tr0_kw is not None
                self.capture_and_audit(
                    profile,
                    "V4-05C_kw_search_covers",
                    "首页 - 小蜗音乐搜索封面显示",
                    kw_cov_ok,
                    t0_kw,
                )

            t0_kg = time.time()
            kg_cov_ok = False
            _, sr_kg_init = self.dump_nodes(profile, "_V4-05D_pre")
            kg_chip = find_by_res_id(sr_kg_init, "source_chip_kg")
            if kg_chip is None:
                kw_ref = find_by_res_id(sr_kg_init, "source_chip_kw") or find_by_res_id(sr_kg_init, "source_chip_wy")
                if kw_ref is not None:
                    self.adb.swipe(int(profile.width * 0.85), kw_ref.cy, int(profile.width * 0.15), kw_ref.cy, 350)
                    time.sleep(0.5)
                    _, sr_kg_init = self.dump_nodes(profile, "_V4-05D_pre2")
                    kg_chip = find_by_res_id(sr_kg_init, "source_chip_kg")
            if kg_chip is not None:
                tkg = find_clickable_ancestor(sr_kg_init, kg_chip)
                self.adb.tap(tkg.cx, tkg.cy)
                tr0_kg, _, _ = self.wait_until(
                    profile,
                    "V4-05D_kg",
                    lambda ns: find_by_res_id(ns, "track_item_0"),
                    timeout_s=12.0,
                )
                time.sleep(2.0)
                kg_cov_ok = tr0_kg is not None
            self.capture_and_audit(
                profile,
                "V4-05D_kg_search_covers",
                "首页 - 小枸音乐搜索封面显示",
                kg_cov_ok,
                t0_kg,
            )
            _, sr_end = self.dump_nodes(profile, "_V4-05D_post")
            all_chip = find_by_res_id(sr_end, "source_chip_all")
            if all_chip is None:
                ref_chip = find_by_res_id(sr_end, "source_chip_kg") or find_by_res_id(sr_end, "source_chip_tx")
                if ref_chip is not None:
                    self.adb.swipe(int(profile.width * 0.15), ref_chip.cy, int(profile.width * 0.85), ref_chip.cy, 350)
                    time.sleep(0.4)
                    _, sr_end = self.dump_nodes(profile, "_V4-05D_post2")
                    all_chip = find_by_res_id(sr_end, "source_chip_all")
            if all_chip is not None:
                self.adb.tap(find_clickable_ancestor(sr_end, all_chip).cx, find_clickable_ancestor(sr_end, all_chip).cy)
                time.sleep(0.4)

        # V4-05E: Search Songlist mode -> open detail -> verify Collect Playlist button exists
        if profile.id in {"compact_360dp", "xiaomi14u_2k"}:
            t0_se = time.time()
            se_collect_ok = False
            _, se_pre = self.dump_nodes(profile, "_V4-05E_pre")
            mode_btn = find_by_res_id(se_pre, "search_mode_toggle")
            if mode_btn is not None:
                mb = find_clickable_ancestor(se_pre, mode_btn)
                self.adb.tap(mb.cx, mb.cy)
                card0_se, se_cards, _ = self.wait_until(
                    profile,
                    "V4-05E_cards",
                    lambda ns: find_by_res_id(ns, "songlist_card_0"),
                    timeout_s=12.0,
                )
                if card0_se is not None:
                    sc = find_clickable_ancestor(se_cards, card0_se)
                    self.adb.tap(sc.cx, sc.cy)
                    _, se_det, _ = self.wait_until(
                        profile,
                        "V4-05E_det",
                        lambda ns: find_by_res_id(ns, "songlist_detail_play_all"),
                        timeout_s=12.0,
                    )
                    se_collect_ok = (
                        find_by_res_id(se_det, "songlist_detail_collect") is not None
                        and find_by_res_id(se_det, "track_item_0") is not None
                    )
            self.capture_and_audit(
                profile,
                "V4-05E_search_songlist_collect",
                "搜索歌单 - 详情页收藏按钮验证",
                se_collect_ok,
                t0_se,
                notes=[f"collect_btn={se_collect_ok}"],
            )
            self.ensure_on_home(profile)
            _, se_post = self.dump_nodes(profile, "_V4-05E_post")
            mode_btn2 = find_by_res_id(se_post, "search_mode_toggle")
            if mode_btn2 is not None:
                mb2 = find_clickable_ancestor(se_post, mode_btn2)
                self.adb.tap(mb2.cx, mb2.cy)
                time.sleep(0.4)

        # V4-06: Songlist Grid
        t0 = time.time()
        nav_sl = self.tap_nav(profile, "nav_songlist")
        card0, sl_nodes, _ = self.wait_until(
            profile,
            "V4-06_sl",
            lambda ns: find_by_res_id(ns, "songlist_card_0"),
            timeout_s=12.0,
        )
        sl_import_ok = find_by_res_id(sl_nodes, "songlist_open_url_btn") is not None
        if sl_import_ok and profile.id in {"compact_360dp", "xiaomi14u_2k"}:
            sopen = find_by_res_id(sl_nodes, "songlist_open_url_btn")
            if sopen is not None:
                so = find_clickable_ancestor(sl_nodes, sopen)
                self.adb.tap(so.cx, so.cy)
                sdlg, _, _ = self.wait_until(
                    profile,
                    "V4-06_import_dlg",
                    lambda ns: find_by_res_id(ns, "songlist_import_url_dialog"),
                    timeout_s=4.0,
                )
                sl_import_ok = sdlg is not None
                self.adb.key(4)
                time.sleep(0.4)
        self.capture_and_audit(
            profile,
            "V4-06_songlist_grid",
            "首页 - 歌单广场",
            nav_sl and card0 is not None and sl_import_ok,
            t0,
            notes=[f"import_url_btn={sl_import_ok}"],
        )

        # V4-07: Songlist Detail BottomSheet
        t0 = time.time()
        sl_detail_ok = False
        if card0:
            tc = find_clickable_ancestor(sl_nodes, card0)
            self.adb.tap(tc.cx, tc.cy)
            sheet, det_nodes, _ = self.wait_until(
                profile,
                "V4-07_det",
                lambda ns: find_by_res_id(ns, "songlist_detail_play_all"),
                timeout_s=12.0,
            )
            has_collect = find_by_res_id(det_nodes, "songlist_detail_collect") is not None
            sl_detail_ok = sheet is not None and has_collect and find_by_res_id(det_nodes, "track_item_0") is not None
        self.capture_and_audit(
            profile,
            "V4-07_songlist_detail",
            "弹窗 - 歌单详情",
            sl_detail_ok,
            t0,
        )
        self.ensure_on_home(profile)

        # V4-08: Leaderboard
        t0 = time.time()
        nav_top = self.tap_nav(profile, "nav_top")
        top0, _, _ = self.wait_until(
            profile,
            "V4-08_top",
            lambda ns: find_by_res_id(ns, "track_item_0") if find_by_res_id(ns, "leaderboard_list") is not None else None,
            timeout_s=12.0,
        )
        self.capture_and_audit(
            profile,
            "V4-08_leaderboard",
            "首页 - 排行榜",
            nav_top and top0 is not None,
            t0,
        )

        # V4-08B: Switch leaderboard across built-in non-WY sources (kw + tx)
        if profile.id in {"flagship_411dp", "compact_360dp"}:
            t0_ms = time.time()
            kw_ok = False
            tx_ok = False
            ms_notes: List[str] = []
            _, lb_nodes = self.dump_nodes(profile, "_V4-08B_init")
            kw_chip = find_by_res_id(lb_nodes, "source_chip_kw")
            if kw_chip:
                tk = find_clickable_ancestor(lb_nodes, kw_chip)
                self.adb.tap(tk.cx, tk.cy)
                time.sleep(0.5)
                kw_hit, kw_nodes, _ = self.wait_until(
                    profile,
                    "V4-08B_kw",
                    lambda ns: find_by_res_id(ns, "track_item_0") if find_by_res_id(ns, "leaderboard_list") is not None else None,
                    timeout_s=12.0,
                )
                kw_ok = kw_hit is not None
                kw_txt = collect_descendant_texts(kw_nodes, kw_hit.idx) if kw_hit else []
                ms_notes.append(f"kw0={kw_txt[0]!r}" if kw_txt else "kw missing")
            _, lb_nodes2 = self.dump_nodes(profile, "_V4-08B_mid")
            tx_chip = find_by_res_id(lb_nodes2, "source_chip_tx")
            if tx_chip:
                ttx = find_clickable_ancestor(lb_nodes2, tx_chip)
                self.adb.tap(ttx.cx, ttx.cy)
                time.sleep(0.5)
                tx_hit, tx_nodes, _ = self.wait_until(
                    profile,
                    "V4-08B_tx",
                    lambda ns: find_by_res_id(ns, "track_item_0") if find_by_res_id(ns, "leaderboard_list") is not None else None,
                    timeout_s=12.0,
                )
                tx_ok = tx_hit is not None
                tx_txt = collect_descendant_texts(tx_nodes, tx_hit.idx) if tx_hit else []
                ms_notes.append(f"tx0={tx_txt[0]!r}" if tx_txt else "tx missing")
            self.capture_and_audit(
                profile,
                "V4-08B_leaderboard_multi_source",
                "首页 - 排行榜多音源切换 (KW/TX)",
                kw_ok and tx_ok,
                t0_ms,
                notes=ms_notes,
            )

        # V4-08C: Browse cache instant tab switch (Songlist <-> Leaderboard without re-spin)
        if profile.id in {"compact_360dp", "xiaomi14u_2k"}:
            t0_bc = time.time()
            bc_sl_nav = self.tap_nav(profile, "nav_songlist")
            t_sl_start = time.time()
            bc_card, _, _ = self.wait_until(
                profile,
                "V4-08C_sl",
                lambda ns: find_by_res_id(ns, "songlist_card_0"),
                timeout_s=2.5,
            )
            sl_elapsed = time.time() - t_sl_start
            bc_top_nav = self.tap_nav(profile, "nav_top")
            t_top_start = time.time()
            bc_top, _, _ = self.wait_until(
                profile,
                "V4-08C_top",
                lambda ns: find_by_res_id(ns, "track_item_0") if find_by_res_id(ns, "leaderboard_list") is not None else None,
                timeout_s=2.5,
            )
            top_elapsed = time.time() - t_top_start
            self.capture_and_audit(
                profile,
                "V4-08C_browse_cache_switch",
                "缓存切换 - 歌单/排行榜秒开验证",
                bc_sl_nav and bc_card is not None and bc_top_nav and bc_top is not None,
                t0_bc,
                notes=[f"sl_hit={sl_elapsed:.2f}s", f"top_hit={top_elapsed:.2f}s"],
            )

        # V4-09: My Library (L1 Hub + L2 Detail in portrait; dual-pane in landscape)
        t0 = time.time()
        nav_love = self.tap_nav(profile, "nav_love")
        love_tile, lib_nodes, _ = self.wait_until(
            profile,
            "V4-09_lib_hub",
            lambda ns: find_by_res_id(ns, "library_tab_love"),
            timeout_s=6.0,
        )
        lib_import_ok = find_by_res_id(lib_nodes, "library_import_btn") is not None
        lib_radio_card_ok = find_by_res_id(lib_nodes, "library_private_radio_card") is not None
        lib_hub_ok = (
            love_tile is not None
            and find_by_res_id(lib_nodes, "library_create_playlist_btn") is not None
            and find_by_res_id(lib_nodes, "library_stats_btn") is not None
            and lib_radio_card_ok
        )
        if lib_import_ok and profile.id in {"compact_360dp", "xiaomi14u_2k"}:
            ibtn = find_by_res_id(lib_nodes, "library_import_btn")
            if ibtn is not None:
                ib = find_clickable_ancestor(lib_nodes, ibtn)
                self.adb.tap(ib.cx, ib.cy)
                isheet, inodes, _ = self.wait_until(
                    profile,
                    "V4-09_import_sheet",
                    lambda ns: find_by_res_id(ns, "library_import_sheet"),
                    timeout_s=4.0,
                )
                lib_import_ok = (
                    isheet is not None
                    and find_by_res_id(inodes, "library_import_url_option") is not None
                    and find_by_res_id(inodes, "library_import_file_option") is not None
                )
                self.adb.key(4)
                time.sleep(0.4)
        # Capture L1 Hub (portrait) / Dual-Pane (landscape) screenshot
        self.capture_and_audit(
            profile,
            "V4-09_my_library",
            "首页 - 我的列表（曲库总览）",
            nav_love and lib_hub_ok and lib_import_ok,
            t0,
            notes=[
                f"hub_ok={lib_hub_ok}",
                f"radio_card={lib_radio_card_ok}",
                f"import_sheet={lib_import_ok}",
            ],
        )

        # Verify entering L2 Detail (portrait) or right pane (landscape) shows tracks
        if love_tile is not None and not profile.is_landscape:
            _, hub_nodes_now = self.dump_nodes(profile, "_V4-09_enter_detail")
            lt_now = find_by_res_id(hub_nodes_now, "library_tab_love")
            if lt_now is not None:
                ltc = find_clickable_ancestor(hub_nodes_now, lt_now)
                self.adb.tap(ltc.cx, ltc.cy)
                self.wait_until(
                    profile,
                    "V4-09_detail_loaded",
                    lambda ns: find_by_res_id(ns, "library_header") if find_by_res_id(ns, "track_item_0") is not None else None,
                    timeout_s=5.0,
                )
                # Return to L1 Hub for V4-09D/V4-09B
                _, det_nodes = self.dump_nodes(profile, "_V4-09_detail_back")
                bk = find_by_res_id(det_nodes, "library_back_btn")
                if bk is not None:
                    bkc = find_clickable_ancestor(det_nodes, bk)
                    self.adb.tap(bkc.cx, bkc.cy)
                    self.wait_until(
                        profile,
                        "V4-09_back_hub",
                        lambda ns: find_by_res_id(ns, "library_stats_btn"),
                        timeout_s=4.0,
                    )

        # V4-09D: Listening Stats Sheet (compact_360dp & flagship_411dp)
        if profile.id in {"compact_360dp", "flagship_411dp"}:
            t0_st = time.time()
            st_ok = False
            share_poster_btn = None
            st_end: List[Node] = []
            _, st_pre = self.dump_nodes(profile, "_V4-09D_pre")
            st_btn = find_by_res_id(st_pre, "library_stats_btn")
            if st_btn:
                sb = find_clickable_ancestor(st_pre, st_btn)
                self.adb.tap(sb.cx, sb.cy)
                st_sheet, st_nodes, _ = self.wait_until(
                    profile,
                    "V4-09D_sheet",
                    lambda ns: find_by_res_id(ns, "listening_stats_sheet"),
                    timeout_s=5.0,
                )
                if st_sheet:
                    rtab = find_by_res_id(st_nodes, "stats_tab_recent")
                    if rtab:
                        rt = find_clickable_ancestor(st_nodes, rtab)
                        self.adb.tap(rt.cx, rt.cy)
                        time.sleep(0.4)
                    _, st_mid = self.dump_nodes(profile, "_V4-09D_recent")
                    otab = find_by_res_id(st_mid, "stats_tab_overview")
                    if otab:
                        ot = find_clickable_ancestor(st_mid, otab)
                        self.adb.tap(ot.cx, ot.cy)
                        time.sleep(0.4)
                    _, st_end = self.dump_nodes(profile, "_V4-09D_overview")
                    share_poster_btn = find_by_res_id(st_end, "stats_share_poster_btn")
                    st_ok = (
                        find_by_res_id(st_end, "stats_tab_overview") is not None
                        and share_poster_btn is not None
                    )
            self.capture_and_audit(
                profile,
                "V4-09D_listening_stats",
                "曲库 - 本机听歌统计报表",
                st_ok,
                t0_st,
            )

            # V4-09D2: Footprint Poster Preview Sheet (must preview before saving, no silent gallery write)
            if st_ok and share_poster_btn is not None:
                t0_sp = time.time()
                before_gallery = self.adb.shell(
                    "ls -1 /sdcard/Pictures/Xmusic 2>/dev/null | wc -l",
                    check=False,
                ).strip()
                spb = find_clickable_ancestor(st_end, share_poster_btn)
                self.adb.tap(spb.cx, spb.cy)
                sp_sheet, sp_nodes, _ = self.wait_until(
                    profile,
                    "V4-09D2_preview",
                    lambda ns: find_by_res_id(ns, "stats_poster_preview_sheet"),
                    timeout_s=5.0,
                )
                after_gallery = self.adb.shell(
                    "ls -1 /sdcard/Pictures/Xmusic 2>/dev/null | wc -l",
                    check=False,
                ).strip()
                no_silent_save = before_gallery == after_gallery
                sp_ok = (
                    sp_sheet is not None
                    and find_by_res_id(sp_nodes, "stats_poster_preview") is not None
                    and find_by_res_id(sp_nodes, "stats_poster_save_btn") is not None
                    and find_by_res_id(sp_nodes, "stats_poster_confirm_share_btn") is not None
                    and no_silent_save
                )
                self.capture_and_audit(
                    profile,
                    "V4-09D2_stats_poster_preview",
                    "曲库 - 音乐足迹海报预览与保存/分享分离",
                    sp_ok,
                    t0_sp,
                    notes=[f"gallery_before={before_gallery}, gallery_after={after_gallery}, no_silent_save={no_silent_save}"],
                )
                if sp_sheet is not None:
                    self.adb.key(4)
                    time.sleep(0.4)

            self.adb.key(4)
            time.sleep(0.5)

        def return_to_library_hub(step_tag: str) -> List[Node]:
            _, cur_nodes = self.dump_nodes(profile, f"_{step_tag}_chk")
            if not profile.is_landscape:
                bk_btn = find_by_res_id(cur_nodes, "library_back_btn")
                if bk_btn is not None:
                    bkc = find_clickable_ancestor(cur_nodes, bk_btn)
                    self.adb.tap(bkc.cx, bkc.cy)
                    _, cur_nodes, _ = self.wait_until(
                        profile,
                        f"{step_tag}_hub",
                        lambda ns: find_by_res_id(ns, "library_tab_love"),
                        timeout_s=4.0,
                    )
            return cur_nodes

        # V4-09B: Playlist CRUD, multi-select batch add & sorting (compact_360dp & flagship_411dp)
        if profile.id in {"compact_360dp", "flagship_411dp"}:
            t0_m3b = time.time()
            m3b_ok = False
            m3b_notes: List[str] = []
            try:
                # Create playlist M3Test from L1 Hub
                ln = return_to_library_hub("V4-09B_init")
                create_btn = find_by_res_id(ln, "library_create_playlist_btn")
                if create_btn is not None:
                    tc = find_clickable_ancestor(ln, create_btn)
                    self.adb.tap(tc.cx, tc.cy)
                    p_inp, pn_nodes, _ = self.wait_until(
                        profile,
                        "V4-09B_dlg",
                        lambda ns: find_by_res_id(ns, "playlist_name_input"),
                        timeout_s=4.0,
                    )
                    if p_inp is not None:
                        ti = find_clickable_ancestor(pn_nodes, p_inp)
                        self.adb.tap(ti.cx, ti.cy)
                        time.sleep(0.3)
                        self.adb.text("M3Test")
                        time.sleep(0.5)
                        _, pn_nodes_after = self.dump_nodes(profile, "_V4-09B_typed")
                        conf_btn = find_by_res_id(pn_nodes_after, "playlist_name_confirm")
                        if conf_btn is not None:
                            tcf = find_clickable_ancestor(pn_nodes_after, conf_btn)
                            self.adb.tap(tcf.cx, tcf.cy)
                            time.sleep(0.6)

                # Open love list from L1 Hub, multi-select all, add to M3Test
                ln2 = return_to_library_hub("V4-09B_after_create")
                love_tab = find_by_res_id(ln2, "library_tab_love")
                if love_tab is not None:
                    tl = find_clickable_ancestor(ln2, love_tab)
                    self.adb.tap(tl.cx, tl.cy)
                    self.wait_until(
                        profile,
                        "V4-09B_love_detail",
                        lambda ns: find_by_res_id(ns, "library_multiselect_btn"),
                        timeout_s=4.0,
                    )

                _, ln3 = self.dump_nodes(profile, "_V4-09B_love")
                ms_btn = find_by_res_id(ln3, "library_multiselect_btn")
                if ms_btn is not None:
                    tms = find_clickable_ancestor(ln3, ms_btn)
                    self.adb.tap(tms.cx, tms.cy)
                    sel_all, ms_nodes, _ = self.wait_until(
                        profile,
                        "V4-09B_ms_bar",
                        lambda ns: find_by_res_id(ns, "multiselect_select_all"),
                        timeout_s=4.0,
                    )
                    if sel_all is not None:
                        tsa = find_clickable_ancestor(ms_nodes, sel_all)
                        self.adb.tap(tsa.cx, tsa.cy)
                        add_btn, ms_nodes2, _ = self.wait_until(
                            profile,
                            "V4-09B_add_bar",
                            lambda ns: find_by_res_id(ns, "multiselect_add_to_playlist"),
                            timeout_s=4.0,
                        )
                        if add_btn is not None:
                            tab = find_clickable_ancestor(ms_nodes2, add_btn)
                            self.adb.tap(tab.cx, tab.cy)
                            m3_target, add_nodes, _ = self.wait_until(
                                profile,
                                "V4-09B_add_sheet",
                                lambda ns: find_by_texts(ns, ["M3Test"]),
                                timeout_s=5.0,
                            )
                            if m3_target is not None:
                                tm3 = find_clickable_ancestor(add_nodes, m3_target)
                                self.adb.tap(tm3.cx, tm3.cy)
                                time.sleep(0.5)

                # Return to L1 Hub, open M3Test vertically, verify track_item_0 & sort it
                ln4 = return_to_library_hub("V4-09B_find_m3")
                m3_tab = find_by_texts(ln4, ["M3Test"])
                if m3_tab is not None:
                    tm3t = find_clickable_ancestor(ln4, m3_tab)
                    self.adb.tap(tm3t.cx, tm3t.cy)
                    tr0, m3_nodes, _ = self.wait_until(
                        profile,
                        "V4-09B_m3_tracks",
                        lambda ns: find_by_res_id(ns, "track_item_0"),
                        timeout_s=5.0,
                    )
                    has_manage = find_by_res_id(m3_nodes, "library_manage_playlist_btn") is not None
                    sort_btn = find_by_res_id(m3_nodes, "library_sort_btn")
                    if tr0 is not None and has_manage and sort_btn is not None:
                        tsb = find_clickable_ancestor(m3_nodes, sort_btn)
                        self.adb.tap(tsb.cx, tsb.cy)
                        apply_btn, sort_nodes, _ = self.wait_until(
                            profile,
                            "V4-09B_sort",
                            lambda ns: find_by_res_id(ns, "sort_apply_btn"),
                            timeout_s=4.0,
                        )
                        if apply_btn is not None:
                            tap_s = find_clickable_ancestor(sort_nodes, apply_btn)
                            self.adb.tap(tap_s.cx, tap_s.cy)
                            time.sleep(0.4)
                            m3b_ok = True
                            m3b_notes.append("playlist=M3Test, batch_add+sort ok")
            finally:
                self.capture_and_audit(
                    profile,
                    "V4-09B_library_playlists_and_multiselect",
                    "曲库 - 自建歌单、批量多选与排序",
                    m3b_ok,
                    t0_m3b,
                    notes=m3b_notes,
                )
                # Clean up M3Test playlist
                _, ln_clean = self.dump_nodes(profile, "_V4-09B_clean")
                mgr_btn = find_by_res_id(ln_clean, "library_manage_playlist_btn")
                if mgr_btn is not None:
                    tmgr = find_clickable_ancestor(ln_clean, mgr_btn)
                    self.adb.tap(tmgr.cx, tmgr.cy)
                    del_btn, mgr_nodes, _ = self.wait_until(
                        profile,
                        "V4-09B_mgr",
                        lambda ns: find_by_res_id(ns, "playlist_manage_delete"),
                        timeout_s=4.0,
                    )
                    if del_btn is not None:
                        tdel = find_clickable_ancestor(mgr_nodes, del_btn)
                        self.adb.tap(tdel.cx, tdel.cy)
                        conf_del, cdel_nodes, _ = self.wait_until(
                            profile,
                            "V4-09B_cdel",
                            lambda ns: find_by_res_id(ns, "playlist_delete_confirm"),
                            timeout_s=4.0,
                        )
                        if conf_del is not None:
                            tcd = find_clickable_ancestor(cdel_nodes, conf_del)
                            self.adb.tap(tcd.cx, tcd.cy)
                            time.sleep(0.5)
                self.ensure_on_home(profile)

            # V4-09C: Download track, scan local audio, edit & save tags
            t0_m3c = time.time()
            m3c_ok = False
            m3c_notes: List[str] = []
            try:
                lc0 = return_to_library_hub("V4-09C_init")
                love0 = find_by_res_id(lc0, "library_tab_love")
                if love0 is not None:
                    self.adb.tap(find_clickable_ancestor(lc0, love0).cx, find_clickable_ancestor(lc0, love0).cy)
                    self.wait_until(
                        profile,
                        "V4-09C_love_tracks",
                        lambda ns: find_by_res_id(ns, "track_more_0"),
                        timeout_s=4.0,
                    )
                _, lc1 = self.dump_nodes(profile, "_V4-09C_love")
                more0 = find_by_res_id(lc1, "track_more_0")
                if more0 is not None:
                    self.adb.tap(find_clickable_ancestor(lc1, more0).cx, find_clickable_ancestor(lc1, more0).cy)
                    dl_act, act_nodes, _ = self.wait_until(
                        profile,
                        "V4-09C_act",
                        lambda ns: find_by_res_id(ns, "action_download_track"),
                        timeout_s=5.0,
                    )
                    if dl_act is not None:
                        self.adb.tap(find_clickable_ancestor(act_nodes, dl_act).cx, find_clickable_ancestor(act_nodes, dl_act).cy)
                        time.sleep(0.5)

                # Switch to Downloads tab & wait for track_item_0
                lc2 = return_to_library_hub("V4-09C_go_dl")
                dl_tab = find_by_res_id(lc2, "library_tab_download")
                if dl_tab is not None:
                    self.adb.tap(find_clickable_ancestor(lc2, dl_tab).cx, find_clickable_ancestor(lc2, dl_tab).cy)
                    dl_tr, dl_nodes, _ = self.wait_until(
                        profile,
                        "V4-09C_wait_dl",
                        lambda ns: find_by_res_id(ns, "track_item_0") if find_by_res_id(ns, "library_list") is not None else None,
                        timeout_s=30.0,
                        interval_s=1.2,
                    )
                    m3c_notes.append(f"download_ready={dl_tr is not None}")
                    # Verify Download/Xmusic is skipped by Local Scan while a file placed in /sdcard/Music is scanned
                    if dl_tr is not None:
                        self.adb.shell(
                            "mkdir -p /sdcard/Music && "
                            "src=$(ls /sdcard/Download/Xmusic/* 2>/dev/null | grep -Ev '\\.(lrc|part|tagtmp)$' | head -n 1); "
                            "if [ -n \"$src\" ]; then cp \"$src\" /sdcard/Music/xmusic_ui_local_sample.mp3; fi"
                        )

                # Switch to Local Music tab, trigger scan, open tag editor & save
                lc3 = return_to_library_hub("V4-09C_go_local")
                local_tab = find_by_res_id(lc3, "library_tab_local")
                if local_tab is not None:
                    self.adb.tap(find_clickable_ancestor(lc3, local_tab).cx, find_clickable_ancestor(lc3, local_tab).cy)
                    scan_btn, loc_nodes, _ = self.wait_until(
                        profile,
                        "V4-09C_scan_btn",
                        lambda ns: find_by_res_id(ns, "library_scan_local_btn"),
                        timeout_s=4.0,
                    )
                    if scan_btn is not None:
                        self.adb.tap(find_clickable_ancestor(loc_nodes, scan_btn).cx, find_clickable_ancestor(loc_nodes, scan_btn).cy)
                        time.sleep(0.8)
                        _, perm_nodes = self.dump_nodes(profile, "_V4-09C_perm_chk")
                        allow_btn = (
                            find_by_res_id(perm_nodes, "com.android.permissioncontroller:id/permission_allow_button")
                            or find_by_res_id(perm_nodes, "com.android.permissioncontroller:id/permission_allow_foreground_only_button")
                            or find_by_texts(perm_nodes, ["ALLOW", "Allow", "允许", "仅在使用中允许", "始终允许"], exact=True)
                        )
                        if allow_btn is not None:
                            ta = find_clickable_ancestor(perm_nodes, allow_btn)
                            self.adb.tap(ta.cx, ta.cy)
                            m3c_notes.append("audio_perm_allowed=True")
                            time.sleep(1.0)
                        loc_tr0, loc_nodes2, _ = self.wait_until(
                            profile,
                            "V4-09C_loc_tr0",
                            lambda ns: find_by_res_id(ns, "track_item_0") if find_by_res_id(ns, "library_list") is not None else None,
                            timeout_s=12.0,
                            interval_s=0.8,
                        )
                        m3c_notes.append(f"local_scanned={loc_tr0 is not None}")
                        if loc_tr0 is not None:
                            loc_more0 = find_by_res_id(loc_nodes2, "track_more_0")
                            if loc_more0 is not None:
                                self.adb.tap(find_clickable_ancestor(loc_nodes2, loc_more0).cx, find_clickable_ancestor(loc_nodes2, loc_more0).cy)
                                edit_act, edit_nodes, _ = self.wait_until(
                                    profile,
                                    "V4-09C_edit_act",
                                    lambda ns: find_by_res_id(ns, "action_edit_tags"),
                                    timeout_s=5.0,
                                )
                                if edit_act is not None:
                                    self.adb.tap(find_clickable_ancestor(edit_nodes, edit_act).cx, find_clickable_ancestor(edit_nodes, edit_act).cy)
                                    save_btn, tag_nodes, _ = self.wait_until(
                                        profile,
                                        "V4-09C_tag_sheet",
                                        lambda ns: find_by_res_id(ns, "tag_save_btn"),
                                        timeout_s=5.0,
                                    )
                                    if save_btn is not None and find_by_res_id(tag_nodes, "tag_input_name") is not None:
                                        self.adb.tap(find_clickable_ancestor(tag_nodes, save_btn).cx, find_clickable_ancestor(tag_nodes, save_btn).cy)
                                        fb_hit, _, _ = self.wait_until(
                                            profile,
                                            "V4-09C_tag_saved",
                                            lambda ns: find_by_res_id(ns, "tag_feedback_text"),
                                            timeout_s=6.0,
                                        )
                                        m3c_ok = fb_hit is not None
                                        m3c_notes.append(f"tag_saved={m3c_ok}")
            finally:
                self.adb.shell("rm -f /sdcard/Music/xmusic_ui_local_sample.mp3")
                self.capture_and_audit(
                    profile,
                    "V4-09C_download_local_and_tags",
                    "曲库 - 下载、本地扫描与标签编辑",
                    m3c_ok,
                    t0_m3c,
                    notes=m3c_notes,
                )
                self.ensure_on_home(profile)
                return_to_library_hub("V4-09C_back_hub")

        # V4-10: PlayDetail + Live Online Playback Verification
        t0 = time.time()
        self.ensure_on_home(profile)
        _, hn = self.dump_nodes(profile, "_V4-10_home")
        pbar = find_by_res_id(hn, "player_bar")
        pd_entered = False
        live_ok = False
        live_notes: List[str] = []
        if pbar:
            tp = find_clickable_ancestor(hn, pbar)
            self.adb.tap(tp.cx, tp.cy)
            pd_root, pd_nodes, _ = self.wait_until(
                profile,
                "V4-10_open",
                lambda ns: find_by_res_id(ns, "play_detail_root"),
                timeout_s=5.0,
            )
            pd_entered = pd_root is not None
            if pd_entered:
                def wait_playback_sample() -> Tuple[Optional[int], List[Node]]:
                    deadline = time.time() + 12.0
                    sampled_t1: Optional[int] = None
                    latest_nodes: List[Node] = []
                    while time.time() < deadline:
                        _, latest_nodes = self.dump_nodes(profile, "_V4-10_wait_url")
                        pos_node = find_by_res_id(latest_nodes, "play_detail_position")
                        dur_node = find_by_res_id(latest_nodes, "play_detail_duration")
                        sampled_t1 = parse_mmss(pos_node.text) if pos_node else None
                        dur_s = parse_mmss(dur_node.text) if dur_node else None
                        if dur_s is not None and dur_s > 0 and sampled_t1 is not None and sampled_t1 >= 1:
                            return sampled_t1, latest_nodes
                        if has_any_text(latest_nodes, ["match failed", "解析失败", "Playback failed", "无效播放链接"], exact=False):
                            return sampled_t1, latest_nodes
                        time.sleep(1.0)
                    return sampled_t1, latest_nodes

                t1, pd_nodes = wait_playback_sample()
                # If this track failed URL resolution, skip to next queue item once
                if has_any_text(pd_nodes, ["match failed", "解析失败", "Playback failed", "无效播放链接"], exact=False):
                    nxt_btn = find_by_res_id(pd_nodes, "play_detail_next")
                    if nxt_btn:
                        tnxt = find_clickable_ancestor(pd_nodes, nxt_btn)
                        self.adb.tap(tnxt.cx, tnxt.cy)
                        live_notes.append("Skipped unresolvable first track via play_detail_next")
                        time.sleep(2.0)
                        t1, pd_nodes = wait_playback_sample()

                time.sleep(4.0)
                _, pd_nodes_2 = self.dump_nodes(profile, "_V4-10_t2")
                pos2 = find_by_res_id(pd_nodes_2, "play_detail_position")
                t2 = parse_mmss(pos2.text) if pos2 else None
                if t1 is not None and t2 is not None and t2 == t1:
                    tog = find_by_res_id(pd_nodes_2, "play_detail_toggle")
                    if tog:
                        ttog = find_clickable_ancestor(pd_nodes_2, tog)
                        self.adb.tap(ttog.cx, ttog.cy)
                        time.sleep(4.0)
                        _, pd_nodes_2 = self.dump_nodes(profile, "_V4-10_t3")
                        pos2 = find_by_res_id(pd_nodes_2, "play_detail_position")
                        t2 = parse_mmss(pos2.text) if pos2 else None

                badge = find_by_res_id(pd_nodes_2, "play_detail_format_badge")
                dur2 = find_by_res_id(pd_nodes_2, "play_detail_duration")
                pbar_node = find_by_res_id(pd_nodes_2, "play_detail_progress_bar")
                badge_clean = badge is not None and "khz" not in badge.text.lower()
                landscape_right_ok = True
                if profile.is_landscape and pbar_node is not None:
                    landscape_right_ok = pbar_node.bounds[0] >= int(profile.width * 0.38)
                live_ok = (t1 is not None and t2 is not None and t2 > t1) and badge_clean and landscape_right_ok
                live_notes.extend([
                    f"progress: {t1}s -> {t2}s (dur={dur2.text if dur2 else '?'})",
                    f"badge={badge.text!r} (clean={badge_clean})" if badge else "badge=none",
                    f"pbar_left={pbar_node.bounds[0]}/{profile.width} (landscape_right={landscape_right_ok})" if pbar_node else "pbar=none",
                ])

        self.capture_and_audit(
            profile,
            "V4-10_play_detail_live_playback",
            "播放详情页 - 实时在线播放验证",
            pd_entered and live_ok,
            t0,
            notes=live_notes,
        )

        # V4-10D: Quality Badge opens dedicated QualitySwitchSheet + Heart long-press opens AddToPlaylistSheet
        if pd_entered and profile.id in {"compact_360dp", "flagship_411dp", "xiaomi14u_2k"}:
            t0_q = time.time()
            q_ok = False
            q_notes: List[str] = []
            _, q_pre_nodes = self.dump_nodes(profile, "_V4-10D_pre")
            q_badge = find_by_res_id(q_pre_nodes, "play_detail_format_badge")
            pill_label = q_badge.text.strip() if q_badge is not None else ""
            if q_badge is not None:
                qb = find_clickable_ancestor(q_pre_nodes, q_badge)
                self.adb.tap(qb.cx, qb.cy)
                q_sheet, q_nodes, _ = self.wait_until(
                    profile,
                    "V4-10D_sheet",
                    lambda ns: find_by_res_id(ns, "play_detail_quality_sheet"),
                    timeout_s=5.0,
                )
                if q_sheet is not None:
                    has_all_opts = all(
                        find_by_res_id(q_nodes, f"quality_sheet_opt_{qid}") is not None
                        for qid in ("flac24bit", "flac", "320k", "128k")
                    )
                    not_settings = find_by_res_id(q_nodes, "play_detail_settings_sheet") is None
                    sheet_badge_node = find_by_res_id(q_nodes, "quality_sheet_actual_badge")
                    sheet_badge_texts = collect_descendant_texts(q_nodes, sheet_badge_node.idx) if sheet_badge_node is not None else []
                    badge_consistent = (not pill_label) or (pill_label in sheet_badge_texts)
                    q_ok = has_all_opts and not_settings and badge_consistent
                    q_notes.append(
                        f"all_4_opts={has_all_opts}, not_settings={not_settings}, badge_sync={pill_label!r}->{sheet_badge_texts}"
                    )
            self.capture_and_audit(
                profile,
                "V4-10D_quality_sheet",
                "播放详情页 - 品质徽章音质切换弹窗",
                q_ok,
                t0_q,
                notes=q_notes,
            )
            self.adb.key(4)
            time.sleep(0.5)

            # Verify long-pressing heart button opens AddToPlaylistSheet
            if profile.id == "flagship_411dp":
                _, fav_pre = self.dump_nodes(profile, "_V4-10D_fav_pre")
                fav_btn = find_by_res_id(fav_pre, "play_detail_fav")
                if fav_btn is not None:
                    fb = find_clickable_ancestor(fav_pre, fav_btn)
                    self.adb.swipe(fb.cx, fb.cy, fb.cx, fb.cy, 700)
                    add_sh, _, _ = self.wait_until(
                        profile,
                        "V4-10D_fav_long_sheet",
                        lambda ns: find_by_res_id(ns, "add_to_playlist_sheet"),
                        timeout_s=4.0,
                    )
                    if add_sh is not None:
                        self.adb.key(4)
                        time.sleep(0.5)

        # Helper to open PlayDetail settings sheet and tap a target tag inside it
        def open_play_setting_and_tap(step_prefix: str, target_tag: str, dismiss_after: bool = False) -> bool:
            _, pd_s0 = self.dump_nodes(profile, f"_{step_prefix}_pre")
            sbtn = find_by_res_id(pd_s0, "play_detail_settings_btn")
            if sbtn is None:
                return False
            sb = find_clickable_ancestor(pd_s0, sbtn)
            self.adb.tap(sb.cx, sb.cy)
            sh_hit, sh_nodes, _ = self.wait_until(
                profile,
                f"{step_prefix}_sheet",
                lambda ns: find_by_res_id(ns, "play_detail_settings_sheet"),
                timeout_s=5.0,
            )
            if sh_hit is None:
                return False
            tgt = find_by_res_id(sh_nodes, target_tag)
            if tgt is None:
                self.adb.key(4)
                time.sleep(0.4)
                return False
            tb = find_clickable_ancestor(sh_nodes, tgt)
            self.adb.tap(tb.cx, tb.cy)
            time.sleep(0.4)
            if dismiss_after:
                self.adb.key(4)
                time.sleep(0.5)
            return True

        # V4-10B / V4-10C: Fused progress bar visualizer modes (bars + LED dots)
        if pd_entered and profile.id in {"compact_360dp", "flagship_411dp", "xiaomi14u_2k"}:
            t0_vis = time.time()
            bars_selected = open_play_setting_and_tap("V4-10B", "play_detail_vis_bars", dismiss_after=True)
            time.sleep(1.0)
            bars_ok = bars_selected and find_by_res_id(self.dump_nodes(profile, "_V4-10B_bars")[1], "play_detail_progress_bar") is not None
            self.capture_and_audit(
                profile,
                "V4-10B_progress_bars",
                "播放详情页 - 进度条柱状频谱特效",
                bars_ok,
                t0_vis,
            )
            t0_dots = time.time()
            dots_selected = open_play_setting_and_tap("V4-10C", "play_detail_vis_ribbon", dismiss_after=True)
            time.sleep(1.0)
            dots_ok = dots_selected and find_by_res_id(self.dump_nodes(profile, "_V4-10C_dots")[1], "play_detail_progress_bar") is not None
            self.capture_and_audit(
                profile,
                "V4-10C_progress_dots",
                "播放详情页 - 进度条点阵频谱特效",
                dots_ok,
                t0_dots,
            )
            # Restore off mode
            open_play_setting_and_tap("V4-10C_off", "play_detail_vis_off", dismiss_after=True)

        # V4-11: PlayDetail Lyrics view (tap MiniLyric) & Back from Lyrics -> Cover (not Home)
        t0 = time.time()
        lyrics_ok = False
        lyr_back_notes: List[str] = []
        if pd_entered:
            if profile.is_landscape:
                lyr, _, _ = self.wait_until(
                    profile,
                    "V4-11_lyr_land",
                    lambda ns: find_by_res_id(ns, "play_detail_lyrics_list"),
                    timeout_s=4.0,
                )
                lyrics_ok = lyr is not None
            else:
                _, pd_n = self.dump_nodes(profile, "_V4-11_before")
                mini_lyr = find_by_res_id(pd_n, "play_detail_mini_lyric")
                if mini_lyr:
                    tl = find_clickable_ancestor(pd_n, mini_lyr)
                    self.adb.tap(tl.cx, tl.cy)
                    lyr, lyr_nodes, _ = self.wait_until(
                        profile,
                        "V4-11_lyr_port",
                        lambda ns: find_by_res_id(ns, "play_detail_lyrics_list"),
                        timeout_s=5.0,
                    )
                    has_poster_btn = find_by_res_id(lyr_nodes, "play_detail_poster_btn") is not None
                    lyrics_ok = lyr is not None and has_poster_btn
                    lyr_back_notes.append(f"poster_btn_on_lyrics={has_poster_btn}")
        self.capture_and_audit(
            profile,
            "V4-11_play_detail_lyrics",
            "播放详情页 - 歌词视图",
            lyrics_ok,
            t0,
            notes=lyr_back_notes,
        )
        if pd_entered and not profile.is_landscape and lyrics_ok:
            # Verify Back from lyrics returns to PlayDetail cover view rather than exiting to Home
            t0_lb = time.time()
            self.adb.key(4)
            cover_hit, _, _ = self.wait_until(
                profile,
                "V4-11_back_to_cover",
                lambda ns: find_by_res_id(ns, "play_detail_mini_lyric") if find_by_res_id(ns, "play_detail_lyrics_list") is None else None,
                timeout_s=5.0,
            )
            back_to_cover_ok = cover_hit is not None
            if profile.id in {"compact_360dp", "flagship_411dp", "xiaomi14u_2k"}:
                self.capture_and_audit(
                    profile,
                    "V4-11D_lyrics_back_to_cover",
                    "播放详情页 - 歌词返回封面页",
                    back_to_cover_ok,
                    t0_lb,
                )

        # V4-11B / V4-11C: EqualizerSheet & LyricPosterSheet via Play Settings Sheet (compact_360dp & flagship_411dp)
        if pd_entered and profile.id in {"compact_360dp", "flagship_411dp"}:
            t0_eq = time.time()
            eq_ok = False
            if open_play_setting_and_tap("V4-11B", "play_detail_eq_btn", dismiss_after=False):
                eq_sheet, eq_nodes, _ = self.wait_until(
                    profile,
                    "V4-11B_eq_sheet",
                    lambda ns: find_by_res_id(ns, "equalizer_sheet"),
                    timeout_s=5.0,
                )
                if eq_sheet:
                    rock_chip = find_by_res_id(eq_nodes, "eq_preset_rock")
                    if rock_chip:
                        rc = find_clickable_ancestor(eq_nodes, rock_chip)
                        self.adb.tap(rc.cx, rc.cy)
                        time.sleep(0.4)
                    # Verify custom EQ profile save + delete flow
                    _, eq_pre_save = self.dump_nodes(profile, "_V4-11B_eq_pre_save")
                    save_btn = find_by_res_id(eq_pre_save, "eq_save_profile_btn")
                    if save_btn:
                        sb = find_clickable_ancestor(eq_pre_save, save_btn)
                        self.adb.tap(sb.cx, sb.cy)
                        s_inp, s_nodes, _ = self.wait_until(
                            profile,
                            "V4-11B_save_dlg",
                            lambda ns: find_by_res_id(ns, "eq_save_name_input"),
                            timeout_s=4.0,
                        )
                        if s_inp is not None:
                            si = find_clickable_ancestor(s_nodes, s_inp)
                            self.adb.tap(si.cx, si.cy)
                            time.sleep(0.7)
                            self.adb.text("M5EQ")
                            time.sleep(0.7)
                            _, s_typed = self.dump_nodes(profile, "_V4-11B_eq_typed")
                            conf = find_by_res_id(s_typed, "eq_save_confirm_btn")
                            if conf:
                                cf = find_clickable_ancestor(s_typed, conf)
                                self.adb.tap(cf.cx, cf.cy)
                                time.sleep(0.9)
                    _, eq_after = self.dump_nodes(profile, "_V4-11B_eq_rock")
                    saved_chip = find_by_texts(eq_after, ["M5EQ"], exact=True)
                    eq_ok = (
                        find_by_res_id(eq_after, "eq_enable_switch") is not None
                        and find_by_res_id(eq_after, "eq_band_slider_0") is not None
                        and saved_chip is not None
                    )
                    # Delete test custom EQ profile to leave clean user state
                    for n in eq_after:
                        if n.res_id.startswith("eq_delete_"):
                            dn = find_clickable_ancestor(eq_after, n)
                            self.adb.tap(dn.cx, dn.cy)
                            time.sleep(0.3)
                            break
            self.capture_and_audit(
                profile,
                "V4-11B_equalizer_sheet",
                "播放页 - 5段参数DSP均衡器",
                eq_ok,
                t0_eq,
            )
            self.adb.key(4)
            time.sleep(0.5)

            t0_ps = time.time()
            ps_ok = False
            if open_play_setting_and_tap("V4-11C", "play_detail_settings_poster_btn", dismiss_after=False):
                ps_sheet, ps_nodes, _ = self.wait_until(
                    profile,
                    "V4-11C_ps_sheet",
                    lambda ns: find_by_res_id(ns, "lyric_poster_sheet"),
                    timeout_s=5.0,
                )
                if ps_sheet:
                    ps_ok = (
                        find_by_res_id(ps_nodes, "lyric_poster_preview") is not None
                        and find_by_res_id(ps_nodes, "lyric_poster_share_btn") is not None
                    )
            self.capture_and_audit(
                profile,
                "V4-11C_lyric_poster_sheet",
                "播放页 - 金句歌词海报生成",
                ps_ok,
                t0_ps,
            )
            self.adb.key(4)
            time.sleep(0.5)

        # V4-12: PlayDetail Queue BottomSheet
        t0 = time.time()
        queue_ok = False
        if pd_entered:
            _, pd_n = self.dump_nodes(profile, "_V4-12_before")
            qbtn = find_by_res_id(pd_n, "play_detail_queue_btn")
            if qbtn:
                tq = find_clickable_ancestor(pd_n, qbtn)
                self.adb.tap(tq.cx, tq.cy)
                qsheet, _, _ = self.wait_until(
                    profile,
                    "V4-12_qsheet",
                    lambda ns: find_by_res_id(ns, "play_detail_queue_sheet"),
                    timeout_s=5.0,
                )
                queue_ok = qsheet is not None
        self.capture_and_audit(
            profile,
            "V4-12_play_detail_queue",
            "弹窗 - 播放队列",
            queue_ok,
            t0,
        )

        # V4-12B: SleepTimerSheet via Play Settings Sheet (compact_360dp & flagship_411dp)
        if pd_entered and profile.id in {"compact_360dp", "flagship_411dp"}:
            t0_slp = time.time()
            sleep_ok = False
            self.adb.key(4)  # Dismiss QueueSheet back to PlayDetailOverlay
            self.wait_until(
                profile,
                "V4-12B_wait_close",
                lambda ns: find_by_res_id(ns, "play_detail_settings_btn") if find_by_res_id(ns, "play_detail_queue_sheet") is None else None,
                timeout_s=5.0,
            )
            if open_play_setting_and_tap("V4-12B", "play_detail_sleep_btn", dismiss_after=False):
                slp_sheet, slp_nodes, _ = self.wait_until(
                    profile,
                    "V4-12B_sheet",
                    lambda ns: find_by_res_id(ns, "sleep_timer_sheet"),
                    timeout_s=5.0,
                )
                p15 = find_by_res_id(slp_nodes, "sleep_preset_15") if slp_sheet else None
                if p15 is not None:
                    tp = find_clickable_ancestor(slp_nodes, p15)
                    self.adb.tap(tp.cx, tp.cy)
                    cancel_btn, slp_active_nodes, _ = self.wait_until(
                        profile,
                        "V4-12B_active",
                        lambda ns: find_by_res_id(ns, "sleep_timer_cancel"),
                        timeout_s=5.0,
                    )
                    sleep_ok = cancel_btn is not None
                    self.capture_and_audit(
                        profile,
                        "V4-12B_play_detail_sleep_timer",
                        "弹窗 - 定时关闭",
                        sleep_ok,
                        t0_slp,
                    )
                    if cancel_btn is not None:
                        tc = find_clickable_ancestor(slp_active_nodes, cancel_btn)
                        self.adb.tap(tc.cx, tc.cy)
                        time.sleep(0.4)
                else:
                    self.capture_and_audit(
                        profile,
                        "V4-12B_play_detail_sleep_timer",
                        "弹窗 - 定时关闭",
                        False,
                        t0_slp,
                    )
            else:
                self.capture_and_audit(
                    profile,
                    "V4-12B_play_detail_sleep_timer",
                    "弹窗 - 定时关闭",
                    False,
                    t0_slp,
                )
        self.ensure_on_home(profile)

        # V4-12C: Desktop Widget State Sync & Service Action Control (compact_360dp & flagship_411dp)
        if pd_entered and profile.id in {"compact_360dp", "flagship_411dp"}:
            t0_w = time.time()
            prefs_cmd = (
                f"su 0 cat /data/data/{PKG}/shared_prefs/xmusic_widget_state.xml 2>/dev/null || "
                f"run-as {PKG} cat shared_prefs/xmusic_widget_state.xml 2>/dev/null"
            )
            prefs_xml = self.adb.shell(prefs_cmd, check=False)
            has_title = '<string name="title">' in prefs_xml and '<string name="title"></string>' not in prefs_xml
            has_playing = '<boolean name="isPlaying" value="true"' in prefs_xml
            # Dispatch widget toggle favorite (twice to restore state) and play/pause toggle
            # XmusicPlaybackService has android:exported="false", so invoke via su 0 on Redroid
            self.adb.shell(
                f"su 0 am startservice -n {PKG}/com.startips.xmusic.playback.XmusicPlaybackService -a xmusic_toggle_favorite",
                check=False,
            )
            time.sleep(0.3)
            self.adb.shell(
                f"su 0 am startservice -n {PKG}/com.startips.xmusic.playback.XmusicPlaybackService -a xmusic_toggle_favorite",
                check=False,
            )
            time.sleep(0.3)
            self.adb.shell(
                f"su 0 am startservice -n {PKG}/com.startips.xmusic.playback.XmusicPlaybackService -a xmusic_widget_play_pause",
                check=False,
            )
            time.sleep(0.6)
            prefs_after = self.adb.shell(prefs_cmd, check=False)
            paused_synced = '<boolean name="isPlaying" value="false"' in prefs_after
            ms_dump = self.adb.shell("dumpsys media_session", check=False)
            pkg_pos = ms_dump.find("com.startips.xmusic/XmusicPlayer")
            ms_slice = ms_dump[pkg_pos : pkg_pos + 1800] if pkg_pos >= 0 else ms_dump
            ca_pos = ms_slice.find("custom actions=[")
            ca_line = ms_slice[ca_pos : ms_slice.find("\n", ca_pos)] if ca_pos >= 0 else ms_slice
            mode_labels = ["列表循环", "随机播放", "单曲循环", "顺序播放", "Loop All", "Shuffle", "Repeat One", "Sequential"]
            fav_labels = ["已收藏", "收藏", "Favorited", "Favorite"]
            mode_indices = [ca_line.find(lbl) for lbl in mode_labels if ca_line.find(lbl) >= 0]
            fav_indices = [ca_line.find(lbl) for lbl in fav_labels if ca_line.find(lbl) >= 0]
            mode_idx = min(mode_indices) if mode_indices else -1
            fav_idx = min(fav_indices) if fav_indices else -1
            no_play_mode_fav_only = (mode_idx == -1 and fav_idx >= 0)

            notif_dump = self.adb.shell("dumpsys notification --noredact", check=False)
            nr_pos = notif_dump.find("pkg=com.startips.xmusic")
            nr_end = notif_dump.find("NotificationRecord(", nr_pos + 1) if nr_pos >= 0 else -1
            notif_slice = notif_dump[nr_pos : (nr_end if 0 < nr_end - nr_pos <= 8000 else nr_pos + 8000)] if nr_pos >= 0 else ""
            notif_art_bitmap = ("android.largeIcon=Icon (Icon(typ=BITMAP" in notif_slice)
            notif_actions_4 = ("actions=4" in notif_slice)
            self.capture_and_audit(
                profile,
                "V4-12C_widget_sync_and_actions",
                "桌面微件与超级岛状态同步验证",
                has_title and has_playing and paused_synced and no_play_mode_fav_only and notif_art_bitmap and notif_actions_4,
                t0_w,
                notes=[
                    f"widget_title={has_title}",
                    f"playing_synced={has_playing}",
                    f"widget_pause_synced={paused_synced}",
                    f"no_play_mode_fav_only={no_play_mode_fav_only}",
                    f"notif_art_bitmap={notif_art_bitmap}",
                    f"notif_actions_4={notif_actions_4}",
                ],
            )
        else:
            # Pause playback before settings & dark theme checks
            self.adb.key(127)  # KEYCODE_MEDIA_PAUSE
            time.sleep(0.6)

        # V4-12D: Private Radio Sheet + Live Multi-Source Recall + PlayDetail Dislike & Mystery Queue Linkage
        if profile.id in {"compact_360dp", "flagship_411dp", "landscape_851dp"}:
            t0_rad = time.time()
            rad_sheet_ok = False
            rad_detail_ok = False
            rad_notes: List[str] = []
            self.ensure_on_home(profile)
            self.tap_nav(profile, "nav_love")
            rad_card, pre_rad, _ = self.wait_until(
                profile,
                "V4-12D_card",
                lambda ns: find_by_res_id(ns, "library_private_radio_card"),
                timeout_s=5.0,
            )
            if rad_card is not None:
                rb = find_clickable_ancestor(pre_rad, rad_card)
                self.adb.tap(rb.cx, rb.cy)
                rsheet, rnodes, _ = self.wait_until(
                    profile,
                    "V4-12D_sheet",
                    lambda ns: find_by_res_id(ns, "private_radio_sheet"),
                    timeout_s=5.0,
                )
                if rsheet is not None:
                    vibes_present = all(
                        find_by_res_id(rnodes, f"radio_vibe_{v}") is not None
                        for v in ("default", "discover", "familiar", "late_night")
                    )
                    desc_present = find_by_res_id(rnodes, "radio_vibe_desc_card") is not None
                    play_btn = find_by_res_id(rnodes, "private_radio_play_btn")
                    rad_notes.append(f"vibes_present={vibes_present}")
                    rad_notes.append(f"desc_present={desc_present}")
                    if play_btn is not None:
                        pb = find_clickable_ancestor(rnodes, play_btn)
                        self.adb.tap(pb.cx, pb.cy)
                        # Wait for domestic 5-source recall to populate queue & finish loading
                        _, after_nodes, _ = self.wait_until(
                            profile,
                            "V4-12D_loaded",
                            lambda ns: find_by_res_id(ns, "private_radio_play_btn")
                            if (
                                find_by_res_id(ns, "private_radio_play_btn") is not None
                                and find_by_res_id(ns, "private_radio_play_btn").enabled
                                and has_any_text(ns, ["暂停", "继续", "Pause", "Resume"], exact=False)
                            )
                            else None,
                            timeout_s=18.0,
                            interval_s=1.0,
                        )
                        radio_started = has_any_text(after_nodes, ["暂停", "继续", "Pause", "Resume"], exact=False)
                        rad_notes.append(f"radio_started={radio_started}")
                        rad_sheet_ok = vibes_present and desc_present and radio_started
            self.capture_and_audit(
                profile,
                "V4-12D_private_radio_sheet",
                "私人漫游 - 独立频道面板与5源召回",
                rad_sheet_ok,
                t0_rad,
                notes=rad_notes,
            )

            # Close sheet and open PlayDetailOverlay to verify Dislike button, vibe badge, and mystery empty queue
            if rad_sheet_ok:
                t0_rad2 = time.time()
                self.adb.key(4)
                time.sleep(0.6)
                self.ensure_on_home(profile)
                _, h_after_rad = self.dump_nodes(profile, "_V4-12D2_home")
                pbar_rad = find_by_res_id(h_after_rad, "player_bar")
                rad2_notes: List[str] = []
                if pbar_rad is not None:
                    pr = find_clickable_ancestor(h_after_rad, pbar_rad)
                    self.adb.tap(pr.cx, pr.cy)
                    pd_r, pd_r_nodes, _ = self.wait_until(
                        profile,
                        "V4-12D2_detail",
                        lambda ns: find_by_res_id(ns, "play_detail_radio_dislike"),
                        timeout_s=6.0,
                    )
                    badge_node = find_by_res_id(pd_r_nodes, "play_detail_radio_badge")
                    q_btn = find_by_res_id(pd_r_nodes, "play_detail_queue_btn")
                    mystery_queue_ok = False
                    if q_btn is not None:
                        qb = find_clickable_ancestor(pd_r_nodes, q_btn)
                        self.adb.tap(qb.cx, qb.cy)
                        mq, mq_nodes, _ = self.wait_until(
                            profile,
                            "V4-12D2_mystery_queue",
                            lambda ns: find_by_res_id(ns, "radio_queue_mystery_empty"),
                            timeout_s=4.0,
                        )
                        mystery_queue_ok = mq is not None and find_by_res_id(mq_nodes, "track_item_0") is None
                        self.adb.key(4)
                        time.sleep(0.4)
                    rad_detail_ok = pd_r is not None and badge_node is not None and mystery_queue_ok
                    rad2_notes.append(f"dislike_btn={pd_r is not None}")
                    rad2_notes.append(f"vibe_badge={badge_node is not None}")
                    rad2_notes.append(f"mystery_queue={mystery_queue_ok}")
                    self.capture_and_audit(
                        profile,
                        "V4-12D2_private_radio_play_detail",
                        "私人漫游 - 播放页不喜欢与氛围胶囊联动",
                        rad_detail_ok,
                        t0_rad2,
                        notes=rad2_notes,
                    )
                    if pd_r is not None:
                        _, pd_now = self.dump_nodes(profile, "_V4-12D2_dislike_now")
                        dl_now = find_by_res_id(pd_now, "play_detail_radio_dislike")
                        if dl_now is not None:
                            dl_click = find_clickable_ancestor(pd_now, dl_now)
                            self.adb.tap(dl_click.cx, dl_click.cy)
                            time.sleep(1.0)
                else:
                    self.capture_and_audit(
                        profile,
                        "V4-12D2_private_radio_play_detail",
                        "私人漫游 - 播放页不喜欢与氛围胶囊联动",
                        False,
                        t0_rad2,
                        notes=["player_bar not found"],
                    )
                self.adb.key(127)  # Pause radio before V4-13 Settings
                time.sleep(0.5)
                self.ensure_on_home(profile)

        # V4-13: Settings (FLAC quality + Dark Theme + Restore System Theme)
        t0 = time.time()
        set_ok, _ = self.open_settings(profile, "V4-13")
        dark_set_ok = False
        if set_ok:
            q_node, q_nodes = self.scroll_settings_until(profile, "quality_flac", direction="down", max_swipes=3)
            if q_node:
                self.adb.tap(find_clickable_ancestor(q_nodes, q_node).cx, find_clickable_ancestor(q_nodes, q_node).cy)
                self.pre_restart_quality_flac = True
                time.sleep(0.4)
            d_node, d_nodes = self.scroll_settings_until(profile, "theme_dark", direction="down", max_swipes=8)
            if d_node:
                self.adb.tap(find_clickable_ancestor(d_nodes, d_node).cx, find_clickable_ancestor(d_nodes, d_node).cy)
                time.sleep(0.5)
                ocean_node, ocean_nodes = self.scroll_settings_until(profile, "seed_ocean", direction="down", max_swipes=3)
                if ocean_node:
                    self.adb.tap(find_clickable_ancestor(ocean_nodes, ocean_node).cx, find_clickable_ancestor(ocean_nodes, ocean_node).cy)
                    time.sleep(0.5)
                dyn_sw, _ = self.scroll_settings_until(profile, "settings_dynamic_cover_color_switch", direction="down", max_swipes=3)
                alb_sw, _ = self.scroll_settings_until(profile, "settings_show_album_name_switch", direction="down", max_swipes=4)
                dark_set_ok = ocean_node is not None and dyn_sw is not None and alb_sw is not None
        self.capture_and_audit(
            profile,
            "V4-13A_settings_dark",
            "设置 - 深色主题与 FLAC 音质",
            dark_set_ok,
            t0,
        )

        t0_home_dark = time.time()
        self.close_settings(profile)
        _, dh_nodes = self.dump_nodes(profile, "_V4-13B_home_dark")
        self.capture_and_audit(
            profile,
            "V4-13B_home_dark",
            "首页 - 深色主题",
            find_by_res_id(dh_nodes, "nav_search") is not None and dark_set_ok,
            t0_home_dark,
        )

        # Restore theme_system for next profile & check M3 Cache + Widgets + M4 sections in reorganized Settings
        if dark_set_ok:
            if self.open_settings(profile, "V4-13_restore")[0]:
                # Section 1 (Playback & Source) is at top: verify crossfade & save_play_time right away
                cf_btn, cf_nodes = self.scroll_settings_until(profile, "settings_crossfade_switch", direction="down", max_swipes=3)
                no_soft_pause = find_by_res_id(cf_nodes, "settings_soft_pause_switch") is None
                has_save_play_time = find_by_res_id(cf_nodes, "settings_save_play_time_switch") is not None
                if cf_btn and profile.id in {"compact_360dp", "flagship_411dp"}:
                    cb = find_clickable_ancestor(cf_nodes, cf_btn)
                    self.adb.tap(cb.cx, cb.cy)
                    time.sleep(0.25)
                    self.adb.tap(cb.cx, cb.cy)
                    time.sleep(0.25)

                sys_node, sys_nodes = self.scroll_settings_until(profile, "theme_system", direction="down", max_swipes=6)
                if sys_node:
                    t_sys = find_clickable_ancestor(sys_nodes, sys_node)
                    self.adb.tap(t_sys.cx, t_sys.cy)
                    time.sleep(0.4)
                if profile.id in {"compact_360dp", "flagship_411dp"}:
                    t0_cw = time.time()
                    clr_btn, _ = self.scroll_settings_until(profile, "settings_clear_cache_btn", direction="down", max_swipes=6)
                    lim_row, lim_nodes = self.scroll_settings_until(profile, "settings_cache_limit_row", direction="down", max_swipes=3)
                    cache_dlg_ok = False
                    cache_gb_text = ""
                    if lim_row is not None:
                        lr = find_clickable_ancestor(lim_nodes, lim_row)
                        self.adb.tap(lr.cx, lr.cy)
                        gb_inp, dlg_nodes, _ = self.wait_until(
                            profile,
                            "V4-13C_cache_dlg",
                            lambda ns: find_by_res_id(ns, "settings_cache_gb_input"),
                            timeout_s=4.0,
                        )
                        if gb_inp is not None:
                            cache_gb_text = gb_inp.text or ""
                            gb_save = find_by_res_id(dlg_nodes, "settings_cache_gb_save_btn")
                            cache_dlg_ok = ("1" in cache_gb_text) and (gb_save is not None)
                        self.adb.key(4)
                        time.sleep(0.4)
                    cap_btn, cw_nodes = self.scroll_settings_until(profile, "btn_pin_widget_capsule", direction="down", max_swipes=5)
                    perm_grp, _ = self.scroll_settings_until(profile, "settings_perm_group_row", direction="down", max_swipes=3)
                    cw_ok = (
                        clr_btn is not None
                        and lim_row is not None
                        and cache_dlg_ok
                        and cap_btn is not None
                        and find_by_res_id(cw_nodes, "btn_pin_widget_card") is not None
                        and perm_grp is not None
                    )
                    self.capture_and_audit(
                        profile,
                        "V4-13C_settings_cache_and_widgets",
                        "设置 - 缓存管理(自定义正整数)与桌面微件",
                        cw_ok,
                        t0_cw,
                        notes=[f"cache_gb={cache_gb_text!r}", f"perm_grp={perm_grp is not None}"],
                    )

                    # V4-13D / V4-13E: Backup & Sync Sheet (Section 4), and Update Check Sheet (Section 5) with Settings Back Stack
                    t0_bs = time.time()
                    bs_ok = False
                    bk_btn, bk_nodes = self.scroll_settings_until(profile, "settings_open_backup_sync_btn", direction="up", max_swipes=6)
                    if bk_btn is None:
                        bk_btn, bk_nodes = self.scroll_settings_until(profile, "settings_open_backup_sync_btn", direction="down", max_swipes=6)
                    if bk_btn:
                        bb = find_clickable_ancestor(bk_nodes, bk_btn)
                        self.adb.tap(bb.cx, bb.cy)
                        bs_sheet, bs_nodes, _ = self.wait_until(
                            profile,
                            "V4-13D_bs_sheet",
                            lambda ns: find_by_res_id(ns, "backup_sync_sheet"),
                            timeout_s=5.0,
                        )
                        if bs_sheet:
                            exp_btn = find_by_res_id(bs_nodes, "backup_local_export_btn")
                            if exp_btn:
                                eb = find_clickable_ancestor(bs_nodes, exp_btn)
                                self.adb.tap(eb.cx, eb.cy)
                                # Handle Android SAF CreateDocument picker (DocumentsUI Save button)
                                time.sleep(1.5)
                                _, saf_nodes = self.dump_nodes(profile, "_V4-13D_saf")
                                if find_by_res_id(saf_nodes, "backup_sync_feedback") is None and find_by_res_id(saf_nodes, "backup_sync_sheet") is None:
                                    save_btn = next(
                                        (
                                            n for n in saf_nodes
                                            if n.enabled and (
                                                n.res_id.endswith(":id/button1")
                                                or (n.text or "").strip().lower() in {"save", "保存"}
                                            )
                                        ),
                                        None,
                                    )
                                    if save_btn is not None:
                                        sb = find_clickable_ancestor(saf_nodes, save_btn)
                                        self.adb.tap(sb.cx, sb.cy)
                                fb_node, fb_nodes, _ = self.wait_until(
                                    profile,
                                    "V4-13D_bs_fb",
                                    lambda ns: find_by_res_id(ns, "backup_sync_feedback"),
                                    timeout_s=6.0,
                                )
                                has_dav = fb_node is not None and find_by_res_id(fb_nodes, "webdav_url_input") is not None
                                has_sync = find_by_res_id(fb_nodes, "sync_host_input") is not None
                                if has_dav and not has_sync:
                                    self.adb.swipe(
                                        profile.width // 2,
                                        int(profile.height * 0.72),
                                        profile.width // 2,
                                        int(profile.height * 0.36),
                                        600,
                                    )
                                    time.sleep(0.4)
                                    _, sync_nodes = self.dump_nodes(profile, "V4-13D_bs_sync")
                                    has_sync = find_by_res_id(sync_nodes, "sync_host_input") is not None
                                bs_ok = no_soft_pause and has_save_play_time and has_dav and has_sync
                    self.capture_and_audit(
                        profile,
                        "V4-13D_settings_backup_sync",
                        "设置 - 本地与WebDAV备份及LX同步",
                        bs_ok,
                        t0_bs,
                        notes=[f"no_soft_pause={no_soft_pause}", f"save_play_time={has_save_play_time}"],
                    )
                    self.adb.key(4)
                    time.sleep(0.5)

                    t0_up = time.time()
                    up_ok = False
                    back_to_settings_from_bs, _, _ = self.wait_until(
                        profile,
                        "V4-13E_back_settings_bs",
                        lambda ns: find_by_res_id(ns, "settings_sheet"),
                        timeout_s=4.0,
                    )
                    back_to_settings_from_up = None
                    if back_to_settings_from_bs is not None:
                        up_btn, up_nodes = self.scroll_settings_until(profile, "settings_open_update_btn", direction="down", max_swipes=10)
                        if up_btn:
                            ub = find_clickable_ancestor(up_nodes, up_btn)
                            self.adb.tap(ub.cx, ub.cy)
                            up_sheet, up_sheet_nodes, _ = self.wait_until(
                                profile,
                                "V4-13E_up_sheet",
                                lambda ns: find_by_res_id(ns, "update_sheet"),
                                timeout_s=5.0,
                            )
                            if up_sheet:
                                has_channels = (
                                    find_by_res_id(up_sheet_nodes, "update_channel_stable") is not None
                                    and find_by_res_id(up_sheet_nodes, "update_channel_dev") is not None
                                )
                                self.adb.key(4)
                                time.sleep(0.5)
                                back_to_settings_from_up, _, _ = self.wait_until(
                                    profile,
                                    "V4-13E_back_settings_up",
                                    lambda ns: find_by_res_id(ns, "settings_sheet"),
                                    timeout_s=4.0,
                                )
                                up_ok = has_channels and back_to_settings_from_up is not None
                    self.capture_and_audit(
                        profile,
                        "V4-13E_settings_update_check",
                        "设置 - 权限检查与版本更新检测(返回栈)",
                        up_ok,
                        t0_up,
                        notes=[
                            f"back_from_bs={back_to_settings_from_bs is not None}",
                            f"back_from_up={back_to_settings_from_up is not None}",
                        ],
                    )
                    self.close_settings(profile)
                else:
                    self.close_settings(profile)
            elif self.open_settings(profile, "V4-13_close_chk")[0]:
                self.close_settings(profile)
            # Clear leftover settings modal if open
            _, tail_nodes = self.dump_nodes(profile, "_V4-13_tail")
            if find_by_res_id(tail_nodes, "settings_sheet") is not None:
                self.close_settings(profile, tail_nodes)

        # V4-14: Cold restart playback progress restoration on xiaomi14u_2k
        if profile.id == "xiaomi14u_2k":
            t0_rp = time.time()
            self.adb.force_stop()
            time.sleep(0.8)
            self.adb.launch_app()
            def _find_restored_bar(ns: List[Node]) -> Optional[Node]:
                pb = find_by_res_id(ns, "player_bar")
                if pb is None:
                    return None
                return pb if any("Mojito" in t for t in collect_descendant_texts(ns, pb.idx)) else None

            pb_hit, pb_nodes, _ = self.wait_until(
                profile,
                "V4-14_restore_bar",
                _find_restored_bar,
                timeout_s=10.0,
            )
            restored_sec: Optional[int] = None
            resumed_sec: Optional[int] = None
            rp_ok = False
            if pb_hit is not None:
                pbc = find_clickable_ancestor(pb_nodes, pb_hit)
                self.adb.tap(pbc.cx, pbc.cy)
                pd_r, pd_r_nodes, _ = self.wait_until(
                    profile,
                    "V4-14_restore_pd",
                    lambda ns: find_by_res_id(ns, "play_detail_position"),
                    timeout_s=6.0,
                )
                if pd_r is not None:
                    restored_sec = parse_mmss(pd_r.text)
                    rp_ok = restored_sec is not None and restored_sec > 0
            self.capture_and_audit(
                profile,
                "V4-14_restored_progress",
                "冷重启 - 退出保存进度恢复验证",
                rp_ok,
                t0_rp,
                notes=[f"restored_sec={restored_sec}"],
            )
            if rp_ok:
                _, tog_nodes = self.dump_nodes(profile, "_V4-14_tog")
                tog = find_by_res_id(tog_nodes, "play_detail_toggle")
                if tog is not None:
                    tt = find_clickable_ancestor(tog_nodes, tog)
                    self.adb.tap(tt.cx, tt.cy)
                    time.sleep(4.0)
                    _, res_nodes = self.dump_nodes(profile, "_V4-14_resumed")
                    pos_res = find_by_res_id(res_nodes, "play_detail_position")
                    resumed_sec = parse_mmss(pos_res.text) if pos_res else None
                self.adb.key(4)
                time.sleep(0.5)

        # V4-14: Cold restart persistence on flagship_411dp
        if profile.id == "flagship_411dp":
            t0 = time.time()
            self.adb.force_stop()
            time.sleep(0.8)
            self.adb.launch_app()
            hit_cr, cr_nodes, _ = self.wait_until(
                profile,
                "V4-14_boot",
                lambda ns: find_by_res_id(ns, "nav_search"),
                timeout_s=12.0,
            )
            zh_persisted = hit_cr is not None and has_any_text(cr_nodes, ["搜索"], exact=True)
            # Open Settings and verify saved custom source auto-initialized
            api_ready = False
            pill_txt = ""
            if self.open_settings(profile, "V4-14_api")[0]:
                deadline = time.time() + 10.0
                while time.time() < deadline:
                    _, sn_cr = self.dump_nodes(profile, "_V4-14_api_wait")
                    st_cr = find_by_res_id(sn_cr, "settings_api_status")
                    pill_txt = st_cr.text if st_cr else ""
                    if "初始化成功" in pill_txt or "Successfully initialized" in pill_txt:
                        api_ready = True
                        break
                    time.sleep(0.8)
                self.close_settings(profile)

            # Check retained favorites (enter L2 detail from L1 Hub)
            self.tap_nav(profile, "nav_love")
            love_cr_tile, love_cr_hub, _ = self.wait_until(
                profile,
                "V4-14_love_hub",
                lambda ns: find_by_res_id(ns, "library_tab_love"),
                timeout_s=5.0,
            )
            fav_persisted = False
            if love_cr_tile is not None:
                ltc = find_clickable_ancestor(love_cr_hub, love_cr_tile)
                self.adb.tap(ltc.cx, ltc.cy)
                tr_cr, _, _ = self.wait_until(
                    profile,
                    "V4-14_love_tracks",
                    lambda ns: find_by_res_id(ns, "track_item_0"),
                    timeout_s=5.0,
                )
                fav_persisted = tr_cr is not None

            cr_ok = zh_persisted and api_ready and fav_persisted
            self.capture_and_audit(
                profile,
                "V4-14_cold_restart_persistence",
                "冷重启状态、语言与源持久化",
                cr_ok,
                t0,
                notes=[
                    f"zh_persisted={zh_persisted}",
                    f"api_pill={pill_txt!r} (ready={api_ready})",
                    f"fav_persisted={fav_persisted}",
                    f"quality_flac_selected={self.pre_restart_quality_flac}",
                ],
            )
            self.ensure_on_home(profile)

        # Collect gfxinfo stats for this profile
        self.gfx_stats[profile.id] = self.adb.collect_gfxinfo()
        print(f"[{profile.id}] gfxinfo: {self.gfx_stats[profile.id]}")

    def write_reports(self) -> None:
        summary = {
            "generated_at": dt.datetime.now().isoformat(timespec="seconds"),
            "package": PKG,
            "architecture": "compose-v4 (Pure Kotlin + Jetpack Compose M3E)",
            "source_url": self.source_url,
            "android_release": self.adb.shell("getprop ro.build.version.release", check=False),
            "android_sdk": self.adb.shell("getprop ro.build.version.sdk", check=False),
            "abi": self.adb.shell("getprop ro.product.cpu.abi", check=False),
            "totals": {
                "total": len(self.results),
                "PASS": sum(1 for r in self.results if r.status == "PASS"),
                "WARN": sum(1 for r in self.results if r.status == "WARN"),
                "FAIL": sum(1 for r in self.results if r.status == "FAIL"),
                "SKIP": sum(1 for r in self.results if r.status == "SKIP"),
            },
            "profiles": [
                {
                    "id": p.id,
                    "name": p.name,
                    "width": p.width,
                    "height": p.height,
                    "density": p.density,
                    "dp_label": p.dp_label,
                    "description": p.description,
                    "gfxinfo": self.gfx_stats.get(p.id, {}),
                }
                for p in self.profiles
            ],
            "results": [
                {
                    "profile_id": r.profile_id,
                    "case_id": r.case_id,
                    "title": r.title,
                    "status": r.status,
                    "reached": r.reached,
                    "duration_s": r.duration_s,
                    "screenshot": r.screenshot,
                    "xml_path": r.xml_path,
                    "notes": r.notes,
                    "warnings": r.warnings,
                    "errors": r.errors,
                }
                for r in self.results
            ],
        }
        (self.out_dir / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")

        md_lines = [
            f"# Xmusic Compose v4 UI 自动化测试报告 ({summary['generated_at']})",
            "",
            f"- **架构版本**：{summary['architecture']}",
            f"- **系统版本**：Android {summary['android_release']} (SDK {summary['android_sdk']}, `{summary['abi']}`)",
            f"- **导入音源**：`{summary['source_url']}`",
            f"- **总计检查**：{summary['totals']['total']} 项 | PASS: {summary['totals']['PASS']} | WARN: {summary['totals']['WARN']} | FAIL: {summary['totals']['FAIL']} | SKIP: {summary['totals']['SKIP']}",
            "",
            "## 按机型汇总 & 帧性能 (`dumpsys gfxinfo`)",
            "",
            "| Profile | 分辨率 / DPI | 逻辑 DP | PASS | WARN | FAIL | Total Frames | Janky | P90 / P99 |",
            "|---|---|---|---:|---:|---:|---:|---|---|",
        ]
        for p in self.profiles:
            pr = [r for r in self.results if r.profile_id == p.id]
            gfx = self.gfx_stats.get(p.id, {})
            total_f = gfx.get("total_frames", "-")
            janky = gfx.get("janky_frames", "-")
            p90_99 = f"{gfx.get('p90_ms', '-')} / {gfx.get('p99_ms', '-')}"
            md_lines.append(
                f"| `{p.id}` | `{p.width}x{p.height}` @ `{p.density}` | `{p.dp_label}` | "
                f"{sum(1 for r in pr if r.status=='PASS')} | {sum(1 for r in pr if r.status=='WARN')} | "
                f"{sum(1 for r in pr if r.status=='FAIL')} | {total_f} | {janky} | {p90_99} |"
            )

        md_lines.extend(["", "## 详细结果", "", "| 机型 | 用例 | 页面 | 状态 | 耗时(s) | 备注/告警/错误 |", "|---|---|---|---|---:|---|"])
        for r in self.results:
            msg = "; ".join(r.errors or r.warnings or r.notes[:1])
            md_lines.append(f"| `{r.profile_id}` | `{r.case_id}` | {r.title} | **{r.status}** | {r.duration_s} | {msg} |")
        (self.out_dir / "report.md").write_text("\n".join(md_lines) + "\n", encoding="utf-8")

        cases_order: List[Tuple[str, str]] = []
        seen_c = set()
        for r in self.results:
            if r.case_id not in seen_c:
                seen_c.add(r.case_id)
                cases_order.append((r.case_id, r.title))

        result_map: Dict[Tuple[str, str], StepResult] = {(r.profile_id, r.case_id): r for r in self.results}
        html_parts = [
            "<!doctype html><html lang='zh-CN'><head><meta charset='utf-8'>",
            "<title>Xmusic Compose v4 Multi-DP UI Report</title>",
            "<style>",
            "body{font-family:system-ui,-apple-system,sans-serif;background:#111318;color:#e4e6eb;margin:0;padding:24px;}",
            "h1,h2{margin:0 0 12px;} .meta{color:#9ca3af;margin-bottom:20px;}",
            ".stats{display:flex;gap:12px;margin-bottom:24px;flex-wrap:wrap;}",
            ".stat{background:#1b1f27;padding:10px 16px;border-radius:10px;border:1px solid #2d3340;}",
            ".case-block{margin-bottom:28px;background:#161920;border:1px solid #272c38;border-radius:12px;padding:16px;}",
            ".grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:14px;margin-top:12px;}",
            ".card{background:#1d212b;border:1px solid #2d3340;border-radius:10px;padding:10px;}",
            ".card img{width:100%;height:auto;border-radius:6px;background:#000;display:block;}",
            ".badge{display:inline-block;padding:2px 8px;border-radius:999px;font-size:12px;font-weight:700;}",
            ".PASS{background:#14532d;color:#86efac;} .WARN{background:#713f12;color:#fde047;} .FAIL{background:#7f1d1d;color:#fca5a5;} .SKIP{background:#374151;color:#d1d5db;}",
            ".msg{font-size:12px;color:#9ca3af;margin-top:6px;word-break:break-word;}",
            "</style></head><body>",
            "<h1>Xmusic Compose v4 多机型 (DP) 全页面 UI 巡检报告</h1>",
            f"<div class='meta'>Android {html.escape(summary['android_release'])} (API {html.escape(summary['android_sdk'])}, {html.escape(summary['abi'])}) · 音源 {html.escape(summary['source_url'])} · 生成时间 {html.escape(summary['generated_at'])}</div>",
            "<div class='stats'>",
            f"<div class='stat'>总用例: <b>{summary['totals']['total']}</b></div>",
            f"<div class='stat'>PASS: <b>{summary['totals']['PASS']}</b></div>",
            f"<div class='stat'>WARN: <b>{summary['totals']['WARN']}</b></div>",
            f"<div class='stat'>FAIL: <b>{summary['totals']['FAIL']}</b></div>",
            f"<div class='stat'>SKIP: <b>{summary['totals']['SKIP']}</b></div>",
            "</div>",
        ]
        for cid, ctitle in cases_order:
            html_parts.append(f"<div class='case-block'><h2>{html.escape(cid)} · {html.escape(ctitle)}</h2><div class='grid'>")
            for p in self.profiles:
                r = result_map.get((p.id, cid))
                if not r:
                    continue
                html_parts.append("<div class='card'>")
                html_parts.append(f"<div><b>{html.escape(p.id)}</b> ({html.escape(p.dp_label)}) <span class='badge {r.status}'>{r.status}</span></div>")
                if r.screenshot:
                    html_parts.append(f"<div style='margin-top:8px;'><a href='{html.escape(r.screenshot)}' target='_blank'><img loading='lazy' src='{html.escape(r.screenshot)}'/></a></div>")
                msgs = r.errors + r.warnings + r.notes
                if msgs:
                    html_parts.append(f"<div class='msg'>{html.escape(' | '.join(msgs[:3]))}</div>")
                html_parts.append("</div>")
            html_parts.append("</div></div>")
        html_parts.append("</body></html>")
        (self.out_dir / "report.html").write_text("\n".join(html_parts), encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", default="127.0.0.1:5555")
    parser.add_argument("--profiles", default="", help="Comma-separated profile IDs (default: all)")
    parser.add_argument("--source-url", default=DEFAULT_SOURCE_URL, help="Online custom source script URL")
    args = parser.parse_args()

    selected = PROFILES
    if args.profiles:
        wanted = set(args.profiles.split(","))
        selected = [p for p in PROFILES if p.id in wanted]
        if not selected:
            print(f"No matching profiles in {args.profiles}", file=sys.stderr)
            return 2

    ts = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
    reports_root = Path.home() / "android-ui-test" / "reports"
    out_dir = reports_root / f"v4-{ts}"
    out_dir.mkdir(parents=True, exist_ok=True)

    adb = AdbClient(args.serial)
    adb.connect()
    runner = UiTestRunnerV4(adb, out_dir, selected, source_url=args.source_url)

    try:
        for p in selected:
            runner.run_profile(p)
    finally:
        adb.reset_display()
        runner.write_reports()
        latest = reports_root / "latest-v4"
        if latest.is_symlink() or latest.exists():
            if latest.is_symlink() or latest.is_file():
                latest.unlink()
            else:
                shutil.rmtree(latest)
        latest.symlink_to(out_dir)

    print(f"\nReport generated at: {out_dir}")
    print((out_dir / "report.md").read_text(encoding="utf-8"))
    summary = json.loads((out_dir / "summary.json").read_text(encoding="utf-8"))
    return 1 if summary["totals"]["FAIL"] > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
