package merge

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"sort"
	"strings"
)

const (
	ModulePlaylists      = "playlists"
	ModuleListeningStats = "listening_stats"
	ModuleSettings       = "settings"
	ModuleEqProfiles     = "eq_profiles"
	ModuleDislikeRules   = "dislike_rules"
	ModuleUserApis       = "user_apis"
)

var AllModules = []string{
	ModulePlaylists,
	ModuleListeningStats,
	ModuleSettings,
	ModuleEqProfiles,
	ModuleDislikeRules,
	ModuleUserApis,
}

func IsValidModule(m string) bool {
	switch m {
	case ModulePlaylists, ModuleListeningStats, ModuleSettings, ModuleEqProfiles, ModuleDislikeRules, ModuleUserApis:
		return true
	default:
		return false
	}
}

func MergeModule(module string, base, remote, local []byte) ([]byte, error) {
	switch module {
	case ModulePlaylists:
		return MergePlaylists(base, remote, local)
	case ModuleSettings:
		return MergeSettings(base, remote, local)
	case ModuleEqProfiles:
		return MergeEqProfiles(base, remote, local)
	case ModuleDislikeRules:
		return MergeDislikeRules(base, remote, local)
	case ModuleUserApis:
		return MergeUserApis(base, remote, local)
	default:
		return nil, fmt.Errorf("unsupported merge module: %s", module)
	}
}

// --- Playlists 3-way merge ---

type playlistPayload struct {
	DefaultList []json.RawMessage `json:"defaultList"`
	LoveList    []json.RawMessage `json:"loveList"`
	UserList    []userPlaylistObj `json:"userList"`
}

type userPlaylistObj struct {
	ID                 string            `json:"id"`
	Name               string            `json:"name"`
	Source             *string           `json:"source,omitempty"`
	SourceListID       *string           `json:"sourceListId,omitempty"`
	LocationUpdateTime *int64            `json:"locationUpdateTime"`
	List               []json.RawMessage `json:"list"`
}

type trackIdentity struct {
	ID string `json:"id"`
}

func extractTrackID(raw json.RawMessage) string {
	var t trackIdentity
	if err := json.Unmarshal(raw, &t); err != nil {
		return ""
	}
	return strings.TrimSpace(t.ID)
}

func parsePlaylists(raw []byte) (playlistPayload, error) {
	var p playlistPayload
	if len(bytes.TrimSpace(raw)) == 0 {
		return p, nil
	}
	if err := json.Unmarshal(raw, &p); err != nil {
		return p, err
	}
	return p, nil
}

func CanonicalizeJSON(raw []byte) ([]byte, error) {
	var v any
	dec := json.NewDecoder(bytes.NewReader(raw))
	dec.UseNumber()
	if err := dec.Decode(&v); err != nil {
		return nil, err
	}
	return json.Marshal(v)
}

func canonicalJSON(raw json.RawMessage) string {
	b, err := CanonicalizeJSON(raw)
	if err != nil {
		return string(bytes.TrimSpace(raw))
	}
	return string(b)
}

