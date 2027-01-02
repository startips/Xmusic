using NAudio.CoreAudioApi;
using NAudio.Wave;
using NAudio.Wave.SampleProviders;
using Windows.Media.Devices;
using Xmusic.Core.Playback;

namespace Xmusic.App.Playback;

public sealed record AudioOutputDeviceInfo(string Id, string FriendlyName, bool IsDefault);

/// <summary>
/// Native WASAPI (Shared + Exclusive mode) + MediaFoundation audio backend with
/// zero-allocation 64-bit DSP, 1024-pt FFT spectrum output, disk LRU streaming cache,
/// generation tokens (no double playback), and headphone/DAC hot-plug auto-pause.
/// </summary>
#pragma warning disable CS0618
public sealed class WasapiAudioBackend : IDisposable
{
    // Guards only fast pointer swaps (never held during Stop/Dispose/Init/IO)
    private readonly object _stateLock = new();
    private readonly SemaphoreSlim _lifecycleGate = new(1, 1);
    private readonly AudioStreamCache _streamCache;
    private readonly XmusicDspEngine _dsp = new();
    private readonly AudioSpectrumAnalyzer _spectrum = new();
    private readonly MMDeviceEnumerator _deviceEnumerator = new();

    private MediaFoundationReader? _reader;
    private WasapiOut? _output;
    private EventHandler<StoppedEventArgs>? _stoppedHandler;
    private DspSpectrumSampleProvider? _dspProvider;
    private string? _activeCacheKey;
    private string? _activeDeviceId;
    private string? _preferredDeviceId;
    private bool _exclusiveMode;
    private float _volume = 0.85f;
    private DspParameters _dspParams = DspParameters.Flat;
    private CancellationToken _outputRequest;
    private long _positionBits;
    private long _durationBits;
    private volatile bool _isPlaying;
    private volatile bool _disposed;

    public event Action<CancellationToken, bool>? PlaybackStateChanged;
    public event Action<CancellationToken>? TrackEnded;
    public event Action<CancellationToken, string>? PlaybackError;
    public event Action? OutputDevicesChanged;

    public AudioSpectrumAnalyzer Spectrum => _spectrum;
    public bool IsPlaying => _isPlaying;
    public bool HasLoadedMedia
    {
        get { lock (_stateLock) { return _output is not null; } }
    }

    /// <summary>Lock-free atomic position read safe for high-frequency UI thread polling.</summary>
    public double PositionSeconds => BitConverter.Int64BitsToDouble(Volatile.Read(ref _positionBits));

    /// <summary>Lock-free atomic duration read safe for high-frequency UI thread polling.</summary>
    public double DurationSeconds => BitConverter.Int64BitsToDouble(Volatile.Read(ref _durationBits));

    private void SetPositionSeconds(double seconds) =>
        Volatile.Write(ref _positionBits, BitConverter.DoubleToInt64Bits(Math.Max(0.0, seconds)));

    private void SetDurationSeconds(double seconds) =>
        Volatile.Write(ref _durationBits, BitConverter.DoubleToInt64Bits(Math.Max(0.0, seconds)));

