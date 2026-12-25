package httpapi

import (
	"bytes"
	"compress/gzip"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"

	"xmusic-sync-server/internal/config"
	"xmusic-sync-server/internal/hub"
	"xmusic-sync-server/internal/store"
)

func newTestServer(t *testing.T) (*httptest.Server, *Server) {
	t.Helper()
	st, err := store.Open(t.TempDir())
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	t.Cleanup(func() { _ = st.Close() })

	cfg := config.Config{
		ListenAddr:   "127.0.0.1:0",
		DataDir:      t.TempDir(),
		MasterKey:    "test-master-key-12345",
		ServerName:   "Test Xmusic Sync",
		MaxRevisions: 10,
		MaxBodyBytes: 4 * 1024 * 1024,
	}
	api := NewServer(cfg, st, hub.New())
	ts := httptest.NewServer(api.Handler())
	t.Cleanup(ts.Close)
	return ts, api
}

func doJSON(t *testing.T, method, url, token string, body any, extraHeaders map[string]string) (*http.Response, map[string]any) {
	t.Helper()
	var buf bytes.Buffer
	if body != nil {
		if err := json.NewEncoder(&buf).Encode(body); err != nil {
			t.Fatalf("encode body: %v", err)
		}
	}
	req, err := http.NewRequest(method, url, &buf)
	if err != nil {
		t.Fatalf("new request: %v", err)
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	for k, v := range extraHeaders {
		req.Header.Set(k, v)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatalf("http %s %s: %v", method, url, err)
	}
	defer resp.Body.Close()
	var out map[string]any
	_ = json.NewDecoder(resp.Body).Decode(&out)
	return resp, out
}

func TestEndToEndPairingSyncConflictStatsRollbackAndWS(t *testing.T) {
	ts, _ := newTestServer(t)

	// 1. Health check
	resp, health := doJSON(t, http.MethodGet, ts.URL+"/health", "", nil, nil)
	if resp.StatusCode != 200 || health["status"] != "ok" {
		t.Fatalf("health failed: %d %+v", resp.StatusCode, health)
	}

	// 2. Pair Device A using master key
	resp, devA := doJSON(t, http.MethodPost, ts.URL+"/api/v1/auth/pair", "", map[string]any{
		"secret":     "test-master-key-12345",
		"deviceName": "Phone A",
		"platform":   "android",
	}, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("pair A failed: %d %+v", resp.StatusCode, devA)
	}
	tokenA := devA["token"].(string)
	idA := devA["deviceId"].(string)

	// 3. Create one-time pair code via Admin API & pair Device B
	resp, codeResp := doJSON(t, http.MethodPost, ts.URL+"/api/v1/admin/pair-codes", "", nil, map[string]string{
		"X-Admin-Key": "test-master-key-12345",
	})
	if resp.StatusCode != 200 {
		t.Fatalf("create pair code failed: %d %+v", resp.StatusCode, codeResp)
	}
	code := codeResp["code"].(string)

	resp, devB := doJSON(t, http.MethodPost, ts.URL+"/api/v1/auth/pair", "", map[string]any{
		"secret":     code,
		"deviceName": "Tablet B",
		"platform":   "android",
	}, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("pair B with code failed: %d %+v", resp.StatusCode, devB)
	}
	tokenB := devB["token"].(string)

	// Reusing pair code must fail
	resp, _ = doJSON(t, http.MethodPost, ts.URL+"/api/v1/auth/pair", "", map[string]any{
		"secret":     code,
		"deviceName": "Replay",
	}, nil)
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 on reused pair code, got %d", resp.StatusCode)
	}

	// 4. Connect Device B to WebSocket
	wsURL := "ws" + strings.TrimPrefix(ts.URL, "http") + "/api/v1/ws"
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	wsConn, _, err := websocket.Dial(ctx, wsURL, &websocket.DialOptions{
		HTTPHeader: http.Header{"Authorization": []string{"Bearer " + tokenB}},
	})
	if err != nil {
		t.Fatalf("ws dial B failed: %v", err)
	}
	defer wsConn.Close(websocket.StatusNormalClosure, "done")

	// 5. Device A pushes initial playlists (gzipped)
	initBody, _ := json.Marshal(map[string]any{
		"baseRevision": 0,
		"payload": map[string]any{
			"defaultList": []any{},
			"loveList":    []any{map[string]any{"id": "wy_1", "name": "Song 1"}},
			"userList":    []any{},
		},
	})
	var gzBuf bytes.Buffer
	zw := gzip.NewWriter(&gzBuf)
	_, _ = zw.Write(initBody)
	_ = zw.Close()
	req, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/v1/sync/modules/playlists", &gzBuf)
	req.Header.Set("Authorization", "Bearer "+tokenA)
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Content-Encoding", "gzip")
	gResp, err := http.DefaultClient.Do(req)
	if err != nil || gResp.StatusCode != 200 {
		t.Fatalf("gzip push failed: err=%v status=%v", err, gResp)
	}
	_ = gResp.Body.Close()

	// Device B should receive WS notification
	_, wsMsg, err := wsConn.Read(ctx)
	if err != nil {
		t.Fatalf("ws read failed: %v", err)
	}
	var ev hub.Event
	_ = json.Unmarshal(wsMsg, &ev)
	if ev.Type != "module_updated" || ev.Module != "playlists" || ev.Revision != 1 || ev.ByDevice != idA {
		t.Fatalf("unexpected ws event: %+v", ev)
	}

	// 6. Concurrent conflict test: Device A pushes r2 adding wy_2, Device B pushes with baseRevision=1 adding wy_3 -> server 3-way merges to r3 with wy_1, wy_2, wy_3
	resp, pushA2 := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/playlists", tokenA, map[string]any{
		"baseRevision": 1,
		"payload": map[string]any{
			"defaultList": []any{},
			"loveList": []any{
				map[string]any{"id": "wy_1", "name": "Song 1"},
				map[string]any{"id": "wy_2", "name": "Song 2"},
			},
			"userList": []any{},
		},
	}, nil)
	if resp.StatusCode != 200 || int(pushA2["revision"].(float64)) != 2 {
		t.Fatalf("push A2 failed: %d %+v", resp.StatusCode, pushA2)
	}

	resp, pushB3 := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/playlists", tokenB, map[string]any{
		"baseRevision": 1,
		"payload": map[string]any{
			"defaultList": []any{},
			"loveList": []any{
				map[string]any{"id": "wy_3", "name": "Song 3"},
				map[string]any{"id": "wy_1", "name": "Song 1"},
			},
			"userList": []any{},
		},
	}, nil)
	if resp.StatusCode != 200 || pushB3["merged"] != true || int(pushB3["revision"].(float64)) != 3 {
		t.Fatalf("conflict merge failed: %d %+v", resp.StatusCode, pushB3)
	}
	mergedPayload := pushB3["payload"].(map[string]any)
	mergedLove := mergedPayload["loveList"].([]any)
	if len(mergedLove) != 3 {
		t.Fatalf("expected 3 merged love tracks, got %d: %+v", len(mergedLove), mergedLove)
	}

	// 7. Multi-device listening_stats shard aggregation (idempotent, no double counting)
	shardA := map[string]any{
		"totalSeconds":  100,
		"totalPlays":    2,
		"dailySeconds":  map[string]any{"2026-12-09": 100},
		"hourlySeconds": make([]int, 24),
		"tracks":        map[string]any{},
		"recentHistory": []any{},
	}
	shardB := map[string]any{
		"totalSeconds":  50,
		"totalPlays":    1,
		"dailySeconds":  map[string]any{"2026-12-09": 50},
		"hourlySeconds": make([]int, 24),
		"tracks":        map[string]any{},
		"recentHistory": []any{},
	}
	resp, _ = doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/listening_stats", tokenA, map[string]any{"baseRevision": 0, "payload": shardA}, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("stats A failed: %d", resp.StatusCode)
	}
	resp, aggB := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/listening_stats", tokenB, map[string]any{"baseRevision": 0, "payload": shardB}, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("stats B failed: %d", resp.StatusCode)
	}
	if int(aggB["payload"].(map[string]any)["totalSeconds"].(float64)) != 150 {
		t.Fatalf("expected 150 totalSeconds, got %+v", aggB["payload"])
	}
	// Re-pushing A must stay 150 (idempotent)
	resp, aggA2 := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/listening_stats", tokenA, map[string]any{"baseRevision": 2, "payload": shardA}, nil)
	if resp.StatusCode != 200 || int(aggA2["payload"].(map[string]any)["totalSeconds"].(float64)) != 150 {
		t.Fatalf("expected idempotent 150 totalSeconds, got %+v", aggA2)
	}

	// 8. History & Rollback playlists to revision 1
	resp, hist := doJSON(t, http.MethodGet, ts.URL+"/api/v1/sync/modules/playlists/history", tokenA, nil, nil)
	if resp.StatusCode != 200 || len(hist["history"].([]any)) != 3 {
		t.Fatalf("unexpected history: %d %+v", resp.StatusCode, hist)
	}
	resp, rb := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/playlists/rollback", tokenA, map[string]any{"revision": 1}, nil)
	if resp.StatusCode != 200 || int(rb["revision"].(float64)) != 4 {
		t.Fatalf("rollback failed: %d %+v", resp.StatusCode, rb)
	}
	if len(rb["payload"].(map[string]any)["loveList"].([]any)) != 1 {
		t.Fatalf("expected 1 track after rollback to r1, got %+v", rb["payload"])
	}

	// 9. Revoke Device A -> subsequent request returns 401, and its historical stats are folded into __baseline__!
	resp, _ = doJSON(t, http.MethodDelete, ts.URL+"/api/v1/devices/"+idA, tokenB, nil, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("revoke failed: %d", resp.StatusCode)
	}
	resp, _ = doJSON(t, http.MethodGet, ts.URL+"/api/v1/sync/summary", tokenA, nil, nil)
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 for revoked device, got %d", resp.StatusCode)
	}
	// Device B pushes again -> Device A's 100s must still be preserved in total (150s)!
	resp, aggAfterRevoke := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/listening_stats", tokenB, map[string]any{"baseRevision": 2, "payload": shardB}, nil)
	if resp.StatusCode != 200 || int(aggAfterRevoke["payload"].(map[string]any)["totalSeconds"].(float64)) != 150 {
		t.Fatalf("expected revoked device stats preserved (150s), got status=%d body=%+v", resp.StatusCode, aggAfterRevoke)
	}
}

