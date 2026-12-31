using System.Net;
using System.Net.Sockets;

namespace Xmusic.Core.Security;

public readonly record struct UrlValidationResult(bool IsAllowed, string? Reason)
{
    public static UrlValidationResult Allowed => new(true, null);
    public static UrlValidationResult Blocked(string reason) => new(false, reason);
}

/// <summary>
/// Fail-Closed SSRF URL and IP validator aligned with Android &amp; macOS ScriptURLValidator.
/// </summary>
public static class ScriptUrlValidator
{
    public const int MaxDecompressedResponseBytes = 16 * 1024 * 1024;

    public static UrlValidationResult ValidateStatic(string rawUrl)
    {
        if (string.IsNullOrWhiteSpace(rawUrl) || !Uri.TryCreate(rawUrl.Trim(), UriKind.Absolute, out var uri))
        {
            return UrlValidationResult.Blocked("Invalid URL");
        }
        return ValidateStatic(uri);
    }

    public static UrlValidationResult ValidateStatic(Uri uri)
    {
        if (!string.Equals(uri.Scheme, Uri.UriSchemeHttp, StringComparison.OrdinalIgnoreCase)
            && !string.Equals(uri.Scheme, Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase))
        {
            return UrlValidationResult.Blocked($"Disallowed scheme: {uri.Scheme}");
        }

        string host = uri.Host;
        if (string.IsNullOrWhiteSpace(host))
        {
            return UrlValidationResult.Blocked("Empty host");
        }

        // Reject IPv6 zone IDs (e.g. fe80::1%25eth0)
        if (host.Contains('%') || uri.OriginalString.Contains("%25", StringComparison.OrdinalIgnoreCase))
        {
            return UrlValidationResult.Blocked("IPv6 zone ID is not allowed");
        }

        string lowerHost = host.TrimEnd('.').ToLowerInvariant();
        if (lowerHost == "localhost"
            || lowerHost.EndsWith(".localhost", StringComparison.Ordinal)
            || lowerHost.EndsWith(".local", StringComparison.Ordinal)
            || lowerHost.EndsWith(".internal", StringComparison.Ordinal))
        {
            return UrlValidationResult.Blocked($"Blocked local hostname: {host}");
        }

        if (IPAddress.TryParse(host.Trim('[', ']'), out var ip))
        {
            return ValidateIpAddress(ip);
        }

        return UrlValidationResult.Allowed;
    }

    public static UrlValidationResult ValidateIpAddress(IPAddress ip)
    {
        if (ip.IsIPv4MappedToIPv6)
        {
            ip = ip.MapToIPv4();
        }

        if (IPAddress.IsLoopback(ip) || IPAddress.Any.Equals(ip) || IPAddress.IPv6Any.Equals(ip))
        {
            return UrlValidationResult.Blocked($"Blocked loopback/unspecified IP: {ip}");
        }

        byte[] bytes = ip.GetAddressBytes();
        if (ip.AddressFamily == AddressFamily.InterNetwork && bytes.Length == 4)
        {
            byte a = bytes[0], b = bytes[1];
            if (a == 0                                          // 0.0.0.0/8
                || a == 10                                      // 10.0.0.0/8
                || a == 127                                     // 127.0.0.0/8
                || (a == 100 && b >= 64 && b <= 127)            // 100.64.0.0/10 CGNAT
                || (a == 169 && b == 254)                       // 169.254.0.0/16 link-local
                || (a == 172 && b >= 16 && b <= 31)             // 172.16.0.0/12
                || (a == 192 && b == 168)                       // 192.168.0.0/16
                || a >= 224)                                    // multicast / reserved
            {
                return UrlValidationResult.Blocked($"Blocked non-public IPv4: {ip}");
            }
            return UrlValidationResult.Allowed;
        }

        if (ip.AddressFamily == AddressFamily.InterNetworkV6 && bytes.Length == 16)
        {
            if (ip.IsIPv6LinkLocal || ip.IsIPv6SiteLocal || ip.IsIPv6Multicast || ip.IsIPv6Teredo)
            {
                return UrlValidationResult.Blocked($"Blocked non-public IPv6: {ip}");
            }
            // ULA fc00::/7
            if ((bytes[0] & 0xFE) == 0xFC)
            {
                return UrlValidationResult.Blocked($"Blocked IPv6 ULA: {ip}");
            }
            return UrlValidationResult.Allowed;
        }

        return UrlValidationResult.Blocked($"Unsupported address family: {ip.AddressFamily}");
    }
}
