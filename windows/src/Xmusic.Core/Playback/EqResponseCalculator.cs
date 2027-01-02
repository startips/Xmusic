namespace Xmusic.Core.Playback;

/// <summary>
/// Evaluates the exact log-frequency magnitude response (in dB, 20 Hz .. 20 kHz) of Xmusic's
/// 5-band parametric peaking EQ (60 / 230 / 910 / 3600 / 14000 Hz, Q = 0.85) + 85 Hz low-shelf
/// Bass Boost + Loudness preamp so the Settings DSP card can render a live, zero-allocation curve.
/// </summary>
public static class EqResponseCalculator
{
    private const double SampleRate = 48_000.0;

    public static void SampleResponseDb(
        DspParameters parameters,
        Span<float> outDb,
        double minHz = 24.0,
        double maxHz = 18_000.0)
    {
        if (outDb.IsEmpty) return;
        if (!parameters.Enabled)
        {
            outDb.Clear();
            return;
        }

        Span<(double B0, double B1, double B2, double A1, double A2)> filters = stackalloc (double, double, double, double, double)[6];
        int filterCount = 0;

        ReadOnlySpan<int> bandsMb =
        [
            parameters.Band0Mb,
            parameters.Band1Mb,
            parameters.Band2Mb,
            parameters.Band3Mb,
            parameters.Band4Mb,
        ];

        for (int i = 0; i < 5; i++)
        {
            double db = Math.Clamp(bandsMb[i], -1500, 1500) / 100.0;
            if (Math.Abs(db) > 0.02)
            {
                filters[filterCount++] = MakePeakingBiquad(XmusicDspEngine.CenterFrequenciesHz[i], XmusicDspEngine.EqQ, db);
            }
        }

        double bassDb = Math.Clamp(parameters.BassBoostPermille, 0, 1000) / 1000.0 * 9.0;
        if (bassDb > 0.02)
        {
            filters[filterCount++] = MakeLowShelfBiquad(XmusicDspEngine.BassShelfHz, XmusicDspEngine.BassShelfQ, bassDb);
        }

        double preampDb = Math.Clamp(parameters.LoudnessGainMb, 0, 1500) / 100.0;
        double logRatio = Math.Log(maxHz / minHz);
        int n = outDb.Length;

        for (int i = 0; i < n; i++)
        {
            double t = n > 1 ? (double)i / (n - 1) : 0.5;
            double freq = minHz * Math.Exp(logRatio * t);
            double w = 2.0 * Math.PI * freq / SampleRate;
            double cosW = Math.Cos(w);
            double cos2W = Math.Cos(2.0 * w);
            double sinW = Math.Sin(w);
            double sin2W = Math.Sin(2.0 * w);

            double totalDb = preampDb;
            for (int f = 0; f < filterCount; f++)
            {
                var (b0, b1, b2, a1, a2) = filters[f];
                double numRe = b0 + b1 * cosW + b2 * cos2W;
                double numIm = -(b1 * sinW + b2 * sin2W);
                double denRe = 1.0 + a1 * cosW + a2 * cos2W;
                double denIm = -(a1 * sinW + a2 * sin2W);
                double magSq = (numRe * numRe + numIm * numIm) / Math.Max(1e-12, denRe * denRe + denIm * denIm);
                totalDb += 10.0 * Math.Log10(Math.Max(1e-12, magSq));
            }

            outDb[i] = (float)Math.Clamp(totalDb, -18.0, 18.0);
        }
    }

    private static (double B0, double B1, double B2, double A1, double A2) MakePeakingBiquad(double freq, double q, double dbGain)
    {
        double a = Math.Pow(10.0, dbGain / 40.0);
        double w0 = 2.0 * Math.PI * freq / SampleRate;
        double cosW0 = Math.Cos(w0);
        double alpha = Math.Sin(w0) / (2.0 * q);
        double a0 = 1.0 + alpha / a;
        return (
            (1.0 + alpha * a) / a0,
            (-2.0 * cosW0) / a0,
            (1.0 - alpha * a) / a0,
            (-2.0 * cosW0) / a0,
            (1.0 - alpha / a) / a0
        );
    }

    private static (double B0, double B1, double B2, double A1, double A2) MakeLowShelfBiquad(double freq, double slopeQ, double dbGain)
    {
        double a = Math.Pow(10.0, dbGain / 40.0);
        double w0 = 2.0 * Math.PI * freq / SampleRate;
        double cosW0 = Math.Cos(w0);
        double alpha = Math.Sin(w0) / (2.0 * slopeQ);
        double twoSqrtAAlpha = 2.0 * Math.Sqrt(a) * alpha;
        double a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha;
        return (
            a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha) / a0,
            2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0) / a0,
            a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0,
            -2.0 * ((a - 1.0) + (a + 1.0) * cosW0) / a0,
            ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
        );
    }
}