func TestBatch1SecurityStatsPoisonAndRollbackEpoch(t *testing.T) {
	ts, _ := newTestServer(t)

	// P1-1: Server ignores attacker-supplied malicious deviceId (no XSS / no hijack)
	resp, dev1 := doJSON(t, http.MethodPost, ts.URL+"/api/v1/auth/pair", "", map[string]any{
		"secret":     "test-master-key-12345",
		"deviceName": "Evil",
		"deviceId":   "dev_');alert(1)//",
	}, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("pair dev1 failed: %d", resp.StatusCode)
	}
	id1 := dev1["deviceId"].(string)
	token1 := dev1["token"].(string)
	if strings.ContainsAny(id1, "'()/<>") || !strings.HasPrefix(id1, "dev_") {
		t.Fatalf("expected server-generated safe deviceId, got %q", id1)
	}

	// Attempting to pair with dev1's existing ID must produce a brand new ID, not overwrite dev1's token
	resp, dev2 := doJSON(t, http.MethodPost, ts.URL+"/api/v1/auth/pair", "", map[string]any{
		"secret":     "test-master-key-12345",
		"deviceName": "HijackAttempt",
		"deviceId":   id1,
	}, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("pair dev2 failed: %d", resp.StatusCode)
	}
	if dev2["deviceId"].(string) == id1 {
		t.Fatalf("expected distinct server-generated deviceId, got duplicate %q", id1)
	}
	token2 := dev2["token"].(string)
	// dev1 token must remain valid
	resp, _ = doJSON(t, http.MethodGet, ts.URL+"/api/v1/sync/summary", token1, nil, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("dev1 token was hijacked/invalidated: %d", resp.StatusCode)
	}

	// Admin page must include security headers and no inline onclick handler interpolation
	adminResp, err := http.Get(ts.URL + "/admin")
	if err != nil {
		t.Fatalf("GET /admin: %v", err)
	}
	defer adminResp.Body.Close()
	if adminResp.Header.Get("X-Frame-Options") != "DENY" || adminResp.Header.Get("Content-Security-Policy") == "" {
		t.Fatalf("missing security headers on /admin: %+v", adminResp.Header)
	}

	// P1-3: Malformed stats shard must return 400 and NOT poison future valid pushes from other devices
	resp, _ = doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/listening_stats", token1, map[string]any{
		"baseRevision": 0,
		"payload":      map[string]any{"totalSeconds": "not-a-number"},
	}, nil)
	if resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("expected 400 on malformed stats shard, got %d", resp.StatusCode)
	}
	goodShard := map[string]any{
		"totalSeconds":  60,
		"totalPlays":    1,
		"dailySeconds":  map[string]any{"2026-12-24": 60},
		"hourlySeconds": make([]int, 24),
		"tracks":        map[string]any{},
		"recentHistory": []any{},
	}
	resp, agg := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/listening_stats", token2, map[string]any{
		"baseRevision": 0,
		"payload":      goodShard,
	}, nil)
	if resp.StatusCode != 200 || int(agg["payload"].(map[string]any)["totalSeconds"].(float64)) != 60 {
		t.Fatalf("valid device stats push failed after malformed push: status=%d body=%+v", resp.StatusCode, agg)
	}

	// P1-4: Rollback listening_stats increments statsEpoch atomically
	resp, rb := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/listening_stats/rollback", token2, map[string]any{"revision": 1}, nil)
	if resp.StatusCode != 200 || int(rb["statsEpoch"].(float64)) != 1 {
		t.Fatalf("expected statsEpoch=1 on rollback, got status=%d body=%+v", resp.StatusCode, rb)
	}
	resp, sum := doJSON(t, http.MethodGet, ts.URL+"/api/v1/sync/summary", token2, nil, nil)
	if resp.StatusCode != 200 || int(sum["statsEpoch"].(float64)) != 1 {
		t.Fatalf("expected statsEpoch=1 in summary, got status=%d body=%+v", resp.StatusCode, sum)
	}

	// P1-5: Identical playlist JSON with different key orders must NOT create a spurious revision
	resp, p1 := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/playlists", token1, map[string]any{
		"baseRevision": 0,
		"payload":      json.RawMessage(`{"defaultList":[],"loveList":[{"id":"t1","name":"A","singer":"B"}],"userList":[]}`),
	}, nil)
	if resp.StatusCode != 200 || int(p1["revision"].(float64)) != 1 {
		t.Fatalf("p1 failed: %d %+v", resp.StatusCode, p1)
	}
	resp, p2 := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/playlists", token2, map[string]any{
		"baseRevision": 1,
		"payload":      json.RawMessage(`{"userList":[],"loveList":[{"singer":"B","name":"A","id":"t1"}],"defaultList":[]}`),
	}, nil)
	if resp.StatusCode != 200 || int(p2["revision"].(float64)) != 1 {
		t.Fatalf("expected canonical dedup keeping revision=1, got %d %+v", resp.StatusCode, p2)
	}
}

