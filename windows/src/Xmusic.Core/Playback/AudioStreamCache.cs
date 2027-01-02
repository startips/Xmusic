using System.Collections.Concurrent;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using Xmusic.Core.Security;

namespace Xmusic.Core.Playback;

/// <summary>
/// Dynamic disk LRU audio cache with active-file eviction protection and HTTP 4xx fast-fail,
/// aligned with macOS AudioStreamCache.
/// </summary>
public sealed class AudioStreamCache
{
    public const long MinValidAudioBytes = 4096;
    public const long MaxAudioBytes = 512L * 1024L * 1024L;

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
    private readonly ConcurrentDictionary<string, int> _activeKeys = new(StringComparer.Ordinal);
    private readonly ConcurrentDictionary<string, Lazy<Task<string>>> _inFlight = new(StringComparer.Ordinal);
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

    public (long TotalBytes, int FileCount) GetCacheStats()
    {
        if (!Directory.Exists(_cacheDir)) return (0L, 0);
        long total = 0;
        int count = 0;
        try
        {
            foreach (var f in new DirectoryInfo(_cacheDir).GetFiles())
            {
                if (f.Name.Contains(".part.", StringComparison.Ordinal)) continue;
                total += f.Length;
                count++;
            }
        }
        catch { }
        return (total, count);
    }

    public int ClearAllInactive()
    {
        if (!Directory.Exists(_cacheDir)) return 0;
        int removed = 0;
        try
        {
            foreach (var f in new DirectoryInfo(_cacheDir).GetFiles())
            {
                if (f.Name.Contains(".part.", StringComparison.Ordinal)) continue;
                string stem = Path.GetFileNameWithoutExtension(f.Name);
                if (_activeKeys.ContainsKey(stem)) continue;
                try
                {
                    f.Delete();
                    removed++;
                }
                catch { }
            }
        }
        catch { }
        return removed;
    }

    public static string MakeKey(string trackId, string quality)
    {
        byte[] hash = SHA256.HashData(Encoding.UTF8.GetBytes($"{trackId}|{quality}"));
        return Convert.ToHexStringLower(hash)[..24];
    }

    public void MarkActive(string cacheKey) => _activeKeys.AddOrUpdate(cacheKey, 1, static (_, count) => count + 1);
    public void UnmarkActive(string cacheKey)
    {
        while (_activeKeys.TryGetValue(cacheKey, out int count))
        {
            if (count == 1 ? _activeKeys.TryRemove(new KeyValuePair<string, int>(cacheKey, count))
                           : _activeKeys.TryUpdate(cacheKey, count - 1, count)) return;
        }
    }

    public string? TryGetCompleteFile(string cacheKey)
    {
        foreach (string ext in new[] { ".flac", ".mp3", ".m4a", ".wav", ".ogg", ".bin" })
        {
            string candidate = Path.Combine(_cacheDir, cacheKey + ext);
            if (File.Exists(candidate) && new FileInfo(candidate).Length >= MinValidAudioBytes)
            {
                try { File.SetLastAccessTimeUtc(candidate, DateTime.UtcNow); } catch { }
                return candidate;
            }
        }
        return null;
    }

