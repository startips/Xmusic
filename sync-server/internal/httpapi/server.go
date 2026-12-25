package httpapi

import (
	"compress/gzip"
	"context"
	"crypto/rand"
	"crypto/subtle"
	_ "embed"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/http"
	"net/netip"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/coder/websocket"

	"xmusic-sync-server/internal/config"
	"xmusic-sync-server/internal/hub"
	"xmusic-sync-server/internal/merge"
	"xmusic-sync-server/internal/store"
)

//go:embed admin.html
var adminHTML []byte

const (
	serverVersion    = "1.0.0"
	adminCookieName  = "xmusic_sync_admin"
	adminSessionTTL  = 24 * time.Hour
	pairCodeTTL      = 5 * time.Minute
	pairCodeAlphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
)

type Server struct {
	cfg   config.Config
	store *store.Store
	hub   *hub.Hub

	modMu      map[string]*sync.Mutex
	touchMu    sync.Mutex
	lastTouch  map[string]int64
	rateMu        sync.Mutex
	rateWindow    map[string][]time.Time
	lastRateSweep time.Time
	nowFunc       func() time.Time
	adminMu       sync.Mutex
	adminSess     map[string]time.Time
}

const (
	rateWindowDuration = 5 * time.Minute
	rateMaxAttempts    = 10
	rateSweepInterval  = 1 * time.Minute
	rateMaxTrackedIPs  = 4096
)

func NewServer(cfg config.Config, st *store.Store, wsHub *hub.Hub) *Server {
	modMu := make(map[string]*sync.Mutex, len(merge.AllModules))
	for _, m := range merge.AllModules {
		modMu[m] = &sync.Mutex{}
	}
	return &Server{
		cfg:        cfg,
		store:      st,
		hub:        wsHub,
		modMu:      modMu,
		lastTouch:  make(map[string]int64),
		rateWindow: make(map[string][]time.Time),
		nowFunc:    time.Now,
		adminSess:  make(map[string]time.Time),
	}
}

func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()

	mux.HandleFunc("GET /health", s.handleHealth)
	mux.HandleFunc("POST /api/v1/auth/pair", s.handlePair)

	// Device-authenticated APIs
	mux.HandleFunc("GET /api/v1/devices", s.withDeviceAuth(s.handleListDevices))
	mux.HandleFunc("DELETE /api/v1/devices/{id}", s.withDeviceAuth(s.handleRevokeDevice))
	mux.HandleFunc("GET /api/v1/sync/summary", s.withDeviceAuth(s.handleSummary))
	mux.HandleFunc("GET /api/v1/sync/modules/{module}", s.withDeviceAuth(s.handleGetModule))
	mux.HandleFunc("POST /api/v1/sync/modules/{module}", s.withDeviceAuth(s.handlePostModule))
	mux.HandleFunc("GET /api/v1/sync/modules/{module}/history", s.withDeviceAuth(s.handleModuleHistory))
	mux.HandleFunc("POST /api/v1/sync/modules/{module}/rollback", s.withDeviceAuth(s.handleModuleRollback))
	mux.HandleFunc("GET /api/v1/ws", s.handleWS)

	// Admin UI & APIs
	mux.HandleFunc("GET /", func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/" {
			http.NotFound(w, r)
			return
		}
		http.Redirect(w, r, "/admin", http.StatusFound)
	})
	mux.HandleFunc("GET /admin", s.handleAdminPage)
	mux.HandleFunc("POST /api/v1/admin/login", s.handleAdminLogin)
	mux.HandleFunc("POST /api/v1/admin/logout", s.handleAdminLogout)
	mux.HandleFunc("GET /api/v1/admin/overview", s.withAdminAuth(s.handleAdminOverview))
	mux.HandleFunc("POST /api/v1/admin/pair-codes", s.withAdminAuth(s.handleAdminCreatePairCode))
	mux.HandleFunc("DELETE /api/v1/admin/devices/{id}", s.withAdminAuth(s.handleAdminRevokeDevice))
	mux.HandleFunc("GET /api/v1/admin/modules/{module}/history", s.withAdminAuth(s.handleAdminModuleHistory))
	mux.HandleFunc("POST /api/v1/admin/modules/{module}/rollback", s.withAdminAuth(s.handleAdminModuleRollback))

	return mux
}

// --- Helpers ---

