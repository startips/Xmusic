namespace Xmusic.Core.Playback;

/// <summary>
/// 1024-point Radix-2 FFT spectrum analyzer feeding the fluid background beat envelope
/// and music-reactive wave/spectrum progress bar.
/// </summary>
public sealed class AudioSpectrumAnalyzer
{
    public const int FftSize = 1024;
    public const int BandCount = 32;

    private readonly float[] _ring = new float[FftSize];
    private readonly double[] _window = new double[FftSize];
    private readonly double[] _real = new double[FftSize];
    private readonly double[] _imag = new double[FftSize];
    private readonly float[] _bands = new float[BandCount];
    private readonly object _lock = new();
    private int _writePos;

    public AudioSpectrumAnalyzer()
    {
        for (int i = 0; i < FftSize; i++)
        {
            _window[i] = 0.5 * (1.0 - Math.Cos(2.0 * Math.PI * i / (FftSize - 1)));
        }
    }

    public void SubmitMonoSamples(ReadOnlySpan<float> samples)
    {
        lock (_lock)
        {
            for (int i = 0; i < samples.Length; i++)
            {
                float s = samples[i];
                _ring[_writePos] = float.IsFinite(s) ? s : 0f;
                _writePos = (_writePos + 1) & (FftSize - 1);
            }
        }
    }

    public float SampleBands(Span<float> destination)
    {
        lock (_lock)
        {
            int pos = _writePos;
            for (int i = 0; i < FftSize; i++)
            {
                _real[i] = _ring[(pos + i) & (FftSize - 1)] * _window[i];
                _imag[i] = 0.0;
            }
        }

        ComputeFft(_real, _imag);

        int half = FftSize / 2;
        float bassAccum = 0f;
        int bassBins = 0;

        for (int b = 0; b < BandCount; b++)
        {
            double t0 = (double)b / BandCount;
            double t1 = (double)(b + 1) / BandCount;
            int binStart = Math.Max(1, (int)Math.Pow(half, t0));
            int binEnd = Math.Clamp((int)Math.Pow(half, t1), binStart + 1, half);

            double sum = 0.0;
            for (int k = binStart; k < binEnd; k++)
            {
                double mag = Math.Sqrt(_real[k] * _real[k] + _imag[k] * _imag[k]) / (FftSize * 0.25);
                sum += mag;
            }
            double avg = sum / Math.Max(1, binEnd - binStart);
            float level = (float)Math.Clamp(Math.Log10(1.0 + avg * 18.0) / Math.Log10(19.0), 0.0, 1.0);
            _bands[b] = level;
            if (b < 6)
            {
                bassAccum += level;
                bassBins++;
            }
        }

        int copyCount = Math.Min(destination.Length, BandCount);
        _bands.AsSpan(0, copyCount).CopyTo(destination);
        return bassBins > 0 ? bassAccum / bassBins : 0f;
    }

    private static void ComputeFft(double[] real, double[] imag)
    {
        int n = real.Length;
        int j = 0;
        for (int i = 0; i < n; i++)
        {
            if (i < j)
            {
                (real[i], real[j]) = (real[j], real[i]);
                (imag[i], imag[j]) = (imag[j], imag[i]);
            }
            int bit = n >> 1;
            while ((j & bit) != 0)
            {
                j ^= bit;
                bit >>= 1;
            }
            j |= bit;
        }

        for (int len = 2; len <= n; len <<= 1)
        {
            double ang = -2.0 * Math.PI / len;
            double wLenR = Math.Cos(ang);
            double wLenI = Math.Sin(ang);
            int halfLen = len >> 1;
            for (int i = 0; i < n; i += len)
            {
                double wR = 1.0;
                double wI = 0.0;
                for (int k = 0; k < halfLen; k++)
                {
                    int u = i + k;
                    int v = u + halfLen;
                    double tR = real[v] * wR - imag[v] * wI;
                    double tI = real[v] * wI + imag[v] * wR;
                    real[v] = real[u] - tR;
                    imag[v] = imag[u] - tI;
                    real[u] += tR;
                    imag[u] += tI;

                    double nextWR = wR * wLenR - wI * wLenI;
                    wI = wR * wLenI + wI * wLenR;
                    wR = nextWR;
                }
            }
        }
    }
}