func TestBatch3ASettingsOverlayPinnedCursorsRateLimitAndWS(t *testing.T) {
	st, err := store.Open(t.TempDir())
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	t.Cleanup(func() { _ = st.Close() })

	trusted, err := config.ParseTrustedProxies("127.0.0.1/32,10.0.0.0/8")
	if err != nil {
		t.Fatalf("parse proxies: %v", err)
	}
	cfg := config.Config{
		ListenAddr:     "127.0.0.1:0",
		DataDir:        t.TempDir(),
		MasterKey:      "test-master-key-12345",
		ServerName:     "Test Xmusic Sync",
		MaxRevisions:   5,
		MaxBodyBytes:   4 * 1024 * 1024,
		TrustedProxies: nil, // start untrusted for spoofing test
		TrustCFHeader:  false,
	}
	api := NewServer(cfg, st, hub.New())
	fakeNow := time.Date(2026, 12, 25, 0, 0, 0, 0, time.UTC)
	api.nowFunc = func() time.Time { return fakeNow }
	ts := httptest.NewServer(api.Handler())
	t.Cleanup(ts.Close)

	// Pair A & B
	resp, devA := doJSON(t, http.MethodPost, ts.URL+"/api/v1/auth/pair", "", map[string]any{
		"secret": "test-master-key-12345", "deviceName": "A", "platform": "android",
	}, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("pair A failed: %d", resp.StatusCode)
	}
	tokenA := devA["token"].(string)

	resp, devB := doJSON(t, http.MethodPost, ts.URL+"/api/v1/auth/pair", "", map[string]any{
		"secret": "test-master-key-12345", "deviceName": "B", "platform": "macos",
	}, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("pair B failed: %d", resp.StatusCode)
	}
	tokenB := devB["token"].(string)
	idB := devB["deviceId"].(string)

	// P2-1: Fast-path settings push at head omits common.apiSource & Android keys -> server preserves them!
	resp, s1 := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/settings", tokenA, map[string]any{
		"baseRevision": 0,
		"payload": map[string]any{
			"common.themeMode":     "light",
			"common.apiSource":     "api_android",
			"common.enableHaptics": false,
		},
	}, nil)
	if resp.StatusCode != 200 || int(s1["revision"].(float64)) != 1 {
		t.Fatalf("settings s1 failed: %d %+v", resp.StatusCode, s1)
	}
	resp, s2 := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/settings", tokenB, map[string]any{
		"baseRevision": 1, // head fast-path
		"payload": map[string]any{
			"common.themeMode": "dark",
		},
	}, nil)
	if resp.StatusCode != 200 || int(s2["revision"].(float64)) != 2 {
		t.Fatalf("settings s2 failed: %d %+v", resp.StatusCode, s2)
	}
	s2Payload := s2["payload"].(map[string]any)
	if s2Payload["common.themeMode"] != "dark" || s2Payload["common.apiSource"] != "api_android" || s2Payload["common.enableHaptics"] != false {
		t.Fatalf("expected omitted keys preserved on fast-path settings push, got %+v", s2Payload)
	}

	// P2-2: Pinned cursors prevent defaultList churn from evicting offline Device B's base revision (MaxRevisions=5).
	resp, _ = doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/playlists", tokenA, map[string]any{
		"baseRevision": 0,
		"payload": map[string]any{
			"defaultList": []any{},
			"loveList":    []any{map[string]any{"id": "keep"}, map[string]any{"id": "del_by_b"}},
			"userList":    []any{},
		},
	}, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("init playlists failed: %d", resp.StatusCode)
	}
	// Device B pulls r1 (pins cursor rev=1).
	resp, _ = doJSON(t, http.MethodGet, ts.URL+"/api/v1/sync/modules/playlists", tokenB, nil, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("B GET r1 failed: %d", resp.StatusCode)
	}
	// Device A churns 12 revisions (> MaxRevisions=5) via defaultList.
	for rev := 1; rev <= 12; rev++ {
		def := make([]any, 0, rev)
		for i := 0; i < rev; i++ {
			def = append(def, map[string]any{"id": "d" + string(rune('a'+i))})
		}
		resp, _ = doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/playlists", tokenA, map[string]any{
			"baseRevision": rev,
			"payload": map[string]any{
				"defaultList": def,
				"loveList":    []any{map[string]any{"id": "keep"}, map[string]any{"id": "del_by_b"}},
				"userList":    []any{},
			},
		}, nil)
		if resp.StatusCode != 200 {
			t.Fatalf("churn rev %d failed: %d", rev+1, resp.StatusCode)
		}
	}
	// r1 must still exist for Device B's 3-way merge; intermediate r3 must have been pruned.
	if _, err := st.GetRevisionPayload(context.Background(), "playlists", 1); err != nil {
		t.Fatalf("expected pinned r1 retained, got err: %v", err)
	}
	if _, err := st.GetRevisionPayload(context.Background(), "playlists", 3); err == nil {
		t.Fatalf("expected unpinned intermediate r3 pruned")
	}
	// Device B deletes "del_by_b" based on r1 -> must NOT resurrect!
	resp, merged := doJSON(t, http.MethodPost, ts.URL+"/api/v1/sync/modules/playlists", tokenB, map[string]any{
		"baseRevision": 1,
		"payload": map[string]any{
			"defaultList": []any{},
			"loveList":    []any{map[string]any{"id": "keep"}},
			"userList":    []any{},
		},
	}, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("B push after churn failed: %d %+v", resp.StatusCode, merged)
	}
	loveAfter := merged["payload"].(map[string]any)["loveList"].([]any)
	if len(loveAfter) != 1 {
		t.Fatalf("expected del_by_b NOT resurrected via pinned r1 3-way merge, got %+v", loveAfter)
	}

	// P3: WS ?token= query parameter must be rejected (401).
	wsBase := "ws" + strings.TrimPrefix(ts.URL, "http") + "/api/v1/ws"
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if c, qResp, err := websocket.Dial(ctx, wsBase+"?token="+tokenB, nil); err == nil {
		_ = c.Close(websocket.StatusNormalClosure, "")
		t.Fatalf("expected ?token= WS auth rejected, but dial succeeded")
	} else if qResp == nil || qResp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 on ?token= WS auth, got resp=%v err=%v", qResp, err)
	}

	// P3: DisconnectDevice must deliver StatusPolicyViolation (1008) before cancelling context.
	wsB, _, err := websocket.Dial(ctx, wsBase, &websocket.DialOptions{
		HTTPHeader: http.Header{"Authorization": []string{"Bearer " + tokenB}},
	})
	if err != nil {
		t.Fatalf("ws dial B failed: %v", err)
	}
	readErrCh := make(chan error, 1)
	go func() {
		_, _, rErr := wsB.Read(ctx)
		readErrCh <- rErr
	}()
	startRevoke := time.Now()
	resp, _ = doJSON(t, http.MethodDelete, ts.URL+"/api/v1/devices/"+idB, tokenA, nil, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("revoke B failed: %d", resp.StatusCode)
	}
	if time.Since(startRevoke) > 2*time.Second {
		t.Fatalf("revoke B blocked waiting for WS close handshake (%v)", time.Since(startRevoke))
	}
	readErr := <-readErrCh
	if websocket.CloseStatus(readErr) != websocket.StatusPolicyViolation {
		t.Fatalf("expected WS close status 1008 PolicyViolation, got %v (err=%v)", websocket.CloseStatus(readErr), readErr)
	}

	// P2-3: Untrusted caller spoofing CF-Connecting-IP/X-Forwarded-For gets rate limited on 11th attempt.
	fakeNow = fakeNow.Add(10 * time.Minute)
	for i := 0; i < 10; i++ {
		req, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/v1/admin/login", strings.NewReader(`{"masterKey":"wrong"}`))
		req.Header.Set("CF-Connecting-IP", "1.2.3."+string(rune('0'+i)))
		req.Header.Set("X-Forwarded-For", "9.9.9."+string(rune('0'+i)))
		r2, _ := http.DefaultClient.Do(req)
		_ = r2.Body.Close()
		if r2.StatusCode != http.StatusUnauthorized {
			t.Fatalf("attempt %d expected 401, got %d", i+1, r2.StatusCode)
		}
	}
	req11, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/v1/admin/login", strings.NewReader(`{"masterKey":"wrong"}`))
	req11.Header.Set("CF-Connecting-IP", "8.8.8.8")
	r11, _ := http.DefaultClient.Do(req11)
	_ = r11.Body.Close()
	if r11.StatusCode != http.StatusTooManyRequests {
		t.Fatalf("expected 429 on 11th spoofed attempt, got %d", r11.StatusCode)
	}

	// Sweep clears expired entries.
	fakeNow = fakeNow.Add(10 * time.Minute)
	if !api.allowAuthAttempt("203.0.113.1") {
		t.Fatalf("expected fresh IP allowed after sweep")
	}
	api.rateMu.Lock()
	countAfterSweep := len(api.rateWindow)
	api.rateMu.Unlock()
	if countAfterSweep != 1 {
		t.Fatalf("expected expired rateWindow keys swept leaving 1 entry, got %d", countAfterSweep)
	}

	// Trusted proxy right-to-left XFF extraction & CF header gating.
	api.cfg.TrustedProxies = trusted
	reqXFF := httptest.NewRequest(http.MethodPost, "/api/v1/admin/login", nil)
	reqXFF.RemoteAddr = "127.0.0.1:12345"
	reqXFF.Header.Set("X-Forwarded-For", "1.1.1.1, 2.2.2.2, 10.0.0.5")
	reqXFF.Header.Set("CF-Connecting-IP", "3.3.3.3")
	if got := api.clientIP(reqXFF); got != "2.2.2.2" {
		t.Fatalf("expected rightmost untrusted XFF 2.2.2.2 (CF disabled), got %s", got)
	}
	api.cfg.TrustCFHeader = true
	if got := api.clientIP(reqXFF); got != "3.3.3.3" {
		t.Fatalf("expected CF-Connecting-IP 3.3.3.3 when TrustCFHeader enabled, got %s", got)
	}
}
