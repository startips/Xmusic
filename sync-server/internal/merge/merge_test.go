package merge

import (
	"encoding/json"
	"testing"
)

func TestMergePlaylistsConcurrentAddAndDelete(t *testing.T) {
	base := []byte(`{
		"defaultList":[{"id":"t1","name":"One"}],
		"loveList":[{"id":"t1","name":"One"},{"id":"t2","name":"Two"}],
		"userList":[{"id":"u1","name":"Chill","list":[{"id":"t1","name":"One"}]}]
	}`)
	// Remote added t3 to loveList and renamed u1 -> Chill v2
	remote := []byte(`{
		"defaultList":[{"id":"t1","name":"One"}],
		"loveList":[{"id":"t1","name":"One"},{"id":"t2","name":"Two"},{"id":"t3","name":"Three"}],
		"userList":[{"id":"u1","name":"Chill v2","list":[{"id":"t1","name":"One"},{"id":"t3","name":"Three"}]}]
	}`)
	// Local deleted t2 from loveList, added t4 to loveList, and created playlist u2
	local := []byte(`{
		"defaultList":[{"id":"t1","name":"One"}],
		"loveList":[{"id":"t4","name":"Four"},{"id":"t1","name":"One"}],
		"userList":[
			{"id":"u1","name":"Chill","list":[{"id":"t1","name":"One"},{"id":"t4","name":"Four"}]},
			{"id":"u2","name":"Workout","list":[{"id":"t9","name":"Nine"}]}
		]
	}`)

	merged, err := MergePlaylists(base, remote, local)
	if err != nil {
		t.Fatalf("MergePlaylists error: %v", err)
	}
	var out playlistPayload
	if err := json.Unmarshal(merged, &out); err != nil {
		t.Fatalf("unmarshal merged: %v", err)
	}

	loveIDs := make(map[string]bool)
	for _, raw := range out.LoveList {
		loveIDs[extractTrackID(raw)] = true
	}
	if !loveIDs["t1"] || !loveIDs["t3"] || !loveIDs["t4"] {
		t.Fatalf("expected t1,t3,t4 in merged loveList, got %v", loveIDs)
	}
	if loveIDs["t2"] {
		t.Fatalf("expected deleted t2 to stay deleted, got %v", loveIDs)
	}
	if len(out.UserList) != 2 {
		t.Fatalf("expected 2 user playlists, got %d", len(out.UserList))
	}
	if out.UserList[0].Name != "Chill v2" {
		t.Fatalf("expected remote rename 'Chill v2' preserved, got %q", out.UserList[0].Name)
	}
	if len(out.UserList[0].List) != 3 {
		t.Fatalf("expected 3 tracks in u1 (t1,t3,t4), got %d", len(out.UserList[0].List))
	}
}

func TestMergePlaylistsInitialUnionNoBase(t *testing.T) {
	remote := []byte(`{"defaultList":[],"loveList":[{"id":"a"}],"userList":[{"id":"u1","name":"A","list":[{"id":"a"}]}]}`)
	local := []byte(`{"defaultList":[],"loveList":[{"id":"b"}],"userList":[{"id":"u1","name":"A","list":[{"id":"b"}]},{"id":"u2","name":"B","list":[]}]}`)

	merged, err := MergePlaylists(nil, remote, local)
	if err != nil {
		t.Fatalf("MergePlaylists(nil) error: %v", err)
	}
	var out playlistPayload
	_ = json.Unmarshal(merged, &out)
	if len(out.LoveList) != 2 {
		t.Fatalf("expected 2 love tracks on initial union, got %d", len(out.LoveList))
	}
	if len(out.UserList) != 2 || len(out.UserList[0].List) != 2 {
		t.Fatalf("expected 2 user playlists and 2 tracks in u1, got %+v", out.UserList)
	}
}