func (s *Server) parseRemoteAddr(r *http.Request) (netip.Addr, string) {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil || host == "" {
		host = r.RemoteAddr
	}
	host = strings.TrimSpace(host)
	if addr, parseErr := netip.ParseAddr(host); parseErr == nil {
		addr = addr.Unmap()
		return addr, addr.String()
	}
	return netip.Addr{}, host
}

func (s *Server) isTrustedProxyAddr(addr netip.Addr) bool {
	if !addr.IsValid() || len(s.cfg.TrustedProxies) == 0 {
		return false
	}
	addr = addr.Unmap()
	for _, prefix := range s.cfg.TrustedProxies {
		if prefix.Contains(addr) {
			return true
		}
	}
	return false
}

func (s *Server) isTrustedProxy(r *http.Request) bool {
	addr, _ := s.parseRemoteAddr(r)
	return s.isTrustedProxyAddr(addr)
}

func (s *Server) clientIP(r *http.Request) string {
	remoteAddr, fallback := s.parseRemoteAddr(r)
	if !s.isTrustedProxyAddr(remoteAddr) {
		return fallback
	}
	if s.cfg.TrustCFHeader {
		if cfRaw := strings.TrimSpace(r.Header.Get("CF-Connecting-IP")); cfRaw != "" {
			if cfAddr, err := netip.ParseAddr(cfRaw); err == nil {
				return cfAddr.Unmap().String()
			}
		}
	}
	if xff := strings.TrimSpace(r.Header.Get("X-Forwarded-For")); xff != "" {
		parts := strings.Split(xff, ",")
		for i := len(parts) - 1; i >= 0; i-- {
			candidate := strings.TrimSpace(parts[i])
			if candidate == "" {
				continue
			}
			addr, err := netip.ParseAddr(candidate)
			if err != nil {
				return fallback
			}
			addr = addr.Unmap()
			if !s.isTrustedProxyAddr(addr) {
				return addr.String()
			}
		}
	}
	return fallback
}

func (s *Server) allowAuthAttempt(ip string) bool {
	now := s.nowFunc()
	cutoff := now.Add(-rateWindowDuration)

	s.rateMu.Lock()
	defer s.rateMu.Unlock()

	if now.Sub(s.lastRateSweep) >= rateSweepInterval || len(s.rateWindow) >= rateMaxTrackedIPs {
		for k, v := range s.rateWindow {
			kept := v[:0]
			for _, t := range v {
				if t.After(cutoff) {
					kept = append(kept, t)
				}
			}
			if len(kept) == 0 {
				delete(s.rateWindow, k)
			} else {
				s.rateWindow[k] = kept
			}
		}
		s.lastRateSweep = now
	}

	hits, exists := s.rateWindow[ip]
	filtered := hits[:0]
	for _, t := range hits {
		if t.After(cutoff) {
			filtered = append(filtered, t)
		}
	}
	if len(filtered) >= rateMaxAttempts {
		s.rateWindow[ip] = filtered
		return false
	}
	if !exists && len(s.rateWindow) >= rateMaxTrackedIPs {
		return false
	}
	s.rateWindow[ip] = append(filtered, now)
	return true
}

func (s *Server) verifyMasterKey(candidate string) bool {
	if candidate == "" {
		return false
	}
	return subtle.ConstantTimeCompare([]byte(candidate), []byte(s.cfg.MasterKey)) == 1
}

func randomHex(nBytes int) (string, error) {
	b := make([]byte, nBytes)
	if _, err := rand.Read(b); err != nil {
		return "", err
	}
	return hex.EncodeToString(b), nil
}

func randomToken() (string, error) {
	b := make([]byte, 32)
	if _, err := rand.Read(b); err != nil {
		return "", err
	}
	return "xms_" + base64.RawURLEncoding.EncodeToString(b), nil
}

func randomPairCode(length int) (string, error) {
	b := make([]byte, length)
	if _, err := rand.Read(b); err != nil {
		return "", err
	}
	out := make([]byte, length)
	for i := range b {
		out[i] = pairCodeAlphabet[int(b[i])%len(pairCodeAlphabet)]
	}
	return string(out), nil
}

