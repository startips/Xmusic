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

	// 9. Revoke Device A -> subsequent request returns 401
	resp, _ = doJSON(t, http.MethodDelete, ts.URL+"/api/v1/devices/"+idA, tokenB, nil, nil)
	if resp.StatusCode != 200 {
		t.Fatalf("revoke failed: %d", resp.StatusCode)
	}
	resp, _ = doJSON(t, http.MethodGet, ts.URL+"/api/v1/sync/summary", tokenA, nil, nil)
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 for revoked device, got %d", resp.StatusCode)
	}
}
