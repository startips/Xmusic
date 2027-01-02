using System.Collections.Concurrent;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;

namespace Xmusic.App.SystemIntegration;

/// <summary>
/// Pure NativeAOT-safe Win32 host for System Tray (`Shell_NotifyIconW` + native popup menu),
/// Global Hotkeys (`RegisterHotKey`), and window click-through / extended style utilities.
/// Uses `comctl32.dll` `SetWindowSubclass` with `[UnmanagedCallersOnly]` — zero reflection or GC delegate pins.
/// </summary>
public sealed unsafe class Win32DesktopHost : IDisposable
{
    private const uint WmUserTray = 0x8000 + 0x101;
    private const uint WmHotkey = 0x0312;
    private const uint WmLButtonUp = 0x0202;
    private const uint WmLButtonDblClk = 0x0203;
    private const uint WmRButtonUp = 0x0205;

    private const uint ModAlt = 0x0001;
    private const uint ModControl = 0x0002;
    private const uint ModNoRepeat = 0x4000;

    private const int HotkeyPlayPause = 0x6001;
    private const int HotkeyNext = 0x6002;
    private const int HotkeyPrev = 0x6003;
    private const int HotkeyLyrics = 0x6004;

    private const uint CmdShow = 1001;
    private const uint CmdPlayPause = 1002;
    private const uint CmdPrev = 1003;
    private const uint CmdNext = 1004;
    private const uint CmdLyrics = 1005;
    private const uint CmdMiniPlayer = 1006;
    private const uint CmdQuit = 1007;

    private const uint NifMessage = 0x00000001;
    private const uint NifIcon = 0x00000002;
    private const uint NifTip = 0x00000004;
    private const uint NimAdd = 0x00000000;
    private const uint NimModify = 0x00000001;
    private const uint NimDelete = 0x00000002;

    private const uint ImageIcon = 1;
    private const uint LrLoadFromFile = 0x00000010;
    private const uint LrDefaultSize = 0x00000040;

    private const uint MfString = 0x00000000;
    private const uint MfSeparator = 0x00000800;
    private const uint TpmReturnCmd = 0x0100;
    private const uint TpmRightButton = 0x0002;

    private const int GwlExStyle = -20;
    private const long WsExTransparent = 0x00000020L;
    private const long WsExToolWindow = 0x00000080L;
    private const long WsExLayered = 0x00080000L;

    private static readonly ConcurrentDictionary<nint, Win32DesktopHost> Instances = new();
    private const nuint SubclassId = 0x584D5553; // "XMUS"

    private readonly nint _hwnd;
    private nint _hIcon;
    private bool _trayAdded;
    private bool _hotkeysRegistered;
    private bool _subclassed;
    private bool _disposed;

    public event Action? RestoreRequested;
    public event Action? PlayPauseRequested;
    public event Action? PrevRequested;
    public event Action? NextRequested;
    public event Action? ToggleLyricsRequested;
    public event Action? ToggleMiniPlayerRequested;
    public event Action? QuitRequested;

    public Win32DesktopHost(nint hwnd, string? iconPath)
    {
        _hwnd = hwnd;
        if (_hwnd == 0) return;

        Instances[_hwnd] = this;
        nint procPtr = (nint)(delegate* unmanaged[Stdcall]<nint, uint, nuint, nint, nuint, nuint, nint>)&SubclassWndProc;
        _subclassed = SetWindowSubclass(_hwnd, procPtr, SubclassId, 0);

        AddTrayIcon(iconPath);
        SetGlobalHotkeysEnabled(true);
    }

    public void UpdateTrayTooltip(string text)
    {
        if (!_trayAdded || _disposed) return;
        var nid = CreateNotifyData(text);
        nid.uFlags = NifTip;
        Shell_NotifyIconW(NimModify, ref nid);
    }

    public void SetGlobalHotkeysEnabled(bool enabled)
    {
        if (_hwnd == 0 || _disposed) return;
        if (enabled && !_hotkeysRegistered)
        {
            RegisterHotKey(_hwnd, HotkeyPlayPause, ModControl | ModAlt | ModNoRepeat, 0x20 /* VK_SPACE */);
            RegisterHotKey(_hwnd, HotkeyNext, ModControl | ModAlt | ModNoRepeat, 0x27 /* VK_RIGHT */);
            RegisterHotKey(_hwnd, HotkeyPrev, ModControl | ModAlt | ModNoRepeat, 0x25 /* VK_LEFT */);
            RegisterHotKey(_hwnd, HotkeyLyrics, ModControl | ModAlt | ModNoRepeat, 0x4C /* 'L' */);
            _hotkeysRegistered = true;
        }
        else if (!enabled && _hotkeysRegistered)
        {
            UnregisterHotKey(_hwnd, HotkeyPlayPause);
            UnregisterHotKey(_hwnd, HotkeyNext);
            UnregisterHotKey(_hwnd, HotkeyPrev);
            UnregisterHotKey(_hwnd, HotkeyLyrics);
            _hotkeysRegistered = false;
        }
    }

