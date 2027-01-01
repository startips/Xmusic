using System.Net;
using System.Net.Sockets;
using uniffi.xmusic_sdk_ffi;
using Xmusic.Core.Security;

namespace Xmusic.Core.MusicSdk;

/// <summary>
/// Host-injected HTTP client for Rust xmusic-sdk enforcing Fail-Closed SSRF validation
/// (static URL, DNS resolution before connect, every 3xx redirect) and 16 MB streaming cap.
/// </summary>
internal sealed class WindowsHostHttpClient : NativeHttpClient
{
    private const int MaxRedirects = 5;

    private static readonly HttpClient PublicSsrfClient = CreateHttpClient(enforceSsrf: true);
    private static readonly HttpClient DirectClient = CreateHttpClient(enforceSsrf: false);

    private static HttpClient CreateHttpClient(bool enforceSsrf)
    {
        var handler = new SocketsHttpHandler
        {
            AllowAutoRedirect = false,
            AutomaticDecompression = DecompressionMethods.All,
            PooledConnectionLifetime = TimeSpan.FromMinutes(4),
            ConnectTimeout = TimeSpan.FromSeconds(15),
        };

        if (enforceSsrf)
        {
            handler.ConnectCallback = async (ctx, ct) =>
            {
                var ips = await Dns.GetHostAddressesAsync(ctx.DnsEndPoint.Host, ct).ConfigureAwait(false);
                if (ips.Length == 0)
                {
                    throw new NativeSdkException.Network($"DNS resolved no addresses for {ctx.DnsEndPoint.Host}");
                }
                foreach (var ip in ips)
                {
                    var check = ScriptUrlValidator.ValidateIpAddress(ip);
                    if (!check.IsAllowed)
                    {
                        throw new NativeSdkException.SsrfBlocked(check.Reason ?? "Blocked IP");
                    }
                }

                Socket? lastSocket = null;
                Exception? lastError = null;
                foreach (var ip in ips)
                {
                    var socket = new Socket(ip.AddressFamily, SocketType.Stream, ProtocolType.Tcp)
                    {
                        NoDelay = true,
                    };
                    try
                    {
                        await socket.ConnectAsync(new IPEndPoint(ip, ctx.DnsEndPoint.Port), ct).ConfigureAwait(false);
                        return new NetworkStream(socket, ownsSocket: true);
                    }
                    catch (Exception ex)
                    {
                        lastError = ex;
                        lastSocket = socket;
                        socket.Dispose();
                    }
                }
                _ = lastSocket;
                throw new NativeSdkException.Network(lastError?.Message ?? "TCP connect failed");
            };
        }

        return new HttpClient(handler)
        {
            Timeout = Timeout.InfiniteTimeSpan,
        };
    }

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

        var client = request.enforceSsrf ? PublicSsrfClient : DirectClient;
        string currentUrl = request.url;
        var currentMethod = MapMethod(request.method);
        byte[]? currentBody = request.body;

        for (int hop = 0; hop <= MaxRedirects; hop++)
        {
            if (!Uri.TryCreate(currentUrl, UriKind.Absolute, out var uri))
            {
                throw new NativeSdkException.InvalidInput($"Invalid URL: {currentUrl}");
            }

            if (request.enforceSsrf)
            {
                var check = ScriptUrlValidator.ValidateStatic(uri);
                if (!check.IsAllowed)
                {
                    throw new NativeSdkException.SsrfBlocked(check.Reason ?? "Blocked URL");
                }
            }
            else if (!string.Equals(uri.Scheme, Uri.UriSchemeHttp, StringComparison.OrdinalIgnoreCase)
                     && !string.Equals(uri.Scheme, Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase))
            {
                throw new NativeSdkException.InvalidInput($"Disallowed scheme: {uri.Scheme}");
            }

            using var msg = new HttpRequestMessage(currentMethod, uri);
            string? contentType = null;
            foreach (var h in request.headers)
            {
                if (string.IsNullOrWhiteSpace(h.name)) continue;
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

            using var resp = await client.SendAsync(msg, HttpCompletionOption.ResponseHeadersRead, cts.Token).ConfigureAwait(false);

            int code = (int)resp.StatusCode;
            if (code is 301 or 302 or 303 or 307 or 308 && resp.Headers.Location is { } loc)
            {
                if (hop == MaxRedirects)
                {
                    throw new NativeSdkException.Network("Too many HTTP redirects");
                }
                var nextUri = loc.IsAbsoluteUri ? loc : new Uri(uri, loc);
                currentUrl = nextUri.AbsoluteUri;
                if (code == 303 || ((code is 301 or 302) && currentMethod == HttpMethod.Post))
                {
                    currentMethod = HttpMethod.Get;
                    currentBody = null;
                }
                continue;
            }

            byte[] bodyBytes = await ReadBodyCappedAsync(resp.Content, cts.Token).ConfigureAwait(false);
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

    private static async Task<byte[]> ReadBodyCappedAsync(HttpContent content, CancellationToken ct)
    {
        await using var stream = await content.ReadAsStreamAsync(ct).ConfigureAwait(false);
        using var ms = new MemoryStream();
        byte[] buffer = new byte[16384];
        int total = 0;
        while (true)
        {
            int read = await stream.ReadAsync(buffer, ct).ConfigureAwait(false);
            if (read == 0) break;
            total += read;
            if (total > ScriptUrlValidator.MaxDecompressedResponseBytes)
            {
                throw new NativeSdkException.Network($"Response exceeded {ScriptUrlValidator.MaxDecompressedResponseBytes} bytes cap");
            }
            ms.Write(buffer, 0, read);
        }
        return ms.ToArray();
    }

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