func mergeTrackList(base, remote, local []json.RawMessage, hasBase bool, maxCap int) []json.RawMessage {
	if !hasBase {
		seen := make(map[string]struct{}, len(remote)+len(local))
		out := make([]json.RawMessage, 0, len(remote)+len(local))
		for _, item := range remote {
			id := extractTrackID(item)
			if id == "" {
				continue
			}
			if _, ok := seen[id]; ok {
				continue
			}
			seen[id] = struct{}{}
			out = append(out, item)
		}
		for _, item := range local {
			id := extractTrackID(item)
			if id == "" {
				continue
			}
			if _, ok := seen[id]; ok {
				continue
			}
			seen[id] = struct{}{}
			out = append(out, item)
		}
		if maxCap > 0 && len(out) > maxCap {
			out = out[:maxCap]
		}
		return out
	}

	baseMap := make(map[string]string, len(base))
	for _, item := range base {
		if id := extractTrackID(item); id != "" {
			baseMap[id] = canonicalJSON(item)
		}
	}
	remoteMap := make(map[string]json.RawMessage, len(remote))
	for _, item := range remote {
		if id := extractTrackID(item); id != "" {
			remoteMap[id] = item
		}
	}
	localMap := make(map[string]json.RawMessage, len(local))
	localCanon := make(map[string]string, len(local))
	for _, item := range local {
		if id := extractTrackID(item); id != "" {
			localMap[id] = item
			localCanon[id] = canonicalJSON(item)
		}
	}

	localDeleted := make(map[string]struct{})
	for id := range baseMap {
		if _, exists := localMap[id]; !exists {
			localDeleted[id] = struct{}{}
		}
	}
	remoteDeleted := make(map[string]struct{})
	for id := range baseMap {
		if _, exists := remoteMap[id]; !exists {
			remoteDeleted[id] = struct{}{}
		}
	}

	seen := make(map[string]struct{}, len(remote)+len(local))
	out := make([]json.RawMessage, 0, len(remote)+len(local))

	// 1. Items newly added on local (preserve local relative order).
	for _, item := range local {
		id := extractTrackID(item)
		if id == "" {
			continue
		}
		if _, inBase := baseMap[id]; !inBase {
			if _, ok := seen[id]; !ok {
				seen[id] = struct{}{}
				out = append(out, item)
			}
		}
	}

	// 2. Items in remote that were not deleted on local.
	for _, item := range remote {
		id := extractTrackID(item)
		if id == "" {
			continue
		}
		if _, del := localDeleted[id]; del {
			continue
		}
		if _, ok := seen[id]; ok {
			continue
		}
		seen[id] = struct{}{}
		// If local modified metadata vs base, prefer local's version.
		if locItem, hasLoc := localMap[id]; hasLoc {
			if baseC, inBase := baseMap[id]; inBase && localCanon[id] != baseC {
				out = append(out, locItem)
				continue
			}
		}
		out = append(out, item)
	}

	// 3. Remaining local items that were not deleted by remote.
	for _, item := range local {
		id := extractTrackID(item)
		if id == "" {
			continue
		}
		if _, del := remoteDeleted[id]; del {
			continue
		}
		if _, ok := seen[id]; ok {
			continue
		}
		seen[id] = struct{}{}
		out = append(out, item)
	}

	if maxCap > 0 && len(out) > maxCap {
		out = out[:maxCap]
	}
	return out
}

func playlistFingerprint(u userPlaylistObj) string {
	b, err := json.Marshal(u)
	if err != nil {
		return ""
	}
	if canon, cErr := CanonicalizeJSON(b); cErr == nil {
		return string(canon)
	}
	return string(b)
}

func ptrStr(p *string) string {
	if p == nil {
		return ""
	}
	return strings.TrimSpace(*p)
}

func sameLogicalPlaylist(a, b userPlaylistObj) bool {
	if a.ID != "" && a.ID == b.ID {
		return true
	}
	aSrc, aListID := strings.ToLower(ptrStr(a.Source)), ptrStr(a.SourceListID)
	bSrc, bListID := strings.ToLower(ptrStr(b.Source)), ptrStr(b.SourceListID)
	aHasOnline := aSrc != "" && aListID != ""
	bHasOnline := bSrc != "" && bListID != ""
	if aHasOnline != bHasOnline {
		return false
	}
	if aHasOnline && bHasOnline {
		return aSrc == bSrc && aListID == bListID
	}
	aName := strings.ToLower(strings.TrimSpace(a.Name))
	bName := strings.ToLower(strings.TrimSpace(b.Name))
	return aName != "" && aName == bName
}

func mergeUserPlaylistEntries(primary, secondary userPlaylistObj) userPlaylistObj {
	out := primary
	if strings.TrimSpace(out.Name) == "" {
		out.Name = secondary.Name
	}
	if ptrStr(out.Source) == "" && ptrStr(secondary.Source) != "" {
		out.Source = secondary.Source
	}
	if ptrStr(out.SourceListID) == "" && ptrStr(secondary.SourceListID) != "" {
		out.SourceListID = secondary.SourceListID
	}
	if secondary.LocationUpdateTime != nil && (out.LocationUpdateTime == nil || *secondary.LocationUpdateTime > *out.LocationUpdateTime) {
		out.LocationUpdateTime = secondary.LocationUpdateTime
	}
	out.List = mergeTrackList(nil, primary.List, secondary.List, false, 0)
	if out.List == nil {
		out.List = []json.RawMessage{}
	}
	return out
}

