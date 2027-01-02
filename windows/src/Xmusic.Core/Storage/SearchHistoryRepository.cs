using System.Text.Json;
using System.Text.Json.Nodes;

namespace Xmusic.Core.Storage;

/// <summary>
/// Local-only search history persistence (`@win_search_history_v1`), capped at 20 deduplicated queries.
/// </summary>
public sealed class SearchHistoryRepository
{
    public const string StorageKey = "@win_search_history_v1";
    public const int MaxEntries = 20;

    private readonly XmusicStorageEngine _storage;
    private readonly List<string> _items = [];

    public event Action? HistoryChanged;

    public SearchHistoryRepository(XmusicStorageEngine storage)
    {
        _storage = storage;
        Load();
    }

    public IReadOnlyList<string> GetAll()
    {
        lock (_storage.MutationLock)
        {
            return _items.ToList();
        }
    }

    public IReadOnlyList<string> GetHistory() => GetAll();

    public void Add(string keyword)
    {
        string clean = keyword.Trim();
        if (clean.Length == 0) return;
        lock (_storage.MutationLock)
        {
            _items.RemoveAll(x => string.Equals(x, clean, StringComparison.OrdinalIgnoreCase));
            _items.Insert(0, clean);
            if (_items.Count > MaxEntries)
            {
                _items.RemoveRange(MaxEntries, _items.Count - MaxEntries);
            }
            SaveLocked();
        }
        HistoryChanged?.Invoke();
    }

    public void Remove(string keyword)
    {
        string clean = keyword.Trim();
        if (clean.Length == 0) return;
        bool changed = false;
        lock (_storage.MutationLock)
        {
            if (_items.RemoveAll(x => string.Equals(x, clean, StringComparison.OrdinalIgnoreCase)) > 0)
            {
                SaveLocked();
                changed = true;
            }
        }
        if (changed) HistoryChanged?.Invoke();
    }

    public void Clear()
    {
        bool changed = false;
        lock (_storage.MutationLock)
        {
            if (_items.Count > 0)
            {
                _items.Clear();
                _storage.RemoveItem(StorageKey);
                changed = true;
            }
        }
        if (changed) HistoryChanged?.Invoke();
    }

    private void Load()
    {
        string? raw = _storage.GetItem(StorageKey);
        if (string.IsNullOrWhiteSpace(raw)) return;
        try
        {
            if (JsonNode.Parse(raw) is JsonArray arr)
            {
                var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                foreach (var node in arr)
                {
                    if (node is JsonValue v && v.TryGetValue<string>(out var s))
                    {
                        string clean = s.Trim();
                        if (clean.Length > 0 && seen.Add(clean))
                        {
                            _items.Add(clean);
                            if (_items.Count >= MaxEntries) break;
                        }
                    }
                }
            }
        }
        catch (JsonException) { }
    }

    private void SaveLocked()
    {
        var arr = new JsonArray();
        foreach (string item in _items) arr.Add((JsonNode)JsonValue.Create(item));
        _storage.SetItem(StorageKey, arr.ToJsonString());
    }
}
