package config

import (
	"bufio"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// Config holds all runtime settings for the Better CQUPT relay server.
type Config struct {
	ListenAddr              string
	PublicBaseURL           string // e.g. https://bettercqupt.flweb.cn
	OIDCIssuer              string // e.g. https://account.flweb.cn
	OIDCClientID            string
	OIDCClientSecret        string
	OIDCScopes              []string
	DataFile                string
	AdminToken              string
	CurriculumUpstreamBase  string // e.g. https://cqupt.ishub.top/api/curriculum
	DefaultAppRedirect      string // e.g. bettercqupt://auth/callback
	AllowedRedirectPrefixes []string
	SessionTTL              time.Duration
}

// loadDotEnv loads KEY=VALUE pairs from a .env file without overriding
// variables already present in the process environment.
func loadDotEnv(path string) bool {
	f, err := os.Open(path)
	if err != nil {
		return false
	}
	defer f.Close()

	sc := bufio.NewScanner(f)
	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		if strings.HasPrefix(line, "export ") {
			line = strings.TrimSpace(strings.TrimPrefix(line, "export "))
		}
		eq := strings.IndexByte(line, '=')
		if eq <= 0 {
			continue
		}
		key := strings.TrimSpace(line[:eq])
		val := strings.TrimSpace(line[eq+1:])
		if len(val) >= 2 && ((val[0] == '"' && val[len(val)-1] == '"') || (val[0] == '\'' && val[len(val)-1] == '\'')) {
			val = val[1 : len(val)-1]
		}
		if key != "" && os.Getenv(key) == "" {
			_ = os.Setenv(key, val)
		}
	}
	return true
}

func loadDefaultDotEnv() {
	if loadDotEnv(".env") {
		return
	}
	if exe, err := os.Executable(); err == nil {
		_ = loadDotEnv(filepath.Join(filepath.Dir(exe), ".env"))
	}
}

func envOr(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}

func normalizeListenAddr(raw string) string {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return ":8080"
	}
	if !strings.Contains(raw, ":") {
		return ":" + raw
	}
	return raw
}

func splitCSV(raw string) []string {
	parts := strings.Split(raw, ",")
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		if s := strings.TrimSpace(p); s != "" {
			out = append(out, s)
		}
	}
	return out
}

func Load() Config {
	loadDefaultDotEnv()

	listenRaw := envOr("LISTEN_ADDR", envOr("PORT", ":8080"))
	baseURL := strings.TrimRight(envOr("PUBLIC_BASE_URL", "https://bettercqupt.flweb.cn"), "/")
	issuer := strings.TrimRight(envOr("OIDC_ISSUER", "https://account.flweb.cn"), "/")
	scopes := splitCSV(envOr("OIDC_SCOPES", "openid,profile,email"))
	if len(scopes) == 0 {
		scopes = []string{"openid", "profile", "email"}
	}
	allowedRedirects := splitCSV(envOr(
		"ALLOWED_REDIRECT_PREFIXES",
		"bettercqupt://auth/callback,http://localhost:,http://127.0.0.1:,https://bettercqupt.flweb.cn",
	))

	return Config{
		ListenAddr:              normalizeListenAddr(listenRaw),
		PublicBaseURL:           baseURL,
		OIDCIssuer:              issuer,
		OIDCClientID:            strings.TrimSpace(os.Getenv("OIDC_CLIENT_ID")),
		OIDCClientSecret:        strings.TrimSpace(os.Getenv("OIDC_CLIENT_SECRET")),
		OIDCScopes:              scopes,
		DataFile:                envOr("DATA_FILE", "./data/bettercqupt.db"),
		AdminToken:              strings.TrimSpace(os.Getenv("ADMIN_TOKEN")),
		CurriculumUpstreamBase:  strings.TrimRight(envOr("CURRICULUM_UPSTREAM_BASE", "https://cqupt.ishub.top/api/curriculum"), "/"),
		DefaultAppRedirect:      envOr("DEFAULT_APP_REDIRECT", "bettercqupt://auth/callback"),
		AllowedRedirectPrefixes: allowedRedirects,
		SessionTTL:              30 * 24 * time.Hour,
	}
}