func writeJSON(w http.ResponseWriter, r *http.Request, status int, v any) {
	raw, err := json.Marshal(v)
	if err != nil {
		http.Error(w, `{"error":"marshal failed"}`, http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")

	if len(raw) >= 1024 && r != nil && strings.Contains(r.Header.Get("Accept-Encoding"), "gzip") {
		w.Header().Set("Content-Encoding", "gzip")
		w.Header().Add("Vary", "Accept-Encoding")
		w.WriteHeader(status)
		zw := gzip.NewWriter(w)
		_, _ = zw.Write(raw)
		_ = zw.Close()
		return
	}
	w.WriteHeader(status)
	_, _ = w.Write(raw)
}

func writeError(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, nil, status, map[string]string{"error": msg})
}

func (s *Server) readJSONBody(r *http.Request, dst any) error {
	var reader io.Reader = io.LimitReader(r.Body, s.cfg.MaxBodyBytes+1)
	if strings.EqualFold(strings.TrimSpace(r.Header.Get("Content-Encoding")), "gzip") {
		zr, err := gzip.NewReader(reader)
		if err != nil {
			return errors.New("invalid gzip body")
		}
		defer zr.Close()
		reader = io.LimitReader(zr, s.cfg.MaxBodyBytes+1)
	}
	data, err := io.ReadAll(reader)
	if err != nil {
		return err
	}
	if int64(len(data)) > s.cfg.MaxBodyBytes {
		return errors.New("request body too large")
	}
	return json.Unmarshal(data, dst)
}

// --- Auth middleware ---

type deviceHandler func(w http.ResponseWriter, r *http.Request, dev *store.Device)

func extractBearerToken(r *http.Request) string {
	auth := strings.TrimSpace(r.Header.Get("Authorization"))
	if len(auth) > 7 && strings.EqualFold(auth[:7], "Bearer ") {
		return strings.TrimSpace(auth[7:])
	}
	return ""
}

func (s *Server) authenticateDevice(r *http.Request) (*store.Device, error) {
	token := extractBearerToken(r)
	if token == "" {
		return nil, store.ErrNotFound
	}
	dev, err := s.store.GetActiveDeviceByTokenHash(r.Context(), store.HashString(token))
	if err != nil {
		return nil, err
	}
	now := store.NowMs()
	s.touchMu.Lock()
	last := s.lastTouch[dev.ID]
	shouldTouch := now-last >= 60_000
	if shouldTouch {
		s.lastTouch[dev.ID] = now
	}
	s.touchMu.Unlock()
	if shouldTouch {
		_ = s.store.TouchDevice(r.Context(), dev.ID, now)
	}
	return dev, nil
}

func (s *Server) withDeviceAuth(next deviceHandler) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		dev, err := s.authenticateDevice(r)
		if err != nil {
			writeError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		next(w, r, dev)
	}
}

func (s *Server) isAdminAuthenticated(r *http.Request) bool {
	if s.verifyMasterKey(strings.TrimSpace(r.Header.Get("X-Admin-Key"))) {
		return true
	}
	cookie, err := r.Cookie(adminCookieName)
	if err != nil || cookie.Value == "" {
		return false
	}
	now := time.Now()
	s.adminMu.Lock()
	defer s.adminMu.Unlock()
	exp, ok := s.adminSess[cookie.Value]
	if !ok || now.After(exp) {
		delete(s.adminSess, cookie.Value)
		return false
	}
	return true
}

func (s *Server) withAdminAuth(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if !s.isAdminAuthenticated(r) {
			writeError(w, http.StatusUnauthorized, "admin auth required")
			return
		}
		next(w, r)
	}
}

// --- Public & Pairing handlers ---

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, r, http.StatusOK, map[string]any{
		"status":     "ok",
		"version":    serverVersion,
		"serverName": s.cfg.ServerName,
	})
}

type pairRequest struct {
	Secret     string `json:"secret"`
	DeviceName string `json:"deviceName"`
	Platform   string `json:"platform"`
	DeviceID   string `json:"deviceId"`
}

