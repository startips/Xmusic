package store

import (
	"bytes"
	"compress/gzip"
	"context"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"time"

	_ "modernc.org/sqlite"
)

var (
	ErrNotFound = errors.New("not found")
)

const BaselineShardDeviceID = "__baseline__"

type Device struct {
	ID         string `json:"id"`
	Name       string `json:"name"`
	Platform   string `json:"platform"`
	CreatedAt  int64  `json:"createdAt"`
	LastSeenAt int64  `json:"lastSeenAt"`
	RevokedAt  *int64 `json:"revokedAt,omitempty"`
}

type ModuleMeta struct {
	Module    string `json:"module"`
	Revision  int64  `json:"revision"`
	SHA256    string `json:"sha256"`
	UpdatedAt int64  `json:"updatedAt"`
	UpdatedBy string `json:"updatedBy"`
	SizeBytes int    `json:"sizeBytes"`
}

type ModuleData struct {
	ModuleMeta
	Payload []byte
}

type RevisionInfo struct {
	Module    string `json:"module"`
	Revision  int64  `json:"revision"`
	SHA256    string `json:"sha256"`
	CreatedAt int64  `json:"createdAt"`
	DeviceID  string `json:"deviceId"`
	SizeBytes int    `json:"sizeBytes"`
}

type Store struct {
	db *sql.DB
}

func Open(dataDir string) (*Store, error) {
	if err := os.MkdirAll(dataDir, 0o750); err != nil {
		return nil, fmt.Errorf("create data dir: %w", err)
	}
	dbPath := filepath.Join(dataDir, "sync.db")
	db, err := sql.Open("sqlite", dbPath)
	if err != nil {
		return nil, fmt.Errorf("open sqlite: %w", err)
	}
	// Single open connection avoids SQLITE_BUSY under concurrent goroutines with modernc.org/sqlite.
	db.SetMaxOpenConns(1)
	db.SetMaxIdleConns(1)

	pragmas := []string{
		"PRAGMA journal_mode = WAL;",
		"PRAGMA synchronous = NORMAL;",
		"PRAGMA busy_timeout = 5000;",
		"PRAGMA foreign_keys = ON;",
	}
	for _, p := range pragmas {
		if _, err := db.Exec(p); err != nil {
			_ = db.Close()
			return nil, fmt.Errorf("exec %q: %w", p, err)
		}
	}

	s := &Store{db: db}
	if err := s.migrate(); err != nil {
		_ = db.Close()
		return nil, err
	}
	return s, nil
}

func (s *Store) Close() error {
	return s.db.Close()
}

func (s *Store) migrate() error {
	stmts := []string{
		`CREATE TABLE IF NOT EXISTS devices (
			id TEXT PRIMARY KEY,
			name TEXT NOT NULL,
			platform TEXT NOT NULL,
			token_hash TEXT NOT NULL UNIQUE,
			created_at INTEGER NOT NULL,
			last_seen_at INTEGER NOT NULL,
			revoked_at INTEGER
		);`,
		`CREATE TABLE IF NOT EXISTS pair_codes (
			code_hash TEXT PRIMARY KEY,
			expires_at INTEGER NOT NULL,
			used_at INTEGER,
			created_at INTEGER NOT NULL
		);`,
		`CREATE TABLE IF NOT EXISTS sync_modules (
			module TEXT PRIMARY KEY,
			revision INTEGER NOT NULL,
			sha256 TEXT NOT NULL,
			payload_gzip BLOB NOT NULL,
			updated_at INTEGER NOT NULL,
			updated_by TEXT NOT NULL
		);`,
		`CREATE TABLE IF NOT EXISTS sync_revisions (
			module TEXT NOT NULL,
			revision INTEGER NOT NULL,
			sha256 TEXT NOT NULL,
			payload_gzip BLOB NOT NULL,
			created_at INTEGER NOT NULL,
			device_id TEXT NOT NULL,
			PRIMARY KEY (module, revision)
		);`,
		`CREATE TABLE IF NOT EXISTS device_stats_shards (
			device_id TEXT PRIMARY KEY,
			payload_gzip BLOB NOT NULL,
			updated_at INTEGER NOT NULL
		);`,
		`CREATE TABLE IF NOT EXISTS sync_meta (
			key TEXT PRIMARY KEY,
			value TEXT NOT NULL
		);`,
		`CREATE TABLE IF NOT EXISTS device_module_cursors (
			device_id TEXT NOT NULL,
			module TEXT NOT NULL,
			revision INTEGER NOT NULL,
			prev_revision INTEGER NOT NULL DEFAULT 0,
			updated_at INTEGER NOT NULL,
			PRIMARY KEY (device_id, module)
		);`,
	}
	for _, stmt := range stmts {
		if _, err := s.db.Exec(stmt); err != nil {
			return fmt.Errorf("migrate: %w", err)
		}
	}
	return nil
}

