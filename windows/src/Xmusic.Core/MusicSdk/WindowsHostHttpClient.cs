using System.Net;
using uniffi.xmusic_sdk_ffi;
using Xmusic.Core.Security;

namespace Xmusic.Core.MusicSdk;

/// <summary>
/// Host-injected HTTP client for Rust xmusic-sdk enforcing Fail-Closed SSRF validation
/// (static URL, DNS resolution before connect, every 3xx redirect) and 16 MB streaming cap.
/// </summary>
internal sealed class WindowsHostHttpClient : NativeHttpClient
{
    private static readonly HttpClient BuiltInClient = new(new SocketsHttpHandler
    {
        AllowAutoRedirect = false,
        AutomaticDecompression = DecompressionMethods.All,
        PooledConnectionLifetime = TimeSpan.FromMinutes(4),
        ConnectTimeout = TimeSpan.FromSeconds(15),
    }) { Timeout = Timeout.InfiniteTimeSpan };

    public NativeHttpResponse Execute(NativeHttpRequest request)
    {
        try
        {
            return ExecuteAsync(request).GetAwaiter().GetResult();
        }
        catch (NativeSdkException)
        {
            throw;
        }
        catch (HttpRequestException ex) when (ex.GetBaseException() is BlockedDestinationException)
        {
            throw new NativeSdkException.SsrfBlocked(ex.GetBaseException().Message);
        }
        catch (TaskCanceledException)
        {
            throw new NativeSdkException.Timeout($"HTTP request timed out after {request.timeoutMs}ms");
        }
        catch (Exception ex)
        {
            throw new NativeSdkException.Network(ex.Message);
        }
    }

    private static async Task<NativeHttpResponse> ExecuteAsync(NativeHttpRequest request)
    {
        uint timeoutMs = request.timeoutMs is > 0 and <= 120_000 ? request.timeoutMs : 20_000;
        using var cts = new CancellationTokenSource(TimeSpan.FromMilliseconds(timeoutMs));

        string currentUrl = request.url;
        var currentMethod = MapMethod(request.method);
        byte[]? currentBody = request.body;
        bool crossOriginRedirected = false;

        for (int hop = 0; hop <= PublicHttp.MaxRedirects; hop++)
        {
            if (!Uri.TryCreate(currentUrl, UriKind.Absolute, out var uri))
            {
                throw new NativeSdkException.InvalidInput($"Invalid URL: {currentUrl}");
            }

            if (!string.Equals(uri.Scheme, Uri.UriSchemeHttp, StringComparison.OrdinalIgnoreCase)
                && !string.Equals(uri.Scheme, Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase))
            {
                throw new NativeSdkException.InvalidInput($"Disallowed scheme: {uri.Scheme}");
            }

            using var msg = new HttpRequestMessage(currentMethod, uri);
            string? contentType = null;
            foreach (var h in request.headers)
            {
                if (string.IsNullOrWhiteSpace(h.name)) continue;
                if (crossOriginRedirected && IsSensitiveRedirectHeader(h.name)) continue;
                if (string.Equals(h.name, "Content-Type", StringComparison.OrdinalIgnoreCase))
                {
                    contentType = h.value;
                    continue;
                }
                if (string.Equals(h.name, "Content-Length", StringComparison.OrdinalIgnoreCase)
                    || string.Equals(h.name, "Host", StringComparison.OrdinalIgnoreCase))
                {
                    continue;
                }
                msg.Headers.TryAddWithoutValidation(h.name, h.value);
            }

            if (currentBody is { Length: > 0 } && currentMethod != HttpMethod.Get && currentMethod != HttpMethod.Head)
            {
                var content = new ByteArrayContent(currentBody);
                if (!string.IsNullOrWhiteSpace(contentType))
                {
                    content.Headers.TryAddWithoutValidation("Content-Type", contentType);
                }
                msg.Content = content;
            }

            using var resp = request.enforceSsrf
                ? await PublicHttp.Scripts.SendAsync(msg, cts.Token).ConfigureAwait(false)
                : await BuiltInClient.SendAsync(msg, HttpCompletionOption.ResponseHeadersRead, cts.Token).ConfigureAwait(false);

            int code = (int)resp.StatusCode;
            if (code is 301 or 302 or 303 or 307 or 308 && resp.Headers.Location is { } loc)
            {
                if (hop == PublicHttp.MaxRedirects)
                {
                    throw new NativeSdkException.Network("Too many HTTP redirects");
                }
                var nextUri = loc.IsAbsoluteUri ? loc : new Uri(uri, loc);
                if (!IsSameOrigin(uri, nextUri))
                {
                    crossOriginRedirected = true;
                }
                currentUrl = nextUri.AbsoluteUri;
                if (code == 303 || ((code is 301 or 302) && currentMethod == HttpMethod.Post))
                {
                    currentMethod = HttpMethod.Get;
                    currentBody = null;
                }
                continue;
            }

            byte[] bodyBytes = await PublicHttp.ReadBodyCappedAsync(resp.Content, cts.Token).ConfigureAwait(false);
            var outHeaders = new List<NativeHttpHeader>();
            foreach (var h in resp.Headers)
            {
                outHeaders.Add(new NativeHttpHeader(h.Key, string.Join(", ", h.Value)));
            }
            foreach (var h in resp.Content.Headers)
            {
                outHeaders.Add(new NativeHttpHeader(h.Key, string.Join(", ", h.Value)));
            }

            return new NativeHttpResponse(
                statusCode: (ushort)Math.Clamp(code, 0, ushort.MaxValue),
                statusMessage: resp.ReasonPhrase ?? string.Empty,
                headers: outHeaders,
                body: bodyBytes,
                finalUrl: uri.AbsoluteUri
            );
        }

        throw new NativeSdkException.Network("HTTP redirect loop");
    }

    internal static bool IsSameOrigin(Uri a, Uri b) =>
        string.Equals(a.Scheme, b.Scheme, StringComparison.OrdinalIgnoreCase)
        && string.Equals(a.IdnHost, b.IdnHost, StringComparison.OrdinalIgnoreCase)
        && a.Port == b.Port;

    internal static bool IsSensitiveRedirectHeader(string name) =>
        string.Equals(name, "Authorization", StringComparison.OrdinalIgnoreCase)
        || string.Equals(name, "Proxy-Authorization", StringComparison.OrdinalIgnoreCase)
        || string.Equals(name, "Cookie", StringComparison.OrdinalIgnoreCase);

    private static HttpMethod MapMethod(NativeHttpMethod m) => m switch
    {
        NativeHttpMethod.Post => HttpMethod.Post,
        NativeHttpMethod.Put => HttpMethod.Put,
        NativeHttpMethod.Delete => HttpMethod.Delete,
        NativeHttpMethod.Patch => HttpMethod.Patch,
        NativeHttpMethod.Head => HttpMethod.Head,
        _ => HttpMethod.Get,
    };
}
