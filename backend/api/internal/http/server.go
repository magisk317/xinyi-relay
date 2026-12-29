package http

import (
	"bytes"
	"context"
	"encoding/json"
	"io/fs"
	"log"
	"net/http"
	"strings"
	"time"

	"github.com/gorilla/websocket"
	"go.opentelemetry.io/otel/trace"

	"github.com/magisk317/xinyi-relay/backend/api"
	"github.com/magisk317/xinyi-relay/backend/api/internal/config"
	"github.com/magisk317/xinyi-relay/backend/api/internal/database"
	"github.com/magisk317/xinyi-relay/backend/api/internal/observability"
	"github.com/magisk317/xinyi-relay/backend/api/internal/realtime"
	"github.com/magisk317/xinyi-relay/backend/api/internal/store"
)

type Server struct {
	cfg                  config.Config
	db                   *database.Database
	store                dataStore
	hub                  *realtime.Hub
	server               *http.Server
	loginLimiter         *rateLimiter
	messageLimiter       *rateLimiter
	ipMessageLimiter     *rateLimiter
	tokenCreateLimiter   *rateLimiter
	ipTokenCreateLimiter *rateLimiter
	wsUpgrader           websocket.Upgrader
}

type systemInfoResponse struct {
	Service       string `json:"service"`
	AppEnv        string `json:"appEnv"`
	LocalBaseURL  string `json:"localBaseUrl"`
	PublicBaseURL string `json:"publicBaseUrl"`
	DatabaseReady bool   `json:"databaseReady"`
	UserCount     int64  `json:"userCount"`
	Time          string `json:"time"`
}

func NewServer(ctx context.Context, cfg config.Config) (*Server, error) {
	db, err := database.Open(ctx, cfg)
	if err != nil {
		return nil, err
	}

	s := &Server{
		cfg:                  cfg,
		db:                   db,
		store:                store.New(db),
		hub:                  realtime.NewHub(),
		loginLimiter:         newRateLimiter(cfg.LoginRateLimitMax, cfg.LoginRateLimitWindow),
		messageLimiter:       newRateLimiter(cfg.MessageRateLimitMax, cfg.MessageRateLimitWindow),
		ipMessageLimiter:     newRateLimiter(cfg.MessageRateLimitIPMax, cfg.MessageRateLimitWindow),
		tokenCreateLimiter:   newRateLimiter(cfg.TokenCreateRateLimitMax, cfg.TokenCreateRateLimitWindow),
		ipTokenCreateLimiter: newRateLimiter(cfg.TokenCreateRateLimitIPMax, cfg.TokenCreateRateLimitWindow),
	}
	s.wsUpgrader = websocket.Upgrader{CheckOrigin: s.checkWSOrigin}
	s.warnInvalidAllowedOrigins()

	mux := http.NewServeMux()
	mux.HandleFunc("/healthz", s.handleHealth)
	mux.HandleFunc("/api/v1/system/info", s.handleSystemInfo)
	mux.HandleFunc("/api/v1/bootstrap/admin", s.handleBootstrapAdmin)
	mux.HandleFunc("/api/v1/auth/login", s.handleLogin)
	mux.HandleFunc("/api/v1/auth/logout", s.withSession(s.handleLogout))
	mux.HandleFunc("/api/v1/auth/password", s.withSession(s.handleChangePassword))
	mux.HandleFunc("/api/v1/auth/me", s.handleMe)
	mux.HandleFunc("/api/v1/auth/desktop/start", s.handleDesktopAuthStart)
	mux.HandleFunc("/api/v1/auth/desktop/exchange", s.handleDesktopAuthExchange)
	mux.HandleFunc("/api/v1/auth/desktop/refresh", s.handleDesktopAuthRefresh)
	mux.HandleFunc("/api/v1/auth/desktop/logout", s.handleDesktopAuthLogout)
	mux.HandleFunc("/api/v1/devices/bind-codes", s.withConsoleAuth(s.handleCreateBindCode))
	mux.HandleFunc("/api/v1/agent/register", s.handleAgentRegister)
	mux.HandleFunc("/api/v1/agent/heartbeat", s.withDevice(s.handleAgentHeartbeat))
	mux.HandleFunc("/api/v1/agent/config/mirror", s.withDevice(s.handleAgentConfigMirror))
	mux.HandleFunc("/api/v1/agent/config/commands:pull", s.withDevice(s.handleAgentConfigCommandsPull))
	mux.HandleFunc("/api/v1/agent/config/commands:ack", s.withDevice(s.handleAgentConfigCommandsAck))
	mux.HandleFunc("/api/v1/agent/actions:ack", s.withDevice(s.handleAgentDeviceActionAck))
	mux.HandleFunc("/api/v1/agent/records:batch", s.withDevice(s.handleAgentRecordsBatch))
	mux.HandleFunc("/api/v1/devices", s.withConsoleAuth(s.handleDevices))
	mux.HandleFunc("/api/v1/devices/", s.withConsoleAuth(s.handleDeviceByID))
	mux.HandleFunc("/api/v1/records", s.withConsoleAuth(s.handleRecords))
	mux.HandleFunc("/api/v1/records/", s.withConsoleAuth(s.handleRecordByID))
	mux.HandleFunc("/api/v1/messages", s.withMessageAuth(s.handleMessages))
	mux.HandleFunc("/api/v1/messages:ack", s.withMessageAuth(s.handleMessageAck))
	mux.HandleFunc("/api/v1/topics", s.withMessageAuth(s.handleTopics))
	mux.HandleFunc("/api/v1/account/api-tokens", s.withConsoleAuth(s.handleAPITokens))
	mux.HandleFunc("/api/v1/account/api-tokens/", s.withConsoleAuth(s.handleAPITokenByID))
	mux.HandleFunc("/api/v1/realtime/ws", s.withRealtimeAuth(s.handleRealtimeWS))
	mux.HandleFunc("/", s.handleWebUI)

	handler := s.withCORS(mux)
	handler = s.withLogging(handler)
	handler = observability.WrapHTTPHandler(handler)

	// WebSocket upgrades hijack their connection, so the read/write
	// deadlines below never apply to realtime sockets; their deadlines
	// live in the realtime hub instead.
	s.server = &http.Server{
		Addr:              cfg.HTTPAddr,
		Handler:           handler,
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       60 * time.Second,
		WriteTimeout:      60 * time.Second,
		IdleTimeout:       120 * time.Second,
	}

	return s, nil
}

