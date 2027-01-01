using System.Diagnostics;
using System.Numerics;
using Microsoft.Graphics.Canvas.Brushes;
using Microsoft.Graphics.Canvas.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.UI;

namespace Xmusic.App.Visuals;

/// <summary>
/// GPU-accelerated Win2D 4-Orb drifting fluid background aligned with macOS FluidBg.metal.
/// Shares WinUI 3's Direct2D device (zero secondary D3D11 device, zero SwapChainPanel,
/// zero CompositionTarget.Rendering hooks) with draw-pending backpressure so it can never
/// stall or deadlock the UI thread.
/// </summary>
public sealed partial class FluidBgView : Grid
{
    private static readonly Color BaseColor = Color.FromArgb(255, 14, 22, 19);

    private readonly (byte R, byte G, byte B, byte A)[] _orbColors =
    [
        (76, 176, 125, 175),  // Primary Accent Orb
        (41, 112, 143, 160),  // Deep Teal
        (28, 79, 71, 178),    // Forest Slate
        (107, 184, 148, 122), // Soft Highlight
    ];

    public void SetAccentColor(byte r, byte g, byte b)
    {
        _orbColors[0] = (r, g, b, 175);
        _orbColors[3] = ((byte)Math.Min(255, r + 30), (byte)Math.Min(255, g + 16), (byte)Math.Min(255, b + 20), 125);
        if (_isVisible) RequestRedraw();
    }

    private readonly CanvasControl _canvas = new();
    private readonly Stopwatch _clock = Stopwatch.StartNew();

    private bool _isVisible;
    private bool _isPlaying;
    private bool _drawPending;
    private bool _loggedDrawError;
    private float _beatEnergy;

    public FluidBgView()
    {
        IsHitTestVisible = false;
        Children.Add(_canvas);
        _canvas.Draw += OnCanvasDraw;
        SizeChanged += (_, _) =>
        {
            if (_isVisible) RequestRedraw();
        };
        Unloaded += (_, _) =>
        {
            _isVisible = false;
            _drawPending = false;
            _canvas.RemoveFromVisualTree();
        };
    }

    public void SetState(bool isVisible, bool isPlaying)
    {
        _isVisible = isVisible;
        _isPlaying = isPlaying;
        if (_isVisible)
        {
            _drawPending = false;
            RequestRedraw();
        }
        else
        {
            _drawPending = false;
        }
    }

    public void AdvanceFrame(float bassEnergy)
    {
        if (!_isVisible)
        {
            _drawPending = false;
            return;
        }
        float clamped = Math.Clamp(bassEnergy, 0f, 1f);
        _beatEnergy += (clamped - _beatEnergy) * (clamped > _beatEnergy ? 0.30f : 0.12f);

        if (_isPlaying && !Motion.IsReduced)
        {
            RequestRedraw();
        }
    }

    private void RequestRedraw()
    {
        if (_drawPending) return;
        _drawPending = true;
        _canvas.Invalidate();
    }

    private void OnCanvasDraw(CanvasControl sender, CanvasDrawEventArgs args)
    {
        _drawPending = false;
        try
        {
            float w = (float)sender.ActualWidth;
            float h = (float)sender.ActualHeight;
            if (w <= 4 || h <= 4) return;

            var ds = args.DrawingSession;
            ds.Clear(BaseColor);

            float t = (float)_clock.Elapsed.TotalSeconds;
            float minDim = MathF.Min(w, h);
            float pulse = 1f + _beatEnergy * 0.14f;

            Span<(float Cx, float Cy, float Radius, int ColorIdx)> orbs =
            [
                (w * (0.28f + 0.14f * MathF.Sin(t * 0.23f)),        h * (0.30f + 0.12f * MathF.Cos(t * 0.19f)), minDim * 0.62f * pulse, 0),
                (w * (0.74f + 0.12f * MathF.Cos(t * 0.21f)),        h * (0.34f + 0.14f * MathF.Sin(t * 0.17f)), minDim * 0.58f * pulse, 1),
                (w * (0.36f + 0.15f * MathF.Sin(t * 0.15f + 1.8f)), h * (0.74f + 0.10f * MathF.Cos(t * 0.22f)), minDim * 0.60f,         2),
                (w * (0.72f + 0.11f * MathF.Cos(t * 0.18f + 0.9f)), h * (0.72f + 0.12f * MathF.Sin(t * 0.20f)), minDim * 0.54f,         3),
            ];

            foreach (var orb in orbs)
            {
                var (r, g, b, a) = _orbColors[orb.ColorIdx];
                CanvasGradientStop[] stops =
                [
                    new CanvasGradientStop { Position = 0.0f, Color = Color.FromArgb(a, r, g, b) },
                    new CanvasGradientStop { Position = 0.45f, Color = Color.FromArgb((byte)(a * 0.52f), r, g, b) },
                    new CanvasGradientStop { Position = 1.0f, Color = Color.FromArgb(0, r, g, b) },
                ];
                using var brush = new CanvasRadialGradientBrush(sender, stops)
                {
                    Center = new Vector2(orb.Cx, orb.Cy),
                    RadiusX = orb.Radius,
                    RadiusY = orb.Radius,
                };
                ds.FillCircle(orb.Cx, orb.Cy, orb.Radius, brush);
            }
        }
        catch (Exception ex)
        {
            if (!_loggedDrawError)
            {
                _loggedDrawError = true;
                Program.LogCrash("FluidBgView.OnCanvasDraw", ex);
            }
        }
    }
}