    public async Task<string> GetOrDownloadAsync(string cacheKey, string url, CancellationToken ct)
    {
        while (true)
        {
            ct.ThrowIfCancellationRequested();
            if (TryGetCompleteFile(cacheKey) is { } cached) return cached;

            var mine = new Lazy<Task<string>>(() => DownloadInternalAsync(cacheKey, url, ct));
            var entry = _inFlight.GetOrAdd(cacheKey, mine);
            try
            {
                if (entry == mine) return await entry.Value.ConfigureAwait(false);
                return await entry.Value.WaitAsync(ct).ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (entry != mine && !ct.IsCancellationRequested)
            {
                // A quick re-selection can join the cancelled request for the same track.
                // Retry with the new selection's URL and cancellation token.
            }
            finally
            {
                if (entry.Value.IsCompleted)
                    _inFlight.TryRemove(new KeyValuePair<string, Lazy<Task<string>>>(cacheKey, entry));
            }
        }
    }

    /// <summary>
    /// Best-effort background prefetch for the upcoming track. Shares `_inFlight` with
    /// <see cref="GetOrDownloadAsync"/> so switching to the prefetched track joins seamlessly
    /// with zero duplicate download traffic.
    /// </summary>
    public async Task<string?> PrefetchAsync(string cacheKey, string url, CancellationToken ct)
    {
        if (_maxSizeMb <= 0 || string.IsNullOrWhiteSpace(url)) return null;
        try
        {
            return await GetOrDownloadAsync(cacheKey, url, ct).ConfigureAwait(false);
        }
        catch
        {
            return null;
        }
    }

    private async Task<string> DownloadInternalAsync(string cacheKey, string url, CancellationToken ct)
    {
        using var headersCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        headersCts.CancelAfter(TimeSpan.FromSeconds(25));
        HttpResponseMessage resp;
        try
        {
            resp = await PublicHttp.Media.GetAsync(url, headersCts.Token).ConfigureAwait(false);
        }
        catch (OperationCanceledException ex) when (!ct.IsCancellationRequested)
        {
            throw new HttpRequestException("Audio stream connection timed out", ex);
        }

        using (resp)
        {
            string currentUrl = resp.RequestMessage?.RequestUri?.AbsoluteUri ?? url;
            if (FastFailStatuses.Contains(resp.StatusCode))
            {
                throw new HttpRequestException($"Audio stream rejected with HTTP {(int)resp.StatusCode}", null, resp.StatusCode);
            }
            resp.EnsureSuccessStatusCode();

            if (resp.Content.Headers.ContentLength is { } contentLen && contentLen > MaxAudioBytes)
            {
                throw new HttpRequestException($"Audio stream exceeds {MaxAudioBytes / (1024 * 1024)} MiB");
            }

            string? mime = resp.Content.Headers.ContentType?.MediaType;
            if (!string.IsNullOrWhiteSpace(mime)
                && (mime.StartsWith("text/", StringComparison.OrdinalIgnoreCase)
                    || mime.Contains("json", StringComparison.OrdinalIgnoreCase)
                    || mime.Contains("xml", StringComparison.OrdinalIgnoreCase)))
            {
                throw new HttpRequestException($"Audio CDN returned non-audio content ({mime})");
            }

            string finalPath = Path.Combine(_cacheDir, cacheKey + GuessExtension(currentUrl, mime));
            string tempPath = Path.Combine(_cacheDir, cacheKey + ".part." + Guid.NewGuid().ToString("N")[..8]);
            try
            {
                long written = 0;
                await using (var netStream = await resp.Content.ReadAsStreamAsync(ct).ConfigureAwait(false))
                await using (var fs = new FileStream(tempPath, FileMode.CreateNew, FileAccess.Write, FileShare.None, 65536, useAsync: true))
                {
                    byte[] buffer = new byte[65536];
                    while (true)
                    {
                        int read = await netStream.ReadAsync(buffer, ct).ConfigureAwait(false);
                        if (read == 0) break;
                        written += read;
                        if (written > MaxAudioBytes)
                        {
                            throw new HttpRequestException($"Audio stream exceeds {MaxAudioBytes / (1024 * 1024)} MiB");
                        }
                        await fs.WriteAsync(buffer.AsMemory(0, read), ct).ConfigureAwait(false);
                    }
                }
                if (written < MinValidAudioBytes)
                {
                    throw new HttpRequestException($"Audio stream response too small ({written} bytes)");
                }
                ct.ThrowIfCancellationRequested();
                File.Move(tempPath, finalPath, overwrite: true);
                EvictIfNeeded();
                return finalPath;
            }
            catch
            {
                try { File.Delete(tempPath); } catch { }
                throw;
            }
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