func (s *Server) handlePair(w http.ResponseWriter, r *http.Request) {
	ip := s.clientIP(r)
	if !s.allowAuthAttempt(ip) {
		writeError(w, http.StatusTooManyRequests, "too many attempts, try again later")
		return
	}

	var req pairRequest
	if err := s.readJSONBody(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}
	secret := strings.TrimSpace(req.Secret)
	if secret == "" {
		writeError(w, http.StatusUnauthorized, "secret is required")
		return
	}

	nowMs := store.NowMs()
	authorized := s.verifyMasterKey(secret)
	if !authorized {
		normalizedCode := strings.ToUpper(strings.ReplaceAll(secret, "-", ""))
		ok, err := s.store.ConsumePairCode(r.Context(), store.HashString(normalizedCode), nowMs)
		if err == nil && ok {
			authorized = true
		}
	}
	if !authorized {
		writeError(w, http.StatusUnauthorized, "invalid master key or pair code")
		return
	}

	devName := strings.TrimSpace(req.DeviceName)
	if devName == "" {
		devName = "Xmusic Device"
	}
	if len(devName) > 64 {
		devName = devName[:64]
	}
	platform := strings.TrimSpace(req.Platform)
	if platform == "" {
		platform = "android"
	}
	if len(platform) > 32 {
		platform = platform[:32]
	}

	// Always generate device IDs server-side to prevent device takeover, un-revocation,
	// or malformed ID injection in admin UI.
	suffix, err := randomHex(8)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "id generation failed")
		return
	}
	devID := "dev_" + suffix

	token, err := randomToken()
	if err != nil {
		writeError(w, http.StatusInternalServerError, "token generation failed")
		return
	}
	if err := s.store.CreateDevice(r.Context(), devID, devName, platform, store.HashString(token), nowMs); err != nil {
		writeError(w, http.StatusInternalServerError, "failed to persist device")
		return
	}

	writeJSON(w, r, http.StatusOK, map[string]any{
		"deviceId":   devID,
		"deviceName": devName,
		"token":      token,
		"serverName": s.cfg.ServerName,
		"serverTime": nowMs,
	})
}

// --- Device Sync handlers ---

type deviceResponse struct {
	store.Device
	Online bool `json:"online"`
}

func (s *Server) listDevicesWithOnline(ctx context.Context) ([]deviceResponse, error) {
	list, err := s.store.ListActiveDevices(ctx)
	if err != nil {
		return nil, err
	}
	out := make([]deviceResponse, 0, len(list))
	for _, d := range list {
		out = append(out, deviceResponse{
			Device: d,
			Online: s.hub.IsOnline(d.ID),
		})
	}
	return out, nil
}

func (s *Server) handleListDevices(w http.ResponseWriter, r *http.Request, _ *store.Device) {
	out, err := s.listDevicesWithOnline(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to list devices")
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{"devices": out})
}

func (s *Server) revokeDeviceWithStatsFold(ctx context.Context, targetID string) (bool, error) {
	mu := s.modMu[merge.ModuleListeningStats]
	mu.Lock()
	defer mu.Unlock()
	ok, err := s.store.RevokeDeviceFoldingStats(ctx, targetID, store.NowMs(), merge.AggregateListeningStats)
	if ok {
		s.touchMu.Lock()
		delete(s.lastTouch, targetID)
		s.touchMu.Unlock()
	}
	return ok, err
}

func (s *Server) handleRevokeDevice(w http.ResponseWriter, r *http.Request, _ *store.Device) {
	targetID := strings.TrimSpace(r.PathValue("id"))
	if targetID == "" {
		writeError(w, http.StatusBadRequest, "missing device id")
		return
	}
	ok, err := s.revokeDeviceWithStatsFold(r.Context(), targetID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to revoke device")
		return
	}
	s.hub.DisconnectDevice(targetID)
	writeJSON(w, r, http.StatusOK, map[string]any{"revoked": ok, "deviceId": targetID})
}

func (s *Server) handleSummary(w http.ResponseWriter, r *http.Request, dev *store.Device) {
	mods, err := s.store.ListModuleSummaries(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to load summary")
		return
	}
	devices, _ := s.store.ListActiveDevices(r.Context())
	statsEpoch, _ := s.store.GetStatsEpoch(r.Context())
	writeJSON(w, r, http.StatusOK, map[string]any{
		"serverTime":  store.NowMs(),
		"deviceId":    dev.ID,
		"serverName":  s.cfg.ServerName,
		"deviceCount": len(devices),
		"statsEpoch":  statsEpoch,
		"modules":     mods,
	})
}