func dedupeUserPlaylists(list []userPlaylistObj) ([]userPlaylistObj, bool) {
	out := make([]userPlaylistObj, 0, len(list))
	changed := false
	for _, item := range list {
		if item.ID == "" {
			continue
		}
		if item.List == nil {
			item.List = []json.RawMessage{}
		}
		matchedIdx := -1
		for i := range out {
			if sameLogicalPlaylist(out[i], item) {
				matchedIdx = i
				break
			}
		}
		if matchedIdx >= 0 {
			out[matchedIdx] = mergeUserPlaylistEntries(out[matchedIdx], item)
			changed = true
		} else {
			out = append(out, item)
		}
	}
	return out, changed
}

func DedupePlaylists(raw []byte) ([]byte, bool, error) {
	p, err := parsePlaylists(raw)
	if err != nil {
		return nil, false, err
	}
	dedupedUsers, changed := dedupeUserPlaylists(p.UserList)
	if !changed {
		return raw, false, nil
	}
	if p.DefaultList == nil {
		p.DefaultList = []json.RawMessage{}
	}
	if p.LoveList == nil {
		p.LoveList = []json.RawMessage{}
	}
	p.UserList = dedupedUsers
	out, err := json.Marshal(p)
	return out, true, err
}

func MergePlaylists(baseRaw, remoteRaw, localRaw []byte) ([]byte, error) {
	hasBase := len(bytes.TrimSpace(baseRaw)) > 0
	base, err := parsePlaylists(baseRaw)
	if err != nil {
		return nil, fmt.Errorf("parse base playlists: %w", err)
	}
	remote, err := parsePlaylists(remoteRaw)
	if err != nil {
		return nil, fmt.Errorf("parse remote playlists: %w", err)
	}
	local, err := parsePlaylists(localRaw)
	if err != nil {
		return nil, fmt.Errorf("parse local playlists: %w", err)
	}

	mergedDefault := mergeTrackList(base.DefaultList, remote.DefaultList, local.DefaultList, hasBase, 200)
	mergedLove := mergeTrackList(base.LoveList, remote.LoveList, local.LoveList, hasBase, 0)

	if !hasBase {
		mergedUsers := make([]userPlaylistObj, 0, len(remote.UserList)+len(local.UserList))
		for _, r := range remote.UserList {
			if r.ID == "" {
				continue
			}
			if r.List == nil {
				r.List = []json.RawMessage{}
			}
			mergedUsers = append(mergedUsers, r)
		}
		for _, l := range local.UserList {
			if l.ID == "" {
				continue
			}
			matchedIdx := -1
			for i := range mergedUsers {
				if sameLogicalPlaylist(mergedUsers[i], l) {
					matchedIdx = i
					break
				}
			}
			if matchedIdx >= 0 {
				mergedUsers[matchedIdx] = mergeUserPlaylistEntries(mergedUsers[matchedIdx], l)
			} else {
				if l.List == nil {
					l.List = []json.RawMessage{}
				}
				mergedUsers = append(mergedUsers, l)
			}
		}
		mergedUsers, _ = dedupeUserPlaylists(mergedUsers)
		if mergedDefault == nil {
			mergedDefault = []json.RawMessage{}
		}
		if mergedLove == nil {
			mergedLove = []json.RawMessage{}
		}
		return json.Marshal(playlistPayload{
			DefaultList: mergedDefault,
			LoveList:    mergedLove,
			UserList:    mergedUsers,
		})
	}

	baseUsers := make(map[string]userPlaylistObj, len(base.UserList))
	for _, u := range base.UserList {
		if u.ID != "" {
			baseUsers[u.ID] = u
		}
	}
	remoteUsers := make(map[string]userPlaylistObj, len(remote.UserList))
	for _, u := range remote.UserList {
		if u.ID != "" {
			remoteUsers[u.ID] = u
		}
	}
	localUsers := make(map[string]userPlaylistObj, len(local.UserList))
	for _, u := range local.UserList {
		if u.ID != "" {
			localUsers[u.ID] = u
		}
	}

	mergeOneUserPlaylist := func(id string) (userPlaylistObj, bool) {
		b, inBase := baseUsers[id]
		r, inRemote := remoteUsers[id]
		l, inLocal := localUsers[id]

		if inRemote && inLocal {
			merged := r
			if inBase {
				if l.Name != b.Name {
					merged.Name = l.Name
				}
				if l.LocationUpdateTime != nil && (r.LocationUpdateTime == nil || *l.LocationUpdateTime > *r.LocationUpdateTime) {
					merged.LocationUpdateTime = l.LocationUpdateTime
				}
			}
			merged.List = mergeTrackList(b.List, r.List, l.List, inBase, 0)
			return merged, true
		}
		if inRemote && !inLocal {
			if inBase {
				if playlistFingerprint(r) != playlistFingerprint(b) {
					return r, true
				}
				return userPlaylistObj{}, false
			}
			return r, true
		}
		if !inRemote && inLocal {
			if inBase {
				if playlistFingerprint(l) != playlistFingerprint(b) {
					return l, true
				}
				return userPlaylistObj{}, false
			}
			return l, true
		}
		return userPlaylistObj{}, false
	}

	seen := make(map[string]struct{})
	mergedUsers := make([]userPlaylistObj, 0, len(remote.UserList)+len(local.UserList))
	appendIfKept := func(id string) {
		if id == "" {
			return
		}
		if _, ok := seen[id]; ok {
			return
		}
		seen[id] = struct{}{}
		if u, keep := mergeOneUserPlaylist(id); keep {
			if u.List == nil {
				u.List = []json.RawMessage{}
			}
			mergedUsers = append(mergedUsers, u)
		}
	}
	for _, u := range remote.UserList {
		appendIfKept(u.ID)
	}
	for _, u := range local.UserList {
		appendIfKept(u.ID)
	}
	mergedUsers, _ = dedupeUserPlaylists(mergedUsers)

	if mergedDefault == nil {
		mergedDefault = []json.RawMessage{}
	}
	if mergedLove == nil {
		mergedLove = []json.RawMessage{}
	}
	res := playlistPayload{
		DefaultList: mergedDefault,
		LoveList:    mergedLove,
		UserList:    mergedUsers,
	}
	return json.Marshal(res)
}

