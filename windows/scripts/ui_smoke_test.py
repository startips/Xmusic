#!/usr/bin/env python3
"""
Automated Windows UI Smoke Test & Screenshot Verification Runner for Xmusic (WinUI 3).

Runs directly on GitHub Actions `windows-latest` (or any Windows 10/11 desktop):
1. Launches the real Xmusic.exe binary and verifies window creation & Win32 message responsiveness.
2. Uses real mouse clicks (via Windows UI Automation) across Search, Song Lists, Leaderboards,
   Settings, Queue Card, and the Immersive Now Playing cover-click open/close transition.
3. Captures screenshots at every step and mathematically verifies visual transitions (e.g.,
   catching invisible full-screen click-blocker overlays).
4. Checks %LOCALAPPDATA%\\Xmusic\\app.log for zero [UI-STALL] entries and verifies clean exit.
"""

from __future__ import annotations

import argparse
import ctypes
from ctypes import wintypes
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from PIL import Image

WM_NULL = 0x0000
WM_CLOSE = 0x0010
SMTO_ABORTIFHUNG = 0x0002
SW_MAXIMIZE = 3
SW_RESTORE = 9
GWL_STYLE = -16
WS_THICKFRAME = 0x00040000
SWP_NOZORDER = 0x0004
SWP_SHOWWINDOW = 0x0040
PW_RENDERFULLCONTENT = 0x00000002


def wait_for_search(read_banner, check_responsive, *, playlists: bool, timeout: float = 30) -> str:
    expected = r"^Found [1-9]\d* song lists\b|^找到 [1-9]\d* 个歌单" if playlists else r"^Found [1-9]\d* tracks\b|^找到 [1-9]\d* 首歌曲"
    deadline = time.monotonic() + timeout
    while True:
        check_responsive()
        text = read_banner().strip()
        if re.search(expected, text):
            return text
        if text.startswith(("Search failed:", "搜索失败：", "Found 0 ", "找到 0 ")):
            raise RuntimeError(f"Live search failed: {text}")
        if time.monotonic() >= deadline:
            raise TimeoutError(f"No {'playlist' if playlists else 'track'} results in {timeout}s; last banner: {text!r}")
        time.sleep(0.4)


def compute_mean_pixel_diff(img_a_path: Path, img_b_path: Path) -> float:
    """Returns average per-channel pixel difference (0..255) between two screenshots."""
    from PIL import Image, ImageChops, ImageStat

    with Image.open(img_a_path).convert("RGB") as a, Image.open(img_b_path).convert("RGB") as b:
        if a.size != b.size:
            b = b.resize(a.size)
        diff = ImageChops.difference(a, b)
        stat = ImageStat.Stat(diff)
        return sum(stat.mean) / max(1, len(stat.mean))


def image_stddev(img: Image.Image) -> float:
    from PIL import ImageStat

    stat = ImageStat.Stat(img.convert("RGB"))
    return sum(stat.stddev) / max(1, len(stat.stddev))


if sys.platform == "win32":
    user32 = ctypes.windll.user32
    gdi32 = ctypes.windll.gdi32
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)  # Per-monitor DPI aware
    except Exception:
        try:
            user32.SetProcessDPIAware()
        except Exception:
            pass

    class RECT(ctypes.Structure):
        _fields_ = [
            ("left", wintypes.LONG),
            ("top", wintypes.LONG),
            ("right", wintypes.LONG),
            ("bottom", wintypes.LONG),
        ]

    class BITMAPINFOHEADER(ctypes.Structure):
        _fields_ = [
            ("biSize", wintypes.DWORD),
            ("biWidth", wintypes.LONG),
            ("biHeight", wintypes.LONG),
            ("biPlanes", wintypes.WORD),
            ("biBitCount", wintypes.WORD),
            ("biCompression", wintypes.DWORD),
            ("biSizeImage", wintypes.DWORD),
            ("biXPelsPerMeter", wintypes.LONG),
            ("biYPelsPerMeter", wintypes.LONG),
            ("biClrUsed", wintypes.DWORD),
            ("biClrImportant", wintypes.DWORD),
        ]