func (s *Server) handleGetModule(w http.ResponseWriter, r *http.Request, dev *store.Device) {
	module := strings.TrimSpace(r.PathValue("module"))
	if !merge.IsValidModule(module) {
		writeError(w, http.StatusBadRequest, "invalid module")
		return
	}
	var statsEpoch int64
	if module == merge.ModuleListeningStats {
		statsEpoch, _ = s.store.GetStatsEpoch(r.Context())
	}
	data, err := s.store.GetModule(r.Context(), module)
	if errors.Is(err, store.ErrNotFound) {
		resp := map[string]any{
			"module":    module,
			"revision":  0,
			"sha256":    "",
			"updatedAt": 0,
			"updatedBy": "",
			"payload":   nil,
		}
		if module == merge.ModuleListeningStats {
			resp["statsEpoch"] = statsEpoch
		}
		writeJSON(w, r, http.StatusOK, resp)
		return
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to load module")
		return
	}
	if data.Revision > 0 && module != merge.ModuleListeningStats {
		_ = s.store.UpsertDeviceModuleCursor(r.Context(), dev.ID, module, data.Revision, store.NowMs())
	}
	etag := `"` + data.SHA256 + `"`
	w.Header().Set("ETag", etag)
	if inm := strings.TrimSpace(r.Header.Get("If-None-Match")); inm == etag || inm == data.SHA256 {
		w.WriteHeader(http.StatusNotModified)
		return
	}
	resp := map[string]any{
		"module":    data.Module,
		"revision":  data.Revision,
		"sha256":    data.SHA256,
		"updatedAt": data.UpdatedAt,
		"updatedBy": data.UpdatedBy,
		"payload":   json.RawMessage(data.Payload),
	}
	if module == merge.ModuleListeningStats {
		resp["statsEpoch"] = statsEpoch
	}
	writeJSON(w, r, http.StatusOK, resp)
}

type pushModuleRequest struct {
	BaseRevision int64           `json:"baseRevision"`
	Payload      json.RawMessage `json:"payload"`
}

func (s *Server) handlePostModule(w http.ResponseWriter, r *http.Request, dev *store.Device) {
	module := strings.TrimSpace(r.PathValue("module"))
	if !merge.IsValidModule(module) {
		writeError(w, http.StatusBadRequest, "invalid module")
		return
	}
	var req pushModuleRequest
	if err := s.readJSONBody(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	incoming, err := merge.ValidateJSONPayload(req.Payload)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}

	mu := s.modMu[module]
	mu.Lock()
	defer mu.Unlock()

	nowMs := store.NowMs()

	if module == merge.ModuleListeningStats {
		s.handlePushListeningStatsLocked(w, r, dev, incoming, nowMs)
		return
	}

	current, err := s.store.GetModule(r.Context(), module)
	if err != nil && !errors.Is(err, store.ErrNotFound) {
		writeError(w, http.StatusInternalServerError, "failed to read current module")
		return
	}

	var finalPayload []byte
	var nextRev int64
	merged := false

	if current == nil {
		finalPayload = incoming
		if module == merge.ModulePlaylists {
			if deduped, changed, dErr := merge.DedupePlaylists(incoming); dErr == nil && changed {
				finalPayload = deduped
				merged = true
			}
		}
		if canon, cErr := merge.CanonicalizeJSON(finalPayload); cErr == nil {
			finalPayload = canon
		}
		nextRev = 1
	} else if req.BaseRevision >= current.Revision {
		finalPayload = incoming
		if module == merge.ModuleSettings {
			// Overlay onto current server snapshot so pushing at head from a device that
			// omits common.apiSource or platform-specific keys never wipes them.
			if overlaid, oErr := merge.MergeSettings(current.Payload, current.Payload, incoming); oErr == nil {
				finalPayload = overlaid
				inCanon := incoming
				if ic, cErr := merge.CanonicalizeJSON(incoming); cErr == nil {
					inCanon = ic
				}
				ovCanon := overlaid
				if oc, cErr := merge.CanonicalizeJSON(overlaid); cErr == nil {
					ovCanon = oc
				}
				if store.HashBytes(ovCanon) != store.HashBytes(inCanon) {
					merged = true
				}
			}
		} else if module == merge.ModulePlaylists {
			if deduped, changed, dErr := merge.DedupePlaylists(incoming); dErr == nil && changed {
				finalPayload = deduped
				merged = true
			}
		}
		if canon, cErr := merge.CanonicalizeJSON(finalPayload); cErr == nil {
			finalPayload = canon
		}
		currentHash := current.SHA256
		if curCanon, cErr := merge.CanonicalizeJSON(current.Payload); cErr == nil {
			currentHash = store.HashBytes(curCanon)
		}
		if store.HashBytes(finalPayload) == currentHash {
			if module != merge.ModuleListeningStats {
				_ = s.store.UpsertDeviceModuleCursor(r.Context(), dev.ID, module, current.Revision, nowMs)
			}
			writeJSON(w, r, http.StatusOK, map[string]any{
				"module":    module,
				"revision":  current.Revision,
				"sha256":    current.SHA256,
				"updatedAt": current.UpdatedAt,
				"merged":    merged,
				"payload":   json.RawMessage(current.Payload),
			})
			return
		}
		nextRev = current.Revision + 1
	} else {
		var basePayload []byte
		if req.BaseRevision > 0 {
			if bp, bErr := s.store.GetRevisionPayload(r.Context(), module, req.BaseRevision); bErr == nil {
				basePayload = bp
			}
		}
		mergedBytes, mErr := merge.MergeModule(module, basePayload, current.Payload, incoming)
		if mErr != nil {
			writeError(w, http.StatusBadRequest, "merge failed: "+mErr.Error())
			return
		}
		if canon, cErr := merge.CanonicalizeJSON(mergedBytes); cErr == nil {
			mergedBytes = canon
		}
		currentHash := current.SHA256
		if curCanon, cErr := merge.CanonicalizeJSON(current.Payload); cErr == nil {
			currentHash = store.HashBytes(curCanon)
		}
		if store.HashBytes(mergedBytes) == currentHash {
			if module != merge.ModuleListeningStats {
				_ = s.store.UpsertDeviceModuleCursor(r.Context(), dev.ID, module, current.Revision, nowMs)
			}
			writeJSON(w, r, http.StatusOK, map[string]any{
				"module":    module,
				"revision":  current.Revision,
				"sha256":    current.SHA256,
				"updatedAt": current.UpdatedAt,
				"merged":    true,
				"payload":   json.RawMessage(current.Payload),
			})
			return
		}
		finalPayload = mergedBytes
		nextRev = current.Revision + 1
		merged = true
	}

	meta, err := s.store.SaveModuleRevision(r.Context(), module, nextRev, finalPayload, dev.ID, nowMs, s.cfg.MaxRevisions)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to save revision")
		return
	}

	s.hub.BroadcastModuleUpdated(module, meta.Revision, dev.ID, meta.UpdatedAt, false)

	writeJSON(w, r, http.StatusOK, map[string]any{
		"module":    meta.Module,
		"revision":  meta.Revision,
		"sha256":    meta.SHA256,
		"updatedAt": meta.UpdatedAt,
		"merged":    merged,
		"payload":   json.RawMessage(finalPayload),
	})
}