func HashString(raw string) string {
	sum := sha256.Sum256([]byte(raw))
	return hex.EncodeToString(sum[:])
}

func HashBytes(raw []byte) string {
	sum := sha256.Sum256(raw)
	return hex.EncodeToString(sum[:])
}

func GzipBytes(raw []byte) ([]byte, error) {
	var buf bytes.Buffer
	zw := gzip.NewWriter(&buf)
	if _, err := zw.Write(raw); err != nil {
		return nil, err
	}
	if err := zw.Close(); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}

func GunzipBytes(compressed []byte) ([]byte, error) {
	zr, err := gzip.NewReader(bytes.NewReader(compressed))
	if err != nil {
		return nil, err
	}
	defer zr.Close()
	return io.ReadAll(zr)
}

func (s *Store) CreateDevice(ctx context.Context, id, name, platform, tokenHash string, nowMs int64) error {
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO devices (id, name, platform, token_hash, created_at, last_seen_at, revoked_at)
		 VALUES (?, ?, ?, ?, ?, ?, NULL)`,
		id, name, platform, tokenHash, nowMs, nowMs,
	)
	return err
}

func (s *Store) GetActiveDeviceByTokenHash(ctx context.Context, tokenHash string) (*Device, error) {
	row := s.db.QueryRowContext(ctx,
		`SELECT id, name, platform, created_at, last_seen_at FROM devices WHERE token_hash = ? AND revoked_at IS NULL`,
		tokenHash,
	)
	var d Device
	if err := row.Scan(&d.ID, &d.Name, &d.Platform, &d.CreatedAt, &d.LastSeenAt); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return nil, ErrNotFound
		}
		return nil, err
	}
	return &d, nil
}

func (s *Store) TouchDevice(ctx context.Context, deviceID string, nowMs int64) error {
	_, err := s.db.ExecContext(ctx, `UPDATE devices SET last_seen_at = ? WHERE id = ?`, nowMs, deviceID)
	return err
}

func (s *Store) ListActiveDevices(ctx context.Context) ([]Device, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT id, name, platform, created_at, last_seen_at FROM devices WHERE revoked_at IS NULL ORDER BY last_seen_at DESC`,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Device
	for rows.Next() {
		var d Device
		if err := rows.Scan(&d.ID, &d.Name, &d.Platform, &d.CreatedAt, &d.LastSeenAt); err != nil {
			return nil, err
		}
		out = append(out, d)
	}
	return out, rows.Err()
}

func (s *Store) RevokeDevice(ctx context.Context, deviceID string, nowMs int64) (bool, error) {
	return s.RevokeDeviceFoldingStats(ctx, deviceID, nowMs, nil)
}

