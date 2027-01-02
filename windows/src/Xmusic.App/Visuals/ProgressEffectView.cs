using System.Diagnostics;
using System.Numerics;
using Microsoft.Graphics.Canvas.Geometry;
using Microsoft.Graphics.Canvas.UI.Xaml;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.UI;
using Xmusic.Core.Models;
using Xmusic.Core.Playback;

namespace Xmusic.App.Visuals;

/// <summary>
/// Win2D music-reactive progress bar aligned with macOS ProgressEffectView.swift:
/// - Wave (liquid bass-reactive sine wave), Bars (spectrum capsules), Off (sleek static bar)
/// - Smoothly blends back to static bar on hover/drag/pause/Reduce Motion (0.28s)
/// - Driven externally by MainWindow's coalesced UI timer (never hooked to CompositionTarget.Rendering)
///   with draw-pending backpressure so Win2D CanvasControl can never saturate the UI thread.
/// </summary>
public sealed partial class ProgressEffectView : Grid
{
    private readonly CanvasControl _canvas = new();
    private readonly Stopwatch _clock = Stopwatch.StartNew();
    private readonly double[] _smoothedBands = new double[AudioSpectrumAnalyzer.BandCount];
    private readonly double[] _bandAverages = new double[AudioSpectrumAnalyzer.BandCount];
    private CanvasStrokeStyle? _waveStrokeStyle;

    private double _progress;
    private double? _hoverRatio;
    private bool _isPlaying;
    private bool _isHovered;
    private bool _isDragging;
    private bool _isVisible = true;
    private bool _drawPending;
    private bool _loggedDrawError;
    private float _effectBlend;
    private double _bassAverage;
    private double _smoothedAmplitude;
    private double _phase;
    private double _lastStepSec;

    public ProgressEffect Effect { get; set; } = ProgressEffect.Wave;
    public float ScaleMultiplier { get; set; } = 1.0f;
    public Color AccentColor { get; set; } = Color.FromArgb(255, 0x4D, 0xAF, 0x7C);
    public Color TrackColor { get; set; } = Color.FromArgb(56, 255, 255, 255);

    public event Action<double>? SeekRequested;
    /// <summary>Fires on hover/scrub with (isActive, ratio01, localX) for floating time tooltips.</summary>
    public event Action<bool, double, double>? HoverPreviewChanged;

    public ProgressEffectView()
    {
        MinHeight = 16;
        Background = new SolidColorBrush(Color.FromArgb(0, 0, 0, 0));
        Children.Add(_canvas);

        _canvas.Draw += OnCanvasDraw;
        Unloaded += (_, _) =>
        {
            _waveStrokeStyle?.Dispose();
            _waveStrokeStyle = null;
            _canvas.RemoveFromVisualTree();
        };

        PointerEntered += OnBarPointerEntered;
        PointerExited += OnBarPointerExited;
        PointerPressed += OnBarPointerPressed;
        PointerMoved += OnBarPointerMoved;
        PointerReleased += OnBarPointerReleased;
        PointerCanceled += (_, _) =>
        {
            _isDragging = false;
            _isHovered = false;
            _hoverRatio = null;
            HoverPreviewChanged?.Invoke(false, _progress, 0);
            RequestRedraw();
        };
    }

    public void UpdateState(double progress01, bool isPlaying, bool isVisible, ReadOnlySpan<float> spectrumBands, float bass)
    {
        if (!_isDragging)
        {
            _progress = Math.Clamp(progress01, 0.0, 1.0);
        }
        _isPlaying = isPlaying;
        _isVisible = isVisible;

        double now = _clock.Elapsed.TotalSeconds;
        double dt = _lastStepSec > 0 ? Math.Clamp(now - _lastStepSec, 0.0, 0.08) : 0.033;
        _lastStepSec = now;

        bool active = _isVisible && _isPlaying && !_isHovered && !_isDragging && Effect != ProgressEffect.Off && !Motion.IsReduced;
        float targetBlend = active ? 1f : 0f;
        float blendStep = (float)(1.0 - Math.Exp(-dt * (active ? 10.0 : 12.0)));
        _effectBlend += (targetBlend - _effectBlend) * blendStep;
        if (MathF.Abs(_effectBlend - targetBlend) < 0.01f) _effectBlend = targetBlend;

        // Smooth frame-rate-independent motion with lively music-reactive amplitude
        double clampedBass = Math.Clamp(bass, 0.0, 1.0);
        double averaging = 1.0 - Math.Exp(-dt * 1.4);
        _bassAverage += (clampedBass - _bassAverage) * averaging;
        double beat = Math.Clamp((clampedBass - _bassAverage) * 3.4, 0.0, 1.0);

        double targetAmp = active
            ? Math.Clamp(0.28 + 0.44 * clampedBass + 0.56 * beat, 0.0, 1.0)
            : 0.0;
        double ampRate = targetAmp > _smoothedAmplitude ? 12.0 : 5.0;
        _smoothedAmplitude += (targetAmp - _smoothedAmplitude) * (1.0 - Math.Exp(-dt * ampRate));

        double speed = 1.0 + 0.55 * clampedBass;
        if (active || _effectBlend > 0.01f)
        {
            _phase += dt * 3.8 * speed;
        }

        double attack = 1.0 - Math.Exp(-dt * 26.0);
        double release = 1.0 - Math.Exp(-dt * 8.5);
        int count = Math.Min(spectrumBands.Length, _smoothedBands.Length);
        for (int i = 0; i < count; i++)
        {
            double tilt = 1.0 + 0.55 * i / Math.Max(1, count - 1);
            double value = Math.Clamp(spectrumBands[i] * tilt, 0.0, 1.0);
            _bandAverages[i] += (value - _bandAverages[i]) * averaging;
            double shaped = active
                ? Math.Clamp(0.24 + 0.68 * Math.Pow(value, 1.35) + 1.55 * Math.Max(0.0, value - _bandAverages[i]), 0.0, 1.0)
                : 0.0;
            double delta = shaped - _smoothedBands[i];
            _smoothedBands[i] += delta * (delta > 0 ? attack : release);
        }

        if (_isVisible)
        {
            RequestRedraw();
        }
        else
        {
            _drawPending = false;
        }
    }

