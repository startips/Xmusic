using System.Diagnostics;
using System.Numerics;
using System.Runtime.InteropServices;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Vortice.D3DCompiler;
using Vortice.Direct3D;
using Vortice.Direct3D11;
using Vortice.DXGI;
using Vortice.Mathematics;
using WinRT;

namespace Xmusic.App.Visuals;

/// <summary>
/// Direct3D 11 SwapChainPanel rendering the 1:1 HLSL port of macOS FluidBg.metal.
/// Automatically halts its render loop when hidden or under Reduce Motion (zero idle GPU).
/// </summary>
public sealed partial class FluidBgView : SwapChainPanel
{
    private static readonly Guid IidSwapChainPanelNative = new("63aad0b8-7c24-40ff-85a8-640d944cc325");

    [StructLayout(LayoutKind.Sequential)]
    private struct FluidUniforms
    {
        public Vector4 ResolutionAndTime;
        public Vector4 BaseColor;
        public Vector4 Orb0, Orb1, Orb2, Orb3;
        public Vector4 Col0, Col1, Col2, Col3;
    }

    private ID3D11Device? _device;
    private ID3D11DeviceContext? _context;
    private IDXGISwapChain1? _swapChain;
    private ID3D11RenderTargetView? _rtv;
    private ID3D11VertexShader? _vs;
    private ID3D11PixelShader? _ps;
    private ID3D11Buffer? _cbuffer;

    private readonly Stopwatch _clock = Stopwatch.StartNew();
    private bool _isVisible;
    private bool _isPlaying = true;
    private float _beatEnergy;
    private bool _renderingHooked;
    private bool _initAttempted;
    private double _lastRenderSec;
    private uint _width;
    private uint _height;

    public FluidBgView()
    {
        Loaded += OnLoaded;
        Unloaded += OnUnloaded;
        SizeChanged += OnSizeChanged;
    }

    public void SetState(bool isVisible, bool isPlaying)
    {
        _isVisible = isVisible;
        _isPlaying = isPlaying;
        if (_isVisible)
        {
            EnsureDeviceResources();
            ResizeSwapChain();
        }
        UpdateRenderLoopSubscription();
        if (_isVisible)
        {
            RenderFrame();
        }
    }

    public void SetBeatEnergy(float bassEnergy)
    {
        float clamped = Math.Clamp(bassEnergy, 0f, 1f);
        _beatEnergy += (clamped - _beatEnergy) * (clamped > _beatEnergy ? 0.35f : 0.12f);
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        // Lazily initialize D3D11 only when Now Playing is actually visible to avoid
        // idle GPU SwapChain overhead on the main window.
        if (_isVisible)
        {
            EnsureDeviceResources();
            ResizeSwapChain();
            UpdateRenderLoopSubscription();
            RenderFrame();
        }
    }

    private void OnUnloaded(object sender, RoutedEventArgs e)
    {
        UnhookRenderLoop();
        DisposeResources();
    }

    private void OnSizeChanged(object sender, SizeChangedEventArgs e)
    {
        ResizeSwapChain();
        if (_isVisible) RenderFrame();
    }

    private void UpdateRenderLoopSubscription()
    {
        bool shouldAnimate = _isVisible && _isPlaying && !Motion.IsReduced && _device is not null;
        if (shouldAnimate && !_renderingHooked)
        {
            CompositionTarget.Rendering += OnCompositionRendering;
            _renderingHooked = true;
        }
        else if (!shouldAnimate && _renderingHooked)
        {
            UnhookRenderLoop();
        }
    }

    private void UnhookRenderLoop()
    {
        if (_renderingHooked)
        {
            CompositionTarget.Rendering -= OnCompositionRendering;
            _renderingHooked = false;
        }
    }

    private void OnCompositionRendering(object? sender, object e)
    {
        if (!_isVisible)
        {
            UnhookRenderLoop();
            return;
        }
        double now = _clock.Elapsed.TotalSeconds;
        if (now - _lastRenderSec < 1.0 / 32.0) return; // Smooth ~30fps fluid shader without saturating UI thread
        _lastRenderSec = now;
        RenderFrame();
    }