func TestMergePlaylistsLogicalDedupAcrossDifferentIDs(t *testing.T) {
	// Phone A and Phone B independently created "Favorites Plus" with different UUIDs,
	// and also both imported online playlist (wy, 9988) with different UUIDs.
	remote := []byte(`{
		"defaultList":[],
		"loveList":[],
		"userList":[
			{"id":"userlist_aaa","name":"Favorites Plus","list":[{"id":"t1"},{"id":"t2"}]},
			{"id":"userlist_wy1","name":"My WY List","source":"wy","sourceListId":"9988","list":[{"id":"t10"}]},
			{"id":"userlist_diff1","name":"Classic","source":"wy","sourceListId":"111","list":[{"id":"t20"}]}
		]
	}`)
	local := []byte(`{
		"defaultList":[],
		"loveList":[],
		"userList":[
			{"id":"userlist_bbb","name":"favorites plus ","list":[{"id":"t2"},{"id":"t3"}]},
			{"id":"userlist_wy2","name":"Renamed WY List","source":"wy","sourceListId":"9988","list":[{"id":"t11"}]},
			{"id":"userlist_diff2","name":"Classic","source":"tx","sourceListId":"222","list":[{"id":"t21"}]}
		]
	}`)

	merged, err := MergePlaylists(nil, remote, local)
	if err != nil {
		t.Fatalf("MergePlaylists error: %v", err)
	}
	var out playlistPayload
	_ = json.Unmarshal(merged, &out)
	// Expected: 4 playlists:
	// 1. Favorites Plus (merged t1,t2,t3)
	// 2. My WY List (merged t10,t11 via same source+sourceListId)
	// 3. Classic wy/111 (kept separate)
	// 4. Classic tx/222 (kept separate because different online sourceListId)
	if len(out.UserList) != 4 {
		t.Fatalf("expected 4 playlists after logical dedup, got %d: %+v", len(out.UserList), out.UserList)
	}
	if out.UserList[0].ID != "userlist_aaa" || len(out.UserList[0].List) != 3 {
		t.Fatalf("expected merged Favorites Plus with 3 tracks, got %+v", out.UserList[0])
	}
	if out.UserList[1].ID != "userlist_wy1" || len(out.UserList[1].List) != 2 {
		t.Fatalf("expected merged WY list with 2 tracks, got %+v", out.UserList[1])
	}

	// DedupePlaylists should also collapse pre-existing duplicates within a single payload.
	dupPayload := []byte(`{
		"defaultList":[],
		"loveList":[],
		"userList":[
			{"id":"userlist_1","name":"Driving","list":[{"id":"a"}]},
			{"id":"userlist_2","name":"Driving","list":[{"id":"a"},{"id":"b"}]}
		]
	}`)
	deduped, changed, err := DedupePlaylists(dupPayload)
	if err != nil || !changed {
		t.Fatalf("expected DedupePlaylists changed=true, err=%v changed=%v", err, changed)
	}
	var dOut playlistPayload
	_ = json.Unmarshal(deduped, &dOut)
	if len(dOut.UserList) != 1 || len(dOut.UserList[0].List) != 2 {
		t.Fatalf("expected 1 deduped playlist with 2 tracks, got %+v", dOut.UserList)
	}
}

func TestAggregateListeningStatsMultiDevice(t *testing.T) {
	shardA := []byte(`{
		"totalSeconds":120,
		"totalPlays":3,
		"dailySeconds":{"2026-12-08":120},
		"hourlySeconds":[0,0,0,0,0,0,0,0,0,120,0,0,0,0,0,0,0,0,0,0,0,0,0,0],
		"tracks":{"wy_1":{"id":"wy_1","name":"Song1","singer":"A","source":"wy","playCount":3,"totalSeconds":120,"lastPlayedAt":1000}},
		"recentHistory":[{"id":"wy_1","name":"Song1","singer":"A","source":"wy","playedAt":1000}]
	}`)
	shardB := []byte(`{
		"totalSeconds":80,
		"totalPlays":2,
		"dailySeconds":{"2026-12-08":50,"2026-12-09":30},
		"hourlySeconds":[0,0,0,0,0,0,0,0,0,30,50,0,0,0,0,0,0,0,0,0,0,0,0,0],
		"tracks":{"wy_1":{"id":"wy_1","name":"Song1","singer":"A","source":"wy","playCount":2,"totalSeconds":80,"lastPlayedAt":2000}},
		"recentHistory":[{"id":"wy_1","name":"Song1","singer":"A","source":"wy","playedAt":2000}]
	}`)

	aggBytes, err := AggregateListeningStats([][]byte{shardA, shardB})
	if err != nil {
		t.Fatalf("AggregateListeningStats error: %v", err)
	}
	var out rawStatsPayload
	_ = json.Unmarshal(aggBytes, &out)
	if out.TotalSeconds != 200 || out.TotalPlays != 5 {
		t.Fatalf("expected 200s/5 plays, got %ds/%d", out.TotalSeconds, out.TotalPlays)
	}
	if out.DailySeconds["2026-12-08"] != 170 || out.DailySeconds["2026-12-09"] != 30 {
		t.Fatalf("unexpected dailySeconds: %+v", out.DailySeconds)
	}
	if out.HourlySeconds[9] != 150 || out.HourlySeconds[10] != 50 {
		t.Fatalf("unexpected hourlySeconds: %+v", out.HourlySeconds)
	}
	if out.Tracks["wy_1"].PlayCount != 5 || out.Tracks["wy_1"].LastPlayedAt != 2000 {
		t.Fatalf("unexpected track agg: %+v", out.Tracks["wy_1"])
	}
	if len(out.RecentHistory) != 1 || out.RecentHistory[0].PlayedAt != 2000 {
		t.Fatalf("expected deduped recentHistory with newest playedAt, got %+v", out.RecentHistory)
	}
}

