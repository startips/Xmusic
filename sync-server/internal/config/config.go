package config

import (
	"errors"
	"fmt"
	"net/netip"
	"os"
	"strconv"
	"strings"
)

type Config struct {
	ListenAddr     string
	DataDir        string
	MasterKey      string
	ServerName     string
	MaxRevisions   int
	MaxBodyBytes   int64
	TrustedProxies []netip.Prefix
	TrustCFHeader  bool
}

func Load() (Config, error) {
	proxies, err := ParseTrustedProxies(os.Getenv("SYNC_TRUSTED_PROXIES"))
	if err != nil {
		return Config{}, fmt.Errorf("invalid SYNC_TRUSTED_PROXIES: %w", err)
	}
	cfg := Config{
		ListenAddr:     envOr("SYNC_LISTEN_ADDR", "127.0.0.1:8787"),
		DataDir:        envOr("SYNC_DATA_DIR", "./data"),
		MasterKey:      strings.TrimSpace(os.Getenv("SYNC_MASTER_KEY")),
		ServerName:     envOr("SYNC_SERVER_NAME", "Xmusic Cloud Sync"),
		MaxRevisions:   envIntClamped("SYNC_MAX_REVISIONS", 30, 5, 200),
		MaxBodyBytes:   int64(envIntClamped("SYNC_MAX_BODY_MB", 16, 1, 64)) * 1024 * 1024,
		TrustedProxies: proxies,
		TrustCFHeader:  envBool("SYNC_TRUST_CF_HEADER", false),
	}
	if len(cfg.MasterKey) < 12 {
		return cfg, errors.New("SYNC_MASTER_KEY is required and must be at least 12 characters")
	}
	return cfg, nil
}

// ParseTrustedProxies parses a comma-separated list of IP addresses or CIDR prefixes.
// Single IP addresses are normalized to /32 or /128 prefixes; IPv4-mapped IPv6 addresses are unmapped.
func ParseTrustedProxies(raw string) ([]netip.Prefix, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return nil, nil
	}
	parts := strings.Split(trimmed, ",")
	out := make([]netip.Prefix, 0, len(parts))
	for _, part := range parts {
		item := strings.TrimSpace(part)
		if item == "" {
			continue
		}
		if strings.Contains(item, "/") {
			prefix, err := netip.ParsePrefix(item)
			if err != nil {
				return nil, fmt.Errorf("%q: %w", item, err)
			}
			addr := prefix.Addr()
			if addr.Is4In6() {
				bits := prefix.Bits() - 96
				if bits < 0 {
					bits = 0
				}
				prefix = netip.PrefixFrom(addr.Unmap(), bits)
			}
			out = append(out, prefix.Masked())
		} else {
			addr, err := netip.ParseAddr(item)
			if err != nil {
				return nil, fmt.Errorf("%q: %w", item, err)
			}
			addr = addr.Unmap()
			out = append(out, netip.PrefixFrom(addr, addr.BitLen()))
		}
	}
	return out, nil
}

func envBool(key string, fallback bool) bool {
	raw := strings.ToLower(strings.TrimSpace(os.Getenv(key)))
	switch raw {
	case "1", "true", "yes", "on":
		return true
	case "0", "false", "no", "off":
		return false
	default:
		return fallback
	}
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