func (s *Server) handlePushListeningStatsLocked(w http.ResponseWriter, r *http.Request, dev *store.Device, shard []byte, nowMs int64) {
	// Validate shard structure BEFORE persisting to SQLite so a malformed client payload
	// can never poison device_stats_shards for other devices.
	if err := merge.ValidateStatsShard(shard); err != nil {
		writeError(w, http.StatusBadRequest, "invalid stats shard: "+err.Error())
		return
	}
	shardsByDev, err := s.store.ListActiveStatsShardsByDevice(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to list stats shards")
		return
	}
	shardsByDev[dev.ID] = shard
	keys := make([]string, 0, len(shardsByDev))
	for k := range shardsByDev {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	shards := make([][]byte, 0, len(keys))
	for _, k := range keys {
		shards = append(shards, shardsByDev[k])
	}
	agg, err := merge.AggregateListeningStats(shards)
	if err != nil {
		writeError(w, http.StatusBadRequest, "invalid stats shard: "+err.Error())
		return
	}

	current, err := s.store.GetModule(r.Context(), merge.ModuleListeningStats)
	if err != nil && !errors.Is(err, store.ErrNotFound) {
		writeError(w, http.StatusInternalServerError, "failed to read current stats")
		return
	}
	statsEpoch, _ := s.store.GetStatsEpoch(r.Context())
	aggHash := store.HashBytes(agg)
	if current != nil && current.SHA256 == aggHash {
		if err := s.store.UpsertStatsShard(r.Context(), dev.ID, shard, nowMs); err != nil {
			writeError(w, http.StatusInternalServerError, "failed to save stats shard")
			return
		}
		writeJSON(w, r, http.StatusOK, map[string]any{
			"module":     merge.ModuleListeningStats,
			"revision":   current.Revision,
			"sha256":     current.SHA256,
			"updatedAt":  current.UpdatedAt,
			"statsEpoch": statsEpoch,
			"merged":     true,
			"payload":    json.RawMessage(current.Payload),
		})
		return
	}
	nextRev := int64(1)
	if current != nil {
		nextRev = current.Revision + 1
	}
	meta, err := s.store.UpsertStatsShardAndSaveRevision(
		r.Context(),
		dev.ID,
		shard,
		merge.ModuleListeningStats,
		nextRev,
		agg,
		nowMs,
		s.cfg.MaxRevisions,
	)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to save aggregated stats")
		return
	}
	s.hub.BroadcastModuleUpdated(merge.ModuleListeningStats, meta.Revision, dev.ID, meta.UpdatedAt, false)
	writeJSON(w, r, http.StatusOK, map[string]any{
		"module":     meta.Module,
		"revision":   meta.Revision,
		"sha256":     meta.SHA256,
		"updatedAt":  meta.UpdatedAt,
		"statsEpoch": statsEpoch,
		"merged":     true,
		"payload":    json.RawMessage(agg),
	})
}

