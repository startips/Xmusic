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
/// - Capped at 60fps outside XAML layout pass; halts automatically when hidden or paused.
/// </summary>
public sealed partial class ProgressEffectView : Grid
{
    private readonly CanvasControl _canvas = new();
    private readonly Stopwatch _clock = Stopwatch.StartNew();
    private readonly float[] _smoothedBands = new float[AudioSpectrumAnalyzer.BandCount];

    private double _progress;
    private bool _isPlaying;
    private bool _isHovered;
    private bool _isDragging;
    private bool _isVisible = true;
    private bool _renderingHooked;
    private float _effectBlend;
    private float _bassLevel;
    private double _lastFrameSec;

    public ProgressEffect Effect { get; set; } = ProgressEffect.Wave;
    public float ScaleMultiplier { get; set; } = 1.0f;
    public Color AccentColor { get; set; } = Color.FromArgb(255, 0x4D, 0xAF, 0x7C);
    public Color TrackColor { get; set; } = Color.FromArgb(56, 255, 255, 255);

    public event Action<double>? SeekRequested;

    public ProgressEffectView()
    {
        MinHeight = 16;
        Background = new SolidColorBrush(Color.FromArgb(0, 0, 0, 0));
        Children.Add(_canvas);

        _canvas.Draw += OnCanvasDraw;
        Loaded += (_, _) => UpdateLoop();
        Unloaded += (_, _) =>
        {
            UnhookLoop();
            _canvas.RemoveFromVisualTree();
        };

        PointerEntered += (_, _) => { _isHovered = true; _canvas.Invalidate(); };
        PointerExited += (_, _) => { _isHovered = false; _canvas.Invalidate(); };
        PointerPressed += OnBarPointerPressed;
        PointerMoved += OnBarPointerMoved;
        PointerReleased += OnBarPointerReleased;
        PointerCanceled += (_, _) => { _isDragging = false; };
    }

    public void UpdateState(double progress01, bool isPlaying, bool isVisible, ReadOnlySpan<float> spectrumBands, float bass)
    {
        if (!_isDragging)
        {
            _progress = Math.Clamp(progress01, 0.0, 1.0);
        }
        _isPlaying = isPlaying;
        _isVisible = isVisible;
        _bassLevel = Math.Clamp(bass, 0f, 1f);

        int count = Math.Min(spectrumBands.Length, _smoothedBands.Length);
        for (int i = 0; i < count; i++)
        {
            float target = spectrumBands[i];
            float delta = target - _smoothedBands[i];
            _smoothedBands[i] += delta * (delta > 0 ? 0.45f : 0.16f);
        }

        UpdateLoop();
        if (_isVisible) _canvas.Invalidate();
    }

    private void UpdateLoop()
    {
        bool needAnim = _isVisible && (_isPlaying || _effectBlend > 0.01f) && Effect != ProgressEffect.Off && !Motion.IsReduced;
        if (needAnim && !_renderingHooked)
        {
            _lastFrameSec = _clock.Elapsed.TotalSeconds;
            CompositionTarget.Rendering += OnRenderTick;
            _renderingHooked = true;
        }
        else if (!needAnim && _renderingHooked)
        {
            UnhookLoop();
        }
    }

    private void UnhookLoop()
    {
        if (_renderingHooked)
        {
            CompositionTarget.Rendering -= OnRenderTick;
            _renderingHooked = false;
        }
    }

    private void OnRenderTick(object? sender, object e)
    {
        double now = _clock.Elapsed.TotalSeconds;
        double dt = now - _lastFrameSec;
        if (dt < 1.0 / 62.0) return; // Cap at ~60fps
        _lastFrameSec = now;

        bool active = _isVisible && _isPlaying && !_isHovered && !_isDragging && Effect != ProgressEffect.Off && !Motion.IsReduced;
        float targetBlend = active ? 1f : 0f;
        float step = (float)Math.Clamp(dt / 0.28, 0.0, 1.0);
        _effectBlend = _effectBlend + (targetBlend - _effectBlend) * Math.Min(1f, step * 2.5f);
        if (MathF.Abs(_effectBlend - targetBlend) < 0.01f) _effectBlend = targetBlend;

        _canvas.Invalidate();
        if (!active && _effectBlend <= 0.01f)
        {
            UnhookLoop();
        }
    }

