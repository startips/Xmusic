using System.Numerics;
using Microsoft.UI.Composition;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Hosting;
using Windows.UI.ViewManagement;
using Xmusic.Core.Models;

namespace Xmusic.App.Visuals;

public readonly record struct SpringSpec(double PeriodSec, float DampingRatio);

/// <summary>
/// Central Windows.UI.Composition spring motion tokens aligned 1:1 with macOS Motion.swift.
/// Runs natively on the Windows DWM compositor thread for 120Hz+ smoothness.
/// </summary>
public static class Motion
{
    private static readonly UISettings UiSettings = new();
    private static volatile bool _animationsEnabled = ReadAnimationsEnabled();

    static Motion()
    {
        try
        {
            UiSettings.AnimationsEnabledChanged += (sender, _) => _animationsEnabled = sender.AnimationsEnabled;
        }
        catch
        {
            // Ignore if UISettings notifications are unavailable
        }
    }

    private static bool ReadAnimationsEnabled()
    {
        try { return UiSettings.AnimationsEnabled; }
        catch { return true; }
    }

    public static InterfaceMotion Style { get; private set; } = InterfaceMotion.Lively;
    public static bool IsReduced => !_animationsEnabled;
    public static bool IsLively => !IsReduced && Style == InterfaceMotion.Lively;

    public static void Apply(InterfaceMotion next) => Style = next;

    public static SpringSpec Press => Pick((0.11, 0.80f), (0.09, 0.90f));
    public static SpringSpec Pop => Pick((0.13, 0.82f), (0.10, 0.92f));
    public static SpringSpec Hover => Pick((0.11, 0.82f), (0.09, 0.90f));
    public static SpringSpec Glide => Pick((0.13, 0.85f), (0.10, 0.92f));
    public static SpringSpec Row => new(0.11, 0.88f);
    public static SpringSpec Breath => Pick((0.17, 0.84f), (0.13, 0.92f));
    public static SpringSpec Lyric => Pick((0.14, 0.86f), (0.11, 0.92f));
    public static SpringSpec CoverOpen => Pick((0.10, 0.94f), (0.08, 0.98f));
    public static SpringSpec CoverClose => Pick((0.09, 0.96f), (0.07, 0.98f));
    public static SpringSpec ContentIn => Pick((0.10, 0.92f), (0.08, 0.96f));
    public static SpringSpec PageGate => new(0.10, 0.94f);

    public static int CoverOpenDurationMs => IsReduced ? 0 : (Style == InterfaceMotion.Lively ? 190 : 140);
    public static int CoverCloseDurationMs => IsReduced ? 0 : (Style == InterfaceMotion.Lively ? 215 : 160);

    /// <summary>
    /// Smooth cubic-bezier flight for NowPlaying cover open/close so artwork arrives in lockstep
    /// with the overlay fade without trailing or snapping shut too abruptly.
    /// </summary>
    public static void AnimateCoverFlight(
        UIElement element,
        float fromScale,
        float toScale,
        Vector3 fromOffset,
        Vector3 toOffset,
        int durationMs)
    {
        ElementCompositionPreview.SetIsTranslationEnabled(element, true);
        var visual = ElementCompositionPreview.GetElementVisual(element);
        EnsureCenterPoint(element, visual);

        var targetScale = new Vector3(toScale, toScale, 1f);
        if (IsReduced || durationMs <= 0)
        {
            visual.Scale = targetScale;
            visual.Properties.InsertVector3("Translation", toOffset);
            return;
        }

        var compositor = visual.Compositor;
        var easeOut = compositor.CreateCubicBezierEasingFunction(new Vector2(0.22f, 1.0f), new Vector2(0.36f, 1.0f));
        var dur = TimeSpan.FromMilliseconds(durationMs);

        var scaleAnim = compositor.CreateVector3KeyFrameAnimation();
        scaleAnim.Duration = dur;
        scaleAnim.InsertKeyFrame(0f, new Vector3(fromScale, fromScale, 1f));
        scaleAnim.InsertKeyFrame(1f, targetScale, easeOut);
        visual.StartAnimation(nameof(Visual.Scale), scaleAnim);

        var transAnim = compositor.CreateVector3KeyFrameAnimation();
        transAnim.Duration = dur;
        transAnim.InsertKeyFrame(0f, fromOffset);
        transAnim.InsertKeyFrame(1f, toOffset, easeOut);
        visual.StartAnimation("Translation", transAnim);
    }

    private static SpringSpec Pick((double, float) lively, (double, float) calm)
    {
        var (period, damping) = Style == InterfaceMotion.Lively ? lively : calm;
        return new SpringSpec(period, damping);
    }

    public static float Scale(float value)
    {
        if (IsReduced) return 1f;
        return Style == InterfaceMotion.Lively ? value : 1f + (value - 1f) * 0.35f;
    }

