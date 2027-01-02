using System.Security.Cryptography;
using System.Text;
using Xmusic.Core.Security;

namespace Xmusic.Core.Theme;

public readonly record struct RgbByte(byte R, byte G, byte B);

public readonly record struct FluidOrbPalette(
    RgbByte Base,
    RgbByte Orb0,
    RgbByte Orb1,
    RgbByte Orb2,
    RgbByte Orb3,
    RgbByte Accent
);

/// <summary>
/// Pure-C# AOT-safe perceptual album artwork palette extractor aligned 1:1 with macOS
/// <c>CoverPaletteExtractor.swift</c>. Quantizes BGRA8 pixels into 12 hue buckets, filters out
/// muddy/near-black/near-white regions, and produces a deep atmospheric base, 4 vibrant fluid orbs,
/// and a contrast-calibrated UI accent color.
/// </summary>
public static class CoverPaletteCalculator
{
    private struct HueBucket
    {
        public double RSum;
        public double GSum;
        public double BSum;
        public double Weight;
    }

    public static FluidOrbPalette FromSeed(RgbByte seed)
    {
        RgbToHsv(seed.R / 255.0, seed.G / 255.0, seed.B / 255.0, out double h, out double s, out _);
        double baseSat = Math.Clamp(Math.Max(0.45, s), 0.45, 0.84);

        var orb0 = HsvToRgbByte(h, baseSat, 0.74);
        var orb1 = HsvToRgbByte(WrapHue(h + 26.0), Math.Clamp(baseSat * 0.92, 0.38, 0.80), 0.60);
        var orb2 = HsvToRgbByte(WrapHue(h - 24.0), Math.Clamp(baseSat * 0.88, 0.36, 0.78), 0.48);
        var orb3 = HsvToRgbByte(WrapHue(h + 12.0), Math.Clamp(baseSat * 0.78, 0.32, 0.76), 0.78);
        var baseCol = HsvToRgbByte(h, Math.Clamp(baseSat * 0.42, 0.16, 0.38), 0.10);
        var accent = BoostColor(seed.R / 255.0, seed.G / 255.0, seed.B / 255.0, minSat: 0.48, targetVal: 0.78);

        return new FluidOrbPalette(baseCol, orb0, orb1, orb2, orb3, accent);
    }

