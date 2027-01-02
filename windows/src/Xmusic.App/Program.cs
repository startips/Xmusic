using System.Text;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Velopack;
using WinRT;

namespace Xmusic.App;

public sealed record AppLogEntry(
    DateTimeOffset Timestamp,
    string Level,
    string Category,
    string Message
);

public static class Program
{
    private static readonly object LogLock = new();
    private const long MaxAppLogBytes = 1024 * 1024;
    private const int MaxInMemoryLogs = 600;
    private static readonly Queue<AppLogEntry> RecentLogs = new(MaxInMemoryLogs);

    public static event Action? LogsUpdated;

    public static string AppDataDir => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "Xmusic"
    );

    public static string CrashLogPath => Path.Combine(AppDataDir, "crash.log");
    public static string AppLogPath => Path.Combine(AppDataDir, "app.log");

    public static void LogInfo(string category, string message) =>
        WriteLog("INFO", category, message);

    public static void LogWarn(string category, string message) =>
        WriteLog("WARN", category, message);

    public static void LogCrash(string context, Exception ex)
    {
        try
        {
            var now = DateTimeOffset.Now;
            string summary = $"{ex.GetType().Name}: {ex.Message}";
            lock (LogLock)
            {
                Directory.CreateDirectory(AppDataDir);
                string entry = $"[{now:O}] {context}\n{ex}\n\n";
                File.AppendAllText(CrashLogPath, entry);
                AppendDiskLineLocked($"[{now:O}] [ERROR] [{context}] {summary}");
                EnqueueMemoryLocked(new AppLogEntry(now, "ERROR", context, summary));
            }
            LogsUpdated?.Invoke();
        }
        catch
        {
            // Ignore logging failures
        }
    }

    private static void WriteLog(string level, string category, string message)
    {
        try
        {
            var now = DateTimeOffset.Now;
            lock (LogLock)
            {
                Directory.CreateDirectory(AppDataDir);
                AppendDiskLineLocked($"[{now:O}] [{level}] [{category}] {message}");
                EnqueueMemoryLocked(new AppLogEntry(now, level, category, message));
            }
            LogsUpdated?.Invoke();
        }
        catch
        {
            // Ignore logging failures
        }
    }

    private static void EnqueueMemoryLocked(AppLogEntry entry)
    {
        while (RecentLogs.Count >= MaxInMemoryLogs)
        {
            RecentLogs.Dequeue();
        }
        RecentLogs.Enqueue(entry);
    }

    private static void AppendDiskLineLocked(string line)
    {
        if (File.Exists(AppLogPath) && new FileInfo(AppLogPath).Length > MaxAppLogBytes)
        {
            string prev = AppLogPath + ".prev";
            File.Move(AppLogPath, prev, overwrite: true);
        }
        File.AppendAllText(AppLogPath, line + "\n");
    }

    public static IReadOnlyList<AppLogEntry> GetRecentLogs()
    {
        lock (LogLock)
        {
            return RecentLogs.ToList();
        }
    }

    public static long GetLogFileSizeBytes()
    {
        try
        {
            long total = 0;
            if (File.Exists(AppLogPath)) total += new FileInfo(AppLogPath).Length;
            if (File.Exists(CrashLogPath)) total += new FileInfo(CrashLogPath).Length;
            return total;
        }
        catch
        {
            return 0;
        }
    }

    public static string ExportFullLogsText()
    {
        var sb = new StringBuilder();
        sb.AppendLine($"=== Xmusic for Windows Diagnostic Logs ({DateTimeOffset.Now:O}) ===");
        sb.AppendLine($"OS: {Environment.OSVersion} | x64={Environment.Is64BitProcess} | DataDir={AppDataDir}");
        sb.AppendLine();
        lock (LogLock)
        {
            try
            {
                if (File.Exists(AppLogPath))
                {
                    sb.AppendLine("--- app.log ---");
                    sb.AppendLine(File.ReadAllText(AppLogPath));
                }
                if (File.Exists(CrashLogPath))
                {
                    sb.AppendLine("--- crash.log ---");
                    sb.AppendLine(File.ReadAllText(CrashLogPath));
                }
            }
            catch (Exception ex)
            {
                sb.AppendLine($"[Failed to read disk logs: {ex.Message}]");
            }
        }
        return sb.ToString();
    }

    public static void ClearLogs()
    {
        lock (LogLock)
        {
            RecentLogs.Clear();
            try { if (File.Exists(AppLogPath)) File.WriteAllText(AppLogPath, string.Empty); } catch { }
            try { if (File.Exists(AppLogPath + ".prev")) File.Delete(AppLogPath + ".prev"); } catch { }
            try { if (File.Exists(CrashLogPath)) File.Delete(CrashLogPath); } catch { }
        }
        LogsUpdated?.Invoke();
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