    private void EnsureDeviceResources()
    {
        if (_device is not null || _initAttempted) return;
        _initAttempted = true;

        string hlslPath = Path.Combine(AppContext.BaseDirectory, "Visuals", "FluidBg.hlsl");
        if (!File.Exists(hlslPath)) return;

        try
        {
            D3D11.D3D11CreateDevice(
                null,
                DriverType.Hardware,
                DeviceCreationFlags.BgraSupport,
                [FeatureLevel.Level_11_1, FeatureLevel.Level_11_0],
                out _device,
                out _context
            ).CheckError();

            string source = File.ReadAllText(hlslPath);
            var vsBytes = Compiler.Compile(source, "VSMain", hlslPath, "vs_5_0");
            var psBytes = Compiler.Compile(source, "PSMain", hlslPath, "ps_5_0");
            _vs = _device.CreateVertexShader(vsBytes.Span);
            _ps = _device.CreatePixelShader(psBytes.Span);

            _cbuffer = _device.CreateBuffer(
                (uint)Marshal.SizeOf<FluidUniforms>(),
                BindFlags.ConstantBuffer,
                ResourceUsage.Dynamic,
                CpuAccessFlags.Write
            );

            _width = Math.Max(1u, (uint)Math.Ceiling(ActualWidth * Math.Max(1.0, CompositionScaleX)));
            _height = Math.Max(1u, (uint)Math.Ceiling(ActualHeight * Math.Max(1.0, CompositionScaleY)));

            using var dxgiDevice = _device.QueryInterface<IDXGIDevice>();
            using var adapter = dxgiDevice.GetAdapter();
            using var factory = adapter.GetParent<IDXGIFactory2>();

            var scDesc = new SwapChainDescription1
            {
                Width = _width,
                Height = _height,
                Format = Format.B8G8R8A8_UNorm, // Non-sRGB matching macOS bgra8Unorm
                Stereo = false,
                SampleDescription = new SampleDescription(1, 0),
                BufferUsage = Usage.RenderTargetOutput,
                BufferCount = 2,
                Scaling = Scaling.Stretch,
                SwapEffect = SwapEffect.FlipSequential,
                AlphaMode = AlphaMode.Ignore,
            };
            _swapChain = factory.CreateSwapChainForComposition(_device, scDesc);
            AttachSwapChainNative(_swapChain.NativePointer);
            CreateRenderTargetView();
        }
        catch (Exception ex)
        {
            Program.LogCrash("FluidBgView.EnsureDeviceResources", ex);
            DisposeResources();
        }
    }

    private unsafe void AttachSwapChainNative(nint swapChainPtr)
    {
        nint thisPtr = ((IWinRTObject)this).NativeObject.ThisPtr;
        Guid iid = IidSwapChainPanelNative;
        int hr = Marshal.QueryInterface(thisPtr, in iid, out nint panelNative);
        if (hr < 0 || panelNative == 0) return;
        try
        {
            // ISwapChainPanelNative::SetSwapChain is vtable slot 3 (after IUnknown's 0,1,2)
            nint* vtable = *(nint**)panelNative;
            var setSwapChain = (delegate* unmanaged[Stdcall]<nint, nint, int>)vtable[3];
            setSwapChain(panelNative, swapChainPtr);
        }
        finally
        {
            Marshal.Release(panelNative);
        }
    }

    private void CreateRenderTargetView()
    {
        _rtv?.Dispose();
        _rtv = null;
        if (_device is null || _swapChain is null) return;
        using var backBuffer = _swapChain.GetBuffer<ID3D11Texture2D>(0);
        _rtv = _device.CreateRenderTargetView(backBuffer);
    }