    public static double GetDpiScale(nint hwnd)
    {
        if (hwnd == 0) return 1.0;
        try
        {
            uint dpi = GetDpiForWindow(hwnd);
            if (dpi >= 48 && dpi <= 480) return dpi / 96.0;
        }
        catch { }
        return 1.0;
    }

    public static void SetClickThrough(nint hwnd, bool clickThrough, bool toolWindow = true)
    {
        if (hwnd == 0) return;
        long ex = GetWindowLongPtrW(hwnd, GwlExStyle).ToInt64();
        ex |= WsExLayered;
        if (toolWindow) ex |= WsExToolWindow;
        if (clickThrough) ex |= WsExTransparent;
        else ex &= ~WsExTransparent;
        SetWindowLongPtrW(hwnd, GwlExStyle, new nint(ex));
    }

    public static void ShowAndFocusWindow(nint hwnd)
    {
        if (hwnd == 0) return;
        ShowWindow(hwnd, 9 /* SW_RESTORE */);
        SetForegroundWindow(hwnd);
    }

    public static void HideWindow(nint hwnd)
    {
        if (hwnd == 0) return;
        ShowWindow(hwnd, 0 /* SW_HIDE */);
    }

    private void AddTrayIcon(string? iconPath)
    {
        if (!string.IsNullOrEmpty(iconPath) && File.Exists(iconPath))
        {
            _hIcon = LoadImageW(0, iconPath, ImageIcon, 32, 32, LrLoadFromFile | LrDefaultSize);
        }
        if (_hIcon == 0)
        {
            _hIcon = LoadIconW(0, new nint(32512)); // IDI_APPLICATION
        }

        var nid = CreateNotifyData("Xmusic");
        nid.uFlags = NifMessage | NifIcon | NifTip;
        nid.uCallbackMessage = WmUserTray;
        nid.hIcon = _hIcon;
        _trayAdded = Shell_NotifyIconW(NimAdd, ref nid);
    }

    private NotifyIconDataW CreateNotifyData(string tooltip)
    {
        var nid = new NotifyIconDataW
        {
            cbSize = (uint)Marshal.SizeOf<NotifyIconDataW>(),
            hWnd = _hwnd,
            uID = 1,
        };
        string safe = tooltip.Length > 120 ? tooltip[..120] : tooltip;
        for (int i = 0; i < safe.Length; i++)
        {
            nid.szTip[i] = safe[i];
        }
        nid.szTip[safe.Length] = '\0';
        return nid;
    }

    private void ShowTrayMenu()
    {
        nint menu = CreatePopupMenu();
        if (menu == 0) return;
        try
        {
            bool zh = Localization.AppStrings.IsChinese;
            AppendMenuW(menu, MfString, CmdShow, zh ? "显示 Xmusic" : "Show Xmusic");
            AppendMenuW(menu, MfSeparator, 0, null);
            AppendMenuW(menu, MfString, CmdPlayPause, zh ? "播放 / 暂停 (Ctrl+Alt+Space)" : "Play / Pause");
            AppendMenuW(menu, MfString, CmdPrev, zh ? "上一首 (Ctrl+Alt+←)" : "Previous Track");
            AppendMenuW(menu, MfString, CmdNext, zh ? "下一首 (Ctrl+Alt+→)" : "Next Track");
            AppendMenuW(menu, MfSeparator, 0, null);
            AppendMenuW(menu, MfString, CmdLyrics, zh ? "桌面歌词 (Ctrl+Alt+L)" : "Desktop Lyrics");
            AppendMenuW(menu, MfString, CmdMiniPlayer, zh ? "迷你播放器" : "Mini Player");
            AppendMenuW(menu, MfSeparator, 0, null);
            AppendMenuW(menu, MfString, CmdQuit, zh ? "退出 Xmusic" : "Quit Xmusic");

            GetCursorPos(out var pt);
            SetForegroundWindow(_hwnd);
            uint cmd = TrackPopupMenu(menu, TpmReturnCmd | TpmRightButton, pt.X, pt.Y, 0, _hwnd, 0);
            switch (cmd)
            {
                case CmdShow: RestoreRequested?.Invoke(); break;
                case CmdPlayPause: PlayPauseRequested?.Invoke(); break;
                case CmdPrev: PrevRequested?.Invoke(); break;
                case CmdNext: NextRequested?.Invoke(); break;
                case CmdLyrics: ToggleLyricsRequested?.Invoke(); break;
                case CmdMiniPlayer: ToggleMiniPlayerRequested?.Invoke(); break;
                case CmdQuit: QuitRequested?.Invoke(); break;
            }
        }
        finally
        {
            DestroyMenu(menu);
        }
    }