// RevokeDeviceFoldingStats revokes a device and, if aggregateFn is provided and the device
// has a listening_stats shard, atomically folds that shard into __baseline__ so historical
// listening stats from retired devices are preserved.
func (s *Store) RevokeDeviceFoldingStats(
	ctx context.Context,
	deviceID string,
	nowMs int64,
	aggregateFn func(shards [][]byte) ([]byte, error),
) (bool, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return false, err
	}
	defer func() { _ = tx.Rollback() }()

	res, err := tx.ExecContext(ctx,
		`UPDATE devices SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL`,
		nowMs, deviceID,
	)
	if err != nil {
		return false, err
	}
	n, _ := res.RowsAffected()
	if n > 0 && aggregateFn != nil && deviceID != BaselineShardDeviceID {
		var devGz []byte
		err := tx.QueryRowContext(ctx,
			`SELECT payload_gzip FROM device_stats_shards WHERE device_id = ?`,
			deviceID,
		).Scan(&devGz)
		if err == nil {
			devRaw, gErr := GunzipBytes(devGz)
			if gErr != nil {
				return false, gErr
			}
			shards := [][]byte{}
			var baseGz []byte
			if bErr := tx.QueryRowContext(ctx,
				`SELECT payload_gzip FROM device_stats_shards WHERE device_id = ?`,
				BaselineShardDeviceID,
			).Scan(&baseGz); bErr == nil {
				if baseRaw, bgErr := GunzipBytes(baseGz); bgErr == nil {
					shards = append(shards, baseRaw)
				}
			} else if !errors.Is(bErr, sql.ErrNoRows) {
				return false, bErr
			}
			shards = append(shards, devRaw)
			if folded, aErr := aggregateFn(shards); aErr == nil {
				foldedGz, zErr := GzipBytes(folded)
				if zErr != nil {
					return false, zErr
				}
				if _, err := tx.ExecContext(ctx,
					`INSERT INTO device_stats_shards (device_id, payload_gzip, updated_at)
					 VALUES (?, ?, ?)
					 ON CONFLICT(device_id) DO UPDATE SET
					   payload_gzip = excluded.payload_gzip,
					   updated_at = excluded.updated_at`,
					BaselineShardDeviceID, foldedGz, nowMs,
				); err != nil {
					return false, err
				}
				if _, err := tx.ExecContext(ctx,
					`DELETE FROM device_stats_shards WHERE device_id = ?`,
					deviceID,
				); err != nil {
					return false, err
				}
			}
		} else if !errors.Is(err, sql.ErrNoRows) {
			return false, err
		}
	}
	if n > 0 {
		if _, err := tx.ExecContext(ctx,
			`DELETE FROM device_module_cursors WHERE device_id = ?`,
			deviceID,
		); err != nil {
			return false, err
		}
	}
	if err := tx.Commit(); err != nil {
		return false, err
	}
	return n > 0, nil
}

func (s *Store) CreatePairCode(ctx context.Context, codeHash string, expiresAtMs, nowMs int64) error {
	_, _ = s.db.ExecContext(ctx, `DELETE FROM pair_codes WHERE expires_at < ? OR used_at IS NOT NULL`, nowMs)
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO pair_codes (code_hash, expires_at, used_at, created_at) VALUES (?, ?, NULL, ?)`,
		codeHash, expiresAtMs, nowMs,
	)
	return err
}

func (s *Store) ConsumePairCode(ctx context.Context, codeHash string, nowMs int64) (bool, error) {
	res, err := s.db.ExecContext(ctx,
		`UPDATE pair_codes SET used_at = ? WHERE code_hash = ? AND used_at IS NULL AND expires_at >= ?`,
		nowMs, codeHash, nowMs,
	)
	if err != nil {
		return false, err
	}
	n, _ := res.RowsAffected()
	return n > 0, nil
}

func (s *Store) ListModuleSummaries(ctx context.Context) (map[string]ModuleMeta, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT module, revision, sha256, length(payload_gzip), updated_at, updated_by FROM sync_modules`,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make(map[string]ModuleMeta)
	for rows.Next() {
		var m ModuleMeta
		if err := rows.Scan(&m.Module, &m.Revision, &m.SHA256, &m.SizeBytes, &m.UpdatedAt, &m.UpdatedBy); err != nil {
			return nil, err
		}
		out[m.Module] = m
	}
	return out, rows.Err()
}

func (s *Store) GetModule(ctx context.Context, module string) (*ModuleData, error) {
	row := s.db.QueryRowContext(ctx,
		`SELECT module, revision, sha256, payload_gzip, updated_at, updated_by FROM sync_modules WHERE module = ?`,
		module,
	)
	var m ModuleData
	var gz []byte
	if err := row.Scan(&m.Module, &m.Revision, &m.SHA256, &gz, &m.UpdatedAt, &m.UpdatedBy); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return nil, ErrNotFound
		}
		return nil, err
	}
	raw, err := GunzipBytes(gz)
	if err != nil {
		return nil, err
	}
	m.Payload = raw
	m.SizeBytes = len(gz)
	return &m, nil
}

