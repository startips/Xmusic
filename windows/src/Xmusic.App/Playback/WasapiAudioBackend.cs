using NAudio.CoreAudioApi;
using NAudio.CoreAudioApi.Interfaces;
using NAudio.Wave;
using NAudio.Wave.SampleProviders;
using Xmusic.Core.Playback;

namespace Xmusic.App.Playback;

public sealed record AudioOutputDeviceInfo(string Id, string FriendlyName, bool IsDefault);

/// <summary>
/// Native WASAPI (Shared + Exclusive mode) + MediaFoundation audio backend with
/// zero-allocation 64-bit DSP, 1024-pt FFT spectrum output, disk LRU streaming cache,
/// generation tokens (no double playback), and headphone/DAC hot-plug auto-pause.
/// </summary>
public sealed class WasapiAudioBackend : IMMNotificationClient, IDisposable
{
    private readonly object _lock = new();
    private readonly AudioStreamCache _streamCache;
    private readonly XmusicDspEngine _dsp = new();
    private readonly AudioSpectrumAnalyzer _spectrum = new();
    private readonly MMDeviceEnumerator _deviceEnumerator = new();

    private MediaFoundationReader? _reader;
    private WasapiOut? _output;
    private DspSpectrumSampleProvider? _dspProvider;
    private string? _activeCacheKey;
    private string? _activeDeviceId;
    private string? _preferredDeviceId;
    private bool _exclusiveMode;
    private float _volume = 0.85f;
    private DspParameters _dspParams = DspParameters.Flat;
    private long _loadToken;
    private bool _isPlaying;
    private bool _disposed;

    public event Action<bool>? PlaybackStateChanged;
    public event Action? TrackEnded;
    public event Action<string>? PlaybackError;
    public event Action? OutputDevicesChanged;

    public AudioSpectrumAnalyzer Spectrum => _spectrum;
    public bool IsPlaying => _isPlaying;
    public double PositionSeconds
    {
        get
        {
            lock (_lock)
            {
                return _reader?.CurrentTime.TotalSeconds ?? 0.0;
            }
        }
    }

    public double DurationSeconds
    {
        get
        {
            lock (_lock)
            {
                return _reader?.TotalTime.TotalSeconds ?? 0.0;
            }
        }
    }

    public WasapiAudioBackend(string cacheDirectory, int maxCacheSizeMb = 1024)
    {
        _streamCache = new AudioStreamCache(cacheDirectory, maxCacheSizeMb);
        try
        {
            _deviceEnumerator.RegisterEndpointNotificationCallback(this);
        }
        catch
        {
            // Ignore in headless/CI environments without audio endpoints
        }
    }