// --- Listening Stats multi-device shard aggregation ---

type statTrackEntry struct {
	ID           string          `json:"id"`
	Name         string          `json:"name"`
	Singer       string          `json:"singer"`
	Source       string          `json:"source"`
	Img          string          `json:"img,omitempty"`
	PlayCount    int             `json:"playCount"`
	TotalSeconds int64           `json:"totalSeconds"`
	LastPlayedAt int64           `json:"lastPlayedAt"`
	MusicInfo    json.RawMessage `json:"musicInfo,omitempty"`
}

type recentPlayEntry struct {
	ID       string `json:"id"`
	Name     string `json:"name"`
	Singer   string `json:"singer"`
	Source   string `json:"source"`
	Img      string `json:"img,omitempty"`
	PlayedAt int64  `json:"playedAt"`
}

type rawStatsPayload struct {
	TotalSeconds  int64                     `json:"totalSeconds"`
	TotalPlays    int                       `json:"totalPlays"`
	DailySeconds  map[string]int64          `json:"dailySeconds"`
	HourlySeconds []int64                   `json:"hourlySeconds"`
	Tracks        map[string]statTrackEntry `json:"tracks"`
	RecentHistory []recentPlayEntry         `json:"recentHistory"`
}

func ValidateStatsShard(raw []byte) error {
	trimmed := bytes.TrimSpace(raw)
	if len(trimmed) == 0 || trimmed[0] != '{' {
		return errors.New("stats shard must be a json object")
	}
	var s rawStatsPayload
	if err := json.Unmarshal(trimmed, &s); err != nil {
		return fmt.Errorf("parse stats shard: %w", err)
	}
	return nil
}