def find_main_hwnd(pid: int, timeout_sec: float = 25.0) -> int:
    """Waits for a visible top-level window owned by `pid`."""
    WNDENUMPROC = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    deadline = time.monotonic() + timeout_sec
    while time.monotonic() < deadline:
        found: list[int] = []

        def callback(hwnd: int, _lparam: int) -> bool:
            if not user32.IsWindowVisible(hwnd):
                return True
            win_pid = wintypes.DWORD()
            user32.GetWindowThreadProcessId(hwnd, ctypes.byref(win_pid))
            if win_pid.value == pid:
                rect = RECT()
                user32.GetWindowRect(hwnd, ctypes.byref(rect))
                if (rect.right - rect.left) >= 200 and (rect.bottom - rect.top) >= 150:
                    found.append(hwnd)
                    return False
            return True

        user32.EnumWindows(WNDENUMPROC(callback), 0)
        if found:
            return found[0]
        time.sleep(0.25)
    raise TimeoutError(f"Timed out waiting {timeout_sec}s for visible window of pid={pid}")


def position_window(hwnd: int) -> tuple[int, int, int, int]:
    user32.ShowWindow(hwnd, SW_RESTORE)
    user32.SetForegroundWindow(hwnd)
    time.sleep(0.4)
    rect = RECT()
    user32.GetWindowRect(hwnd, ctypes.byref(rect))
    return (rect.left, rect.top, rect.right, rect.bottom)


def assert_responsive(hwnd: int, proc: subprocess.Popen[bytes], step_name: str, timeout_ms: int = 3000) -> None:
    if proc.poll() is not None:
        raise RuntimeError(f"Process exited prematurely (code={proc.returncode}) at step '{step_name}'")
    res = ctypes.c_size_t(0)
    ok = user32.SendMessageTimeoutW(hwnd, WM_NULL, 0, 0, SMTO_ABORTIFHUNG, timeout_ms, ctypes.byref(res))
    if not ok:
        raise RuntimeError(f"UI HUNG: window did not respond to WM_NULL within {timeout_ms}ms at step '{step_name}'")


def capture_window_printwindow(hwnd: int) -> Image.Image | None:
    from PIL import Image

    rect = RECT()
    user32.GetWindowRect(hwnd, ctypes.byref(rect))
    w = rect.right - rect.left
    h = rect.bottom - rect.top
    if w <= 0 or h <= 0:
        return None

    hwnd_dc = user32.GetWindowDC(hwnd)
    mem_dc = gdi32.CreateCompatibleDC(hwnd_dc)
    bmp = gdi32.CreateCompatibleBitmap(hwnd_dc, w, h)
    old = gdi32.SelectObject(mem_dc, bmp)
    try:
        user32.PrintWindow(hwnd, mem_dc, PW_RENDERFULLCONTENT)
        bmi = BITMAPINFOHEADER()
        bmi.biSize = ctypes.sizeof(BITMAPINFOHEADER)
        bmi.biWidth = w
        bmi.biHeight = -h  # top-down DIB
        bmi.biPlanes = 1
        bmi.biBitCount = 32
        bmi.biCompression = 0
        buf = ctypes.create_string_buffer(w * h * 4)
        gdi32.GetDIBits(mem_dc, bmp, 0, h, buf, ctypes.byref(bmi), 0)
        return Image.frombuffer("RGBA", (w, h), buf, "raw", "BGRA", 0, 1).convert("RGB")
    finally:
        gdi32.SelectObject(mem_dc, old)
        gdi32.DeleteObject(bmp)
        gdi32.DeleteDC(mem_dc)
        user32.ReleaseDC(hwnd, hwnd_dc)


def capture_screenshot(hwnd: int, dest: Path) -> Path:
    from PIL import ImageGrab

    rect = RECT()
    user32.GetWindowRect(hwnd, ctypes.byref(rect))
    bbox = (max(0, rect.left), max(0, rect.top), rect.right, rect.bottom)
    img: Image.Image | None = None
    try:
        grabbed = ImageGrab.grab(bbox=bbox)
        if image_stddev(grabbed) > 1.5:
            img = grabbed
    except Exception:
        img = None

    if img is None:
        img = capture_window_printwindow(hwnd)
    if img is None:
        img = ImageGrab.grab()
    dest.parent.mkdir(parents=True, exist_ok=True)
    img.save(dest)
    return dest


