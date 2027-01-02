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
        if (host.Contains('%') || (uri.HostNameType == UriHostNameType.IPv6 && uri.DnsSafeHost.Contains('%')))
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
            return ValidateIpAddress(ip, allowTunFakeIp: false);
        }

        return UrlValidationResult.Allowed;
    }

    /// <summary>
    /// Validates an IP address against fail-closed SSRF rules.
    /// When <paramref name="allowTunFakeIp"/> is true (DNS-resolved public hostnames, never literal URLs),
    /// standard TUN / Fake-IP proxy pools (<c>198.18.0.0/15</c>, <c>fc00::/18</c>, <c>fdfe:dcba:9876::/48</c>)
    /// are permitted, matching Android &amp; macOS TUN compatibility.
    /// </summary>
    public static UrlValidationResult ValidateIpAddress(IPAddress ip, bool allowTunFakeIp = false)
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
            return ValidateIpv4Bytes(bytes[0], bytes[1], ip, allowTunFakeIp);
        }

        if (ip.AddressFamily == AddressFamily.InterNetworkV6 && bytes.Length == 16)
        {
            // NAT64 well-known prefix 64:ff9b::/96 -> validate embedded IPv4
            if (bytes[0] == 0x00 && bytes[1] == 0x64 && bytes[2] == 0xFF && bytes[3] == 0x9B
                && bytes[4] == 0 && bytes[5] == 0 && bytes[6] == 0 && bytes[7] == 0
                && bytes[8] == 0 && bytes[9] == 0 && bytes[10] == 0 && bytes[11] == 0)
            {
                return ValidateIpv4Bytes(bytes[12], bytes[13], ip, allowTunFakeIp);
            }

            if (ip.IsIPv6LinkLocal || ip.IsIPv6SiteLocal || ip.IsIPv6Multicast || ip.IsIPv6Teredo)
            {
                return UrlValidationResult.Blocked($"Blocked non-public IPv6: {ip}");
            }

            // ULA fc00::/7 — permit standard Clash/Mihomo/sing-box TUN Fake-IPv6 prefixes when DNS-resolved
            if ((bytes[0] & 0xFE) == 0xFC)
            {
                if (allowTunFakeIp && IsTunFakeIpv6(bytes))
                {
                    return UrlValidationResult.Allowed;
                }
                return UrlValidationResult.Blocked($"Blocked IPv6 ULA: {ip}");
            }
            return UrlValidationResult.Allowed;
        }

        return UrlValidationResult.Blocked($"Unsupported address family: {ip.AddressFamily}");
    }

    private static UrlValidationResult ValidateIpv4Bytes(byte a, byte b, IPAddress originalIp, bool allowTunFakeIp)
    {
        if (a == 0                                              // 0.0.0.0/8
            || a == 10                                          // 10.0.0.0/8
            || a == 127                                         // 127.0.0.0/8
            || (a == 100 && b >= 64 && b <= 127)                // 100.64.0.0/10 CGNAT
            || (a == 169 && b == 254)                           // 169.254.0.0/16 link-local
            || (a == 172 && b >= 16 && b <= 31)                 // 172.16.0.0/12
            || (a == 192 && b == 168)                           // 192.168.0.0/16
            || (!allowTunFakeIp && a == 198 && (b & 0xFE) == 18)// 198.18.0.0/15 literal benchmark / Fake-IP
            || a >= 224)                                        // multicast / reserved
        {
            return UrlValidationResult.Blocked($"Blocked non-public IPv4: {originalIp}");
        }
        return UrlValidationResult.Allowed;
    }

    private static bool IsTunFakeIpv6(byte[] bytes)
    {
        // Clash / Mihomo / sing-box standard Fake-IPv6 pool: fc00::/18
        if (bytes[0] == 0xFC && bytes[1] == 0 && (bytes[2] & 0xC0) == 0x00)
        {
            return true;
        }
        // Mihomo / sing-box legacy Fake-IPv6 pool: fdfe:dcba:9876::/48
        if (bytes[0] == 0xFD && bytes[1] == 0xFE
            && bytes[2] == 0xDC && bytes[3] == 0xBA
            && bytes[4] == 0x98 && bytes[5] == 0x76)
        {
            return true;
        }
        return false;
    }
}