    [UnmanagedCallersOnly(CallConvs = [typeof(CallConvStdcall)])]
    private static nint SubclassWndProc(nint hwnd, uint msg, nuint wParam, nint lParam, nuint uIdSubclass, nuint dwRefData)
    {
        if (Instances.TryGetValue(hwnd, out var host))
        {
            if (msg == WmUserTray)
            {
                uint trayEvent = (uint)((ulong)lParam & 0xFFFF);
                if (trayEvent is WmLButtonUp or WmLButtonDblClk)
                {
                    host.RestoreRequested?.Invoke();
                }
                else if (trayEvent == WmRButtonUp)
                {
                    host.ShowTrayMenu();
                }
                return 0;
            }
            if (msg == WmHotkey)
            {
                int id = (int)wParam;
                switch (id)
                {
                    case HotkeyPlayPause: host.PlayPauseRequested?.Invoke(); return 0;
                    case HotkeyNext: host.NextRequested?.Invoke(); return 0;
                    case HotkeyPrev: host.PrevRequested?.Invoke(); return 0;
                    case HotkeyLyrics: host.ToggleLyricsRequested?.Invoke(); return 0;
                }
            }
        }
        return DefSubclassProc(hwnd, msg, wParam, lParam);
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        SetGlobalHotkeysEnabled(false);

        if (_trayAdded)
        {
            var nid = CreateNotifyData(string.Empty);
            Shell_NotifyIconW(NimDelete, ref nid);
            _trayAdded = false;
        }
        if (_hIcon != 0)
        {
            DestroyIcon(_hIcon);
            _hIcon = 0;
        }
        if (_subclassed && _hwnd != 0)
        {
            nint procPtr = (nint)(delegate* unmanaged[Stdcall]<nint, uint, nuint, nint, nuint, nuint, nint>)&SubclassWndProc;
            RemoveWindowSubclass(_hwnd, procPtr, SubclassId);
            _subclassed = false;
        }
        Instances.TryRemove(_hwnd, out _);
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct NotifyIconDataW
    {
        public uint cbSize;
        public nint hWnd;
        public uint uID;
        public uint uFlags;
        public uint uCallbackMessage;
        public nint hIcon;
        public fixed char szTip[128];
        public uint dwState;
        public uint dwStateMask;
        public fixed char szInfo[256];
        public uint uTimeoutOrVersion;
        public fixed char szInfoTitle[64];
        public uint dwInfoFlags;
        public Guid guidItem;
        public nint hBalloonIcon;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct PointStruct
    {
        public int X;
        public int Y;
    }

    [DllImport("comctl32.dll", SetLastError = true)]
    private static extern bool SetWindowSubclass(nint hWnd, nint pfnSubclass, nuint uIdSubclass, nuint dwRefData);

    [DllImport("comctl32.dll", SetLastError = true)]
    private static extern bool RemoveWindowSubclass(nint hWnd, nint pfnSubclass, nuint uIdSubclass);

    [DllImport("comctl32.dll")]
    private static extern nint DefSubclassProc(nint hWnd, uint uMsg, nuint wParam, nint lParam);

    [DllImport("shell32.dll", CharSet = CharSet.Unicode)]
    private static extern bool Shell_NotifyIconW(uint dwMessage, ref NotifyIconDataW lpData);

    [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern nint LoadImageW(nint hInst, string name, uint type, int cx, int cy, uint fuLoad);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern nint LoadIconW(nint hInstance, nint lpIconName);

    [DllImport("user32.dll")]
    private static extern bool DestroyIcon(nint hIcon);

    [DllImport("user32.dll")]
    private static extern bool RegisterHotKey(nint hWnd, int id, uint fsModifiers, uint vk);

    [DllImport("user32.dll")]
    private static extern bool UnregisterHotKey(nint hWnd, int id);

    [DllImport("user32.dll")]
    private static extern nint CreatePopupMenu();

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern bool AppendMenuW(nint hMenu, uint uFlags, nuint uIDNewItem, string? lpNewItem);

    [DllImport("user32.dll")]
    private static extern uint TrackPopupMenu(nint hMenu, uint uFlags, int x, int y, int nReserved, nint hWnd, nint prcRect);

    [DllImport("user32.dll")]
    private static extern bool DestroyMenu(nint hMenu);

    [DllImport("user32.dll")]
    private static extern bool GetCursorPos(out PointStruct lpPoint);

    [DllImport("user32.dll")]
    private static extern bool SetForegroundWindow(nint hWnd);

    [DllImport("user32.dll")]
    private static extern bool ShowWindow(nint hWnd, int nCmdShow);

    [DllImport("user32.dll", EntryPoint = "GetWindowLongPtrW")]
    private static extern nint GetWindowLongPtrW(nint hWnd, int nIndex);

    [DllImport("user32.dll", EntryPoint = "SetWindowLongPtrW")]
    private static extern nint SetWindowLongPtrW(nint hWnd, int nIndex, nint dwNewLong);

    [DllImport("user32.dll")]
    private static extern uint GetDpiForWindow(nint hwnd);
}
