package main

import (
	"log"
	"net/http"
	"time"

	"bettercqupt-server/internal/config"
	"bettercqupt-server/internal/httpapi"
	"bettercqupt-server/internal/oidc"
	"bettercqupt-server/internal/store"
)

func main() {
	cfg := config.Load()

	st, err := store.Open(cfg.DataFile)
	if err != nil {
		log.Fatalf("open sqlite store %q: %v", cfg.DataFile, err)
	}
	defer st.Close()

	// Periodically prune messages older than 7 days.
	go func() {
		ticker := time.NewTicker(time.Hour)
		defer ticker.Stop()
		for range ticker.C {
			if n, err := st.PruneExpiredMessages(); err == nil && n > 0 {
				log.Printf("pruned %d expired messages (>7d)", n)
			}
		}
	}()

	redirectURI := cfg.PublicBaseURL + "/api/auth/oidc/callback"
	oidcClient := oidc.NewClient(
		cfg.OIDCIssuer,
		cfg.OIDCClientID,
		cfg.OIDCClientSecret,
		redirectURI,
		cfg.OIDCScopes,
	)

	api := httpapi.New(cfg, st, oidcClient)
	srv := &http.Server{
		Addr:              cfg.ListenAddr,
		Handler:           api.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
	}

	log.Printf("Better CQUPT server listening on %s (public=%s, oidc=%s, db=%s)", cfg.ListenAddr, cfg.PublicBaseURL, cfg.OIDCIssuer, cfg.DataFile)
	if cfg.OIDCClientID == "" {
		log.Printf("WARNING: OIDC_CLIENT_ID is empty; configure OIDC_CLIENT_ID and OIDC_CLIENT_SECRET")
	}
	if cfg.AdminToken == "" {
		log.Printf("INFO: ADMIN_TOKEN is empty; /admin API is disabled until configured")
	}
	if err := srv.ListenAndServe(); err != nil && err != http.ErrServerClosed {
		log.Fatalf("server stopped: %v", err)
	}
}