func (s *Store) GetRevisionPayload(ctx context.Context, module string, revision int64) ([]byte, error) {
	row := s.db.QueryRowContext(ctx,
		`SELECT payload_gzip FROM sync_revisions WHERE module = ? AND revision = ?`,
		module, revision,
	)
	var gz []byte
	if err := row.Scan(&gz); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return nil, ErrNotFound
		}
		return nil, err
	}
	return GunzipBytes(gz)
}

const (
	cursorMaxPinnedDevices = 32
	cursorMaxInactivityMs  = int64(90 * 24 * time.Hour / time.Millisecond)
)

func shouldTrackDeviceCursor(deviceID, module string) bool {
	if deviceID == "" || deviceID == "admin" || deviceID == "server_dedupe" || deviceID == BaselineShardDeviceID {
		return false
	}
	return module != "listening_stats"
}

func upsertDeviceModuleCursorTx(ctx context.Context, tx *sql.Tx, deviceID, module string, revision, nowMs int64) error {
	if revision <= 0 || !shouldTrackDeviceCursor(deviceID, module) {
		return nil
	}
	_, err := tx.ExecContext(ctx,
		`INSERT INTO device_module_cursors (device_id, module, revision, prev_revision, updated_at)
		 VALUES (?, ?, ?, 0, ?)
		 ON CONFLICT(device_id, module) DO UPDATE SET
		   prev_revision = CASE
		     WHEN device_module_cursors.revision != excluded.revision THEN device_module_cursors.revision
		     ELSE device_module_cursors.prev_revision
		   END,
		   revision = excluded.revision,
		   updated_at = excluded.updated_at`,
		deviceID, module, revision, nowMs,
	)
	return err
}