    public IReadOnlyList<AudioOutputDeviceInfo> GetOutputDevices()
    {
        var list = new List<AudioOutputDeviceInfo>();
        try
        {
            string? defaultId = null;
            try
            {
                using var def = _deviceEnumerator.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia);
                defaultId = def.ID;
            }
            catch { }

            foreach (var dev in _deviceEnumerator.EnumerateAudioEndPoints(DataFlow.Render, DeviceState.Active))
            {
                using (dev)
                {
                    list.Add(new AudioOutputDeviceInfo(dev.ID, dev.FriendlyName, dev.ID == defaultId));
                }
            }
        }
        catch
        {
            // Audio endpoint enumeration unavailable
        }
        return list;
    }

    public void SetVolume(float volume)
    {
        _volume = Math.Clamp(volume, 0f, 1f);
        lock (_lock)
        {
            if (_dspProvider is not null) _dspProvider.Volume = _volume;
        }
    }

    public void UpdateDsp(DspParameters parameters)
    {
        _dspParams = parameters;
        lock (_lock)
        {
            double sr = _reader?.WaveFormat.SampleRate ?? 48000.0;
            _dsp.Configure(sr, parameters);
        }
    }

    public void SetOutputConfiguration(string? deviceId, bool exclusiveMode)
    {
        _preferredDeviceId = deviceId;
        _exclusiveMode = exclusiveMode;
    }

    public async Task PlayUrlAsync(string trackId, string quality, string url, CancellationToken ct)
    {
        long token = Interlocked.Increment(ref _loadToken);
        string cacheKey = AudioStreamCache.MakeKey(trackId, quality);
        _streamCache.MarkActive(cacheKey);

        try
        {
            string localFile = await _streamCache.GetOrDownloadAsync(cacheKey, url, ct).ConfigureAwait(false);
            if (token != Interlocked.Read(ref _loadToken) || ct.IsCancellationRequested)
            {
                _streamCache.UnmarkActive(cacheKey);
                return;
            }

            StartLocalFile(localFile, cacheKey, token);
        }
        catch (OperationCanceledException)
        {
            _streamCache.UnmarkActive(cacheKey);
        }
        catch (Exception ex)
        {
            _streamCache.UnmarkActive(cacheKey);
            if (token == Interlocked.Read(ref _loadToken))
            {
                PlaybackError?.Invoke(ex.Message);
            }
        }
    }

    public void PlayLocalFile(string filePath)
    {
        long token = Interlocked.Increment(ref _loadToken);
        StartLocalFile(filePath, cacheKey: null, token);
    }

    private void StartLocalFile(string filePath, string? cacheKey, long token)
    {
        lock (_lock)
        {
            if (_disposed || token != Interlocked.Read(ref _loadToken)) return;
            StopInternalLocked();

            var reader = new MediaFoundationReader(filePath);
            ISampleProvider sampleProvider = reader.ToSampleProvider();
            if (sampleProvider.WaveFormat.Channels == 1)
            {
                sampleProvider = new MonoToStereoSampleProvider(sampleProvider);
            }

            _dsp.Configure(sampleProvider.WaveFormat.SampleRate, _dspParams);
            _dsp.ResetState();
            var dspProvider = new DspSpectrumSampleProvider(sampleProvider, _dsp, _spectrum)
            {
                Volume = _volume,
            };

            MMDevice? device = ResolveDeviceLocked();
            var shareMode = _exclusiveMode ? AudioClientShareMode.Exclusive : AudioClientShareMode.Shared;
            WasapiOut output;
            try
            {
                output = device is not null
                    ? new WasapiOut(device, shareMode, useEventSync: true, latency: 80)
                    : new WasapiOut(shareMode, useEventSync: true, latency: 80);
                output.Init(dspProvider);
            }
            catch when (_exclusiveMode)
            {
                // Graceful fallback to shared mode if exclusive device format is unsupported
                output = device is not null
                    ? new WasapiOut(device, AudioClientShareMode.Shared, useEventSync: true, latency: 80)
                    : new WasapiOut(AudioClientShareMode.Shared, useEventSync: true, latency: 80);
                output.Init(dspProvider);
            }

            output.PlaybackStopped += (_, args) => OnWasapiPlaybackStopped(token, args);

            _reader = reader;
            _dspProvider = dspProvider;
            _output = output;
            _activeCacheKey = cacheKey;
            _activeDeviceId = device?.ID;
            _isPlaying = true;
            output.Play();
        }

        PlaybackStateChanged?.Invoke(true);
    }

    public void TogglePlayPause()
    {
        if (_isPlaying) Pause();
        else Resume();
    }

    public void Pause()
    {
        bool changed = false;
        lock (_lock)
        {
            if (_output is not null && _output.PlaybackState == PlaybackState.Playing)
            {
                _output.Pause();
                _isPlaying = false;
                changed = true;
            }
        }
        if (changed) PlaybackStateChanged?.Invoke(false);
    }

    public void Resume()
    {
        bool changed = false;
        lock (_lock)
        {
            if (_output is not null && _output.PlaybackState != PlaybackState.Playing)
            {
                _output.Play();
                _isPlaying = true;
                changed = true;
            }
        }
        if (changed) PlaybackStateChanged?.Invoke(true);
    }

    public void Seek(double seconds)
    {
        lock (_lock)
        {
            if (_reader is null) return;
            double clamped = Math.Clamp(seconds, 0.0, Math.Max(0.0, _reader.TotalTime.TotalSeconds - 0.1));
            _reader.CurrentTime = TimeSpan.FromSeconds(clamped);
            _dsp.ResetState();
        }
    }

    public void Stop()
    {
        Interlocked.Increment(ref _loadToken);
        lock (_lock)
        {
            StopInternalLocked();
        }
        PlaybackStateChanged?.Invoke(false);
    }

    private void OnWasapiPlaybackStopped(long token, StoppedEventArgs args)
    {
        if (token != Interlocked.Read(ref _loadToken)) return;

        bool reachedEnd = false;
        lock (_lock)
        {
            _isPlaying = false;
            if (args.Exception is null && _reader is not null)
            {
                double remaining = _reader.TotalTime.TotalSeconds - _reader.CurrentTime.TotalSeconds;
                reachedEnd = remaining <= 0.6;
            }
        }

        PlaybackStateChanged?.Invoke(false);
        if (args.Exception is not null)
        {
            PlaybackError?.Invoke(args.Exception.Message);
        }
        else if (reachedEnd)
        {
            TrackEnded?.Invoke();
        }
    }

    private MMDevice? ResolveDeviceLocked()
    {
        try
        {
            if (!string.IsNullOrWhiteSpace(_preferredDeviceId))
            {
                return _deviceEnumerator.GetDevice(_preferredDeviceId);
            }
            return _deviceEnumerator.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia);
        }
        catch
        {
            return null;
        }
    }

    private void StopInternalLocked()
    {
        _isPlaying = false;
        if (_output is not null)
        {
            try { _output.Stop(); } catch { }
            try { _output.Dispose(); } catch { }
            _output = null;
        }
        if (_reader is not null)
        {
            try { _reader.Dispose(); } catch { }
            _reader = null;
        }
        _dspProvider = null;
        if (_activeCacheKey is not null)
        {
            _streamCache.UnmarkActive(_activeCacheKey);
            _activeCacheKey = null;
        }
    }

    // MARK: - IMMNotificationClient (headphone/USB DAC hot-plug handling)

    public void OnDeviceStateChanged(string deviceId, DeviceState newState)
    {
        if (deviceId == _activeDeviceId && newState != DeviceState.Active)
        {
            Pause();
        }
        OutputDevicesChanged?.Invoke();
    }

    public void OnDeviceAdded(string pwstrDeviceId) => OutputDevicesChanged?.Invoke();
    public void OnDeviceRemoved(string deviceId)
    {
        if (deviceId == _activeDeviceId) Pause();
        OutputDevicesChanged?.Invoke();
    }

    public void OnDefaultDeviceChanged(DataFlow flow, Role role, string defaultDeviceId)
    {
        if (flow == DataFlow.Render && role == Role.Multimedia)
        {
            OutputDevicesChanged?.Invoke();
        }
    }

    public void OnPropertyValueChanged(string pwstrDeviceId, PropertyKey key) { }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        try { _deviceEnumerator.UnregisterEndpointNotificationCallback(this); } catch { }
        lock (_lock)
        {
            StopInternalLocked();
        }
        _deviceEnumerator.Dispose();
    }

    private sealed class DspSpectrumSampleProvider : ISampleProvider
    {
        private readonly ISampleProvider _source;
        private readonly XmusicDspEngine _dsp;
        private readonly AudioSpectrumAnalyzer _spectrum;
        private float[] _monoScratch = new float[2048];

        public float Volume { get; set; } = 1f;
        public WaveFormat WaveFormat => _source.WaveFormat;

        public DspSpectrumSampleProvider(ISampleProvider source, XmusicDspEngine dsp, AudioSpectrumAnalyzer spectrum)
        {
            _source = source;
            _dsp = dsp;
            _spectrum = spectrum;
        }

        public int Read(float[] buffer, int offset, int count)
        {
            int read = _source.Read(buffer, offset, count);
            if (read <= 0) return read;

            var span = buffer.AsSpan(offset, read);
            _dsp.ProcessStereoInterleaved(span);

            float vol = Volume;
            int frames = read / 2;
            if (_monoScratch.Length < frames)
            {
                _monoScratch = new float[frames];
            }

            for (int f = 0; f < frames; f++)
            {
                int i = f * 2;
                float l = span[i] * vol;
                float r = span[i + 1] * vol;
                span[i] = l;
                span[i + 1] = r;
                _monoScratch[f] = 0.5f * (l + r);
            }

            _spectrum.SubmitMonoSamples(_monoScratch.AsSpan(0, frames));
            return read;
        }
    }
}