func TestMergeSettingsEqDislikeUserApis(t *testing.T) {
	// Settings
	sBase := []byte(`{"common.themeMode":"system","player.playQuality":"320k"}`)
	sRem := []byte(`{"common.themeMode":"dark","player.playQuality":"320k"}`)
	sLoc := []byte(`{"common.themeMode":"system","player.playQuality":"flac"}`)
	sOut, err := MergeSettings(sBase, sRem, sLoc)
	if err != nil {
		t.Fatalf("MergeSettings: %v", err)
	}
	var sm map[string]string
	_ = json.Unmarshal(sOut, &sm)
	if sm["common.themeMode"] != "dark" || sm["player.playQuality"] != "flac" {
		t.Fatalf("unexpected settings merge: %+v", sm)
	}

	// EQ Profiles
	eBase := []byte(`{"customProfiles":[{"id":"p1","name":"Warm","bands":[1,2,3,4,5],"bassBoost":0,"loudnessGain":0,"updatedAt":100}]}`)
	eRem := []byte(`{"customProfiles":[{"id":"p1","name":"Warm","bands":[1,2,3,4,5],"bassBoost":0,"loudnessGain":0,"updatedAt":100},{"id":"p2","name":"Bass","bands":[5,0,0,0,0],"bassBoost":200,"loudnessGain":0,"updatedAt":200}]}`)
	eLoc := []byte(`{"customProfiles":[{"id":"p3","name":"Vocal","bands":[0,0,3,0,0],"bassBoost":0,"loudnessGain":100,"updatedAt":300}]}`)
	eOut, err := MergeEqProfiles(eBase, eRem, eLoc)
	if err != nil {
		t.Fatalf("MergeEqProfiles: %v", err)
	}
	var ep eqPayload
	_ = json.Unmarshal(eOut, &ep)
	if len(ep.CustomProfiles) != 2 {
		t.Fatalf("expected p2 and p3 (p1 deleted locally), got %+v", ep.CustomProfiles)
	}

	// Dislike rules
	dBase := []byte(`{"rules":"a\nb"}`)
	dRem := []byte(`{"rules":"a\nb\nc"}`)
	dLoc := []byte(`{"rules":"b\nd"}`)
	dOut, err := MergeDislikeRules(dBase, dRem, dLoc)
	if err != nil {
		t.Fatalf("MergeDislikeRules: %v", err)
	}
	var dp dislikePayload
	_ = json.Unmarshal(dOut, &dp)
	if dp.Rules != "b\nc\nd" {
		t.Fatalf("expected 'b\\nc\\nd', got %q", dp.Rules)
	}

	// User APIs (including optional sourceUrl preservation across 3-way merge)
	uBase := []byte(`{"apis":[{"id":"a1","name":"Src1","script":"v1","sourceUrl":"https://example.com/s1.js","updatedAt":100}]}`)
	uRem := []byte(`{"apis":[{"id":"a1","name":"Src1","script":"v2","sourceUrl":"https://example.com/s1.js","updatedAt":200}]}`)
	uLoc := []byte(`{"apis":[{"id":"a1","name":"Src1","script":"v1","sourceUrl":"https://example.com/s1.js","updatedAt":100},{"id":"a2","name":"Src2","script":"s2","sourceUrl":"https://example.com/s2.js","updatedAt":150}]}`)
	uOut, err := MergeUserApis(uBase, uRem, uLoc)
	if err != nil {
		t.Fatalf("MergeUserApis: %v", err)
	}
	var up userApisPayload
	_ = json.Unmarshal(uOut, &up)
	if len(up.Apis) != 2 || up.Apis[0].Script != "v2" || up.Apis[0].SourceURL != "https://example.com/s1.js" || up.Apis[1].SourceURL != "https://example.com/s2.js" {
		t.Fatalf("unexpected user_apis merge: %+v", up.Apis)
	}
}

