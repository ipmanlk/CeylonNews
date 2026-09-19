// Package api provides the HTTP server, route registration, and lifecycle
// management (start / graceful shutdown).
package api

import (
	"context"
	"fmt"
	"log/slog"
	"net/http"
	"time"

	"ipmanlk/cnapi/internal/api/handler"
	"ipmanlk/cnapi/internal/api/middleware"
)

type Server struct {
	httpServer *http.Server
	config     Config
}

type Config struct {
	Host               string
	Port               int
	ReadTimeout        time.Duration
	WriteTimeout       time.Duration
	IdleTimeout        time.Duration
	ShutdownTimeout    time.Duration
	RateLimitPerMinute int
	RateLimitBurst     int
	TrustProxy         bool
}

// Dependencies groups the store and resolver implementations the router serves.
// The same article and search stores satisfy both the v1 and v2 interfaces.
type Dependencies struct {
	Articles   handler.ArticleService
	Search     handler.SearchStore
	Sources    handler.SourceResolver
	V2Articles handler.V2ArticleStore
	V2Search   handler.V2SearchStore
	Coverage   handler.SourceCoverageStore
	Catalog    handler.SourceCatalog
	DBPinger   handler.DBPinger
	Health     handler.HealthReader
}

func NewServer(deps Dependencies, config Config) *Server {
	mux := http.NewServeMux()

	articleHandler := handler.NewArticleHandler(deps.Articles, deps.Sources)
	searchHandler := handler.NewSearchHandler(deps.Search, deps.Sources)
	v2Handler := handler.NewV2Handler(deps.V2Articles, deps.V2Search, deps.Coverage, deps.Sources, deps.Catalog, deps.DBPinger, deps.Health)

	mux.HandleFunc("GET /health", handler.Health)

	mux.HandleFunc("GET /api/v1/articles", articleHandler.List)
	mux.HandleFunc("GET /api/v1/articles/{id}", articleHandler.GetByID)

	mux.HandleFunc("GET /api/v1/search", searchHandler.Search)
	mux.HandleFunc("GET /api/v1/search/sources", searchHandler.GetAvailableSources)
	mux.HandleFunc("GET /api/v1/search/languages", searchHandler.GetAvailableLanguages)
	mux.HandleFunc("GET /api/v1/search/sources/by-language", searchHandler.GetSourcesByLanguage)
	mux.HandleFunc("GET /api/v1/search/recent", searchHandler.GetRecentArticles)

	// The literal "recent" route is more specific than the "{id}" wildcard, so
	// Go's ServeMux resolves both without conflict.
	mux.HandleFunc("GET /api/v2/articles", v2Handler.List)
	mux.HandleFunc("GET /api/v2/articles/recent", v2Handler.Recent)
	mux.HandleFunc("GET /api/v2/articles/{id}", v2Handler.Get)
	mux.HandleFunc("GET /api/v2/articles/{id}/related", v2Handler.Related)
	mux.HandleFunc("GET /api/v2/search", v2Handler.Search)
	mux.HandleFunc("GET /api/v2/sources", v2Handler.Sources)
	mux.HandleFunc("GET /api/v2/health", v2Handler.Health)

	// Rate limiting wraps the routes, CORS wraps rate limiting so preflight
	// requests are answered without spending a token.
	var apiHandler http.Handler = mux
	if config.RateLimitPerMinute > 0 {
		limiter := middleware.NewRateLimiter(config.RateLimitPerMinute, config.RateLimitBurst, config.TrustProxy)
		apiHandler = limiter.Middleware(mux)
	}

	handlerChain := middleware.RequestID(
		middleware.Logging(
			middleware.SecurityHeaders(
				middleware.Recovery(
					middleware.CORS(
						middleware.Compression(
							middleware.Cache(apiHandler),
						),
					),
				),
			),
		),
	)

	srv := &http.Server{
		Addr:    fmt.Sprintf("%s:%d", config.Host, config.Port),
		Handler: handlerChain,
	}

	if config.ReadTimeout > 0 {
		srv.ReadTimeout = config.ReadTimeout
	}
	if config.WriteTimeout > 0 {
		srv.WriteTimeout = config.WriteTimeout
	}
	if config.IdleTimeout > 0 {
		srv.IdleTimeout = config.IdleTimeout
	}

	return &Server{
		httpServer: srv,
		config:     config,
	}
}

func (s *Server) Start() error {
	slog.Info("starting HTTP server", "address", s.httpServer.Addr)
	if err := s.httpServer.ListenAndServe(); err != nil && err != http.ErrServerClosed {
		return fmt.Errorf("failed to start server: %w", err)
	}
	return nil
}

func (s *Server) Shutdown(ctx context.Context) error {
	slog.Info("shutting down HTTP server")

	shutdownCtx, cancel := context.WithTimeout(ctx, s.config.ShutdownTimeout)
	defer cancel()

	if err := s.httpServer.Shutdown(shutdownCtx); err != nil {
		return fmt.Errorf("failed to shutdown server: %w", err)
	}

	slog.Info("HTTP server shutdown complete")
	return nil
}