func (s *Server) ListenAndServe() error {
	log.Printf("relay backend listening on %s", s.cfg.HTTPAddr)
	return s.server.ListenAndServe()
}

func (s *Server) BootstrapAdminIfNeeded(ctx context.Context) error {
	return s.bootstrapAdminIfNeeded(ctx)
}

func (s *Server) Shutdown(ctx context.Context) error {
	defer s.db.Close()
	return s.server.Shutdown(ctx)
}

func (s *Server) withLogging(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		next.ServeHTTP(w, r)
		spanContext := trace.SpanContextFromContext(r.Context())
		if spanContext.IsValid() {
			log.Printf(
				"%s %s %s trace_id=%s span_id=%s",
				r.Method,
				r.URL.Path,
				time.Since(start),
				spanContext.TraceID().String(),
				spanContext.SpanID().String(),
			)
			return
		}
		log.Printf("%s %s %s", r.Method, r.URL.Path, time.Since(start))
	})
}

func (s *Server) withCORS(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		origin := s.cfg.CORSOrigin
		if origin != "" {
			w.Header().Set("Access-Control-Allow-Origin", origin)
			// Credentials cannot be combined with a wildcard origin; browsers
			// reject that pairing and it would also be unsafe. Only advertise
			// credential support when a specific origin is configured.
			if origin != "*" {
				w.Header().Set("Access-Control-Allow-Credentials", "true")
				// Add (not Set) so we don't clobber a Vary value set by other middleware.
				w.Header().Add("Vary", "Origin")
			}
			w.Header().Set("Access-Control-Allow-Headers", "Content-Type, X-CSRF-Token, Authorization")
			w.Header().Set("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS")
		}
		if r.Method == http.MethodOptions {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		next.ServeHTTP(w, r)
	})
}

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":      true,
		"service": "relay-backend",
	})
}

func (s *Server) handleSystemInfo(w http.ResponseWriter, r *http.Request) {
	userCount, err := s.store.UserCount(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "count users failed")
		return
	}
	writeJSON(w, http.StatusOK, systemInfoResponse{
		Service:       "relay-backend",
		AppEnv:        s.cfg.AppEnv,
		LocalBaseURL:  s.cfg.LocalBaseURL,
		PublicBaseURL: s.cfg.PublicBaseURL,
		DatabaseReady: s.cfg.DatabaseURL != "",
		UserCount:     userCount,
		Time:          time.Now().UTC().Format(time.RFC3339),
	})
}

func parseJSONMap(data json.RawMessage) json.RawMessage {
	if len(data) == 0 || string(data) == "null" {
		return json.RawMessage(`{}`)
	}
	trimmed := strings.TrimSpace(string(data))
	if trimmed == "" {
		return json.RawMessage(`{}`)
	}
	return data
}

func (s *Server) handleWebUI(w http.ResponseWriter, r *http.Request) {
	if strings.HasPrefix(r.URL.Path, "/api/") {
		http.NotFound(w, r)
		return
	}

	fSys, err := fs.Sub(api.WebUIDist, "webui_dist")
	if err != nil {
		http.Error(w, "internal error", http.StatusInternalServerError)
		return
	}

	serveWebUI(fSys, w, r)
}

func serveWebUI(fSys fs.FS, w http.ResponseWriter, r *http.Request) {
	p := strings.TrimPrefix(r.URL.Path, "/")
	if p == "" {
		p = "index.html"
	}

	if stat, err := fs.Stat(fSys, p); err != nil || stat.IsDir() {
		p = "index.html"
	}

	// http.FileServer redirects every path ending in /index.html to ./, which
	// would loop forever for SPA routes. Serve the shell directly instead.
	if p == "index.html" {
		data, err := fs.ReadFile(fSys, p)
		if err != nil {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Cache-Control", "no-cache")
		http.ServeContent(w, r, p, time.Time{}, bytes.NewReader(data))
		return
	}

	r.URL.Path = "/" + p
	http.FileServer(http.FS(fSys)).ServeHTTP(w, r)
}
