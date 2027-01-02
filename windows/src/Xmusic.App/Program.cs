using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Velopack;
using WinRT;

namespace Xmusic.App;

public static class Program
{
    private static readonly object LogLock = new();
    private const long MaxAppLogBytes = 512 * 1024;

    public static string AppDataDir => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "Xmusic"
    );

    public static string CrashLogPath => Path.Combine(AppDataDir, "crash.log");
    public static string AppLogPath => Path.Combine(AppDataDir, "app.log");

    public static void LogInfo(string category, string message)
    {
        try
        {
            lock (LogLock)
            {
                Directory.CreateDirectory(AppDataDir);
                if (File.Exists(AppLogPath) && new FileInfo(AppLogPath).Length > MaxAppLogBytes)
                {
                    string prev = AppLogPath + ".prev";
                    File.Move(AppLogPath, prev, overwrite: true);
                }
                File.AppendAllText(AppLogPath, $"[{DateTimeOffset.Now:O}] [{category}] {message}\n");
            }
        }
        catch
        {
            // Ignore logging failures
        }
    }

    public static void LogCrash(string context, Exception ex)
    {
        try
        {
            lock (LogLock)
            {
                Directory.CreateDirectory(AppDataDir);
                string entry = $"[{DateTimeOffset.Now:O}] {context}\n{ex}\n\n";
                File.AppendAllText(CrashLogPath, entry);
                File.AppendAllText(AppLogPath, $"[{DateTimeOffset.Now:O}] [ERROR:{context}] {ex.GetType().Name}: {ex.Message}\n");
            }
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
            // A cached package may belong to a channel the user has since left.
            // Only the controller can authorize a restart or an install on quit.
            VelopackApp.Build().SetAutoApplyOnStartup(false).Run();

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
