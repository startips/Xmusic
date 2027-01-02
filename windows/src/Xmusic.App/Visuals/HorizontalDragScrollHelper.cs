using Microsoft.UI.Input;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;

namespace Xmusic.App.Visuals;

/// <summary>
/// Enables smooth scrollbar-free horizontal navigation on overflow chip strips:
/// - Mouse wheel scrolls horizontally immediately when the strip overflows.
/// - Left mouse button drag pans horizontally once pointer movement exceeds 6 DIPs,
///   preserving normal clicks on child buttons when below the drag threshold.
/// </summary>
public static class HorizontalDragScrollHelper
{
    private const double DragThresholdDip = 6.0;

    public static void Attach(ScrollViewer? scrollViewer)
    {
        if (scrollViewer is null) return;

        bool pointerDown = false;
        bool isDragging = false;
        uint activePointerId = 0;
        double startX = 0;
        double startOffset = 0;

        scrollViewer.AddHandler(
            UIElement.PointerWheelChangedEvent,
            new PointerEventHandler((_, e) =>
            {
                if (scrollViewer.ScrollableWidth <= 0.5) return;
                var props = e.GetCurrentPoint(scrollViewer).Properties;
                int delta = props.MouseWheelDelta;
                if (delta == 0) return;

                double step = props.IsHorizontalMouseWheel ? delta * 0.85 : -delta * 0.85;
                double next = Math.Clamp(scrollViewer.HorizontalOffset + step, 0.0, scrollViewer.ScrollableWidth);
                scrollViewer.ChangeView(next, null, null, disableAnimation: true);
                e.Handled = true;
            }),
            handledEventsToo: true);

        scrollViewer.AddHandler(
            UIElement.PointerPressedEvent,
            new PointerEventHandler((_, e) =>
            {
                if (scrollViewer.ScrollableWidth <= 0.5) return;
                if (e.Pointer.PointerDeviceType != PointerDeviceType.Mouse) return;
                var point = e.GetCurrentPoint(scrollViewer);
                if (!point.Properties.IsLeftButtonPressed) return;

                pointerDown = true;
                isDragging = false;
                activePointerId = e.Pointer.PointerId;
                startX = point.Position.X;
                startOffset = scrollViewer.HorizontalOffset;
            }),
            handledEventsToo: true);

        scrollViewer.AddHandler(
            UIElement.PointerMovedEvent,
            new PointerEventHandler((_, e) =>
            {
                if (!pointerDown || e.Pointer.PointerId != activePointerId) return;
                var point = e.GetCurrentPoint(scrollViewer);
                if (!point.Properties.IsLeftButtonPressed)
                {
                    pointerDown = false;
                    isDragging = false;
                    scrollViewer.ReleasePointerCaptures();
                    return;
                }

                double dx = point.Position.X - startX;
                if (!isDragging && Math.Abs(dx) >= DragThresholdDip)
                {
                    isDragging = true;
                    scrollViewer.CapturePointer(e.Pointer);
                }

                if (isDragging)
                {
                    double next = Math.Clamp(startOffset - dx, 0.0, scrollViewer.ScrollableWidth);
                    scrollViewer.ChangeView(next, null, null, disableAnimation: true);
                    e.Handled = true;
                }
            }),
            handledEventsToo: true);

        void EndDrag(object _, PointerRoutedEventArgs e)
        {
            if (!pointerDown || e.Pointer.PointerId != activePointerId) return;
            bool wasDragging = isDragging;
            pointerDown = false;
            isDragging = false;
            scrollViewer.ReleasePointerCaptures();
            if (wasDragging)
            {
                e.Handled = true;
            }
        }

        scrollViewer.AddHandler(UIElement.PointerReleasedEvent, new PointerEventHandler(EndDrag), handledEventsToo: true);
        scrollViewer.AddHandler(UIElement.PointerCaptureLostEvent, new PointerEventHandler(EndDrag), handledEventsToo: true);
        scrollViewer.AddHandler(UIElement.PointerCanceledEvent, new PointerEventHandler(EndDrag), handledEventsToo: true);
    }
}