    private void OnCanvasDraw(CanvasControl sender, CanvasDrawEventArgs args)
    {
        float w = (float)sender.ActualWidth;
        float h = (float)sender.ActualHeight;
        if (w <= 2 || h <= 2) return;

        var ds = args.DrawingSession;
        float midY = h * 0.5f;
        float pad = 4f * ScaleMultiplier;
        float usableW = MathF.Max(1f, w - pad * 2f);
        float fillX = pad + usableW * (float)_progress;

        float baseThickness = (_isHovered || _isDragging ? 4.8f : 3.0f) * ScaleMultiplier;
        float halfT = baseThickness * 0.5f;

        // Remaining inactive track
        ds.FillRoundedRectangle(pad, midY - halfT, usableW, baseThickness, halfT, halfT, TrackColor);

        if (_effectBlend <= 0.02f || Effect == ProgressEffect.Off)
        {
            float fillW = MathF.Max(0f, fillX - pad);
            if (fillW > 0.5f)
            {
                ds.FillRoundedRectangle(pad, midY - halfT, fillW, baseThickness, halfT, halfT, AccentColor);
            }
        }
        else if (Effect == ProgressEffect.Wave)
        {
            float t = (float)_clock.Elapsed.TotalSeconds;
            float amp = (2.1f + _bassLevel * 3.2f) * ScaleMultiplier * _effectBlend;
            float freq = 0.055f / MathF.Max(0.8f, ScaleMultiplier * 0.85f);
            float fillW = MathF.Max(0f, fillX - pad);

            if (fillW > 1f)
            {
                using var pb = new CanvasPathBuilder(sender);
                int steps = Math.Clamp((int)(fillW / 3f), 8, 180);
                for (int i = 0; i <= steps; i++)
                {
                    float frac = (float)i / steps;
                    float x = pad + fillW * frac;
                    float taper = MathF.Sin(MathF.Min(1f, frac * 6f) * MathF.PI * 0.5f)
                                  * MathF.Sin(MathF.Min(1f, (1f - frac) * 6f) * MathF.PI * 0.5f);
                    float y = midY + MathF.Sin(x * freq - t * 5.2f) * amp * taper;
                    if (i == 0) pb.BeginFigure(x, y);
                    else pb.AddLine(x, y);
                }
                pb.EndFigure(CanvasFigureLoop.Open);
                using var geo = CanvasGeometry.CreatePath(pb);
                using var stroke = new CanvasStrokeStyle
                {
                    StartCap = CanvasCapStyle.Round,
                    EndCap = CanvasCapStyle.Round,
                    LineJoin = CanvasLineJoin.Round,
                };
                ds.DrawGeometry(geo, AccentColor, baseThickness, stroke);
            }
        }
        else // ProgressEffect.Bars
        {
            float capsuleW = 3.0f * ScaleMultiplier;
            float gap = 2.4f * ScaleMultiplier;
            float pitch = capsuleW + gap;
            int barCount = Math.Max(1, (int)((fillX - pad) / pitch));
            float maxBarH = MathF.Min(h - 2f, 11f * ScaleMultiplier);

            for (int i = 0; i < barCount; i++)
            {
                float x = pad + i * pitch;
                int bandIdx = i * _smoothedBands.Length / Math.Max(1, (int)(usableW / pitch));
                bandIdx = Math.Clamp(bandIdx, 0, _smoothedBands.Length - 1);
                float energy = _smoothedBands[bandIdx];
                float barH = baseThickness + (maxBarH - baseThickness) * energy * _effectBlend;
                float r = capsuleW * 0.5f;
                ds.FillRoundedRectangle(x, midY - barH * 0.5f, capsuleW, barH, r, r, AccentColor);
            }
        }

        // Hover / scrub thumb
        if (_isHovered || _isDragging)
        {
            float thumbR = (_isDragging ? 6.0f : 4.8f) * ScaleMultiplier;
            ds.FillCircle(new Vector2(fillX, midY), thumbR, AccentColor);
        }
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
    }

    private void OnBarPointerReleased(object sender, PointerRoutedEventArgs e)
    {
        if (!_isDragging) return;
        UpdateScrubFromPointer(e);
        _isDragging = false;
        ReleasePointerCapture(e.Pointer);
        SeekRequested?.Invoke(_progress);
    }

    private void UpdateScrubFromPointer(PointerRoutedEventArgs e)
    {
        float pad = 4f * ScaleMultiplier;
        double usable = Math.Max(1.0, ActualWidth - pad * 2.0);
        double x = e.GetCurrentPoint(this).Position.X - pad;
        _progress = Math.Clamp(x / usable, 0.0, 1.0);
        _canvas.Invalidate();
    }
}
