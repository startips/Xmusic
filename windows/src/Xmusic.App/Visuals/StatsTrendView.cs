using Microsoft.Graphics.Canvas.Text;
using Microsoft.Graphics.Canvas.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.Foundation;
using Windows.UI;
using Xmusic.Core.Storage;

namespace Xmusic.App.Visuals;

/// <summary>
/// GPU-accelerated Win2D capsule bar chart rendering 7-day or 30-day listening duration trends,
/// aligned with Android `ListeningStatsSheet` and macOS `ListeningStatsScreenView`.
/// </summary>
public sealed partial class StatsTrendView : Grid
{
    private readonly CanvasControl _canvas = new();
    private IReadOnlyList<DailyTrendPoint> _points = Array.Empty<DailyTrendPoint>();
    private Color _accentColor = Color.FromArgb(255, 0x45, 0xB8, 0x7F);
    private bool _isLightTheme;

    public StatsTrendView()
    {
        Height = 112;
        IsHitTestVisible = false;
        Children.Add(_canvas);
        _canvas.Draw += OnCanvasDraw;
        SizeChanged += (_, _) => _canvas.Invalidate();
        Unloaded += (_, _) => _canvas.RemoveFromVisualTree();
    }

    public void UpdateTrend(IReadOnlyList<DailyTrendPoint> points, Color accentColor, bool isLightTheme)
    {
        _points = points;
        _accentColor = accentColor;
        _isLightTheme = isLightTheme;
        _canvas.Invalidate();
    }

    private void OnCanvasDraw(CanvasControl sender, CanvasDrawEventArgs args)
    {
        float w = (float)sender.ActualWidth;
        float h = (float)sender.ActualHeight;
        if (w <= 12 || h <= 24) return;

        var ds = args.DrawingSession;
        float padX = 6f;
        float padTop = 8f;
        float labelH = 18f;
        float plotW = MathF.Max(1f, w - padX * 2f);
        float plotH = MathF.Max(16f, h - padTop - labelH);
        float baseY = padTop + plotH;

        Color guideCol = _isLightTheme
            ? Color.FromArgb(26, 0, 0, 0)
            : Color.FromArgb(28, 255, 255, 255);
        Color emptyCol = _isLightTheme
            ? Color.FromArgb(28, 0, 0, 0)
            : Color.FromArgb(30, 255, 255, 255);
        Color labelCol = _isLightTheme
            ? Color.FromArgb(148, 20, 24, 22)
            : Color.FromArgb(156, 232, 238, 235);

        // 50% horizontal guide & baseline
        ds.DrawLine(padX, padTop + plotH * 0.5f, padX + plotW, padTop + plotH * 0.5f, guideCol, 1f);
        ds.DrawLine(padX, baseY, padX + plotW, baseY, guideCol, 1f);

        int count = _points.Count;
        if (count == 0) return;

        long maxSec = 0;
        for (int i = 0; i < count; i++)
        {
            if (_points[i].Seconds > maxSec) maxSec = _points[i].Seconds;
        }
        float safeMax = MathF.Max(1f, maxSec);

        float slotW = plotW / count;
        float barW = count <= 7
            ? Math.Clamp(slotW * 0.36f, 10f, 22f)
            : Math.Clamp(slotW * 0.62f, 3f, 10f);

        Color softAccent = Color.FromArgb(168, _accentColor.R, _accentColor.G, _accentColor.B);
        using var fmt = new CanvasTextFormat
        {
            FontFamily = "Segoe UI Variable Text",
            FontSize = 10f,
            HorizontalAlignment = CanvasHorizontalAlignment.Center,
            VerticalAlignment = CanvasVerticalAlignment.Center,
        };

        for (int i = 0; i < count; i++)
        {
            var pt = _points[i];
            float cx = padX + (i + 0.5f) * slotW;
            float x = cx - barW * 0.5f;
            float r = MathF.Min(barW * 0.5f, 6f);

            if (pt.Seconds > 0)
            {
                float frac = Math.Clamp(pt.Seconds / safeMax, 0f, 1f);
                float barH = MathF.Max(6f, frac * (plotH - 4f));
                var rect = new Rect(x, baseY - barH, barW, barH);
                ds.FillRoundedRectangle(rect, r, r, pt.Seconds == maxSec ? _accentColor : softAccent);
            }
            else
            {
                var dotRect = new Rect(x, baseY - 3.5f, barW, 3.5f);
                ds.FillRoundedRectangle(dotRect, 1.75f, 1.75f, emptyCol);
            }

            bool showLabel = count <= 7 || i == 0 || i == count / 2 || i == count - 1;
            if (showLabel)
            {
                float labelW = MathF.Max(34f, slotW);
                float lx = Math.Clamp(cx - labelW * 0.5f, 0f, MathF.Max(0f, w - labelW));
                ds.DrawText(pt.Label, new Rect(lx, baseY + 2f, labelW, labelH - 2f), labelCol, fmt);
            }
        }
    }
}
