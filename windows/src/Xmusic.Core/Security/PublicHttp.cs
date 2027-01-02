using System.Net;
using System.Net.Sockets;

namespace Xmusic.Core.Security;

internal sealed class BlockedDestinationException(string message) : HttpRequestException(message);

/// <summary>Shared outbound policy for custom source requests, scripts and media.</summary>
internal sealed class PublicHttp
{
    internal const int MaxRedirects = 5;
    public static readonly PublicHttp Scripts = new(DecompressionMethods.All);
    public static readonly PublicHttp Media = new(DecompressionMethods.None);

    private readonly DecompressionMethods _decompression;
    private readonly HttpClient _direct;
    private readonly HttpClient _proxied;

    private PublicHttp(DecompressionMethods decompression)
    {
        _decompression = decompression;
        _direct = CreateClient(useSystemProxy: false);
        _proxied = CreateClient(useSystemProxy: true);
    }

    private HttpClient CreateClient(bool useSystemProxy)
    {
        var handler = new SocketsHttpHandler
        {
            UseProxy = useSystemProxy,
            Proxy = useSystemProxy ? HttpClient.DefaultProxy : null,
            UseCookies = false,
            AllowAutoRedirect = false,
            AutomaticDecompression = _decompression,
            PooledConnectionLifetime = TimeSpan.FromMinutes(4),
            ConnectTimeout = TimeSpan.FromSeconds(15),
        };
        if (!useSystemProxy) handler.ConnectCallback = ConnectDirectAsync;
        return new HttpClient(handler) { Timeout = Timeout.InfiniteTimeSpan };
    }

    internal static void CheckDestination(Uri uri)
    {
        var check = ScriptUrlValidator.ValidateStatic(uri);
        if (!check.IsAllowed) throw new BlockedDestinationException(check.Reason ?? "Blocked URL");
    }

    internal static void CheckAddresses(string host, IPAddress[] addresses)
    {
        if (addresses.Length == 0) throw new BlockedDestinationException("No public address found");
        bool allowTunFakeIp = !IPAddress.TryParse(host.Trim('[', ']'), out _);
        foreach (var ip in addresses)
        {
            var check = ScriptUrlValidator.ValidateIpAddress(ip, allowTunFakeIp);
            if (!check.IsAllowed) throw new BlockedDestinationException(check.Reason ?? "Blocked IP");
        }
    }

    private static async Task<IPAddress[]> ResolveAsync(string host, CancellationToken ct)
    {
        var addresses = await Dns.GetHostAddressesAsync(host, ct).ConfigureAwait(false);
        CheckAddresses(host, addresses);
        return addresses;
    }

    private static async ValueTask<Stream> ConnectDirectAsync(SocketsHttpConnectionContext ctx, CancellationToken ct)
    {
        var addresses = await ResolveAsync(ctx.DnsEndPoint.Host, ct).ConfigureAwait(false);
        // Connect to the exact addresses checked above. Prefer IPv4 on dual-stack TUN routes.
        Exception? lastError = null;
        foreach (var ip in addresses.OrderBy(ip => ip.AddressFamily == AddressFamily.InterNetwork ? 0 : 1))
        {
            var socket = new Socket(ip.AddressFamily, SocketType.Stream, ProtocolType.Tcp) { NoDelay = true };
            try
            {
                using var attempt = CancellationTokenSource.CreateLinkedTokenSource(ct);
                if (addresses.Length > 1) attempt.CancelAfter(TimeSpan.FromSeconds(8));
                await socket.ConnectAsync(new IPEndPoint(ip, ctx.DnsEndPoint.Port), attempt.Token).ConfigureAwait(false);
                return new NetworkStream(socket, ownsSocket: true);
            }
            catch (Exception ex)
            {
                socket.Dispose();
                ct.ThrowIfCancellationRequested();
                lastError = ex;
            }
        }
        throw new HttpRequestException("Could not connect to the media host", lastError);
    }

    public async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct)
    {
        var uri = request.RequestUri ?? throw new BlockedDestinationException("Missing URL");
        CheckDestination(uri);
        var client = _direct;
        var proxy = HttpClient.DefaultProxy;
        if (!proxy.IsBypassed(uri) && proxy.GetProxy(uri) is { } endpoint && endpoint != uri)
        {
            // A proxy connects to the destination on our behalf. Check the target here,
            // then trust only the configured proxy for final resolution and routing.
            await ResolveAsync(uri.IdnHost, ct).ConfigureAwait(false);
            client = _proxied;
        }
        return await client.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false);
    }

    public async Task<HttpResponseMessage> GetAsync(string url, CancellationToken ct)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri)) throw new HttpRequestException("Invalid URL");
        for (int hop = 0; ; hop++)
        {
            using var request = new HttpRequestMessage(HttpMethod.Get, uri);
            request.Headers.UserAgent.ParseAdd("Mozilla/5.0 (Windows NT 10.0; Win64; x64) Xmusic/0.1");
            var response = await SendAsync(request, ct).ConfigureAwait(false);
            if ((int)response.StatusCode is not (301 or 302 or 303 or 307 or 308) || response.Headers.Location is not { } next)
                return response;
            using (response)
            {
                if (hop == MaxRedirects) throw new HttpRequestException("Too many redirects");
                uri = next.IsAbsoluteUri ? next : new Uri(uri, next);
            }
        }
    }

    public static async Task<byte[]> ReadBodyCappedAsync(HttpContent content, CancellationToken ct)
    {
        const int limit = ScriptUrlValidator.MaxDecompressedResponseBytes;
        if (content.Headers.ContentLength > limit) throw new HttpRequestException("Response exceeds 16 MiB");
        await using var stream = await content.ReadAsStreamAsync(ct).ConfigureAwait(false);
        using var data = new MemoryStream();
        byte[] buffer = new byte[16384];
        while (true)
        {
            int read = await stream.ReadAsync(buffer, ct).ConfigureAwait(false);
            if (read == 0) return data.ToArray();
            if (data.Length + read > limit) throw new HttpRequestException("Response exceeds 16 MiB");
            data.Write(buffer, 0, read);
        }
    }
}