func AggregateListeningStats(shards [][]byte) ([]byte, error) {
	agg := rawStatsPayload{
		DailySeconds:  make(map[string]int64),
		HourlySeconds: make([]int64, 24),
		Tracks:        make(map[string]statTrackEntry),
		RecentHistory: make([]recentPlayEntry, 0),
	}

	var allRecent []recentPlayEntry
	for _, raw := range shards {
		if len(bytes.TrimSpace(raw)) == 0 {
			continue
		}
		var s rawStatsPayload
		if err := json.Unmarshal(raw, &s); err != nil {
			return nil, fmt.Errorf("parse stats shard: %w", err)
		}
		if s.TotalSeconds > 0 {
			agg.TotalSeconds += s.TotalSeconds
		}
		if s.TotalPlays > 0 {
			agg.TotalPlays += s.TotalPlays
		}
		for k, v := range s.DailySeconds {
			if v > 0 {
				agg.DailySeconds[k] += v
			}
		}
		for i := 0; i < 24 && i < len(s.HourlySeconds); i++ {
			if s.HourlySeconds[i] > 0 {
				agg.HourlySeconds[i] += s.HourlySeconds[i]
			}
		}
		for id, entry := range s.Tracks {
			if id == "" {
				id = entry.ID
			}
			if id == "" {
				continue
			}
			entry.ID = id
			prev, ok := agg.Tracks[id]
			if !ok {
				agg.Tracks[id] = entry
				continue
			}
			prev.PlayCount += max(0, entry.PlayCount)
			prev.TotalSeconds += max(int64(0), entry.TotalSeconds)
			if entry.LastPlayedAt >= prev.LastPlayedAt {
				prev.LastPlayedAt = entry.LastPlayedAt
				if entry.Name != "" {
					prev.Name = entry.Name
				}
				if entry.Singer != "" {
					prev.Singer = entry.Singer
				}
				if entry.Source != "" {
					prev.Source = entry.Source
				}
				if entry.Img != "" {
					prev.Img = entry.Img
				}
				if len(entry.MusicInfo) > 0 && string(entry.MusicInfo) != "null" {
					prev.MusicInfo = entry.MusicInfo
				}
			} else {
				if prev.Img == "" && entry.Img != "" {
					prev.Img = entry.Img
				}
				if len(prev.MusicInfo) == 0 && len(entry.MusicInfo) > 0 && string(entry.MusicInfo) != "null" {
					prev.MusicInfo = entry.MusicInfo
				}
			}
			agg.Tracks[id] = prev
		}
		allRecent = append(allRecent, s.RecentHistory...)
	}

	// Prune dailySeconds to newest 365 days.
	if len(agg.DailySeconds) > 365 {
		keys := make([]string, 0, len(agg.DailySeconds))
		for k := range agg.DailySeconds {
			keys = append(keys, k)
		}
		sort.Strings(keys)
		for _, oldKey := range keys[:len(keys)-365] {
			delete(agg.DailySeconds, oldKey)
		}
	}

	// Prune tracks to top 500 by playCount desc, lastPlayedAt desc.
	if len(agg.Tracks) > 500 {
		list := make([]statTrackEntry, 0, len(agg.Tracks))
		for _, t := range agg.Tracks {
			list = append(list, t)
		}
		sort.Slice(list, func(i, j int) bool {
			if list[i].PlayCount != list[j].PlayCount {
				return list[i].PlayCount > list[j].PlayCount
			}
			if list[i].LastPlayedAt != list[j].LastPlayedAt {
				return list[i].LastPlayedAt > list[j].LastPlayedAt
			}
			return list[i].ID < list[j].ID
		})
		pruned := make(map[string]statTrackEntry, 500)
		for _, t := range list[:500] {
			pruned[t.ID] = t
		}
		agg.Tracks = pruned
	}

	// Merge recentHistory sorted by playedAt desc, deduped by id, capped at 120.
	sort.Slice(allRecent, func(i, j int) bool {
		if allRecent[i].PlayedAt != allRecent[j].PlayedAt {
			return allRecent[i].PlayedAt > allRecent[j].PlayedAt
		}
		return allRecent[i].ID < allRecent[j].ID
	})
	seenRecent := make(map[string]struct{}, 120)
	for _, r := range allRecent {
		if r.ID == "" {
			continue
		}
		if _, ok := seenRecent[r.ID]; ok {
			continue
		}
		seenRecent[r.ID] = struct{}{}
		agg.RecentHistory = append(agg.RecentHistory, r)
		if len(agg.RecentHistory) >= 120 {
			break
		}
	}

	return json.Marshal(agg)
}