func TestBatch1MergeFixes(t *testing.T) {
	// P0-1: MergeSettings without base must preserve existing remote keys and only add missing keys.
	remoteSettings := []byte(`{"common.themeMode":"dark","player.playQuality":"flac24bit"}`)
	freshDeviceSettings := []byte(`{"common.themeMode":"system","player.playQuality":"320k","common.langId":"zh_cn"}`)
	sOut, err := MergeSettings(nil, remoteSettings, freshDeviceSettings)
	if err != nil {
		t.Fatalf("MergeSettings(nil): %v", err)
	}
	var sm map[string]string
	if err := json.Unmarshal(sOut, &sm); err != nil {
		t.Fatalf("unmarshal settings: %v", err)
	}
	if sm["common.themeMode"] != "dark" || sm["player.playQuality"] != "flac24bit" || sm["common.langId"] != "zh_cn" {
		t.Fatalf("expected remote keys preserved and missing local key added, got %+v", sm)
	}

	// P1-2: MergeUserApis content-based check prevents resurrection and stale overwrite even when local stamps updatedAt=now.
	uBase := []byte(`{"apis":[{"id":"a1","name":"S1","script":"v1","updatedAt":100},{"id":"a2","name":"S2","script":"old","updatedAt":100}]}`)
	uRem := []byte(`{"apis":[{"id":"a1","name":"S1","script":"v2","updatedAt":200}]}`) // a1 updated to v2, a2 deleted
	uLoc := []byte(`{"apis":[{"id":"a1","name":"S1","script":"v1","updatedAt":999999},{"id":"a2","name":"S2","script":"old","updatedAt":999999},{"id":"a3","name":"S3","script":"new","updatedAt":999999}]}`)
	uOut, err := MergeUserApis(uBase, uRem, uLoc)
	if err != nil {
		t.Fatalf("MergeUserApis content check: %v", err)
	}
	var up userApisPayload
	_ = json.Unmarshal(uOut, &up)
	byID := map[string]userApiEntry{}
	for _, a := range up.Apis {
		byID[a.ID] = a
	}
	if _, resurrected := byID["a2"]; resurrected {
		t.Fatalf("expected deleted a2 not to resurrect when unchanged vs base: %+v", up.Apis)
	}
	if byID["a1"].Script != "v2" {
		t.Fatalf("expected remote a1 v2 preserved over unchanged local v1: %+v", byID["a1"])
	}
	if _, hasA3 := byID["a3"]; !hasA3 {
		t.Fatalf("expected new local a3 kept: %+v", up.Apis)
	}

	// P1-5: Canonical playlistFingerprint prevents key-order-only differences from resurrecting deleted playlists.
	pBase := []byte(`{"defaultList":[],"loveList":[],"userList":[{"id":"u1","name":"Mix","list":[{"id":"t1","name":"Song","singer":"A"}]}]}`)
	pRem := []byte(`{"defaultList":[],"loveList":[{"id":"l1","name":"Fav"}],"userList":[{"id":"u1","name":"Mix","list":[{"singer":"A","name":"Song","id":"t1"}]}]}`)
	pLoc := []byte(`{"defaultList":[],"loveList":[],"userList":[]}`)
	pMerged, err := MergePlaylists(pBase, pRem, pLoc)
	if err != nil {
		t.Fatalf("MergePlaylists canonical: %v", err)
	}
	var pOut playlistPayload
	_ = json.Unmarshal(pMerged, &pOut)
	if len(pOut.UserList) != 0 {
		t.Fatalf("expected deleted u1 not to resurrect due to track JSON key order, got %+v", pOut.UserList)
	}

	// Local vs online playlist with same name must not collapse.
	mixRem := []byte(`{"defaultList":[],"loveList":[],"userList":[{"id":"u_local","name":"Classic","list":[{"id":"t1"}]}]}`)
	mixLoc := []byte(`{"defaultList":[],"loveList":[],"userList":[{"id":"u_online","name":"Classic","source":"wy","sourceListId":"111","list":[{"id":"t2"}]}]}`)
	mixMerged, err := MergePlaylists(nil, mixRem, mixLoc)
	if err != nil {
		t.Fatalf("MergePlaylists local vs online: %v", err)
	}
	var mixOut playlistPayload
	_ = json.Unmarshal(mixMerged, &mixOut)
	if len(mixOut.UserList) != 2 {
		t.Fatalf("expected local and online playlists named Classic kept separate, got %+v", mixOut.UserList)
	}

	// P1-3: ValidateStatsShard rejects malformed payloads.
	if err := ValidateStatsShard([]byte(`[]`)); err == nil {
		t.Fatalf("expected error for array stats shard")
	}
	if err := ValidateStatsShard([]byte(`{"totalSeconds":"bad"}`)); err == nil {
		t.Fatalf("expected error for wrong-type stats shard")
	}

	// P2-1: MergeSettings preserves omitted keys (e.g. common.apiSource / platform keys)
	// while explicit null still clears nullable settings.
	s2Base := []byte(`{"common.apiSource":"api_1","common.enableHaptics":true,"theme.customSeed":"#112233","common.themeMode":"light"}`)
	s2Rem := []byte(`{"common.apiSource":"api_1","common.enableHaptics":true,"theme.customSeed":"#112233","common.themeMode":"dark"}`)
	s2Loc := []byte(`{"common.themeMode":"dark","theme.customSeed":null}`)
	s2Out, err := MergeSettings(s2Base, s2Rem, s2Loc)
	if err != nil {
		t.Fatalf("MergeSettings preserve omitted: %v", err)
	}
	var s2m map[string]any
	if err := json.Unmarshal(s2Out, &s2m); err != nil {
		t.Fatalf("unmarshal s2: %v", err)
	}
	if s2m["common.apiSource"] != "api_1" {
		t.Fatalf("expected omitted common.apiSource preserved, got %+v", s2m)
	}
	if s2m["common.enableHaptics"] != true {
		t.Fatalf("expected omitted Android key preserved, got %+v", s2m)
	}
	if s2m["theme.customSeed"] != nil {
		t.Fatalf("expected explicit null to clear theme.customSeed, got %+v", s2m)
	}

	// P2-1: MergeUserApis 3-way merges activeApiId and clears it when target deleted.
	uaBase := []byte(`{"apis":[{"id":"a1","script":"v1","updatedAt":100},{"id":"a2","script":"v1","updatedAt":100}],"activeApiId":"a1"}`)
	uaRem := []byte(`{"apis":[{"id":"a1","script":"v1","updatedAt":100},{"id":"a2","script":"v1","updatedAt":100}],"activeApiId":"a1"}`)
	uaLoc := []byte(`{"apis":[{"id":"a1","script":"v1","updatedAt":100},{"id":"a2","script":"v1","updatedAt":100}],"activeApiId":"a2"}`)
	uaOut, err := MergeUserApis(uaBase, uaRem, uaLoc)
	if err != nil {
		t.Fatalf("MergeUserApis activeApiId: %v", err)
	}
	var uap userApisPayload
	_ = json.Unmarshal(uaOut, &uap)
	if uap.ActiveApiID != "a2" {
		t.Fatalf("expected activeApiId=a2, got %+v", uap)
	}
	uaDel := []byte(`{"apis":[{"id":"a1","script":"v1","updatedAt":100}],"activeApiId":"a2"}`)
	uaOut2, err := MergeUserApis(uaBase, uaDel, uaLoc)
	if err != nil {
		t.Fatalf("MergeUserApis activeApiId deleted: %v", err)
	}
	var uap2 userApisPayload
	_ = json.Unmarshal(uaOut2, &uap2)
	if uap2.ActiveApiID != "" {
		t.Fatalf("expected deleted activeApiId cleared, got %+v", uap2)
	}
}
