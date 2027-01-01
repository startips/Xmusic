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

    public static SpringSpec Press => Pick((0.30, 0.50f), (0.22, 0.80f));
    public static SpringSpec Pop => Pick((0.36, 0.62f), (0.28, 0.84f));
    public static SpringSpec Hover => Pick((0.28, 0.65f), (0.22, 0.80f));
    public static SpringSpec Glide => Pick((0.36, 0.70f), (0.28, 0.84f));
    public static SpringSpec Row => new(0.24, 0.80f);
    public static SpringSpec Breath => Pick((0.50, 0.58f), (0.45, 0.82f));
    public static SpringSpec Lyric => Pick((0.44, 0.64f), (0.42, 0.90f));
    public static SpringSpec CoverOpen => Pick((0.46, 0.80f), (0.40, 0.94f));
    public static SpringSpec CoverClose => Pick((0.40, 0.88f), (0.36, 0.96f));
    public static SpringSpec ContentIn => Pick((0.42, 0.82f), (0.38, 0.94f));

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
                anim.Duration = TimeSpan.FromMilliseconds(80);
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

    private static void EnsureCenterPoint(UIElement element, Visual visual)
    {
        if (element is FrameworkElement fe && fe.ActualWidth > 0 && fe.ActualHeight > 0)
        {
            visual.CenterPoint = new Vector3((float)(fe.ActualWidth * 0.5), (float)(fe.ActualHeight * 0.5), 0f);
        }
    }
}