func (s *Server) handleModuleHistory(w http.ResponseWriter, r *http.Request, _ *store.Device) {
	s.serveModuleHistory(w, r)
}

func (s *Server) serveModuleHistory(w http.ResponseWriter, r *http.Request) {
	module := strings.TrimSpace(r.PathValue("module"))
	if !merge.IsValidModule(module) {
		writeError(w, http.StatusBadRequest, "invalid module")
		return
	}
	history, err := s.store.ListModuleHistory(r.Context(), module, s.cfg.MaxRevisions)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to load history")
		return
	}
	if history == nil {
		history = []store.RevisionInfo{}
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"module":  module,
		"history": history,
	})
}

type rollbackRequest struct {
	Revision int64 `json:"revision"`
}

func (s *Server) handleModuleRollback(w http.ResponseWriter, r *http.Request, dev *store.Device) {
	s.serveModuleRollback(w, r, dev.ID)
}

func (s *Server) serveModuleRollback(w http.ResponseWriter, r *http.Request, actorID string) {
	module := strings.TrimSpace(r.PathValue("module"))
	if !merge.IsValidModule(module) {
		writeError(w, http.StatusBadRequest, "invalid module")
		return
	}
	var req rollbackRequest
	if err := s.readJSONBody(r, &req); err != nil || req.Revision <= 0 {
		writeError(w, http.StatusBadRequest, "valid revision is required")
		return
	}

	mu := s.modMu[module]
	mu.Lock()
	defer mu.Unlock()

	targetPayload, err := s.store.GetRevisionPayload(r.Context(), module, req.Revision)
	if errors.Is(err, store.ErrNotFound) {
		writeError(w, http.StatusNotFound, "revision not found")
		return
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to load snapshot")
		return
	}
	if module == merge.ModulePlaylists {
		if deduped, changed, dErr := merge.DedupePlaylists(targetPayload); dErr == nil && changed {
			targetPayload = deduped
		}
	}

	nowMs := store.NowMs()
	current, err := s.store.GetModule(r.Context(), module)
	if err != nil && !errors.Is(err, store.ErrNotFound) {
		writeError(w, http.StatusInternalServerError, "failed to read current module")
		return
	}
	nextRev := int64(1)
	if current != nil {
		nextRev = current.Revision + 1
	}

	var meta *store.ModuleMeta
	var statsEpoch int64
	if module == merge.ModuleListeningStats {
		meta, statsEpoch, err = s.store.RollbackListeningStatsAtomic(
			r.Context(),
			module,
			nextRev,
			targetPayload,
			actorID,
			nowMs,
			s.cfg.MaxRevisions,
		)
	} else {
		meta, err = s.store.SaveModuleRevision(r.Context(), module, nextRev, targetPayload, actorID, nowMs, s.cfg.MaxRevisions)
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to save rollback revision")
		return
	}
	if actorID != "admin" && module != merge.ModuleListeningStats {
		_ = s.store.UpsertDeviceModuleCursor(r.Context(), actorID, module, meta.Revision, nowMs)
	}
	s.hub.BroadcastModuleUpdated(module, meta.Revision, actorID, meta.UpdatedAt, true)

	resp := map[string]any{
		"module":         meta.Module,
		"revision":       meta.Revision,
		"rolledBackFrom": req.Revision,
		"sha256":         meta.SHA256,
		"updatedAt":      meta.UpdatedAt,
		"payload":        json.RawMessage(targetPayload),
	}
	if module == merge.ModuleListeningStats {
		resp["statsEpoch"] = statsEpoch
	}
	writeJSON(w, r, http.StatusOK, resp)
}