// --- Settings key-level 3-way merge ---

func MergeSettings(baseRaw, remoteRaw, localRaw []byte) ([]byte, error) {
	hasBase := len(bytes.TrimSpace(baseRaw)) > 0
	parseMap := func(raw []byte) (map[string]json.RawMessage, error) {
		m := make(map[string]json.RawMessage)
		if len(bytes.TrimSpace(raw)) == 0 {
			return m, nil
		}
		if err := json.Unmarshal(raw, &m); err != nil {
			return nil, err
		}
		return m, nil
	}
	base, err := parseMap(baseRaw)
	if err != nil {
		return nil, err
	}
	remote, err := parseMap(remoteRaw)
	if err != nil {
		return nil, err
	}
	local, err := parseMap(localRaw)
	if err != nil {
		return nil, err
	}

	out := make(map[string]json.RawMessage, len(remote)+len(local))
	for k, v := range remote {
		out[k] = v
	}
	if !hasBase {
		// Without a common base (e.g. freshly paired device or pruned base revision),
		// preserve existing remote values and only fill keys missing on the server.
		for k, v := range local {
			if _, exists := out[k]; !exists {
				out[k] = v
			}
		}
		return json.Marshal(out)
	}

	// Keys present in local: if added or modified vs base, take local.
	for k, lv := range local {
		bv, inBase := base[k]
		if !inBase || canonicalJSON(lv) != canonicalJSON(bv) {
			out[k] = lv
		}
	}
	// Settings keys are additive/overlay-only so omitting keys (e.g. common.apiSource
	// when user_apis sync is off, or platform-specific keys) never wipes them on other
	// devices. Nullable settings use explicit JSON null to clear values.
	return json.Marshal(out)
}

// --- EQ Profiles 3-way merge ---

type eqProfile struct {
	ID           string `json:"id"`
	Name         string `json:"name"`
	Bands        []int  `json:"bands"`
	BassBoost    int    `json:"bassBoost"`
	LoudnessGain int    `json:"loudnessGain"`
	UpdatedAt    int64  `json:"updatedAt"`
}

type eqPayload struct {
	CustomProfiles []eqProfile `json:"customProfiles"`
}

func MergeEqProfiles(baseRaw, remoteRaw, localRaw []byte) ([]byte, error) {
	hasBase := len(bytes.TrimSpace(baseRaw)) > 0
	parse := func(raw []byte) (eqPayload, error) {
		var p eqPayload
		if len(bytes.TrimSpace(raw)) == 0 {
			return p, nil
		}
		return p, json.Unmarshal(raw, &p)
	}
	base, err := parse(baseRaw)
	if err != nil {
		return nil, err
	}
	remote, err := parse(remoteRaw)
	if err != nil {
		return nil, err
	}
	local, err := parse(localRaw)
	if err != nil {
		return nil, err
	}

	bMap := make(map[string]eqProfile, len(base.CustomProfiles))
	for _, p := range base.CustomProfiles {
		bMap[p.ID] = p
	}
	rMap := make(map[string]eqProfile, len(remote.CustomProfiles))
	for _, p := range remote.CustomProfiles {
		rMap[p.ID] = p
	}
	lMap := make(map[string]eqProfile, len(local.CustomProfiles))
	for _, p := range local.CustomProfiles {
		lMap[p.ID] = p
	}

	allIDs := make(map[string]struct{})
	for id := range rMap {
		allIDs[id] = struct{}{}
	}
	for id := range lMap {
		allIDs[id] = struct{}{}
	}

	out := make([]eqProfile, 0, len(allIDs))
	for id := range allIDs {
		if id == "" {
			continue
		}
		bp, inBase := bMap[id]
		rp, inRemote := rMap[id]
		lp, inLocal := lMap[id]

		if inRemote && inLocal {
			if lp.UpdatedAt >= rp.UpdatedAt {
				out = append(out, lp)
			} else {
				out = append(out, rp)
			}
			continue
		}
		if inRemote && !inLocal {
			if hasBase && inBase && rp.UpdatedAt <= bp.UpdatedAt {
				continue // deleted locally
			}
			out = append(out, rp)
			continue
		}
		if !inRemote && inLocal {
			if hasBase && inBase && lp.UpdatedAt <= bp.UpdatedAt {
				continue // deleted remotely
			}
			out = append(out, lp)
		}
	}

	sort.Slice(out, func(i, j int) bool {
		if out[i].UpdatedAt != out[j].UpdatedAt {
			return out[i].UpdatedAt > out[j].UpdatedAt
		}
		return out[i].ID < out[j].ID
	})
	return json.Marshal(eqPayload{CustomProfiles: out})
}