func (s *Store) UpsertDeviceModuleCursor(ctx context.Context, deviceID, module string, revision, nowMs int64) error {
	if revision <= 0 || !shouldTrackDeviceCursor(deviceID, module) {
		return nil
	}
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO device_module_cursors (device_id, module, revision, prev_revision, updated_at)
		 VALUES (?, ?, ?, 0, ?)
		 ON CONFLICT(device_id, module) DO UPDATE SET
		   prev_revision = CASE
		     WHEN device_module_cursors.revision != excluded.revision THEN device_module_cursors.revision
		     ELSE device_module_cursors.prev_revision
		   END,
		   revision = excluded.revision,
		   updated_at = excluded.updated_at`,
		deviceID, module, revision, nowMs,
	)
	return err
}

func (s *Store) SaveModuleRevision(ctx context.Context, module string, nextRev int64, payload []byte, deviceID string, nowMs int64, maxRevisions int) (*ModuleMeta, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback() }()

	meta, err := saveModuleRevisionTx(ctx, tx, module, nextRev, payload, deviceID, nowMs, maxRevisions)
	if err != nil {
		return nil, err
	}
	if err := tx.Commit(); err != nil {
		return nil, err
	}
	return meta, nil
}

func (s *Store) ListModuleHistory(ctx context.Context, module string, limit int) ([]RevisionInfo, error) {
	if limit <= 0 {
		limit = 30
	}
	rows, err := s.db.QueryContext(ctx,
		`SELECT module, revision, sha256, created_at, device_id, length(payload_gzip)
		 FROM sync_revisions
		 WHERE module = ?
		 ORDER BY revision DESC
		 LIMIT ?`,
		module, limit,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []RevisionInfo
	for rows.Next() {
		var r RevisionInfo
		if err := rows.Scan(&r.Module, &r.Revision, &r.SHA256, &r.CreatedAt, &r.DeviceID, &r.SizeBytes); err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

const metaKeyStatsEpoch = "listening_stats_epoch"

func (s *Store) GetStatsEpoch(ctx context.Context) (int64, error) {
	var raw string
	err := s.db.QueryRowContext(ctx, `SELECT value FROM sync_meta WHERE key = ?`, metaKeyStatsEpoch).Scan(&raw)
	if errors.Is(err, sql.ErrNoRows) {
		return 0, nil
	}
	if err != nil {
		return 0, err
	}
	v, err := strconv.ParseInt(raw, 10, 64)
	if err != nil {
		return 0, nil
	}
	return v, nil
}

func saveModuleRevisionTx(
	ctx context.Context,
	tx *sql.Tx,
	module string,
	nextRev int64,
	payload []byte,
	deviceID string,
	nowMs int64,
	maxRevisions int,
) (*ModuleMeta, error) {
	hash := HashBytes(payload)
	gz, err := GzipBytes(payload)
	if err != nil {
		return nil, err
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO sync_modules (module, revision, sha256, payload_gzip, updated_at, updated_by)
		 VALUES (?, ?, ?, ?, ?, ?)
		 ON CONFLICT(module) DO UPDATE SET
		   revision = excluded.revision,
		   sha256 = excluded.sha256,
		   payload_gzip = excluded.payload_gzip,
		   updated_at = excluded.updated_at,
		   updated_by = excluded.updated_by`,
		module, nextRev, hash, gz, nowMs, deviceID,
	); err != nil {
		return nil, err
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT OR REPLACE INTO sync_revisions (module, revision, sha256, payload_gzip, created_at, device_id)
		 VALUES (?, ?, ?, ?, ?, ?)`,
		module, nextRev, hash, gz, nowMs, deviceID,
	); err != nil {
		return nil, err
	}
	if err := upsertDeviceModuleCursorTx(ctx, tx, deviceID, module, nextRev, nowMs); err != nil {
		return nil, err
	}
	if maxRevisions > 0 {
		cutoff := nextRev - int64(maxRevisions)
		if cutoff > 0 {
			if module == "listening_stats" {
				if _, err := tx.ExecContext(ctx,
					`DELETE FROM sync_revisions WHERE module = ? AND revision <= ?`,
					module, cutoff,
				); err != nil {
					return nil, err
				}
			} else {
				activeSince := nowMs - cursorMaxInactivityMs
				if _, err := tx.ExecContext(ctx,
					`DELETE FROM sync_revisions
					 WHERE module = ?
					   AND revision <= ?
					   AND revision NOT IN (
					     SELECT c.revision FROM device_module_cursors c
					     JOIN devices d ON d.id = c.device_id
					     WHERE c.module = ? AND d.revoked_at IS NULL AND d.last_seen_at >= ? AND c.revision > 0
					     ORDER BY d.last_seen_at DESC LIMIT ?
					   )
					   AND revision NOT IN (
					     SELECT c.prev_revision FROM device_module_cursors c
					     JOIN devices d ON d.id = c.device_id
					     WHERE c.module = ? AND d.revoked_at IS NULL AND d.last_seen_at >= ? AND c.prev_revision > 0
					     ORDER BY d.last_seen_at DESC LIMIT ?
					   )`,
					module, cutoff,
					module, activeSince, cursorMaxPinnedDevices,
					module, activeSince, cursorMaxPinnedDevices,
				); err != nil {
					return nil, err
				}
			}
		}
	}
	return &ModuleMeta{
		Module:    module,
		Revision:  nextRev,
		SHA256:    hash,
		UpdatedAt: nowMs,
		UpdatedBy: deviceID,
		SizeBytes: len(gz),
	}, nil
}

func (s *Store) UpsertStatsShardAndSaveRevision(
	ctx context.Context,
	deviceID string,
	shard []byte,
	module string,
	nextRev int64,
	aggPayload []byte,
	nowMs int64,
	maxRevisions int,
) (*ModuleMeta, error) {
	shardGz, err := GzipBytes(shard)
	if err != nil {
		return nil, err
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback() }()

	if _, err := tx.ExecContext(ctx,
		`INSERT INTO device_stats_shards (device_id, payload_gzip, updated_at)
		 VALUES (?, ?, ?)
		 ON CONFLICT(device_id) DO UPDATE SET
		   payload_gzip = excluded.payload_gzip,
		   updated_at = excluded.updated_at`,
		deviceID, shardGz, nowMs,
	); err != nil {
		return nil, err
	}
	meta, err := saveModuleRevisionTx(ctx, tx, module, nextRev, aggPayload, deviceID, nowMs, maxRevisions)
	if err != nil {
		return nil, err
	}
	if err := tx.Commit(); err != nil {
		return nil, err
	}
	return meta, nil
}

func (s *Store) RollbackListeningStatsAtomic(
	ctx context.Context,
	module string,
	nextRev int64,
	baselinePayload []byte,
	actorID string,
	nowMs int64,
	maxRevisions int,
) (*ModuleMeta, int64, error) {
	gz, err := GzipBytes(baselinePayload)
	if err != nil {
		return nil, 0, err
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, 0, err
	}
	defer func() { _ = tx.Rollback() }()

	if _, err := tx.ExecContext(ctx, `DELETE FROM device_stats_shards`); err != nil {
		return nil, 0, err
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO device_stats_shards (device_id, payload_gzip, updated_at) VALUES (?, ?, ?)`,
		BaselineShardDeviceID, gz, nowMs,
	); err != nil {
		return nil, 0, err
	}

	var curEpoch int64
	var rawEpoch string
	if err := tx.QueryRowContext(ctx, `SELECT value FROM sync_meta WHERE key = ?`, metaKeyStatsEpoch).Scan(&rawEpoch); err == nil {
		if parsed, pErr := strconv.ParseInt(rawEpoch, 10, 64); pErr == nil {
			curEpoch = parsed
		}
	} else if !errors.Is(err, sql.ErrNoRows) {
		return nil, 0, err
	}
	nextEpoch := curEpoch + 1
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO sync_meta (key, value) VALUES (?, ?)
		 ON CONFLICT(key) DO UPDATE SET value = excluded.value`,
		metaKeyStatsEpoch, strconv.FormatInt(nextEpoch, 10),
	); err != nil {
		return nil, 0, err
	}

	meta, err := saveModuleRevisionTx(ctx, tx, module, nextRev, baselinePayload, actorID, nowMs, maxRevisions)
	if err != nil {
		return nil, 0, err
	}
	if err := tx.Commit(); err != nil {
		return nil, 0, err
	}
	return meta, nextEpoch, nil
}

func (s *Store) UpsertStatsShard(ctx context.Context, deviceID string, payload []byte, nowMs int64) error {
	gz, err := GzipBytes(payload)
	if err != nil {
		return err
	}
	_, err = s.db.ExecContext(ctx,
		`INSERT INTO device_stats_shards (device_id, payload_gzip, updated_at)
		 VALUES (?, ?, ?)
		 ON CONFLICT(device_id) DO UPDATE SET
		   payload_gzip = excluded.payload_gzip,
		   updated_at = excluded.updated_at`,
		deviceID, gz, nowMs,
	)
	return err
}

func (s *Store) ReplaceStatsShardsWithBaseline(ctx context.Context, payload []byte, nowMs int64) error {
	gz, err := GzipBytes(payload)
	if err != nil {
		return err
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	if _, err := tx.ExecContext(ctx, `DELETE FROM device_stats_shards`); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO device_stats_shards (device_id, payload_gzip, updated_at) VALUES (?, ?, ?)`,
		BaselineShardDeviceID, gz, nowMs,
	); err != nil {
		return err
	}
	return tx.Commit()
}

