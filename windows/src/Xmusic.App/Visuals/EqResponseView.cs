using System.Numerics;
using Microsoft.Graphics.Canvas.Brushes;
using Microsoft.Graphics.Canvas.Geometry;
using Microsoft.Graphics.Canvas.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.UI;
using Xmusic.Core.Playback;

namespace Xmusic.App.Visuals;

/// <summary>
/// Live Win2D 5-band parametric EQ + Bass Boost frequency response visualizer (-15 dB .. +15 dB)
/// with soft gradient fill under the response curve and band anchor nodes.
/// </summary>
public sealed partial class EqResponseView : Grid
{
    private const int SampleCount = 128;
    private const double MinHz = 24.0;
    private const double MaxHz = 18_000.0;
    private const float DbRange = 16.5f;

    private readonly CanvasControl _canvas = new();
    private readonly float[] _curveDb = new float[SampleCount];
    private DspParameters _params = DspParameters.Flat;
    private Color _accentColor = Color.FromArgb(255, 0x45, 0xB8, 0x7F);
    private bool _isLightTheme;

    public EqResponseView()
    {
        Height = 96;
        IsHitTestVisible = false;
        Children.Add(_canvas);
        _canvas.Draw += OnCanvasDraw;
        SizeChanged += (_, _) => _canvas.Invalidate();
        Unloaded += (_, _) => _canvas.RemoveFromVisualTree();
    }

    public void UpdateCurve(DspParameters parameters, Color accentColor, bool isLightTheme)
    {
        _params = parameters;
        _accentColor = accentColor;
        _isLightTheme = isLightTheme;
        EqResponseCalculator.SampleResponseDb(parameters, _curveDb, MinHz, MaxHz);
        _canvas.Invalidate();
    }

    private void OnCanvasDraw(CanvasControl sender, CanvasDrawEventArgs args)
    {
        float w = (float)sender.ActualWidth;
        float h = (float)sender.ActualHeight;
        if (w <= 8 || h <= 8) return;

        var ds = args.DrawingSession;
        float padX = 12f;
        float padY = 12f;
        float plotW = MathF.Max(1f, w - padX * 2f);
        float plotH = MathF.Max(1f, h - padY * 2f);
        float midY = padY + plotH * 0.5f;

        Color gridCol = _isLightTheme
            ? Color.FromArgb(26, 0, 0, 0)
            : Color.FromArgb(28, 255, 255, 255);
        Color zeroCol = _isLightTheme
            ? Color.FromArgb(46, 0, 0, 0)
            : Color.FromArgb(52, 255, 255, 255);

        // Horizontal reference lines (+12 dB, 0 dB, -12 dB)
        float yPlus12 = DbToY(12f, midY, plotH);
        float yMinus12 = DbToY(-12f, midY, plotH);
        ds.DrawLine(padX, yPlus12, padX + plotW, yPlus12, gridCol, 1f);
        ds.DrawLine(padX, midY, padX + plotW, midY, zeroCol, 1f);
        ds.DrawLine(padX, yMinus12, padX + plotW, yMinus12, gridCol, 1f);

        Color strokeCol = _params.Enabled
            ? _accentColor
            : (_isLightTheme ? Color.FromArgb(90, 90, 100, 96) : Color.FromArgb(96, 180, 192, 186));

        // Build filled area under/over 0 dB baseline + smooth stroke path
        using (var fillBuilder = new CanvasPathBuilder(sender))
        using (var lineBuilder = new CanvasPathBuilder(sender))
        {
            float x0 = padX;
            float y0 = DbToY(_curveDb[0], midY, plotH);
            fillBuilder.BeginFigure(x0, midY);
            fillBuilder.AddLine(x0, y0);
            lineBuilder.BeginFigure(x0, y0);

            for (int i = 1; i < SampleCount; i++)
            {
                float x = padX + plotW * i / (SampleCount - 1);
                float y = DbToY(_curveDb[i], midY, plotH);
                fillBuilder.AddLine(x, y);
                lineBuilder.AddLine(x, y);
            }

            fillBuilder.AddLine(padX + plotW, midY);
            fillBuilder.EndFigure(CanvasFigureLoop.Closed);
            lineBuilder.EndFigure(CanvasFigureLoop.Open);

            if (_params.Enabled)
            {
                using var fillGeo = CanvasGeometry.CreatePath(fillBuilder);
                CanvasGradientStop[] stops =
                [
                    new CanvasGradientStop { Position = 0f, Color = Color.FromArgb(72, _accentColor.R, _accentColor.G, _accentColor.B) },
                    new CanvasGradientStop { Position = 0.5f, Color = Color.FromArgb(20, _accentColor.R, _accentColor.G, _accentColor.B) },
                    new CanvasGradientStop { Position = 1f, Color = Color.FromArgb(60, _accentColor.R, _accentColor.G, _accentColor.B) },
                ];
                using var grad = new CanvasLinearGradientBrush(sender, stops)
                {
                    StartPoint = new Vector2(0, padY),
                    EndPoint = new Vector2(0, padY + plotH),
                };
                ds.FillGeometry(fillGeo, grad);
            }

            using var lineGeo = CanvasGeometry.CreatePath(lineBuilder);
            using var strokeStyle = new CanvasStrokeStyle
            {
                StartCap = CanvasCapStyle.Round,
                EndCap = CanvasCapStyle.Round,
                LineJoin = CanvasLineJoin.Round,
            };
            ds.DrawGeometry(lineGeo, strokeCol, 2.2f, strokeStyle);
        }

        // Draw 5 band center-frequency anchor dots
        double logSpan = Math.Log(MaxHz / MinHz);
        ReadOnlySpan<int> bandGains = [_params.Band0Mb, _params.Band1Mb, _params.Band2Mb, _params.Band3Mb, _params.Band4Mb];
        for (int b = 0; b < 5; b++)
        {
            double t = Math.Log(XmusicDspEngine.CenterFrequenciesHz[b] / MinHz) / logSpan;
            float bx = padX + plotW * (float)Math.Clamp(t, 0.0, 1.0);
            int sampleIdx = Math.Clamp((int)Math.Round(t * (SampleCount - 1)), 0, SampleCount - 1);
            float by = DbToY(_curveDb[sampleIdx], midY, plotH);
            ds.FillCircle(bx, by, _params.Enabled && bandGains[b] != 0 ? 4.0f : 3.0f, strokeCol);
        }
    }

    private static float DbToY(float db, float midY, float plotH)
    {
        float norm = Math.Clamp(db / DbRange, -1f, 1f);
        return midY - norm * (plotH * 0.46f);
    }
}
