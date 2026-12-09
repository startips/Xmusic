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

	// User APIs
	uBase := []byte(`{"apis":[{"id":"a1","name":"Src1","script":"v1","updatedAt":100}]}`)
	uRem := []byte(`{"apis":[{"id":"a1","name":"Src1","script":"v2","updatedAt":200}]}`)
	uLoc := []byte(`{"apis":[{"id":"a1","name":"Src1","script":"v1","updatedAt":100},{"id":"a2","name":"Src2","script":"s2","updatedAt":150}]}`)
	uOut, err := MergeUserApis(uBase, uRem, uLoc)
	if err != nil {
		t.Fatalf("MergeUserApis: %v", err)
	}
	var up userApisPayload
	_ = json.Unmarshal(uOut, &up)
	if len(up.Apis) != 2 || up.Apis[0].Script != "v2" {
		t.Fatalf("unexpected user_apis merge: %+v", up.Apis)
	}
}
