package main

import (
	"context"
	"log"
	"net/http"
	"os/signal"
	"syscall"
	"time"

	"xmusic-sync-server/internal/config"
	"xmusic-sync-server/internal/httpapi"
	"xmusic-sync-server/internal/hub"
	"xmusic-sync-server/internal/merge"
	"xmusic-sync-server/internal/store"
)

func main() {
	cfg, err := config.Load()
	if err != nil {
		log.Fatalf("config error: %v", err)
	}

	st, err := store.Open(cfg.DataDir)
	if err != nil {
		log.Fatalf("store open error: %v", err)
	}
	defer st.Close()

	// Automatically deduplicate any pre-existing duplicate playlists on startup (preserving all tracks).
	if cur, err := st.GetModule(context.Background(), merge.ModulePlaylists); err == nil && cur != nil {
		if deduped, changed, dErr := merge.DedupePlaylists(cur.Payload); dErr == nil && changed {
			if meta, sErr := st.SaveModuleRevision(context.Background(), merge.ModulePlaylists, cur.Revision+1, deduped, "server_dedupe", store.NowMs(), cfg.MaxRevisions); sErr == nil {
				log.Printf("deduplicated playlists module: r%d -> r%d", cur.Revision, meta.Revision)
			}
		}
	}

	wsHub := hub.New()
	api := httpapi.NewServer(cfg, st, wsHub)

	httpServer := &http.Server{
		Addr:              cfg.ListenAddr,
		Handler:           api.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       120 * time.Second,
	}

	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	go func() {
		log.Printf("xmusic-sync-server listening on %s (data=%s)", cfg.ListenAddr, cfg.DataDir)
		if err := httpServer.ListenAndServe(); err != nil && err != http.ErrServerClosed {
			log.Fatalf("listen error: %v", err)
		}
	}()

	<-ctx.Done()
	log.Println("shutting down xmusic-sync-server...")
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	_ = httpServer.Shutdown(shutdownCtx)
}
