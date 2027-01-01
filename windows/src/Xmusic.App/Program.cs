using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Velopack;
using WinRT;

namespace Xmusic.App;

public static class Program
{
    public static string CrashLogPath => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "Xmusic",
        "crash.log"
    );

    public static void LogCrash(string context, Exception ex)
    {
        try
        {
            string? dir = Path.GetDirectoryName(CrashLogPath);
            if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
            string entry = $"[{DateTimeOffset.Now:O}] {context}\n{ex}\n\n";
            File.AppendAllText(CrashLogPath, entry);
        }
        catch
        {
            // Ignore logging failures
        }
    }

    [STAThread]
    public static void Main(string[] args)
    {
        AppDomain.CurrentDomain.UnhandledException += (_, e) =>
        {
            if (e.ExceptionObject is Exception ex) LogCrash("AppDomain.UnhandledException", ex);
        };

        try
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
        catch (Exception ex)
        {
            LogCrash("Program.Main", ex);
            throw;
        }
    }
}