// --- Dislike rules 3-way merge ---

type dislikePayload struct {
	Rules string `json:"rules"`
}

func splitRuleLines(raw string) []string {
	parts := strings.Split(strings.ReplaceAll(raw, "\r\n", "\n"), "\n")
	seen := make(map[string]struct{}, len(parts))
	out := make([]string, 0, len(parts))
	for _, line := range parts {
		trimmed := strings.TrimSpace(line)
		if trimmed == "" {
			continue
		}
		if _, ok := seen[trimmed]; ok {
			continue
		}
		seen[trimmed] = struct{}{}
		out = append(out, trimmed)
	}
	return out
}

func MergeDislikeRules(baseRaw, remoteRaw, localRaw []byte) ([]byte, error) {
	hasBase := len(bytes.TrimSpace(baseRaw)) > 0
	parse := func(raw []byte) (dislikePayload, error) {
		var p dislikePayload
		if len(bytes.TrimSpace(raw)) == 0 {
			return p, nil
		}
		return p, json.Unmarshal(raw, &p)
	}
	base, err := parse(baseRaw)
	if err != nil {
		return nil, err
	}
	remote, err := parse(remoteRaw)
	if err != nil {
		return nil, err
	}
	local, err := parse(localRaw)
	if err != nil {
		return nil, err
	}

	bLines := splitRuleLines(base.Rules)
	rLines := splitRuleLines(remote.Rules)
	lLines := splitRuleLines(local.Rules)

	bSet := make(map[string]struct{}, len(bLines))
	for _, s := range bLines {
		bSet[s] = struct{}{}
	}
	rSet := make(map[string]struct{}, len(rLines))
	for _, s := range rLines {
		rSet[s] = struct{}{}
	}
	lSet := make(map[string]struct{}, len(lLines))
	for _, s := range lLines {
		lSet[s] = struct{}{}
	}

	seen := make(map[string]struct{})
	out := make([]string, 0, len(rLines)+len(lLines))
	add := func(s string) {
		if _, ok := seen[s]; !ok {
			seen[s] = struct{}{}
			out = append(out, s)
		}
	}

	if !hasBase {
		for _, s := range rLines {
			add(s)
		}
		for _, s := range lLines {
			add(s)
		}
	} else {
		for _, s := range rLines {
			_, inBase := bSet[s]
			_, inLocal := lSet[s]
			if inBase && !inLocal {
				continue // deleted locally
			}
			add(s)
		}
		for _, s := range lLines {
			_, inBase := bSet[s]
			_, inRemote := rSet[s]
			if inBase && !inRemote {
				continue // deleted remotely
			}
			add(s)
		}
	}

	return json.Marshal(dislikePayload{Rules: strings.Join(out, "\n")})
}

// --- User APIs 3-way merge ---

type userApiEntry struct {
	ID                   string `json:"id"`
	Name                 string `json:"name"`
	Description          string `json:"description"`
	Version              string `json:"version"`
	Author               string `json:"author"`
	Homepage             string `json:"homepage"`
	AllowShowUpdateAlert bool   `json:"allowShowUpdateAlert"`
	Script               string `json:"script"`
	UpdatedAt            int64  `json:"updatedAt"`
	SourceURL            string `json:"sourceUrl,omitempty"`
}

type userApisPayload struct {
	Apis        []userApiEntry `json:"apis"`
	ActiveApiID string         `json:"activeApiId,omitempty"`
}

