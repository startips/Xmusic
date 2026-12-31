namespace Xmusic.Core.Playback;

public readonly record struct DspParameters(
    bool Enabled,
    int Band0Mb,
    int Band1Mb,
    int Band2Mb,
    int Band3Mb,
    int Band4Mb,
    int BassBoostPermille,
    int LoudnessGainMb,
    bool VolumeNorm
)
{
    public static DspParameters Flat => new(false, 0, 0, 0, 0, 0, 0, 0, false);
}

/// <summary>
/// Zero-allocation 64-bit floating-point audio DSP processor aligned 1:1 with Android
/// (XmusicDspAudioProcessor.kt) and macOS (XmusicDspEngine.swift):
/// - 5-band parametric EQ at 60 / 230 / 910 / 3600 / 14000 Hz (Q = 0.85)
/// - 85 Hz low-shelf bass boost (Q = 0.7071)
/// - Loudness gain + slow RMS adaptive normalization + stereo-linked limiter (ceiling 0.96)
/// </summary>
public sealed class XmusicDspEngine
{
    public static readonly double[] CenterFrequenciesHz = [60.0, 230.0, 910.0, 3600.0, 14000.0];
    public const double EqQ = 0.85;
    public const double BassShelfHz = 85.0;
    public const double BassShelfQ = 0.7071067811865476;
    public const double LimiterCeiling = 0.96;

    private struct BiquadState
    {
        public double B0, B1, B2, A1, A2;
        public double Z1L, Z2L, Z1R, Z2R;

        public void SetBypass()
        {
            B0 = 1.0; B1 = 0.0; B2 = 0.0; A1 = 0.0; A2 = 0.0;
        }

        public void ResetDelay()
        {
            Z1L = Z2L = Z1R = Z2R = 0.0;
        }
    }

    private readonly BiquadState[] _filters = new BiquadState[6]; // 0..4 EQ, 5 bass shelf
    private double _sampleRate = 48000.0;
    private DspParameters _params = DspParameters.Flat;
    private double _loudnessLinear = 1.0;
    private double _rmsEnergy = 0.04;

    public XmusicDspEngine(double sampleRate = 48000.0)
    {
        Configure(sampleRate, DspParameters.Flat);
    }

    public void Configure(double sampleRate, DspParameters parameters)
    {
        _sampleRate = Math.Clamp(sampleRate, 8000.0, 384000.0);
        _params = parameters;

        if (!parameters.Enabled)
        {
            for (int i = 0; i < _filters.Length; i++) _filters[i].SetBypass();
            _loudnessLinear = 1.0;
            return;
        }

        ReadOnlySpan<int> bands = [parameters.Band0Mb, parameters.Band1Mb, parameters.Band2Mb, parameters.Band3Mb, parameters.Band4Mb];
        for (int i = 0; i < 5; i++)
        {
            double gainDb = Math.Clamp(bands[i], -1500, 1500) / 100.0;
            SetPeakingEq(ref _filters[i], _sampleRate, CenterFrequenciesHz[i], EqQ, gainDb);
        }

        double bassDb = Math.Clamp(parameters.BassBoostPermille, 0, 1000) / 1000.0 * 9.0;
        SetLowShelf(ref _filters[5], _sampleRate, BassShelfHz, BassShelfQ, bassDb);

        double loudnessDb = Math.Clamp(parameters.LoudnessGainMb, 0, 1500) / 100.0;
        _loudnessLinear = Math.Pow(10.0, loudnessDb / 20.0);
    }

    public void ResetState()
    {
        for (int i = 0; i < _filters.Length; i++) _filters[i].ResetDelay();
        _rmsEnergy = 0.04;
    }