func (s *Server) handleWS(w http.ResponseWriter, r *http.Request) {
	dev, err := s.authenticateDevice(r)
	if err != nil {
		writeError(w, http.StatusUnauthorized, "unauthorized")
		return
	}
	conn, err := websocket.Accept(w, r, &websocket.AcceptOptions{
		InsecureSkipVerify: true,
	})
	if err != nil {
		return
	}
	s.hub.ServeConn(r.Context(), dev.ID, conn)
}

// --- Admin UI & APIs ---

func (s *Server) handleAdminPage(w http.ResponseWriter, _ *http.Request) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Content-Security-Policy", "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'")
	w.Header().Set("X-Frame-Options", "DENY")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("Referrer-Policy", "no-referrer")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(adminHTML)
}

type adminLoginRequest struct {
	MasterKey string `json:"masterKey"`
}

func (s *Server) handleAdminLogin(w http.ResponseWriter, r *http.Request) {
	if !s.allowAuthAttempt(s.clientIP(r)) {
		writeError(w, http.StatusTooManyRequests, "too many attempts")
		return
	}
	var req adminLoginRequest
	if err := s.readJSONBody(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid body")
		return
	}
	if !s.verifyMasterKey(strings.TrimSpace(req.MasterKey)) {
		writeError(w, http.StatusUnauthorized, "invalid master key")
		return
	}
	sid, err := randomHex(24)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "session error")
		return
	}
	exp := time.Now().Add(adminSessionTTL)
	s.adminMu.Lock()
	for k, v := range s.adminSess {
		if time.Now().After(v) {
			delete(s.adminSess, k)
		}
	}
	s.adminSess[sid] = exp
	s.adminMu.Unlock()

	http.SetCookie(w, &http.Cookie{
		Name:     adminCookieName,
		Value:    sid,
		Path:     "/",
		HttpOnly: true,
		SameSite: http.SameSiteStrictMode,
		Secure:   r.TLS != nil || (s.isTrustedProxy(r) && strings.EqualFold(r.Header.Get("X-Forwarded-Proto"), "https")),
		Expires:  exp,
	})
	writeJSON(w, r, http.StatusOK, map[string]any{"ok": true, "serverName": s.cfg.ServerName})
}

func (s *Server) handleAdminLogout(w http.ResponseWriter, r *http.Request) {
	if c, err := r.Cookie(adminCookieName); err == nil && c.Value != "" {
		s.adminMu.Lock()
		delete(s.adminSess, c.Value)
		s.adminMu.Unlock()
	}
	http.SetCookie(w, &http.Cookie{
		Name:     adminCookieName,
		Value:    "",
		Path:     "/",
		MaxAge:   -1,
		HttpOnly: true,
		SameSite: http.SameSiteStrictMode,
	})
	writeJSON(w, r, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleAdminOverview(w http.ResponseWriter, r *http.Request) {
	devices, err := s.listDevicesWithOnline(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to list devices")
		return
	}
	mods, err := s.store.ListModuleSummaries(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to load modules")
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"serverName":    s.cfg.ServerName,
		"version":       serverVersion,
		"onlineDevices": s.hub.OnlineDeviceCount(),
		"devices":       devices,
		"modules":       mods,
		"allModules":    merge.AllModules,
	})
}

func (s *Server) handleAdminCreatePairCode(w http.ResponseWriter, r *http.Request) {
	code, err := randomPairCode(6)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to generate code")
		return
	}
	nowMs := store.NowMs()
	expMs := nowMs + pairCodeTTL.Milliseconds()
	if err := s.store.CreatePairCode(r.Context(), store.HashString(code), expMs, nowMs); err != nil {
		writeError(w, http.StatusInternalServerError, "failed to store pair code")
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"code":      code,
		"expiresAt": expMs,
	})
}

func (s *Server) handleAdminRevokeDevice(w http.ResponseWriter, r *http.Request) {
	targetID := strings.TrimSpace(r.PathValue("id"))
	if targetID == "" {
		writeError(w, http.StatusBadRequest, "missing device id")
		return
	}
	ok, err := s.revokeDeviceWithStatsFold(r.Context(), targetID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to revoke device")
		return
	}
	s.hub.DisconnectDevice(targetID)
	writeJSON(w, r, http.StatusOK, map[string]any{"revoked": ok, "deviceId": targetID})
}

func (s *Server) handleAdminModuleHistory(w http.ResponseWriter, r *http.Request) {
	s.serveModuleHistory(w, r)
}

func (s *Server) handleAdminModuleRollback(w http.ResponseWriter, r *http.Request) {
	s.serveModuleRollback(w, r, "admin")
}
