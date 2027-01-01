using System.Collections.Concurrent;
using System.Net;
using System.Security.Cryptography;
using System.Text;

namespace Xmusic.Core.Playback;

/// <summary>
/// Dynamic disk LRU audio cache with active-file eviction protection and HTTP 4xx fast-fail,
/// aligned with macOS AudioStreamCache.
/// </summary>
public sealed class AudioStreamCache
{
    private static readonly HttpClient SharedHttp = new(new SocketsHttpHandler
    {
        PooledConnectionLifetime = TimeSpan.FromMinutes(5),
        AutomaticDecompression = DecompressionMethods.None,
    })
    {
        Timeout = TimeSpan.FromSeconds(45),
    };

    private static readonly HashSet<HttpStatusCode> FastFailStatuses =
    [
        HttpStatusCode.BadRequest,
        HttpStatusCode.Unauthorized,
        HttpStatusCode.Forbidden,
        HttpStatusCode.NotFound,
        HttpStatusCode.Gone,
        HttpStatusCode.RequestedRangeNotSatisfiable,
    ];

    private readonly string _cacheDir;
    private readonly ConcurrentDictionary<string, byte> _activeKeys = new(StringComparer.Ordinal);
    private readonly ConcurrentDictionary<string, Task<string>> _inFlight = new(StringComparer.Ordinal);
    private volatile int _maxSizeMb;

    public AudioStreamCache(string cacheDirectory, int maxSizeMb = 1024)
    {
        _cacheDir = cacheDirectory;
        _maxSizeMb = Math.Clamp(maxSizeMb, 0, 65_536);
        Directory.CreateDirectory(_cacheDir);
    }

    public void SetMaxSizeMb(int maxSizeMb)
    {
        _maxSizeMb = Math.Clamp(maxSizeMb, 0, 65_536);
        EvictIfNeeded();
    }

    public static string MakeKey(string trackId, string quality)
    {
        byte[] hash = SHA256.HashData(Encoding.UTF8.GetBytes($"{trackId}|{quality}"));
        return Convert.ToHexStringLower(hash)[..24];
    }

    public void MarkActive(string cacheKey) => _activeKeys[cacheKey] = 1;
    public void UnmarkActive(string cacheKey) => _activeKeys.TryRemove(cacheKey, out _);

    public string? TryGetCompleteFile(string cacheKey)
    {
        foreach (string ext in new[] { ".flac", ".mp3", ".m4a", ".wav", ".ogg", ".bin" })
        {
            string candidate = Path.Combine(_cacheDir, cacheKey + ext);
            if (File.Exists(candidate) && new FileInfo(candidate).Length > 4096)
            {
                try { File.SetLastAccessTimeUtc(candidate, DateTime.UtcNow); } catch { }
                return candidate;
            }
        }
        return null;
    }

    public async Task<string> GetOrDownloadAsync(string cacheKey, string url, CancellationToken ct)
    {
        if (TryGetCompleteFile(cacheKey) is { } cached)
        {
            return cached;
        }

        var task = _inFlight.GetOrAdd(cacheKey, _ => DownloadInternalAsync(cacheKey, url, ct));
        try
        {
            return await task.ConfigureAwait(false);
        }
        finally
        {
            _inFlight.TryRemove(cacheKey, out _);
        }
    }

    private async Task<string> DownloadInternalAsync(string cacheKey, string url, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(HttpMethod.Get, url);
        req.Headers.UserAgent.ParseAdd("Mozilla/5.0 (Windows NT 10.0; Win64; x64) Xmusic/0.1");

        using var resp = await SharedHttp.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false);
        if (FastFailStatuses.Contains(resp.StatusCode))
        {
            throw new HttpRequestException($"Audio stream rejected with HTTP {(int)resp.StatusCode}", null, resp.StatusCode);
        }
        resp.EnsureSuccessStatusCode();

        string ext = GuessExtension(url, resp.Content.Headers.ContentType?.MediaType);
        string finalPath = Path.Combine(_cacheDir, cacheKey + ext);
        string tempPath = Path.Combine(_cacheDir, cacheKey + ".part." + Guid.NewGuid().ToString("N")[..8]);

        try
        {
            await using (var netStream = await resp.Content.ReadAsStreamAsync(ct).ConfigureAwait(false))
            await using (var fs = new FileStream(tempPath, FileMode.Create, FileAccess.Write, FileShare.None, 65536, useAsync: true))
            {
                await netStream.CopyToAsync(fs, ct).ConfigureAwait(false);
            }

            File.Move(tempPath, finalPath, overwrite: true);
            EvictIfNeeded();
            return finalPath;
        }
        catch
        {
            try { if (File.Exists(tempPath)) File.Delete(tempPath); } catch { }
            throw;
        }
    }

    public void EvictIfNeeded()
    {
        long limitBytes = (long)_maxSizeMb * 1024L * 1024L;
        if (!Directory.Exists(_cacheDir)) return;

        var files = new DirectoryInfo(_cacheDir)
            .GetFiles()
            .Where(f => !f.Name.Contains(".part.", StringComparison.Ordinal))
            .OrderBy(f => f.LastAccessTimeUtc)
            .ToList();

        long total = files.Sum(f => f.Length);
        foreach (var f in files)
        {
            if (total <= limitBytes) break;
            string stem = Path.GetFileNameWithoutExtension(f.Name);
            if (_activeKeys.ContainsKey(stem)) continue; // Active playback protection
            try
            {
                long len = f.Length;
                f.Delete();
                total -= len;
            }
            catch
            {
                // Ignore locked files
            }
        }
    }

    private static string GuessExtension(string url, string? mime)
    {
        string lowerMime = (mime ?? string.Empty).ToLowerInvariant();
        if (lowerMime.Contains("flac")) return ".flac";
        if (lowerMime.Contains("mpeg") || lowerMime.Contains("mp3")) return ".mp3";
        if (lowerMime.Contains("mp4") || lowerMime.Contains("aac") || lowerMime.Contains("m4a")) return ".m4a";
        if (lowerMime.Contains("wav")) return ".wav";
        if (lowerMime.Contains("ogg")) return ".ogg";

        if (Uri.TryCreate(url, UriKind.Absolute, out var uri))
        {
            string ext = Path.GetExtension(uri.AbsolutePath).ToLowerInvariant();
            if (ext is ".flac" or ".mp3" or ".m4a" or ".wav" or ".ogg") return ext;
        }
        return ".mp3";
    }
}