    /// <summary>
    /// Processes interleaved stereo float samples in-place with zero heap allocations.
    /// </summary>
    public void ProcessStereoInterleaved(Span<float> interleavedSamples)
    {
        int frames = interleavedSamples.Length / 2;
        bool enabled = _params.Enabled;
        bool norm = enabled && _params.VolumeNorm;
        double gain = enabled ? _loudnessLinear : 1.0;
        double rmsAlpha = 1.0 - Math.Exp(-1.0 / (0.35 * _sampleRate));

        for (int f = 0; f < frames; f++)
        {
            int idx = f * 2;
            double l = interleavedSamples[idx];
            double r = interleavedSamples[idx + 1];
            if (!double.IsFinite(l)) l = 0.0;
            if (!double.IsFinite(r)) r = 0.0;

            if (enabled)
            {
                for (int i = 0; i < _filters.Length; i++)
                {
                    ref var bq = ref _filters[i];
                    double outL = bq.B0 * l + bq.Z1L;
                    bq.Z1L = bq.B1 * l - bq.A1 * outL + bq.Z2L;
                    bq.Z2L = bq.B2 * l - bq.A2 * outL;
                    l = outL;

                    double outR = bq.B0 * r + bq.Z1R;
                    bq.Z1R = bq.B1 * r - bq.A1 * outR + bq.Z2R;
                    bq.Z2R = bq.B2 * r - bq.A2 * outR;
                    r = outR;
                }

                l *= gain;
                r *= gain;

                if (norm)
                {
                    double instPower = 0.5 * (l * l + r * r);
                    _rmsEnergy += rmsAlpha * (instPower - _rmsEnergy);
                    double rms = Math.Sqrt(Math.Max(_rmsEnergy, 1e-6));
                    double normGain = Math.Clamp(0.20 / rms, 0.5, 2.5);
                    l *= normGain;
                    r *= normGain;
                }
            }

            // Stereo-linked soft ceiling limiter at 0.96
            double peak = Math.Max(Math.Abs(l), Math.Abs(r));
            if (peak > LimiterCeiling)
            {
                double scale = LimiterCeiling / peak;
                l *= scale;
                r *= scale;
            }

            interleavedSamples[idx] = double.IsFinite(l) ? (float)l : 0f;
            interleavedSamples[idx + 1] = double.IsFinite(r) ? (float)r : 0f;
        }
    }

    private static void SetPeakingEq(ref BiquadState st, double sr, double freqHz, double q, double gainDb)
    {
        if (Math.Abs(gainDb) < 0.01 || freqHz >= sr * 0.45)
        {
            st.SetBypass();
            return;
        }
        double a = Math.Pow(10.0, gainDb / 40.0);
        double w0 = 2.0 * Math.PI * freqHz / sr;
        double cosW = Math.Cos(w0);
        double alpha = Math.Sin(w0) / (2.0 * q);
        double a0 = 1.0 + alpha / a;
        st.B0 = (1.0 + alpha * a) / a0;
        st.B1 = (-2.0 * cosW) / a0;
        st.B2 = (1.0 - alpha * a) / a0;
        st.A1 = (-2.0 * cosW) / a0;
        st.A2 = (1.0 - alpha / a) / a0;
    }

    private static void SetLowShelf(ref BiquadState st, double sr, double freqHz, double q, double gainDb)
    {
        if (Math.Abs(gainDb) < 0.01 || freqHz >= sr * 0.45)
        {
            st.SetBypass();
            return;
        }
        double a = Math.Pow(10.0, gainDb / 40.0);
        double w0 = 2.0 * Math.PI * freqHz / sr;
        double cosW = Math.Cos(w0);
        double sinW = Math.Sin(w0);
        double alpha = sinW / (2.0 * q);
        double twoSqrtAAlpha = 2.0 * Math.Sqrt(a) * alpha;

        double a0 = (a + 1.0) + (a - 1.0) * cosW + twoSqrtAAlpha;
        st.B0 = (a * ((a + 1.0) - (a - 1.0) * cosW + twoSqrtAAlpha)) / a0;
        st.B1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW)) / a0;
        st.B2 = (a * ((a + 1.0) - (a - 1.0) * cosW - twoSqrtAAlpha)) / a0;
        st.A1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW)) / a0;
        st.A2 = ((a + 1.0) + (a - 1.0) * cosW - twoSqrtAAlpha) / a0;
    }
}
