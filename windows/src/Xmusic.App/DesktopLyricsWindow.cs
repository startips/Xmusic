using System.Runtime.InteropServices;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.Graphics;
using Windows.UI;
using WinRT.Interop;
using Xmusic.App.Localization;
using Xmusic.App.SystemIntegration;

namespace Xmusic.App;

/// <summary>
/// Always-on-top borderless floating desktop lyrics window with Win32 `WS_EX_TRANSPARENT`
/// click-through lock, bilingual 2-line display, and font size controls.
/// </summary>
public sealed class DesktopLyricsWindow : Window
{
    private readonly TextBlock _mainLine;
    private readonly TextBlock _subLine;
    private readonly Button _lockBtn;
    private readonly StackPanel _toolbar;
    private readonly nint _hwnd;
    private bool _isLocked;
    private int _fontSize = 20;

    public event Action<bool>? LockChanged;
    public event Action<int>? FontSizeChanged;
    public event Action? CloseRequested;

    public bool IsLocked => _isLocked;

    public DesktopLyricsWindow(int fontSize = 20, bool locked = false)
    {
        Title = "Xmusic Lyrics";
        _fontSize = Math.Clamp(fontSize, 14, 34);
        _isLocked = locked;

        _mainLine = new TextBlock
        {
            Text = AppStrings.T("Xmusic Desktop Lyrics", "Xmusic 桌面悬浮歌词"),
            FontSize = _fontSize,
            FontWeight = Microsoft.UI.Text.FontWeights.Bold,
            Foreground = new SolidColorBrush(Color.FromArgb(255, 255, 255, 255)),
            HorizontalAlignment = HorizontalAlignment.Center,
            TextTrimming = TextTrimming.CharacterEllipsis,
            MaxLines = 1,
        };

        _subLine = new TextBlock
        {
            Text = string.Empty,
            FontSize = Math.Max(12, _fontSize - 5),
            Foreground = new SolidColorBrush(Color.FromArgb(205, 195, 240, 215)),
            HorizontalAlignment = HorizontalAlignment.Center,
            TextTrimming = TextTrimming.CharacterEllipsis,
            MaxLines = 1,
            Visibility = Visibility.Collapsed,
        };

        _lockBtn = new Button
        {
            Content = _isLocked ? AppStrings.T("Unlock", "解锁") : AppStrings.T("Lock", "锁定"),
            CornerRadius = new CornerRadius(10),
            Padding = new Thickness(8, 2, 8, 2),
            FontSize = 11,
        };
        _lockBtn.Click += (_, _) => SetLocked(!_isLocked);

        var smallerBtn = new Button
        {
            Content = "A-",
            CornerRadius = new CornerRadius(10),
            Padding = new Thickness(6, 2, 6, 2),
            FontSize = 11,
        };
        smallerBtn.Click += (_, _) => SetFontSize(_fontSize - 2);

        var largerBtn = new Button
        {
            Content = "A+",
            CornerRadius = new CornerRadius(10),
            Padding = new Thickness(6, 2, 6, 2),
            FontSize = 11,
        };
        largerBtn.Click += (_, _) => SetFontSize(_fontSize + 2);

        var closeBtn = new Button
        {
            Content = "✕",
            CornerRadius = new CornerRadius(10),
            Padding = new Thickness(7, 2, 7, 2),
            FontSize = 11,
        };
        closeBtn.Click += (_, _) => CloseRequested?.Invoke();

        _toolbar = new StackPanel
        {
            Orientation = Orientation.Horizontal,
            Spacing = 6,
            HorizontalAlignment = HorizontalAlignment.Center,
            Opacity = 0.85,
            Children = { smallerBtn, largerBtn, _lockBtn, closeBtn },
        };

        var root = new Border
        {
            Background = new SolidColorBrush(Color.FromArgb(236, 16, 24, 21)),
            BorderBrush = new SolidColorBrush(Color.FromArgb(90, 77, 175, 124)),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(16, 8, 16, 8),
            Child = new StackPanel
            {
                Spacing = 4,
                VerticalAlignment = VerticalAlignment.Center,
                Children = { _toolbar, _mainLine, _subLine },
            },
        };
        root.PointerPressed += OnRootPointerPressed;

        Content = root;
        _hwnd = WindowNative.GetWindowHandle(this);
        ConfigureOverlayPresenter();
        SetLocked(_isLocked);
    }

    private void OnRootPointerPressed(object sender, PointerRoutedEventArgs e)
    {
        if (_isLocked || _hwnd == 0) return;
        if (e.OriginalSource is Button) return;
        ReleaseCapture();
        SendMessageW(_hwnd, 0x00A1 /* WM_NCLBUTTONDOWN */, new nuint(2 /* HTCAPTION */), 0);
    }

    private void ConfigureOverlayPresenter()
    {
        try
        {
            var presenter = OverlappedPresenter.CreateForContextMenu();
            presenter.IsAlwaysOnTop = true;
            AppWindow.SetPresenter(presenter);

            // Ask Windows 11 DWM for crisp hardware rounded corners without white artifacts
            int roundPref = 2; // DWMWCP_ROUND
            DwmSetWindowAttribute(_hwnd, 33 /* DWMWA_WINDOW_CORNER_PREFERENCE */, ref roundPref, sizeof(int));

            var display = DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Primary);
            int width = 540;
            int height = 96;
            int x = display.WorkArea.X + Math.Max(0, (display.WorkArea.Width - width) / 2);
            int y = display.WorkArea.Y + Math.Max(0, display.WorkArea.Height - height - 120);
            AppWindow.MoveAndResize(new RectInt32(x, y, width, height));
        }
        catch (Exception ex)
        {
            Program.LogCrash("DesktopLyricsWindow.ConfigureOverlayPresenter", ex);
        }
    }

    [DllImport("user32.dll")]
    private static extern bool ReleaseCapture();

    [DllImport("user32.dll")]
    private static extern nint SendMessageW(nint hWnd, uint msg, nuint wParam, nint lParam);

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(nint hwnd, uint dwAttribute, ref int pvAttribute, int cbAttribute);

    public void UpdateLyric(string mainText, string? translation = null)
    {
        _mainLine.Text = string.IsNullOrWhiteSpace(mainText)
            ? AppStrings.T("Xmusic Desktop Lyrics", "Xmusic 桌面悬浮歌词")
            : mainText;

        if (!string.IsNullOrWhiteSpace(translation))
        {
            _subLine.Text = translation;
            _subLine.Visibility = Visibility.Visible;
        }
        else
        {
            _subLine.Visibility = Visibility.Collapsed;
        }
    }

    public void SetFontSize(int size)
    {
        _fontSize = Math.Clamp(size, 14, 34);
        _mainLine.FontSize = _fontSize;
        _subLine.FontSize = Math.Max(12, _fontSize - 5);
        FontSizeChanged?.Invoke(_fontSize);
    }

    public void RefreshLocalization()
    {
        _lockBtn.Content = _isLocked ? AppStrings.T("Unlock", "解锁") : AppStrings.T("Lock", "锁定");
    }

    public void SetLocked(bool locked)
    {
        _isLocked = locked;
        _toolbar.Visibility = _isLocked ? Visibility.Collapsed : Visibility.Visible;
        _lockBtn.Content = _isLocked ? AppStrings.T("Unlock", "解锁") : AppStrings.T("Lock", "锁定");
        Win32DesktopHost.SetClickThrough(_hwnd, _isLocked, toolWindow: true);
        LockChanged?.Invoke(_isLocked);
    }
}