func (s *Store) ListActiveStatsShardsByDevice(ctx context.Context) (map[string][]byte, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT sh.device_id, sh.payload_gzip
		 FROM device_stats_shards sh
		 LEFT JOIN devices d ON d.id = sh.device_id
		 WHERE sh.device_id = ? OR (d.id IS NOT NULL AND d.revoked_at IS NULL)
		 ORDER BY sh.device_id ASC`,
		BaselineShardDeviceID,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make(map[string][]byte)
	for rows.Next() {
		var devID string
		var gz []byte
		if err := rows.Scan(&devID, &gz); err != nil {
			return nil, err
		}
		raw, err := GunzipBytes(gz)
		if err != nil {
			return nil, err
		}
		out[devID] = raw
	}
	return out, rows.Err()
}

func (s *Store) ListActiveStatsShards(ctx context.Context) ([][]byte, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT sh.payload_gzip
		 FROM device_stats_shards sh
		 LEFT JOIN devices d ON d.id = sh.device_id
		 WHERE sh.device_id = ? OR (d.id IS NOT NULL AND d.revoked_at IS NULL)
		 ORDER BY sh.device_id ASC`,
		BaselineShardDeviceID,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out [][]byte
	for rows.Next() {
		var gz []byte
		if err := rows.Scan(&gz); err != nil {
			return nil, err
		}
		raw, err := GunzipBytes(gz)
		if err != nil {
			return nil, err
		}
		out = append(out, raw)
	}
	return out, rows.Err()
}

func NowMs() int64 {
	return time.Now().UnixMilli()
}