    public WasapiAudioBackend(string cacheDirectory, int maxCacheSizeMb = 1024)
    {
        _streamCache = new AudioStreamCache(cacheDirectory, maxCacheSizeMb);
        try
        {
            MediaDevice.DefaultAudioRenderDeviceChanged += OnDefaultRenderDeviceChanged;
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
        DspSpectrumSampleProvider? provider;
        lock (_stateLock) { provider = _dspProvider; }
        if (provider is not null) provider.Volume = _volume;
    }

    public void UpdateDsp(DspParameters parameters)
    {
        _dspParams = parameters;
        DspSpectrumSampleProvider? provider;
        lock (_stateLock) { provider = _dspProvider; }
        provider?.UpdateDsp(parameters);
    }

    public void SetOutputConfiguration(string? deviceId, bool exclusiveMode)
    {
        _preferredDeviceId = deviceId;
        _exclusiveMode = exclusiveMode;
    }

    public void SetCacheMaxSizeMb(int maxSizeMb) => _streamCache.SetMaxSizeMb(maxSizeMb);

    public (long TotalBytes, int FileCount) GetAudioCacheStats() => _streamCache.GetCacheStats();

    public int ClearAudioCache() => _streamCache.ClearAllInactive();

    public bool HasCachedFile(string trackId, string quality) =>
        _streamCache.TryGetCompleteFile(AudioStreamCache.MakeKey(trackId, quality)) is not null;

    public Task<string?> PrefetchUrlAsync(string trackId, string quality, string url, CancellationToken ct)
    {
        if (_disposed || ct.IsCancellationRequested) return Task.FromResult<string?>(null);
        string cacheKey = AudioStreamCache.MakeKey(trackId, quality);
        return _streamCache.PrefetchAsync(cacheKey, url, ct);
    }

    public async Task PlayUrlAsync(string trackId, string quality, string url, CancellationToken ct, double startPositionSec = 0.0)
    {
        if (_disposed || ct.IsCancellationRequested) return;
        string cacheKey = AudioStreamCache.MakeKey(trackId, quality);
        _streamCache.MarkActive(cacheKey);

        try
        {
            string localFile = await _streamCache.GetOrDownloadAsync(cacheKey, url, ct).ConfigureAwait(false);
            if (_disposed || ct.IsCancellationRequested)
            {
                _streamCache.UnmarkActive(cacheKey);
                return;
            }

            await Task.Run(() => StartLocalFileAsync(localFile, cacheKey, ct, startPositionSec)).ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (ct.IsCancellationRequested)
        {
            _streamCache.UnmarkActive(cacheKey);
        }
        catch (Exception ex)
        {
            _streamCache.UnmarkActive(cacheKey);
            if (!_disposed && !ct.IsCancellationRequested)
            {
                PlaybackError?.Invoke(ct, ex.Message);
            }
        }
    }

    public void PlayLocalFile(string filePath, CancellationToken request, double startPositionSec = 0.0)
    {
        _ = Task.Run(() => StartLocalFileAsync(filePath, cacheKey: null, request, startPositionSec));
    }

    private async Task StartLocalFileAsync(string filePath, string? cacheKey, CancellationToken request, double startPositionSec = 0.0)
    {
        await _lifecycleGate.WaitAsync().ConfigureAwait(false);
        MediaFoundationReader? reader = null;
        WasapiOut? output = null;
        bool attached = false;
        try
        {
            if (_disposed || request.IsCancellationRequested) return;
            DetachAndDisposeActive();
            reader = new MediaFoundationReader(filePath);
            double totalDuration = Math.Max(0.0, reader.TotalTime.TotalSeconds);
            ISampleProvider sampleProvider = reader.ToSampleProvider();
            if (sampleProvider.WaveFormat.Channels == 1)
            {
                sampleProvider = new MonoToStereoSampleProvider(sampleProvider);
            }

            _dsp.Configure(sampleProvider.WaveFormat.SampleRate, _dspParams);
            _dsp.ResetState();
            var dspProvider = new DspSpectrumSampleProvider(reader, sampleProvider, _dsp, _spectrum, seconds =>
            {
                if (!request.IsCancellationRequested) SetPositionSeconds(seconds);
            })
            {
                Volume = _volume,
            };

            MMDevice? device = ResolveDevice();
            var shareMode = _exclusiveMode ? AudioClientShareMode.Exclusive : AudioClientShareMode.Shared;
            try
            {
                output = device is not null
                    ? new WasapiOut(device, shareMode, useEventSync: true, latency: 80)
                    : new WasapiOut(shareMode, useEventSync: true, latency: 80);
                output.Init(dspProvider);
            }
            catch when (shareMode == AudioClientShareMode.Exclusive && !request.IsCancellationRequested)
            {
                try { output?.Dispose(); } catch { }
                output = device is not null
                    ? new WasapiOut(device, AudioClientShareMode.Shared, useEventSync: true, latency: 80)
                    : new WasapiOut(AudioClientShareMode.Shared, useEventSync: true, latency: 80);
                output.Init(dspProvider);
            }

            double initialPos = (double.IsFinite(startPositionSec) && startPositionSec > 0.5 && totalDuration > 2.0)
                ? Math.Clamp(startPositionSec, 0.0, Math.Max(0.0, totalDuration - 1.5))
                : 0.0;
            if (initialPos > 0.5)
            {
                try { dspProvider.SeekSeconds(initialPos); }
                catch { initialPos = 0.0; }
            }

            EventHandler<StoppedEventArgs> stoppedHandler = (_, args) => OnWasapiPlaybackStopped(request, args);
            output.PlaybackStopped += stoppedHandler;
            string? deviceId = device?.ID;
            lock (_stateLock)
            {
                if (_disposed || request.IsCancellationRequested) return;
                SetDurationSeconds(totalDuration);
                SetPositionSeconds(initialPos);
                _reader = reader;
                _outputRequest = request;
                _dspProvider = dspProvider;
                _output = output;
                _stoppedHandler = stoppedHandler;
                _activeCacheKey = cacheKey;
                _activeDeviceId = deviceId;
                _isPlaying = true;
                attached = true;
            }

            output.Play();
            Program.LogInfo("Audio", $"Started playback ({Path.GetFileName(filePath)}, dur={totalDuration:F1}s, sr={sampleProvider.WaveFormat.SampleRate}Hz)");
            PlaybackStateChanged?.Invoke(request, true);
        }
        catch (Exception ex)
        {
            if (attached) DetachAndDisposeActive();
            if (!_disposed && !request.IsCancellationRequested)
            {
                Program.LogCrash("WasapiAudioBackend.StartLocalFileAsync", ex);
                PlaybackError?.Invoke(request, ex.Message);
            }
        }
        finally
        {
            if (!attached)
            {
                try { output?.Dispose(); } catch { }
                try { reader?.Dispose(); } catch { }
                if (cacheKey is not null) _streamCache.UnmarkActive(cacheKey);
            }
            _lifecycleGate.Release();
        }
    }

    public void TogglePlayPause()
    {
        if (_isPlaying) Pause();
        else Resume();
    }

    public void Pause()
    {
        WasapiOut? output;
        CancellationToken request;
        lock (_stateLock) { output = _output; request = _outputRequest; }
        if (output is null || request.IsCancellationRequested) return;

        try
        {
            if (output.PlaybackState == PlaybackState.Playing)
            {
                output.Pause();
                lock (_stateLock)
                {
                    if (_output != output || request.IsCancellationRequested) return;
                    _isPlaying = false;
                }
                PlaybackStateChanged?.Invoke(request, false);
            }
        }
        catch (Exception ex)
        {
            Program.LogCrash("WasapiAudioBackend.Pause", ex);
        }
    }

    public void Resume()
    {
        WasapiOut? output;
        CancellationToken request;
        lock (_stateLock) { output = _output; request = _outputRequest; }
        if (output is null || request.IsCancellationRequested) return;

        try
        {
            if (output.PlaybackState != PlaybackState.Playing)
            {
                output.Play();
                lock (_stateLock)
                {
                    if (_output != output || request.IsCancellationRequested) return;
                    _isPlaying = true;
                }
                PlaybackStateChanged?.Invoke(request, true);
            }
        }
        catch (Exception ex)
        {
            Program.LogCrash("WasapiAudioBackend.Resume", ex);
        }
    }

    public void Seek(double seconds)
    {
        DspSpectrumSampleProvider? provider;
        CancellationToken request;
        lock (_stateLock) { provider = _dspProvider; request = _outputRequest; }
        if (provider is null || request.IsCancellationRequested) return;

        double dur = DurationSeconds;
        double clamped = Math.Clamp(seconds, 0.0, Math.Max(0.0, dur - 0.1));
        SetPositionSeconds(clamped);

        // Execute COM seek on threadpool so UI thread is never blocked by Media Foundation I/O
        _ = Task.Run(async () =>
        {
            await _lifecycleGate.WaitAsync().ConfigureAwait(false);
            try
            {
                if (!_disposed && !request.IsCancellationRequested) provider.SeekSeconds(clamped);
            }
            catch (Exception ex)
            {
                Program.LogCrash("WasapiAudioBackend.Seek", ex);
            }
            finally { _lifecycleGate.Release(); }
        });
    }

    public Task StopPreviousAsync(CancellationToken request) => Task.Run(async () =>
    {
        await _lifecycleGate.WaitAsync().ConfigureAwait(false);
        try
        {
            if (_disposed || request.IsCancellationRequested) return;
            DetachAndDisposeActive();
            SetDurationSeconds(0);
            SetPositionSeconds(0);
        }
        finally { _lifecycleGate.Release(); }
    });

    private void OnWasapiPlaybackStopped(CancellationToken request, StoppedEventArgs args)
    {
        lock (_stateLock)
        {
            if (_disposed || request.IsCancellationRequested || request != _outputRequest) return;
            _isPlaying = false;
        }
        double dur = DurationSeconds;
        double pos = PositionSeconds;
        bool reachedEnd = args.Exception is null && dur > 0.5 && (dur - pos) <= 1.0;

        Program.LogInfo("Audio", $"PlaybackStopped (pos={pos:F1}/{dur:F1}s, reachedEnd={reachedEnd}, err={args.Exception?.Message ?? "none"})");
        PlaybackStateChanged?.Invoke(request, false);

        if (args.Exception is not null)
        {
            PlaybackError?.Invoke(request, args.Exception.Message);
        }
        else if (reachedEnd)
        {
            TrackEnded?.Invoke(request);
        }
    }

    private MMDevice? ResolveDevice()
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

    private void DetachAndDisposeActive()
    {
        WasapiOut? oldOutput;
        EventHandler<StoppedEventArgs>? oldHandler;
        MediaFoundationReader? oldReader;
        string? oldCacheKey;

        lock (_stateLock)
        {
            _isPlaying = false;
            oldOutput = _output;
            oldHandler = _stoppedHandler;
            oldReader = _reader;
            oldCacheKey = _activeCacheKey;

            _output = null;
            _outputRequest = default;
            _stoppedHandler = null;
            _reader = null;
            _dspProvider = null;
            _activeCacheKey = null;
            _activeDeviceId = null;
        }

        if (oldOutput is not null)
        {
            if (oldHandler is not null)
            {
                try { oldOutput.PlaybackStopped -= oldHandler; } catch { }
            }
            try { oldOutput.Stop(); } catch { }
            try { oldOutput.Dispose(); } catch { }
        }
        if (oldReader is not null)
        {
            try { oldReader.Dispose(); } catch { }
        }
        if (oldCacheKey is not null)
        {
            _streamCache.UnmarkActive(oldCacheKey);
        }
    }

    // MARK: - Audio route change handling (headphone/USB DAC hot-plug)

    private void OnDefaultRenderDeviceChanged(object? sender, DefaultAudioRenderDeviceChangedEventArgs args)
    {
        if (args.Role != AudioDeviceRole.Default) return;
        string? activeDev;
        lock (_stateLock) { activeDev = _activeDeviceId; }
        if (activeDev is not null && !string.Equals(activeDev, args.Id, StringComparison.OrdinalIgnoreCase))
        {
            Pause();
        }
        OutputDevicesChanged?.Invoke();
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        try { MediaDevice.DefaultAudioRenderDeviceChanged -= OnDefaultRenderDeviceChanged; } catch { }
        DetachAndDisposeActive();
        try { _deviceEnumerator.Dispose(); } catch { }
    }

    private sealed class DspSpectrumSampleProvider : ISampleProvider
    {
        private readonly object _readerLock = new();
        private readonly MediaFoundationReader _reader;
        private readonly ISampleProvider _source;
        private readonly XmusicDspEngine _dsp;
        private readonly AudioSpectrumAnalyzer _spectrum;
        private readonly Action<double> _onPositionUpdated;
        private readonly double _sampleRate;
        private float[] _monoScratch = new float[2048];
        private long _playedFrames;

        public float Volume { get; set; } = 1f;
        public WaveFormat WaveFormat => _source.WaveFormat;

        public DspSpectrumSampleProvider(
            MediaFoundationReader reader,
            ISampleProvider source,
            XmusicDspEngine dsp,
            AudioSpectrumAnalyzer spectrum,
            Action<double> onPositionUpdated)
        {
            _reader = reader;
            _source = source;
            _dsp = dsp;
            _spectrum = spectrum;
            _onPositionUpdated = onPositionUpdated;
            _sampleRate = Math.Max(8000.0, source.WaveFormat.SampleRate);
        }

        public void UpdateDsp(DspParameters parameters)
        {
            lock (_readerLock)
            {
                _dsp.Configure(_sampleRate, parameters);
            }
        }

        public void SeekSeconds(double seconds)
        {
            lock (_readerLock)
            {
                _reader.CurrentTime = TimeSpan.FromSeconds(seconds);
                _dsp.ResetState();
                _playedFrames = (long)(seconds * _sampleRate);
                _onPositionUpdated(seconds);
            }
        }

        public int Read(float[] buffer, int offset, int count) => Read(buffer.AsSpan(offset, count));

        public int Read(Span<float> buffer)
        {
            int read;
            lock (_readerLock)
            {
                read = _source.Read(buffer);
                if (read <= 0) return read;

                var span = buffer[..read];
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

                _playedFrames += frames;
                _onPositionUpdated(_playedFrames / _sampleRate);
                _spectrum.SubmitMonoSamples(_monoScratch.AsSpan(0, frames));
            }
            return read;
        }
    }
}
#pragma warning restore CS0618