    public static FluidOrbPalette FromBgraPixels(ReadOnlySpan<byte> bgraPixels, RgbByte fallbackSeed)
    {
        if (bgraPixels.Length < 16)
        {
            return FromSeed(fallbackSeed);
        }

        Span<HueBucket> buckets = stackalloc HueBucket[12];
        double avgR = 0.0, avgG = 0.0, avgB = 0.0, totalCount = 0.0;

        for (int idx = 0; idx + 3 < bgraPixels.Length; idx += 4)
        {
            double b = bgraPixels[idx] / 255.0;
            double g = bgraPixels[idx + 1] / 255.0;
            double r = bgraPixels[idx + 2] / 255.0;
            double a = bgraPixels[idx + 3] / 255.0;
            if (a <= 0.2) continue;

            avgR += r;
            avgG += g;
            avgB += b;
            totalCount += 1.0;

            double maxC = Math.Max(r, Math.Max(g, b));
            double minC = Math.Min(r, Math.Min(g, b));
            double delta = maxC - minC;
            double sat = maxC > 0.001 ? delta / maxC : 0.0;
            double lum = 0.299 * r + 0.587 * g + 0.114 * b;

            if (sat < 0.14 || lum < 0.08 || lum > 0.92) continue;

            RgbToHsv(r, g, b, out double hue, out _, out _);
            int bucketIdx = Math.Clamp((int)(hue / 30.0), 0, 11);
            double w = 0.5 + sat * 1.8;
            buckets[bucketIdx].RSum += r * w;
            buckets[bucketIdx].GSum += g * w;
            buckets[bucketIdx].BSum += b * w;
            buckets[bucketIdx].Weight += w;
        }

        Span<int> order = stackalloc int[12];
        int validCount = 0;
        for (int i = 0; i < 12; i++)
        {
            if (buckets[i].Weight > 1.2)
            {
                order[validCount++] = i;
            }
        }

        if (validCount == 0)
        {
            return FromSeed(fallbackSeed);
        }

        // Insertion sort descending by bucket weight (<= 12 elements, zero heap allocation)
        for (int i = 1; i < validCount; i++)
        {
            int key = order[i];
            double kw = buckets[key].Weight;
            int j = i - 1;
            while (j >= 0 && buckets[order[j]].Weight < kw)
            {
                order[j + 1] = order[j];
                j--;
            }
            order[j + 1] = key;
        }

        Span<RgbByte> orbs = stackalloc RgbByte[4];
        for (int i = 0; i < 4; i++)
        {
            ref readonly var bkt = ref buckets[order[i % validCount]];
            double rr = bkt.RSum / bkt.Weight;
            double gg = bkt.GSum / bkt.Weight;
            double bb = bkt.BSum / bkt.Weight;
            if (i > 0 && validCount == 1)
            {
                // Single dominant hue cover: spread orbs across analogous neighbors for depth
                RgbToHsv(rr, gg, bb, out double h0, out double s0, out _);
                double shift = i switch { 1 => 24.0, 2 => -22.0, _ => 12.0 };
                orbs[i] = HsvToRgbByte(WrapHue(h0 + shift), Math.Clamp(Math.Max(0.40, s0), 0.40, 0.84), i == 3 ? 0.72 : 0.58);
            }
            else
            {
                orbs[i] = BoostColor(rr, gg, bb, minSat: 0.42, targetVal: i == 0 ? 0.74 : 0.60);
            }
        }

        double norm = Math.Max(1.0, totalCount);
        var baseColor = new RgbByte(
            ToByte(0.048 + (avgR / norm) * 0.10),
            ToByte(0.052 + (avgG / norm) * 0.10),
            ToByte(0.060 + (avgB / norm) * 0.12)
        );

        ref readonly var primary = ref buckets[order[0]];
        var accent = BoostColor(
            primary.RSum / primary.Weight,
            primary.GSum / primary.Weight,
            primary.BSum / primary.Weight,
            minSat: 0.48,
            targetVal: 0.78
        );

        return new FluidOrbPalette(baseColor, orbs[0], orbs[1], orbs[2], orbs[3], accent);
    }

    private static RgbByte BoostColor(double r, double g, double b, double minSat, double targetVal)
    {
        RgbToHsv(r, g, b, out double h, out double s, out double v);
        double newS = Math.Min(0.86, Math.Max(minSat, s * 1.18));
        double newV = Math.Min(0.88, Math.Max(targetVal * 0.82, Math.Min(targetVal, v * 1.15)));
        return HsvToRgbByte(h, newS, newV);
    }

    /// <summary>
    /// Calibrates a raw cover or theme accent color for WCAG-friendly foreground readability
    /// on Light or Dark surfaces, preserving hue while bounding luminance and saturation.
    /// </summary>
    public static RgbByte AdjustForThemeReadability(RgbByte color, bool isLightTheme)
    {
        RgbToHsv(color.R / 255.0, color.G / 255.0, color.B / 255.0, out double h, out double s, out double v);
        if (s < 0.10)
        {
            return isLightTheme ? new RgbByte(0x2B, 0x34, 0x40) : new RgbByte(0xC8, 0xD2, 0xDF);
        }

        if (isLightTheme)
        {
            double maxVal = (h >= 42.0 && h <= 188.0) ? 0.56 : 0.66;
            double minVal = 0.36;
            double nextS = Math.Clamp(Math.Max(0.50, s), 0.50, 0.90);
            double nextV = Math.Clamp(v * 0.82, minVal, maxVal);
            return HsvToRgbByte(h, nextS, nextV);
        }
        else
        {
            double nextS = Math.Clamp(Math.Max(0.44, s), 0.44, 0.84);
            double nextV = Math.Clamp(Math.Max(0.76, v), 0.76, 0.94);
            return HsvToRgbByte(h, nextS, nextV);
        }
    }