    private void ResizeSwapChain()
    {
        if (_swapChain is null || _context is null) return;
        uint w = Math.Max(1u, (uint)Math.Ceiling(ActualWidth * Math.Max(1.0, CompositionScaleX)));
        uint h = Math.Max(1u, (uint)Math.Ceiling(ActualHeight * Math.Max(1.0, CompositionScaleY)));
        if (w == _width && h == _height) return;

        try
        {
            _width = w;
            _height = h;
            _context.OMSetRenderTargets(Array.Empty<ID3D11RenderTargetView>());
            _rtv?.Dispose();
            _rtv = null;
            _swapChain.ResizeBuffers(2, _width, _height, Format.B8G8R8A8_UNorm, SwapChainFlags.None).CheckError();
            CreateRenderTargetView();
        }
        catch (Exception ex)
        {
            Program.LogCrash("FluidBgView.ResizeSwapChain", ex);
            UnhookRenderLoop();
            DisposeResources();
        }
    }

    private unsafe void RenderFrame()
    {
        if (_context is null || _swapChain is null || _rtv is null || _vs is null || _ps is null || _cbuffer is null)
        {
            return;
        }

        try
        {
            float t = (float)_clock.Elapsed.TotalSeconds;
            float w = _width;
            float h = _height;
            float minDim = MathF.Min(w, h);
            float pulse = 1f + _beatEnergy * 0.18f;

            var uniforms = new FluidUniforms
            {
                ResolutionAndTime = new Vector4(w, h, t, 0f),
                BaseColor = new Vector4(0.055f, 0.085f, 0.075f, 1f),
                Orb0 = new Vector4(w * (0.28f + 0.14f * MathF.Sin(t * 0.23f)), h * (0.30f + 0.12f * MathF.Cos(t * 0.19f)), minDim * 0.78f * pulse, 0.92f),
                Orb1 = new Vector4(w * (0.74f + 0.12f * MathF.Cos(t * 0.21f)), h * (0.34f + 0.14f * MathF.Sin(t * 0.17f)), minDim * 0.72f * pulse, 0.85f),
                Orb2 = new Vector4(w * (0.36f + 0.15f * MathF.Sin(t * 0.15f + 1.8f)), h * (0.74f + 0.10f * MathF.Cos(t * 0.22f)), minDim * 0.76f, 0.80f),
                Orb3 = new Vector4(w * (0.72f + 0.11f * MathF.Cos(t * 0.18f + 0.9f)), h * (0.72f + 0.12f * MathF.Sin(t * 0.20f)), minDim * 0.68f, 0.78f),
                // Xmusic Emerald Mint brand fluid palette
                Col0 = new Vector4(0.30f, 0.69f, 0.49f, 0.68f),
                Col1 = new Vector4(0.16f, 0.44f, 0.56f, 0.62f),
                Col2 = new Vector4(0.11f, 0.31f, 0.28f, 0.70f),
                Col3 = new Vector4(0.42f, 0.72f, 0.58f, 0.48f),
            };

            var mapped = _context.Map(_cbuffer, 0, MapMode.WriteDiscard, Vortice.Direct3D11.MapFlags.None);
            *(FluidUniforms*)mapped.DataPointer = uniforms;
            _context.Unmap(_cbuffer, 0);

            _context.RSSetViewport(new Viewport(0, 0, w, h, 0f, 1f));
            _context.OMSetRenderTargets(_rtv);
            _context.IASetPrimitiveTopology(PrimitiveTopology.TriangleList);
            _context.VSSetShader(_vs);
            _context.PSSetShader(_ps);
            _context.PSSetConstantBuffer(0, _cbuffer);
            _context.Draw(3, 0);

            // CompositionTarget.Rendering is already DWM VSync-paced; Present(0) avoids
            // double-VSync blocking on the UI thread.
            _swapChain.Present(0, PresentFlags.None).CheckError();
        }
        catch (Exception ex)
        {
            Program.LogCrash("FluidBgView.RenderFrame", ex);
            UnhookRenderLoop();
            DisposeResources();
        }
    }

    private void DisposeResources()
    {
        _rtv?.Dispose();
        _cbuffer?.Dispose();
        _ps?.Dispose();
        _vs?.Dispose();
        _swapChain?.Dispose();
        _context?.Dispose();
        _device?.Dispose();
        _rtv = null;
        _cbuffer = null;
        _ps = null;
        _vs = null;
        _swapChain = null;
        _context = null;
        _device = null;
    }
}
