# Xmusic Cloud Sync Server

Lightweight self-hosted multi-device sync server for Xmusic (Go + SQLite WAL + WebSocket), designed to run on ARM64/AMD64 Linux behind Cloudflare Tunnel (`cloudflared`) with zero exposed public ports.

## Features

- **6 Independent Sync Modules**: `playlists`, `listening_stats`, `settings`, `eq_profiles`, `dislike_rules`, `user_apis`
- **Conflict-Free Multi-Device Merging**:
  - `playlists`, `settings`, `eq_profiles`, `dislike_rules`, `user_apis`: server-side 3-way merge using revision snapshots, with per-device cursor tracking (`device_module_cursors`) to keep active devices' merge baselines pinned during revision pruning
  - `listening_stats`: per-device shard storage + automatic global aggregation + rollback `statsEpoch` (zero double-counting even after snapshot rollbacks or device revocation)
- **Real-Time Foreground Push**: WebSocket notifications with 30s heartbeat (`Authorization: Bearer` header auth only, Cloudflare Tunnel friendly)
- **Built-in Admin Console**: `/admin` (with strict CSP & frame-busting headers) for generating 5-minute one-time pair codes, managing/revoking devices, and rolling back module snapshots
- **Ultra-Low Footprint**: single static binary, SQLite WAL, ~15-25 MB RAM

## Quick Deployment (Docker Compose + Cloudflare Tunnel)

1. Copy `.env.example` to `.env` and generate a strong master key:
   ```bash
   cd sync-server
   cp .env.example .env
   # Generate a random key and put it into SYNC_MASTER_KEY in .env
   openssl rand -base64 24
   ```

2. Build and start the container (listens on `127.0.0.1:8787` only):
   ```bash
   docker compose up -d --build
   curl -s http://127.0.0.1:8787/health
   ```

3. Expose via Cloudflare Tunnel (`cloudflared`):
   - In Cloudflare Zero Trust → Networks → Tunnels → Public Hostname:
     - **Hostname**: `sync.example.com` (your own domain)
     - **Service**: `HTTP` → `127.0.0.1:8787`
   - **Important**: Do **not** place a Cloudflare Access login gate on `/api/v1/*` (it would redirect Xmusic API requests to an HTML login page). All `/api/v1/*` endpoints are protected by per-device Bearer tokens and rate-limited pairing. You may optionally protect `/admin` with Cloudflare Access in addition to `SYNC_MASTER_KEY`.

4. Pair your Xmusic devices:
   - Open `https://sync.example.com/admin`, sign in with `SYNC_MASTER_KEY`, and click **Generate Pair Code** (or enter `SYNC_MASTER_KEY` directly during initial pairing in Xmusic).
   - In Xmusic: **Settings → Backup & Sync → Xmusic Cloud Sync**, enter `https://sync.example.com` and your pair code / master key, then tap **Pair & Sync**.

## Reverse Proxy & Rate Limiting

By default, the server ignores `X-Forwarded-For`, `CF-Connecting-IP`, and `X-Forwarded-Proto` headers to prevent rate-limit spoofing. When running behind a trusted reverse proxy or `cloudflared`, set:

- `SYNC_TRUSTED_PROXIES`: comma-separated trusted proxy IPs or CIDRs (e.g., `127.0.0.1/32,::1/128`, or include `172.16.0.0/12` when `cloudflared` runs on the host forwarding to Docker).
- `SYNC_TRUST_CF_HEADER=true`: only if Cloudflare sits directly in front of the trusted proxy and overwrites `CF-Connecting-IP`.

## Backup & Restore

All persistent data lives in `./data/sync.db` (SQLite WAL). To back up safely without risking a torn WAL copy, either stop the container briefly or use SQLite's online backup command:

```bash
# Option 1: brief stop for an exact cold copy
docker compose stop && cp -a ./data ./data-backup-$(date +%Y%m%d) && docker compose start

# Option 2: hot backup via sqlite3 (if installed on host)
sqlite3 ./data/sync.db ".backup './sync-backup-$(date +%Y%m%d).db'"
```
