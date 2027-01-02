using System.Diagnostics;
using System.Numerics;
using Microsoft.Graphics.Canvas.Brushes;
using Microsoft.Graphics.Canvas.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.UI;
using Xmusic.Core.Theme;

namespace Xmusic.App.Visuals;

/// <summary>
/// GPU-accelerated Win2D 4-Orb drifting fluid background aligned with macOS FluidBg.metal,
/// supporting smooth animated transitions across album-cover extracted palettes and theme seeds.
/// </summary>
public sealed partial class FluidBgView : Grid
{
    private static readonly byte[] OrbAlphas = [182, 152, 134, 114];

    private (float R, float G, float B) _curBase = (14f, 22f, 19f);
    private (float R, float G, float B) _tgtBase = (14f, 22f, 19f);

    private readonly (float R, float G, float B)[] _curOrbs =
    [
        (77f, 175f, 124f),
        (45f, 138f, 156f),
        (34f, 98f, 84f),
        (114f, 194f, 156f),
    ];

    private readonly (float R, float G, float B)[] _tgtOrbs =
    [
        (77f, 175f, 124f),
        (45f, 138f, 156f),
        (34f, 98f, 84f),
        (114f, 194f, 156f),
    ];

    private readonly CanvasControl _canvas = new();
    private readonly Stopwatch _clock = Stopwatch.StartNew();

    private bool _isVisible;
    private bool _isPlaying;
    private bool _drawPending;
    private bool _loggedDrawError;
    private bool _paletteTransitioning;
    private float _beatEnergy;
    private double _lastDrawSec;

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

    public void SetPalette(FluidOrbPalette palette, bool immediate = false)
    {
        _tgtBase = (palette.Base.R, palette.Base.G, palette.Base.B);
        _tgtOrbs[0] = (palette.Orb0.R, palette.Orb0.G, palette.Orb0.B);
        _tgtOrbs[1] = (palette.Orb1.R, palette.Orb1.G, palette.Orb1.B);
        _tgtOrbs[2] = (palette.Orb2.R, palette.Orb2.G, palette.Orb2.B);
        _tgtOrbs[3] = (palette.Orb3.R, palette.Orb3.G, palette.Orb3.B);

        if (immediate || Motion.IsReduced || !_isVisible)
        {
            _curBase = _tgtBase;
            Array.Copy(_tgtOrbs, _curOrbs, 4);
            _paletteTransitioning = false;
        }
        else
        {
            _paletteTransitioning = true;
        }

        if (_isVisible) RequestRedraw();
    }

    public void SetAccentColor(byte r, byte g, byte b) =>
        SetPalette(CoverPaletteCalculator.FromSeed(new RgbByte(r, g, b)));

    public void SetState(bool isVisible, bool isPlaying)
    {
        _isVisible = isVisible;
        _isPlaying = isPlaying;
        _drawPending = false;
        if (_isVisible)
        {
            RequestRedraw();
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

        if ((_isPlaying && !Motion.IsReduced) || _paletteTransitioning)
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

    private void StepPaletteBlend(float dt)
    {
        if (!_paletteTransitioning) return;
        float k = 1f - MathF.Exp(-dt * 4.5f);
        bool settled = true;

        _curBase = LerpRgb(_curBase, _tgtBase, k, ref settled);
        for (int i = 0; i < 4; i++)
        {
            _curOrbs[i] = LerpRgb(_curOrbs[i], _tgtOrbs[i], k, ref settled);
        }
        if (settled) _paletteTransitioning = false;
    }

    private static (float R, float G, float B) LerpRgb(
        (float R, float G, float B) cur,
        (float R, float G, float B) tgt,
        float k,
        ref bool settled)
    {
        float nr = cur.R + (tgt.R - cur.R) * k;
        float ng = cur.G + (tgt.G - cur.G) * k;
        float nb = cur.B + (tgt.B - cur.B) * k;
        if (MathF.Abs(nr - tgt.R) > 0.6f || MathF.Abs(ng - tgt.G) > 0.6f || MathF.Abs(nb - tgt.B) > 0.6f)
        {
            settled = false;
            return (nr, ng, nb);
        }
        return tgt;
    }

    private static Color ToColor((float R, float G, float B) rgb, byte alpha = 255) =>
        Color.FromArgb(
            alpha,
            (byte)Math.Clamp((int)MathF.Round(rgb.R), 0, 255),
            (byte)Math.Clamp((int)MathF.Round(rgb.G), 0, 255),
            (byte)Math.Clamp((int)MathF.Round(rgb.B), 0, 255)
        );

    private void OnCanvasDraw(CanvasControl sender, CanvasDrawEventArgs args)
    {
        _drawPending = false;
        try
        {
            float w = (float)sender.ActualWidth;
            float h = (float)sender.ActualHeight;
            if (w <= 4 || h <= 4) return;

            double nowSec = _clock.Elapsed.TotalSeconds;
            float dt = _lastDrawSec > 0 ? (float)Math.Clamp(nowSec - _lastDrawSec, 0.004, 0.1) : 0.033f;
            _lastDrawSec = nowSec;
            StepPaletteBlend(dt);

            var ds = args.DrawingSession;
            ds.Clear(ToColor(_curBase));

            float t = (float)nowSec;
            float minDim = MathF.Min(w, h);
            float pulse = 1f + _beatEnergy * 0.16f;

            Span<(float Cx, float Cy, float Radius, int ColorIdx)> orbs =
            [
                (w * (0.25f + 0.14f * MathF.Sin(t * 0.23f)),        h * (0.30f + 0.12f * MathF.Cos(t * 0.19f)), minDim * 0.66f * pulse, 0),
                (w * (0.76f + 0.12f * MathF.Cos(t * 0.21f)),        h * (0.32f + 0.14f * MathF.Sin(t * 0.17f)), minDim * 0.60f * pulse, 1),
                (w * (0.34f + 0.15f * MathF.Sin(t * 0.15f + 1.8f)), h * (0.76f + 0.10f * MathF.Cos(t * 0.22f)), minDim * 0.64f,         2),
                (w * (0.72f + 0.11f * MathF.Cos(t * 0.18f + 0.9f)), h * (0.72f + 0.12f * MathF.Sin(t * 0.20f)), minDim * 0.56f,         3),
            ];

            foreach (var orb in orbs)
            {
                var rgb = _curOrbs[orb.ColorIdx];
                byte a = OrbAlphas[orb.ColorIdx];
                CanvasGradientStop[] stops =
                [
                    new CanvasGradientStop { Position = 0.0f, Color = ToColor(rgb, a) },
                    new CanvasGradientStop { Position = 0.46f, Color = ToColor(rgb, (byte)(a * 0.50f)) },
                    new CanvasGradientStop { Position = 1.0f, Color = ToColor(rgb, 0) },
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