    private static double WrapHue(double deg)
    {
        double m = deg % 360.0;
        return m < 0 ? m + 360.0 : m;
    }

    private static void RgbToHsv(double r, double g, double b, out double hDeg, out double s, out double v)
    {
        double max = Math.Max(r, Math.Max(g, b));
        double min = Math.Min(r, Math.Min(g, b));
        double d = max - min;
        v = max;
        s = max <= 1e-6 ? 0.0 : d / max;
        if (d <= 1e-6)
        {
            hDeg = 0.0;
            return;
        }
        double h;
        if (max == r) h = ((g - b) / d) % 6.0;
        else if (max == g) h = ((b - r) / d) + 2.0;
        else h = ((r - g) / d) + 4.0;
        hDeg = h * 60.0;
        if (hDeg < 0) hDeg += 360.0;
    }

    private static RgbByte HsvToRgbByte(double hDeg, double s, double v)
    {
        double c = v * s;
        double x = c * (1.0 - Math.Abs(((hDeg / 60.0) % 2.0) - 1.0));
        double m = v - c;
        (double r1, double g1, double b1) = (hDeg / 60.0) switch
        {
            < 1.0 => (c, x, 0.0),
            < 2.0 => (x, c, 0.0),
            < 3.0 => (0.0, c, x),
            < 4.0 => (0.0, x, c),
            < 5.0 => (x, 0.0, c),
            _ => (c, 0.0, x),
        };
        return new RgbByte(ToByte(r1 + m), ToByte(g1 + m), ToByte(b1 + m));
    }

    private static byte ToByte(double v01) =>
        (byte)Math.Clamp((int)Math.Round(v01 * 255.0), 0, 255);

    /// <summary>
    /// Downloads and caches album artwork via SSRF-hardened <see cref="PublicHttp.Media"/>
    /// (bounded to 4 MiB) for off-UI-thread palette extraction.
    /// </summary>
    public static async Task<string?> FetchCachedCoverFileAsync(string? imageUrl, string cacheDirectory, CancellationToken ct = default)
    {
        if (string.IsNullOrWhiteSpace(imageUrl)) return null;
        string trimmed = imageUrl.Trim();
        if (File.Exists(trimmed)) return trimmed;
        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var uri)
            || (!string.Equals(uri.Scheme, Uri.UriSchemeHttp, StringComparison.OrdinalIgnoreCase)
                && !string.Equals(uri.Scheme, Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase)))
        {
            return null;
        }

        Directory.CreateDirectory(cacheDirectory);
        string key = Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(trimmed)))[..24];
        string finalPath = Path.Combine(cacheDirectory, key + ".img");
        if (File.Exists(finalPath) && new FileInfo(finalPath).Length > 64)
        {
            return finalPath;
        }

        const int maxArtworkBytes = 4 * 1024 * 1024;
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromSeconds(12));
        using var resp = await PublicHttp.Media.GetAsync(trimmed, timeout.Token).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode) return null;
        if (resp.Content.Headers.ContentLength is { } len && (len <= 64 || len > maxArtworkBytes)) return null;

        await using var stream = await resp.Content.ReadAsStreamAsync(timeout.Token).ConfigureAwait(false);
        using var ms = new MemoryStream();
        byte[] buf = new byte[16384];
        while (true)
        {
            int r = await stream.ReadAsync(buf, timeout.Token).ConfigureAwait(false);
            if (r == 0) break;
            if (ms.Length + r > maxArtworkBytes) return null;
            ms.Write(buf, 0, r);
        }
        if (ms.Length <= 64) return null;

        string tmpPath = finalPath + ".tmp." + Guid.NewGuid().ToString("N")[..6];
        try
        {
            await File.WriteAllBytesAsync(tmpPath, ms.ToArray(), ct).ConfigureAwait(false);
            File.Move(tmpPath, finalPath, overwrite: true);
            return finalPath;
        }
        catch
        {
            try { File.Delete(tmpPath); } catch { }
            return null;
        }
    }
}