    public static void AnimateScale(UIElement element, float targetScale, SpringSpec spec, TimeSpan? delay = null)
    {
        var visual = ElementCompositionPreview.GetElementVisual(element);
        EnsureCenterPoint(element, visual);
        var target = new Vector3(targetScale, targetScale, 1f);
        if (IsReduced)
        {
            visual.Scale = target;
            return;
        }
        var anim = visual.Compositor.CreateSpringVector3Animation();
        anim.Period = TimeSpan.FromSeconds(spec.PeriodSec);
        anim.DampingRatio = spec.DampingRatio;
        anim.FinalValue = target;
        if (delay is { } d && d > TimeSpan.Zero) anim.DelayTime = d;
        visual.StartAnimation(nameof(Visual.Scale), anim);
    }

    public static void AnimateTranslation(UIElement element, Vector3 targetOffset, SpringSpec spec, TimeSpan? delay = null)
    {
        ElementCompositionPreview.SetIsTranslationEnabled(element, true);
        var visual = ElementCompositionPreview.GetElementVisual(element);
        if (IsReduced)
        {
            visual.Properties.InsertVector3("Translation", targetOffset);
            return;
        }
        var anim = visual.Compositor.CreateSpringVector3Animation();
        anim.Period = TimeSpan.FromSeconds(spec.PeriodSec);
        anim.DampingRatio = spec.DampingRatio;
        anim.FinalValue = targetOffset;
        if (delay is { } d && d > TimeSpan.Zero) anim.DelayTime = d;
        visual.StartAnimation("Translation", anim);
    }

    public static void AnimateOpacity(UIElement element, float targetOpacity, int durationMs = 220, int delayMs = 0)
    {
        // Keep XAML UIElement.Opacity at 1.0 so it never multiplies the Composition handout visual to 0.
        if (element.Opacity < 1.0)
        {
            element.Opacity = 1.0;
        }
        var visual = ElementCompositionPreview.GetElementVisual(element);
        if (IsReduced)
        {
            visual.Opacity = targetOpacity;
            return;
        }
        var anim = visual.Compositor.CreateScalarKeyFrameAnimation();
        anim.Duration = TimeSpan.FromMilliseconds(durationMs);
        if (delayMs > 0) anim.DelayTime = TimeSpan.FromMilliseconds(delayMs);
        anim.InsertKeyFrame(1f, targetOpacity, visual.Compositor.CreateLinearEasingFunction());
        visual.StartAnimation(nameof(Visual.Opacity), anim);
    }

    /// <summary>
    /// Attaches macOS-equivalent BouncyButton squeeze-on-press and spring-on-release physics.
    /// </summary>
    public static void AttachBouncyPress(UIElement element, float pressedScale = 0.88f)
    {
        element.AddHandler(UIElement.PointerPressedEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler((s, _) =>
        {
            if (s is UIElement el && !IsReduced)
            {
                var visual = ElementCompositionPreview.GetElementVisual(el);
                EnsureCenterPoint(el, visual);
                var anim = visual.Compositor.CreateVector3KeyFrameAnimation();
                anim.Duration = TimeSpan.FromMilliseconds(50);
                float sc = Scale(pressedScale);
                anim.InsertKeyFrame(1f, new Vector3(sc, sc, 1f));
                visual.StartAnimation(nameof(Visual.Scale), anim);
            }
        }), handledEventsToo: true);

        void Release(object s, Microsoft.UI.Xaml.Input.PointerRoutedEventArgs _)
        {
            if (s is UIElement el)
            {
                AnimateScale(el, 1f, Press);
            }
        }

        element.AddHandler(UIElement.PointerReleasedEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler(Release), handledEventsToo: true);
        element.AddHandler(UIElement.PointerCaptureLostEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler(Release), handledEventsToo: true);
        element.AddHandler(UIElement.PointerCanceledEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler(Release), handledEventsToo: true);
    }

    /// <summary>
    /// JellyPill squash-and-stretch spring pulse on sidebar/tab activation.
    /// </summary>
    public static void AnimateJellyPill(UIElement element)
    {
        if (IsReduced) return;
        var visual = ElementCompositionPreview.GetElementVisual(element);
        EnsureCenterPoint(element, visual);
        var anim = visual.Compositor.CreateVector3KeyFrameAnimation();
        anim.Duration = TimeSpan.FromMilliseconds(115);
        anim.InsertKeyFrame(0.0f, new Vector3(1.00f, 1.00f, 1f));
        anim.InsertKeyFrame(0.35f, new Vector3(Scale(1.035f), Scale(0.96f), 1f));
        anim.InsertKeyFrame(0.70f, new Vector3(Scale(0.992f), Scale(1.015f), 1f));
        anim.InsertKeyFrame(1.0f, new Vector3(1.00f, 1.00f, 1f));
        visual.StartAnimation(nameof(Visual.Scale), anim);
    }