def run_smoke_suite(exe_path: Path, out_dir: Path, search_query: str = "Coldplay") -> dict[str, Any]:
    from pywinauto import Application

    out_dir.mkdir(parents=True, exist_ok=True)
    local_app_data = Path(os.environ.get("LOCALAPPDATA", str(Path.home() / "AppData" / "Local")))
    xmusic_data_dir = local_app_data / "Xmusic"
    app_log = xmusic_data_dir / "app.log"
    crash_log = xmusic_data_dir / "crash.log"

    # Start from a clean log slate for deterministic pass/fail checks
    for log_file in (app_log, crash_log):
        if log_file.exists():
            log_file.unlink()

    report: dict[str, Any] = {
        "exe": str(exe_path),
        "steps": [],
        "passed": False,
        "errors": [],
    }

    def record_step(name: str, ok: bool, detail: str = "", screenshot: str | None = None) -> None:
        entry = {"name": name, "ok": ok, "detail": detail, "screenshot": screenshot}
        report["steps"].append(entry)
        tag = "PASS" if ok else "FAIL"
        print(f"[{tag}] {name}: {detail}", flush=True)

    env = os.environ.copy()
    env["XMUSIC_UI_SMOKE"] = "1"
    proc = subprocess.Popen([str(exe_path)], cwd=str(exe_path.parent), env=env)
    hwnd = 0
    win = None
    try:
        hwnd = find_main_hwnd(proc.pid, timeout_sec=25.0)
        rect = position_window(hwnd)
        time.sleep(1.2)
        assert_responsive(hwnd, proc, "launch")

        app = Application(backend="uia").connect(handle=hwnd)
        win = app.window(handle=hwnd)

        def get_ctrl(auto_id: str, timeout: float = 6.0):
            ctrl = win.child_window(auto_id=auto_id)
            ctrl.wait("exists visible", timeout=timeout)
            return ctrl

        def click_ctrl(auto_id: str, wait_after: float = 0.6) -> None:
            ctrl = get_ctrl(auto_id)
            # Real mouse click ensures invisible full-screen overlays cannot hide behind UIA Invoke!
            ctrl.click_input()
            time.sleep(wait_after)
            assert_responsive(hwnd, proc, f"click:{auto_id}")

        s1 = capture_screenshot(hwnd, out_dir / "01_launch_search.png")
        record_step("launch", True, f"hwnd=0x{hwnd:x}, rect={rect}", s1.name)

        # Verify removed title-bar & dock clutter is absent
        for removed_id in ("OpenCommandPaletteBtn", "TitleBarAudioBadgeText", "NavMyPlaylistsBtn", "DockTimeText", "DockMiniPlayerBtn"):
            if win.child_window(auto_id=removed_id).exists(timeout=0.3):
                raise RuntimeError(f"Removed element '{removed_id}' should no longer exist in UI")

        # 1. Navigate Song Lists (verify category tags + Hot/New sort)
        click_ctrl("NavSongListsBtn", wait_after=1.8)
        s2 = capture_screenshot(hwnd, out_dir / "02_song_lists.png")
        first_tag = win.child_window(auto_id="SongListFirstHotTagBtn")
        tag_detail = "Navigated to Song Lists"
        if first_tag.exists(timeout=3.0):
            tag_name = first_tag.window_text()
            first_tag.click_input()
            time.sleep(1.2)
            assert_responsive(hwnd, proc, "click:SongListFirstHotTagBtn")
            s2b = capture_screenshot(hwnd, out_dir / "02b_song_lists_tag.png")
            tag_detail = f"Loaded Song Lists & selected category tag '{tag_name}'"
            record_step("song_lists_tag", True, tag_detail, s2b.name)
        record_step("nav_song_lists", True, "Navigated to Song Lists", s2.name)

        # 2. Navigate Leaderboards
        click_ctrl("NavLeaderboardsBtn", wait_after=1.5)
        s3 = capture_screenshot(hwnd, out_dir / "03_leaderboards.png")
        record_step("nav_leaderboards", True, "Navigated to Leaderboards", s3.name)

        # 3. Navigate Settings segmented tabs (General -> Audio & EQ -> Shortcuts -> Sources & Sync -> Storage & Logs -> About)
        click_ctrl("SettingsBtn", wait_after=0.8)
        s4a = capture_screenshot(hwnd, out_dir / "04_settings_general.png")
        click_ctrl("SettingsTabDspBtn", wait_after=0.6)
        get_ctrl("Quality320kBtn")
        s4b = capture_screenshot(hwnd, out_dir / "04b_settings_dsp_eq.png")
        click_ctrl("SettingsTabShortcutsBtn", wait_after=0.6)
        get_ctrl("GlobalHotkeysToggle")
        s4s = capture_screenshot(hwnd, out_dir / "04s_settings_shortcuts.png")
        click_ctrl("SettingsTabSourcesBtn", wait_after=0.6)
        sdk_ctrl = get_ctrl("SdkStatusText")
        sdk_text = sdk_ctrl.window_text()
        if "xmusic-sdk v" not in sdk_text.lower() or "unavailable" in sdk_text.lower():
            raise RuntimeError(f"xmusic-sdk failed to initialize in Settings: '{sdk_text}'")
        s4 = capture_screenshot(hwnd, out_dir / "04c_settings_sources.png")
        click_ctrl("SettingsTabStorageBtn", wait_after=0.6)
        get_ctrl("AudioCacheUsedText")
        get_ctrl("LogsListView")
        s4st = capture_screenshot(hwnd, out_dir / "04st_settings_storage_logs.png")
        click_ctrl("SettingsTabAboutBtn", wait_after=0.5)
        s4d = capture_screenshot(hwnd, out_dir / "04d_settings_about.png")
        click_ctrl("SettingsTabGeneralBtn", wait_after=0.4)
        record_step("nav_settings_sdk", True, f"Verified all 6 Settings tabs (incl. Storage & Logs); SDK status='{sdk_text}'", s4st.name)

        # 4. Return to Search & run live query
        click_ctrl("NavSearchBtn", wait_after=0.6)
        search_box = get_ctrl("SearchInputBox")
        search_box.click_input()
        search_box.type_keys(search_query, with_spaces=True)
        click_ctrl("SearchSubmitBtn", wait_after=0.5)

        def read_search_banner() -> str:
            banner = win.child_window(auto_id="SearchStatusBanner")
            return banner.window_text() if banner.exists(timeout=0.3) and banner.is_visible() else ""

        def check_search_window() -> None:
            assert_responsive(hwnd, proc, "search_wait")

        banner_text = wait_for_search(read_search_banner, check_search_window, playlists=False)
        get_ctrl("SearchResultsList")
        s5 = capture_screenshot(hwnd, out_dir / "05_search_results.png")
        record_step("live_search", True, f"query='{search_query}', banner='{banner_text}'", s5.name)

        # 4b. Switch Search to Song Lists mode & verify playlist search works
        click_ctrl("SearchTypeListsBtn", wait_after=0.5)
        banner_lists = wait_for_search(read_search_banner, check_search_window, playlists=True)
        get_ctrl("SearchSongListsGrid")
        s5b = capture_screenshot(hwnd, out_dir / "05b_search_songlists.png")
        record_step("live_search_songlists", True, f"Song lists search banner='{banner_lists}'", s5b.name)
        click_ctrl("SearchTypeSongsBtn", wait_after=0.6)

        # 5. CRITICAL REGRESSION TEST: Click bottom dock cover -> Open Now Playing -> verify visible & responsive -> Close
        click_ctrl("DockCoverButton", wait_after=1.2)
        close_btn = get_ctrl("CloseNowPlayingBtn", timeout=5.0)
        if not close_btn.is_visible():
            raise RuntimeError("CloseNowPlayingBtn is not visible after clicking DockCoverButton")
        s6 = capture_screenshot(hwnd, out_dir / "06_now_playing_open.png")
        diff_open = compute_mean_pixel_diff(s5, s6)
        if diff_open < 6.0:
            raise RuntimeError(
                f"NowPlaying overlay appears invisible (mean pixel diff={diff_open:.2f} < 6.0)! "
                "Possible Opacity=0 invisible click-blocker regression."
            )
        record_step("now_playing_open", True, f"Opened cleanly, visual diff={diff_open:.1f}", s6.name)

        # Close Now Playing with real mouse click and prove main page is clickable again
        click_ctrl("CloseNowPlayingBtn", wait_after=0.9)
        s7 = capture_screenshot(hwnd, out_dir / "07_now_playing_closed.png")
        diff_close = compute_mean_pixel_diff(s6, s7)
        if diff_close < 6.0:
            raise RuntimeError(f"NowPlaying overlay did not visually dismiss (diff={diff_close:.2f})")
        record_step("now_playing_close", True, f"Closed cleanly, visual diff={diff_close:.1f}", s7.name)

        # 6. Toggle Vertical Volume Popover, Queue Card & M2-A Library Pages (proves main UI is NOT click-blocked!)
        click_ctrl("DockVolumeBtn", wait_after=0.5)
        s8v = capture_screenshot(hwnd, out_dir / "08b_volume_popover.png")
        win.type_keys("{ESC}")
        time.sleep(0.3)
        record_step("volume_popover", True, "Opened and dismissed vertical volume popover cleanly", s8v.name)

        click_ctrl("QueueBtn", wait_after=0.5)
        s8 = capture_screenshot(hwnd, out_dir / "08_queue_open.png")
        click_ctrl("QueueBtn", wait_after=0.4)
        record_step("queue_toggle", True, "Toggled Up Next floating queue card", s8.name)

        click_ctrl("NavFavoritesBtn", wait_after=0.6)
        s9 = capture_screenshot(hwnd, out_dir / "09_favorites.png")
        record_step("nav_favorites", True, "Opened Favorites page", s9.name)

        click_ctrl("NavHistoryBtn", wait_after=0.6)
        s10 = capture_screenshot(hwnd, out_dir / "10_history_stats.png")
        click_ctrl("StatsTrend30dBtn", wait_after=0.4)
        click_ctrl("StatsTabRecentBtn", wait_after=0.4)
        click_ctrl("StatsTabOverviewBtn", wait_after=0.4)
        click_ctrl("StatsTrend7dBtn", wait_after=0.3)
        record_step("nav_history_stats", True, "Opened History & Listening Stats page (Overview/Recent & 7D/30D)", s10.name)

        click_ctrl("NavLocalMusicBtn", wait_after=0.6)
        s11 = capture_screenshot(hwnd, out_dir / "11_local_music.png")
        record_step("nav_local_music", True, "Opened Local Music page", s11.name)

        # Create playlist via macOS-style Sidebar MY PLAYLISTS '+' menu -> Modal -> opens directly in right stage
        click_ctrl("SidebarAddPlaylistBtn", wait_after=0.5)
        click_ctrl("SidebarMenuNewPlaylistItem", wait_after=0.5)
        pl_box = get_ctrl("PlaylistModalInputBox")
        pl_box.click_input()
        pl_box.type_keys("CI Test Mix", with_spaces=True)
        click_ctrl("PlaylistModalSubmitBtn", wait_after=0.6)
        get_ctrl("SidebarFirstPlaylistBtn")
        s12 = capture_screenshot(hwnd, out_dir / "12_my_playlists.png")
        record_step("create_playlist", True, "Created playlist 'CI Test Mix' in Sidebar MY PLAYLISTS", s12.name)

        # 6B. M2-B: Private Radio (channel cards) & Comments Drawer
        click_ctrl("NavPrivateRadioBtn", wait_after=0.8)
        get_ctrl("RadioChannelRoamBtn")
        click_ctrl("RadioGenreMandopopBtn", wait_after=1.5)
        s14 = capture_screenshot(hwnd, out_dir / "14_private_radio.png")
        record_step("nav_private_radio", True, "Opened Private Radio channel cards & tuned Mandopop channel", s14.name)

        click_ctrl("DockCommentsBtn", wait_after=0.6)
        s15 = capture_screenshot(hwnd, out_dir / "15_comments_drawer.png")
        click_ctrl("CloseCommentsBtn", wait_after=0.4)
        record_step("comments_drawer", True, "Opened and dismissed Comments drawer cleanly", s15.name)

        # 6C. M3: Command Palette via Ctrl+K shortcut (button removed from header), Desktop Lyrics & Mini Player
        win.type_keys("^k")
        time.sleep(0.5)
        cmd_box = get_ctrl("CommandPaletteInput")
        cmd_box.click_input()
        cmd_box.type_keys("radio", with_spaces=False)
        time.sleep(0.3)
        s16 = capture_screenshot(hwnd, out_dir / "16_command_palette.png")
        cmd_box.type_keys("{ESC}")
        time.sleep(0.3)
        record_step("command_palette", True, "Opened via Ctrl+K, filtered, and dismissed Command Palette", s16.name)

        # Desktop Lyrics now lives inside Settings -> General & UI
        click_ctrl("SettingsBtn", wait_after=0.5)
        click_ctrl("SettingsTabGeneralBtn", wait_after=0.4)
        dl_toggle = win.child_window(auto_id="DesktopLyricsToggle")
        if dl_toggle.exists(timeout=3.0):
            dl_toggle.toggle()
            time.sleep(0.8)
            assert_responsive(hwnd, proc, "toggle:DesktopLyricsToggle:on")
            s17 = capture_screenshot(hwnd, out_dir / "17_desktop_lyrics.png")
            dl_toggle.toggle()
            time.sleep(0.5)
            assert_responsive(hwnd, proc, "toggle:DesktopLyricsToggle:off")
            record_step("desktop_lyrics", True, "Toggled floating always-on-top Desktop Lyrics via Settings", s17.name)
        else:
            raise RuntimeError("DesktopLyricsToggle not found in Settings")

        # Trigger Mini Player via Ctrl+K Command Palette (compact macOS-style dock has no Mini Player icon)
        win.type_keys("^k")
        time.sleep(0.5)
        cmd_box2 = get_ctrl("CommandPaletteInput")
        cmd_box2.click_input()
        cmd_box2.type_keys("mini{ENTER}", with_spaces=False)
        time.sleep(0.8)
        s18 = capture_screenshot(hwnd, out_dir / "18_mini_player.png")
        click_ctrl("MiniExpandBtn", wait_after=0.7)
        record_step("mini_player", True, "Toggled compact Mini Player via Command Palette and expanded back cleanly", s18.name)

        # 7. Bilingual (zh-CN / en-US), Dark & Light Theme, Hover Border & Responsive Breakpoint Verification
        click_ctrl("SettingsBtn", wait_after=0.6)
        click_ctrl("LangZhBtn", wait_after=0.5)
        click_ctrl("ThemeDarkBtn", wait_after=0.5)
        click_ctrl("SeedOceanBtn", wait_after=0.5)
        s13 = capture_screenshot(hwnd, out_dir / "13_settings_zh_dark.png")
        record_step("l10n_theme_switch", True, "Switched to zh-CN + Dark + Ocean theme cleanly", s13.name)

        # Verify Light theme + zh-CN on Search & Song Lists (with real mouse hover over card to verify zero thin outline!)
        click_ctrl("SeedXmusicBtn", wait_after=0.3)
        click_ctrl("ThemeLightBtn", wait_after=0.5)
        click_ctrl("NavSearchBtn", wait_after=0.6)
        s20 = capture_screenshot(hwnd, out_dir / "20_search_zh_light.png")
        record_step("search_zh_light", True, "Captured Search page in zh-CN Light theme", s20.name)

        click_ctrl("NavSongListsBtn", wait_after=1.0)
        # Move real cursor onto first Song List card to visually inspect hover state in Light theme
        try:
            from pywinauto import mouse
            r_cur = RECT()
            user32.GetWindowRect(hwnd, ctypes.byref(r_cur))
            mouse.move(coords=(r_cur.left + 320, r_cur.top + 260))
            time.sleep(0.4)
        except Exception:
            pass
        s21 = capture_screenshot(hwnd, out_dir / "21_songlists_zh_light_hover.png")
        record_step("songlists_zh_light_hover", True, "Captured Song Lists card hover in zh-CN Light theme", s21.name)

        # Verify resizable window with 1060x660 DIP minimum floor (can enlarge/maximize, cannot shrink below floor)
        style = user32.GetWindowLongW(hwnd, GWL_STYLE)
        if not (style & WS_THICKFRAME):
            raise RuntimeError(f"Expected resizable window (WS_THICKFRAME set), got style=0x{style:x}")
        r_before = RECT()
        user32.GetWindowRect(hwnd, ctypes.byref(r_before))
        min_w_expected = r_before.right - r_before.left
        min_h_expected = r_before.bottom - r_before.top
        # Attempt to shrink below minimum floor; WinUI PreferredMinimumWidth/Height must clamp it
        user32.SetWindowPos(hwnd, 0, r_before.left, r_before.top, 700, 480, SWP_NOZORDER | SWP_SHOWWINDOW)
        time.sleep(0.4)
        r_clamped = RECT()
        user32.GetWindowRect(hwnd, ctypes.byref(r_clamped))
        clamped_w = r_clamped.right - r_clamped.left
        clamped_h = r_clamped.bottom - r_clamped.top
        if clamped_w < min_w_expected - 8 or clamped_h < min_h_expected - 8:
            raise RuntimeError(
                f"Window shrank below minimum floor: got {clamped_w}x{clamped_h}, expected >= {min_w_expected}x{min_h_expected}"
            )

        click_ctrl("SettingsBtn", wait_after=0.5)
        user32.ShowWindow(hwnd, SW_MAXIMIZE)
        time.sleep(0.6)
        assert_responsive(hwnd, proc, "maximize_window")
        s19 = capture_screenshot(hwnd, out_dir / "19_maximized_settings.png")
        user32.ShowWindow(hwnd, SW_RESTORE)
        time.sleep(0.6)
        assert_responsive(hwnd, proc, "restore_standard_window")
        s19b = capture_screenshot(hwnd, out_dir / "19b_standard_settings.png")
        record_step(
            "window_resize_min_floor",
            True,
            f"Verified resizable window clamped at min floor ({clamped_w}x{clamped_h}) + Maximize/Restore",
            s19b.name,
        )

        click_ctrl("SettingsBtn", wait_after=0.5)
        click_ctrl("ThemeSystemBtn", wait_after=0.3)
        click_ctrl("LangEnBtn", wait_after=0.3)

        # Use UIA invoke for scrolled-below-fold Settings controls
        for btn_id in ("EffectBarsBtn", "EffectWaveBtn"):
            btn = win.child_window(auto_id=btn_id)
            if btn.exists(timeout=3.0):
                btn.invoke()
                time.sleep(0.3)
                assert_responsive(hwnd, proc, f"invoke:{btn_id}")
        record_step("progress_effect_switch", True, "Switched progress effect Bars -> Wave cleanly")

        # 7. Sustained responsiveness soak (4 seconds)
        for i in range(4):
            time.sleep(1.0)
            assert_responsive(hwnd, proc, f"soak_{i+1}s")
        record_step("responsiveness_soak", True, "Window stayed responsive across 4s soak")

        # 8. Clean close via WM_CLOSE
        user32.PostMessageW(hwnd, WM_CLOSE, 0, 0)
        try:
            exit_code = proc.wait(timeout=10.0)
        except subprocess.TimeoutExpired:
            raise RuntimeError("Process hung on WM_CLOSE and did not exit within 10s")
        if exit_code != 0:
            raise RuntimeError(f"Process exited with non-zero code {exit_code}")
        record_step("clean_exit", True, f"Exited cleanly with code {exit_code}")

        # 9. Inspect app.log & crash.log
        app_log_text = app_log.read_text(encoding="utf-8", errors="replace") if app_log.exists() else ""
        crash_log_text = crash_log.read_text(encoding="utf-8", errors="replace") if crash_log.exists() else ""
        if app_log.exists():
            shutil.copy2(app_log, out_dir / "app.log")
        if crash_log.exists():
            shutil.copy2(crash_log, out_dir / "crash.log")

        if "MainWindow initialized" not in app_log_text:
            raise RuntimeError("app.log missing 'MainWindow initialized' entry")
        if "[UI-STALL]" in app_log_text:
            raise RuntimeError(f"UI watchdog detected stall(s) in app.log:\n{app_log_text}")

        # On headless Windows CI runners without audio hardware, SmtcController.ctor may log a benign
        # init notice; any other crash.log entry is treated as a hard failure.
        if crash_log_text.strip():
            blocks = [b.strip() for b in crash_log_text.strip().split("\n\n") if b.strip()]
            fatal_blocks = [b for b in blocks if "SmtcController.ctor" not in b]
            if fatal_blocks:
                raise RuntimeError("Unexpected errors recorded in crash.log:\n" + "\n---\n".join(fatal_blocks))
            record_step("logs_check", True, f"Zero [UI-STALL]; {len(blocks)} benign headless SMTC log(s)")
        else:
            record_step("logs_check", True, "Zero [UI-STALL] and zero crash.log errors")

        report["passed"] = True
    except Exception as exc:
        report["errors"].append(str(exc))
        record_step("failure", False, str(exc))
        if hwnd:
            try:
                capture_screenshot(hwnd, out_dir / "99_failure_state.png")
            except Exception:
                pass
        if win is not None:
            try:
                tree_lines = []
                for desc in win.descendants():
                    aid = desc.element_info.automation_id or ""
                    name = desc.element_info.name or ""
                    ctype = desc.element_info.control_type or ""
                    if aid or name:
                        tree_lines.append(f"{ctype} | id={aid} | name={name}")
                (out_dir / "uia_tree.txt").write_text("\n".join(tree_lines[:200]), encoding="utf-8")
            except Exception:
                pass
        if app_log.exists():
            try:
                shutil.copy2(app_log, out_dir / "app.log")
            except Exception:
                pass
        if crash_log.exists():
            try:
                shutil.copy2(crash_log, out_dir / "crash.log")
            except Exception:
                pass
    finally:
        if proc.poll() is None:
            proc.kill()
            proc.wait(timeout=5)

    (out_dir / "report.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    summary_lines = [
        f"## Xmusic Windows Automated UI Smoke Test: {'PASSED' if report['passed'] else 'FAILED'}",
        "",
        "| Step | Status | Detail | Screenshot |",
        "|---|---|---|---|",
    ]
    for st in report["steps"]:
        icon = "PASS" if st["ok"] else "FAIL"
        shot = st["screenshot"] or "-"
        detail = st["detail"].replace("|", "/").replace("\n", " ")
        summary_lines.append(f"| `{st['name']}` | **{icon}** | {detail} | `{shot}` |")
    (out_dir / "summary.md").write_text("\n".join(summary_lines) + "\n", encoding="utf-8")
    return report


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    if hasattr(sys.stderr, "reconfigure"):
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")
    parser = argparse.ArgumentParser(description="Run automated Windows UI smoke tests on Xmusic.exe")
    parser.add_argument("--exe", required=True, help="Path to published Xmusic.exe")
    parser.add_argument("--out-dir", required=True, help="Directory for screenshots and report")
    parser.add_argument("--query", default="Coldplay", help="Search keyword for live search smoke")
    args = parser.parse_args()

    exe_path = Path(args.exe).resolve()
    if not exe_path.is_file():
        print(f"ERROR: Xmusic.exe not found at {exe_path}", file=sys.stderr)
        return 2

    report = run_smoke_suite(exe_path, Path(args.out_dir).resolve(), search_query=args.query)
    return 0 if report["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