func userApiContentEqual(a, b userApiEntry) bool {
	return a.ID == b.ID &&
		a.Name == b.Name &&
		a.Description == b.Description &&
		a.Version == b.Version &&
		a.Author == b.Author &&
		a.Homepage == b.Homepage &&
		a.AllowShowUpdateAlert == b.AllowShowUpdateAlert &&
		a.Script == b.Script &&
		a.SourceURL == b.SourceURL
}

func MergeUserApis(baseRaw, remoteRaw, localRaw []byte) ([]byte, error) {
	hasBase := len(bytes.TrimSpace(baseRaw)) > 0
	parse := func(raw []byte) (userApisPayload, error) {
		var p userApisPayload
		if len(bytes.TrimSpace(raw)) == 0 {
			return p, nil
		}
		return p, json.Unmarshal(raw, &p)
	}
	base, err := parse(baseRaw)
	if err != nil {
		return nil, err
	}
	remote, err := parse(remoteRaw)
	if err != nil {
		return nil, err
	}
	local, err := parse(localRaw)
	if err != nil {
		return nil, err
	}

	bMap := make(map[string]userApiEntry, len(base.Apis))
	for _, a := range base.Apis {
		bMap[a.ID] = a
	}
	rMap := make(map[string]userApiEntry, len(remote.Apis))
	for _, a := range remote.Apis {
		rMap[a.ID] = a
	}
	lMap := make(map[string]userApiEntry, len(local.Apis))
	for _, a := range local.Apis {
		lMap[a.ID] = a
	}

	allIDs := make(map[string]struct{})
	for id := range rMap {
		allIDs[id] = struct{}{}
	}
	for id := range lMap {
		allIDs[id] = struct{}{}
	}

	out := make([]userApiEntry, 0, len(allIDs))
	for id := range allIDs {
		if id == "" {
			continue
		}
		ba, inBase := bMap[id]
		ra, inRemote := rMap[id]
		la, inLocal := lMap[id]

		if inRemote && inLocal {
			if hasBase && inBase {
				localUnchanged := userApiContentEqual(la, ba)
				remoteUnchanged := userApiContentEqual(ra, ba)
				if localUnchanged && !remoteUnchanged {
					out = append(out, ra)
					continue
				}
				if remoteUnchanged && !localUnchanged {
					out = append(out, la)
					continue
				}
			}
			if la.UpdatedAt >= ra.UpdatedAt {
				out = append(out, la)
			} else {
				out = append(out, ra)
			}
			continue
		}
		if inRemote && !inLocal {
			if hasBase && inBase && (userApiContentEqual(ra, ba) || ra.UpdatedAt <= ba.UpdatedAt) {
				continue
			}
			out = append(out, ra)
			continue
		}
		if !inRemote && inLocal {
			if hasBase && inBase && (userApiContentEqual(la, ba) || la.UpdatedAt <= ba.UpdatedAt) {
				continue
			}
			out = append(out, la)
		}
	}

	sort.Slice(out, func(i, j int) bool {
		if out[i].UpdatedAt != out[j].UpdatedAt {
			return out[i].UpdatedAt > out[j].UpdatedAt
		}
		return out[i].ID < out[j].ID
	})
	activeID := ""
	baseActive := strings.TrimSpace(base.ActiveApiID)
	remoteActive := strings.TrimSpace(remote.ActiveApiID)
	localActive := strings.TrimSpace(local.ActiveApiID)
	if !hasBase {
		if remoteActive != "" {
			activeID = remoteActive
		} else {
			activeID = localActive
		}
	} else if localActive != baseActive {
		activeID = localActive
	} else {
		activeID = remoteActive
	}
	if activeID != "" {
		found := false
		for _, a := range out {
			if a.ID == activeID {
				found = true
				break
			}
		}
		if !found {
			activeID = ""
		}
	}
	return json.Marshal(userApisPayload{Apis: out, ActiveApiID: activeID})
}

func ValidateJSONPayload(raw json.RawMessage) ([]byte, error) {
	trimmed := bytes.TrimSpace(raw)
	if len(trimmed) == 0 || bytes.Equal(trimmed, []byte("null")) {
		return nil, errors.New("payload is empty")
	}
	if !json.Valid(trimmed) {
		return nil, errors.New("payload is not valid json")
	}
	return trimmed, nil
}