    /// <summary>
    /// EntranceGate: crisp, ultra-snappy entrance when switching content pages.
    /// </summary>
    public static void AnimateEntranceGate(UIElement page)
    {
        ElementCompositionPreview.SetIsTranslationEnabled(page, true);
        var visual = ElementCompositionPreview.GetElementVisual(page);
        if (IsReduced)
        {
            visual.Opacity = 1f;
            visual.Properties.InsertVector3("Translation", Vector3.Zero);
            return;
        }
        if (Style == InterfaceMotion.Calm)
        {
            visual.Opacity = 0.65f;
            visual.Properties.InsertVector3("Translation", Vector3.Zero);
            AnimateOpacity(page, 1f, durationMs: 50);
            return;
        }
        visual.Opacity = 0.45f;
        AnimateOpacity(page, 1f, durationMs: 58);

        var compositor = visual.Compositor;
        var easeOut = compositor.CreateCubicBezierEasingFunction(new Vector2(0.16f, 1.0f), new Vector2(0.30f, 1.0f));
        var transAnim = compositor.CreateVector3KeyFrameAnimation();
        transAnim.Duration = TimeSpan.FromMilliseconds(85);
        transAnim.InsertKeyFrame(0f, new Vector3(0f, 5f, 0f));
        transAnim.InsertKeyFrame(1f, Vector3.Zero, easeOut);
        visual.StartAnimation("Translation", transAnim);
    }

    /// <summary>
    /// LikeBurst: 8 radial Composition SpriteVisual star particles + 3-stage heart scale spring.
    /// Runs 100% on the DWM compositor thread with zero XAML layout cost.
    /// </summary>
    public static void AnimateLikeBurst(UIElement anchor)
    {
        if (IsReduced) return;
        var visual = ElementCompositionPreview.GetElementVisual(anchor);
        EnsureCenterPoint(anchor, visual);

        var heartAnim = visual.Compositor.CreateVector3KeyFrameAnimation();
        heartAnim.Duration = TimeSpan.FromMilliseconds(230);
        heartAnim.InsertKeyFrame(0.0f, new Vector3(1.0f, 1.0f, 1f));
        heartAnim.InsertKeyFrame(0.28f, new Vector3(0.78f, 0.78f, 1f));
        heartAnim.InsertKeyFrame(0.62f, new Vector3(Scale(1.26f), Scale(1.26f), 1f));
        heartAnim.InsertKeyFrame(1.0f, new Vector3(1.0f, 1.0f, 1f));
        visual.StartAnimation(nameof(Visual.Scale), heartAnim);

        try
        {
            var compositor = visual.Compositor;
            var container = compositor.CreateContainerVisual();
            float cx = anchor is FrameworkElement fe && fe.ActualWidth > 0 ? (float)(fe.ActualWidth * 0.5) : 15f;
            float cy = anchor is FrameworkElement fe2 && fe2.ActualHeight > 0 ? (float)(fe2.ActualHeight * 0.5) : 15f;
            container.Offset = new Vector3(cx, cy, 0f);

            var brush = compositor.CreateColorBrush(Windows.UI.Color.FromArgb(255, 0xE5, 0x48, 0x4D));
            for (int i = 0; i < 8; i++)
            {
                float angle = i * MathF.PI * 0.25f;
                float dist = (i % 2 == 0) ? 20f : 14f;
                var dot = compositor.CreateSpriteVisual();
                dot.Size = new Vector2(4f, 4f);
                dot.Brush = brush;
                dot.Offset = new Vector3(-2f, -2f, 0f);

                var move = compositor.CreateVector3KeyFrameAnimation();
                move.Duration = TimeSpan.FromMilliseconds(230);
                move.InsertKeyFrame(1f, new Vector3(MathF.Cos(angle) * dist - 2f, MathF.Sin(angle) * dist - 2f, 0f));

                var fade = compositor.CreateScalarKeyFrameAnimation();
                fade.Duration = TimeSpan.FromMilliseconds(230);
                fade.InsertKeyFrame(0f, 1f);
                fade.InsertKeyFrame(0.65f, 0.9f);
                fade.InsertKeyFrame(1f, 0f);

                dot.StartAnimation(nameof(Visual.Offset), move);
                dot.StartAnimation(nameof(Visual.Opacity), fade);
                container.Children.InsertAtTop(dot);
            }

            ElementCompositionPreview.SetElementChildVisual(anchor, container);
        }
        catch
        {
            // Ignore particle visual failures on unsupported drivers
        }
    }

    private static void EnsureCenterPoint(UIElement element, Visual visual)
    {
        if (element is FrameworkElement fe && fe.ActualWidth > 0 && fe.ActualHeight > 0)
        {
            visual.CenterPoint = new Vector3((float)(fe.ActualWidth * 0.5), (float)(fe.ActualHeight * 0.5), 0f);
        }
    }
}
