using System.Collections.Concurrent;
using uniffi.xmusic_sdk_ffi;

namespace Xmusic.Core.MusicSdk;

/// <summary>Keep the currently working script available until its replacement is ready.</summary>
internal sealed class CustomSourceRuntime(
    Func<NativeUserApiScriptInfo, ulong, NativeUserApiStatus> load,
    Func<string, NativeUserApiStatus> status,
    Func<string, bool> activate,
    Action<string> unload)
{
    private sealed record Slot(string NativeId, string Script);
    private readonly ConcurrentDictionary<string, Slot> _slots = new(StringComparer.Ordinal);
    private readonly object _gate = new();
    private volatile string? _activeId;

    public string? ActiveId => _activeId;
    public string[] LoadedIds => _slots.Keys.ToArray();

    public string NativeId(string id) => _slots.TryGetValue(id, out var slot)
        ? slot.NativeId : throw new InvalidOperationException("Custom source is not ready");

    public void Load(NativeUserApiScriptInfo info, ulong timeoutMs, bool setActive)
    {
        lock (_gate)
        {
            _slots.TryGetValue(info.id, out var previous);
            if (previous?.Script == info.script && status(previous.NativeId) is NativeUserApiStatus.Ready)
            {
                if (setActive) Activate(info.id, previous.NativeId);
                return;
            }

            // The SDK discards an existing environment when loading the same id, even
            // on failure. Stage a replacement in its own slot, keeping the wire id stable.
            string slotId = previous is null ? info.id : $"win_slot_{Guid.NewGuid():N}";
            try
            {
                var result = load(info with { id = slotId }, timeoutMs);
                if (result is NativeUserApiStatus.Failed failure)
                    throw new InvalidOperationException(failure.error);
                if (result is not NativeUserApiStatus.Ready ready || ready.apiId != slotId)
                    throw new InvalidOperationException("Custom source did not finish initializing");
                if (setActive || _activeId == info.id) Activate(info.id, slotId);
                _slots[info.id] = new Slot(slotId, info.script);
            }
            catch
            {
                TryUnload(slotId);
                throw;
            }
            if (previous is not null) TryUnload(previous.NativeId);
        }
    }

    private void Activate(string id, string slotId)
    {
        if (!activate(slotId)) throw new InvalidOperationException("Could not activate custom source");
        _activeId = id;
    }

    public void Unload(string id)
    {
        lock (_gate)
        {
            if (!_slots.TryRemove(id, out var slot)) return;
            if (_activeId == id) _activeId = null;
            TryUnload(slot.NativeId);
        }
    }

    private void TryUnload(string slotId)
    {
        try { unload(slotId); } catch { /* The SDK may already have evicted this slot. */ }
    }
}
