package config

import (
	"errors"
	"os"
	"strconv"
	"strings"
)

type Config struct {
	ListenAddr   string
	DataDir      string
	MasterKey    string
	ServerName   string
	MaxRevisions int
	MaxBodyBytes int64
}

func Load() (Config, error) {
	cfg := Config{
		ListenAddr:   envOr("SYNC_LISTEN_ADDR", "127.0.0.1:8787"),
		DataDir:      envOr("SYNC_DATA_DIR", "./data"),
		MasterKey:    strings.TrimSpace(os.Getenv("SYNC_MASTER_KEY")),
		ServerName:   envOr("SYNC_SERVER_NAME", "Xmusic Cloud Sync"),
		MaxRevisions: envIntClamped("SYNC_MAX_REVISIONS", 30, 5, 200),
		MaxBodyBytes: int64(envIntClamped("SYNC_MAX_BODY_MB", 16, 1, 64)) * 1024 * 1024,
	}
	if len(cfg.MasterKey) < 12 {
		return cfg, errors.New("SYNC_MASTER_KEY is required and must be at least 12 characters")
	}
	return cfg, nil
}

func envOr(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}

func envIntClamped(key string, fallback, minVal, maxVal int) int {
	raw := strings.TrimSpace(os.Getenv(key))
	if raw == "" {
		return fallback
	}
	n, err := strconv.Atoi(raw)
	if err != nil {
		return fallback
	}
	if n < minVal {
		return minVal
	}
	if n > maxVal {
		return maxVal
	}
	return n
}