    public void ForceRedraw()
    {
        _drawPending = false;
        if (_isVisible) RequestRedraw();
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
            float midY = h * 0.5f;
            float scale = ScaleMultiplier;
            float lineWidth = (_isHovered || _isDragging ? 3.4f : 2.5f) * scale;
            float halfT = lineWidth * 0.5f;
            float headRadius = (_isDragging ? 4.8f : (_isHovered ? 4.0f : 3.0f)) * scale;
            float startX = MathF.Max(headRadius, halfT + 1f);
            float endX = MathF.Max(startX + 1f, w - startX);
            float headX = startX + (endX - startX) * (float)_progress;

            if (_effectBlend <= 0.02f || Effect == ProgressEffect.Off)
            {
                ds.FillRoundedRectangle(startX, midY - halfT, endX - startX, lineWidth, halfT, halfT, TrackColor);
                if (_hoverRatio is { } hr && !_isDragging)
                {
                    float hoverW = MathF.Max(0f, (endX - startX) * (float)hr);
                    if (hoverW > 0.5f)
                    {
                        var ghostColor = Color.FromArgb(60, AccentColor.R, AccentColor.G, AccentColor.B);
                        ds.FillRoundedRectangle(startX, midY - halfT, hoverW, lineWidth, halfT, halfT, ghostColor);
                    }
                }
                float fillW = MathF.Max(0f, headX - startX);
                if (fillW > 0.5f)
                {
                    ds.FillRoundedRectangle(startX, midY - halfT, fillW, lineWidth, halfT, halfT, AccentColor);
                }
                if (_isHovered || _isDragging)
                {
                    ds.FillCircle(new Vector2(headX, midY), headRadius, AccentColor);
                }
            }
            else if (Effect == ProgressEffect.Wave)
            {
                // Draw remaining inactive rail cleanly to the right of the playhead (matching macOS)
                float railStart = headX + headRadius + lineWidth;
                if (railStart < endX)
                {
                    ds.FillRoundedRectangle(railStart, midY - halfT, endX - railStart, lineWidth, halfT, halfT, TrackColor);
                }

                // Lively music-reactive wave amplitude bounded cleanly inside canvas height
                float safeMaxAmp = MathF.Max(1.5f, (h - lineWidth) * 0.43f);
                float maxAmplitude = MathF.Min(4.8f * scale, safeMaxAmp);
                float amplitude = maxAmplitude * (float)_smoothedAmplitude * _effectBlend;
                double wavelength = 28.0 * scale;
                double k = (2.0 * Math.PI) / wavelength;
                float fillW = headX - startX;

                if (fillW > 1f)
                {
                    _waveStrokeStyle ??= new CanvasStrokeStyle
                    {
                        StartCap = CanvasCapStyle.Round,
                        EndCap = CanvasCapStyle.Round,
                        LineJoin = CanvasLineJoin.Round,
                    };

                    using var pb = new CanvasPathBuilder(sender);
                    pb.BeginFigure(startX, midY);
                    int steps = Math.Clamp((int)(fillW / 3.5f), 10, 128);
                    float edgeIn = 14f * scale;
                    float edgeOut = 18f * scale;

                    for (int i = 1; i < steps; i++)
                    {
                        float x = startX + fillW * i / steps;
                        float edge = MathF.Min(1f, MathF.Min((x - startX) / edgeIn, (headX - x) / edgeOut));
                        edge = MathF.Max(0f, edge);
                        float envelope = edge * edge * (3f - 2f * edge);
                        double theta = x * k - _phase;
                        double shape = 0.78 * Math.Sin(theta) + 0.22 * Math.Sin(theta * 0.57 + 1.1);
                        float y = midY + amplitude * envelope * (float)shape;
                        pb.AddLine(x, y);
                    }
                    pb.AddLine(headX, midY);
                    pb.EndFigure(CanvasFigureLoop.Open);

                    using var geo = CanvasGeometry.CreatePath(pb);
                    ds.DrawGeometry(geo, AccentColor, lineWidth, _waveStrokeStyle);
                }

                ds.FillCircle(new Vector2(headX, midY), headRadius, AccentColor);
            }
            else // ProgressEffect.Bars (mirrored spectrum capsules matching macOS)
            {
                float targetPitch = scale > 1.2f ? 6.5f : 5.0f;
                float barWidth = scale > 1.2f ? 3.2f : 2.5f;
                float usableW = MathF.Max(1f, endX - startX);
                int count = Math.Max(8, (int)(usableW / targetPitch));
                float pitch = usableW / count;
                float maxHeight = MathF.Max(barWidth + 2f, MathF.Min(h - 1.5f, 15.0f * scale));
                float r = barWidth * 0.5f;

                for (int i = 0; i < count; i++)
                {
                    float cx = startX + pitch * (i + 0.5f);
                    double dist = Math.Abs(2.0 * (i + 0.5) / count - 1.0); // 0 = bass center, 1 = treble edges
                    double idxPos = Math.Clamp(dist, 0.0, 1.0) * (_smoothedBands.Length - 1);
                    int lo = (int)idxPos;
                    int hi = Math.Min(lo + 1, _smoothedBands.Length - 1);
                    double frac = idxPos - lo;
                    double level = _smoothedBands[lo] + (_smoothedBands[hi] - _smoothedBands[lo]) * frac;

                    float barH = barWidth + (maxHeight - barWidth) * (float)level * _effectBlend;
                    var color = cx <= headX ? AccentColor : TrackColor;
                    ds.FillRoundedRectangle(cx - r, midY - barH * 0.5f, barWidth, barH, r, r, color);
                }

                if (_isHovered || _isDragging)
                {
                    ds.FillCircle(new Vector2(headX, midY), headRadius, AccentColor);
                }
            }
        }
        catch (Exception ex)
        {
            if (!_loggedDrawError)
            {
                _loggedDrawError = true;
                Program.LogCrash("ProgressEffectView.OnCanvasDraw", ex);
            }
        }
    }

    private void OnBarPointerEntered(object sender, PointerRoutedEventArgs e)
    {
        _isHovered = true;
        UpdateHoverPreview(e);
        RequestRedraw();
    }

    private void OnBarPointerExited(object sender, PointerRoutedEventArgs e)
    {
        _isHovered = false;
        if (!_isDragging)
        {
            _hoverRatio = null;
            HoverPreviewChanged?.Invoke(false, _progress, 0);
        }
        RequestRedraw();
    }

    private void OnBarPointerPressed(object sender, PointerRoutedEventArgs e)
    {
        _isDragging = true;
        CapturePointer(e.Pointer);
        UpdateScrubFromPointer(e);
    }

    private void OnBarPointerMoved(object sender, PointerRoutedEventArgs e)
    {
        if (_isDragging)
        {
            UpdateScrubFromPointer(e);
        }
        else if (_isHovered)
        {
            UpdateHoverPreview(e);
            RequestRedraw();
        }
    }

    private void OnBarPointerReleased(object sender, PointerRoutedEventArgs e)
    {
        if (!_isDragging) return;
        UpdateScrubFromPointer(e);
        _isDragging = false;
        ReleasePointerCapture(e.Pointer);
        SeekRequested?.Invoke(_progress);
        if (!_isHovered)
        {
            _hoverRatio = null;
            HoverPreviewChanged?.Invoke(false, _progress, 0);
        }
    }

    private double ComputePointerRatio(PointerRoutedEventArgs e, out double localX)
    {
        float pad = 4f * ScaleMultiplier;
        double usable = Math.Max(1.0, ActualWidth - pad * 2.0);
        localX = e.GetCurrentPoint(this).Position.X;
        return Math.Clamp((localX - pad) / usable, 0.0, 1.0);
    }

    private void UpdateHoverPreview(PointerRoutedEventArgs e)
    {
        double ratio = ComputePointerRatio(e, out double localX);
        _hoverRatio = ratio;
        HoverPreviewChanged?.Invoke(true, ratio, localX);
    }

    private void UpdateScrubFromPointer(PointerRoutedEventArgs e)
    {
        double ratio = ComputePointerRatio(e, out double localX);
        _progress = ratio;
        _hoverRatio = ratio;
        HoverPreviewChanged?.Invoke(true, ratio, localX);
        RequestRedraw();
    }
}
