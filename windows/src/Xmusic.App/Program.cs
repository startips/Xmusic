using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Velopack;
using WinRT;

namespace Xmusic.App;

public static class Program
{
    [STAThread]
    public static void Main(string[] args)
    {
        // Must execute before WinUI initialization so Velopack install/update/uninstall
        // hooks execute cleanly and exit without spawning the main window.
        VelopackApp.Build().Run();

        ComWrappersSupport.InitializeComWrappers();
        Application.Start(p =>
        {
            var context = new DispatcherQueueSynchronizationContext(
                DispatcherQueue.GetForCurrentThread());
            SynchronizationContext.SetSynchronizationContext(context);
            _ = new App();
        });
    }
}
