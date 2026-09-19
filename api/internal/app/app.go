// Package app wires together configuration, database, HTTP server, and
// scheduler into a single runnable application.
package app

import (
	"context"
	"database/sql"
	"fmt"
	"log/slog"
	"os"
	"time"

	"ipmanlk/cnapi/internal/api"
	"ipmanlk/cnapi/internal/config"
	"ipmanlk/cnapi/internal/content"
	"ipmanlk/cnapi/internal/database"
	"ipmanlk/cnapi/internal/database/store"
	"ipmanlk/cnapi/internal/fetcher"
	"ipmanlk/cnapi/internal/fetchstats"
	"ipmanlk/cnapi/internal/scheduler"
	"ipmanlk/cnapi/internal/scraper"
	"ipmanlk/cnapi/internal/service"
)

type App struct {
	Config     *config.Config
	DB         *sql.DB
	Scheduler  *scheduler.Scheduler
	HTTPServer *api.Server
	Logger     *slog.Logger
}

func New(ctx context.Context) (*App, error) {
	cfg, err := config.Load()
	if err != nil {
		return nil, fmt.Errorf("failed to load configuration: %w", err)
	}

	logger := setupLogger(cfg.Logger)
	slog.SetDefault(logger)

	slog.Info("starting application initialization")

	db, err := initDatabase(cfg.Database)
	if err != nil {
		return nil, fmt.Errorf("failed to initialize database: %w", err)
	}

	if err := database.InitializeDatabase(db); err != nil {
		db.Close()
		return nil, fmt.Errorf("failed to run database migrations: %w", err)
	}

	articleStore := store.NewArticleStore(db)
	searchStore := store.NewSearchStore(db)
	scrapeStore := store.NewScrapeStore(db)
	stats := fetchstats.New()

	httpClient := fetcher.NewHTTPClientWithOptions(fetcher.HTTPClientOptions{
		Timeout:   cfg.Fetcher.HTTPTimeout,
		UserAgent: fetcher.BuildCrawlerUserAgent(cfg.Fetcher.CrawlerContactURL),
		Retry: fetcher.RetryPolicy{
			MaxAttempts: cfg.Fetcher.RetryMaxAttempts,
			BaseBackoff: cfg.Fetcher.RetryBaseBackoff,
			MaxBackoff:  10 * time.Second,
		},
		Limiter: fetcher.NewHostLimiter(fetcher.HostLimiterOptions{
			MaxConcurrent: cfg.Fetcher.HostMaxConcurrency,
			MinSpacing:    cfg.Fetcher.HostMinSpacing,
		}),
		FeedState: scrapeStore,
		Stats:     stats,
	})
	browserClient := fetcher.NewBrowserAPIClient(fetcher.BrowserAPIClientOptions{
		APIURL:        cfg.Fetcher.BrowserAPIURL,
		Timeout:       cfg.Fetcher.BrowserTimeout,
		WaitTimeSec:   cfg.Fetcher.BrowserWaitTime,
		MaxConcurrent: cfg.Fetcher.BrowserMaxConcurrency,
		MaxAttempts:   cfg.Fetcher.BrowserMaxAttempts,
	})
	f := fetcher.NewFetcher(httpClient, browserClient)

	scraperRegistry, err := scraper.NewRegistry(f, cfg.SourcesPath)
	if err != nil {
		return nil, fmt.Errorf("failed to initialize scraper registry: %w", err)
	}

	scrapeService := service.NewScrapeService(scraperRegistry)
	contentProcessor := content.NewProcessor()

	// The client already refuses to run more browser fetches than configured;
	// keeping the worker pool at the same size means tasks queue in the pool
	// instead of blocking goroutines on the semaphore.
	browserWorkers := min(cfg.Scheduler.BrowserWorkers, cfg.Fetcher.BrowserMaxConcurrency)
	if browserWorkers != cfg.Scheduler.BrowserWorkers {
		slog.Info("capping browser workers at the fetch concurrency limit",
			"configured", cfg.Scheduler.BrowserWorkers,
			"effective", browserWorkers,
		)
	}

	sched := scheduler.New(
		scrapeService,
		articleStore,
		articleStore,
		contentProcessor,
		scheduler.Options{
			Interval:        cfg.Scheduler.ScrapeInterval,
			HTTPWorkers:     cfg.Scheduler.HTTPWorkers,
			BrowserWorkers:  browserWorkers,
			RetentionDays:   cfg.Scheduler.RetentionDays,
			Jitter:          cfg.Scheduler.Jitter,
			BackoffBase:     cfg.Scheduler.BackoffBase,
			BackoffMax:      cfg.Scheduler.BackoffMax,
			CoverageMinimum: cfg.Scheduler.CoverageMinimum,
			Health:          scrapeStore,
			Stats:           stats,
		},
	)

	httpConfig := api.Config{
		Host:               cfg.HTTP.Host,
		Port:               cfg.HTTP.Port,
		ReadTimeout:        cfg.HTTP.ReadTimeout,
		WriteTimeout:       cfg.HTTP.WriteTimeout,
		IdleTimeout:        cfg.HTTP.IdleTimeout,
		ShutdownTimeout:    cfg.HTTP.ShutdownTimeout,
		RateLimitPerMinute: cfg.HTTP.RateLimitPerMinute,
		RateLimitBurst:     cfg.HTTP.RateLimitBurst,
		TrustProxy:         cfg.HTTP.TrustProxy,
	}
	httpServer := api.NewServer(api.Dependencies{
		Articles:   articleStore,
		Search:     searchStore,
		Sources:    scraperRegistry,
		V2Articles: articleStore,
		V2Search:   searchStore,
		Coverage:   searchStore,
		Catalog:    scraperRegistry,
		DBPinger:   db,
		Health:     scrapeStore,
	}, httpConfig)

	app := &App{
		Config:     cfg,
		DB:         db,
		Scheduler:  sched,
		HTTPServer: httpServer,
		Logger:     logger,
	}

	slog.Info("application initialized successfully")

	return app, nil
}

func (a *App) Close(ctx context.Context) error {
	slog.Info("shutting down application")

	if a.HTTPServer != nil {
		if err := a.HTTPServer.Shutdown(ctx); err != nil {
			slog.Error("error stopping HTTP server", "error", err)
		}
	}

	if a.Scheduler != nil && a.Scheduler.IsRunning() {
		if err := a.Scheduler.Stop(); err != nil {
			slog.Error("error stopping scheduler", "error", err)
		}
	}

	if a.DB != nil {
		if err := a.DB.Close(); err != nil {
			return fmt.Errorf("failed to close database: %w", err)
		}
	}

	slog.Info("application shutdown complete")
	return nil
}

func setupLogger(cfg config.LoggerConfig) *slog.Logger {
	var level slog.Level
	switch cfg.Level {
	case "debug":
		level = slog.LevelDebug
	case "info":
		level = slog.LevelInfo
	case "warn":
		level = slog.LevelWarn
	case "error":
		level = slog.LevelError
	default:
		level = slog.LevelInfo
	}

	opts := &slog.HandlerOptions{
		Level:     level,
		AddSource: cfg.AddSource,
	}

	var handler slog.Handler
	if cfg.Format == "json" {
		handler = slog.NewJSONHandler(os.Stdout, opts)
	} else {
		handler = slog.NewTextHandler(os.Stdout, opts)
	}

	return slog.New(handler)
}

func initDatabase(cfg config.DatabaseConfig) (*sql.DB, error) {
	dsn := database.DSN(cfg.Driver, cfg.DSN)

	db, err := sql.Open(cfg.Driver, dsn)
	if err != nil {
		return nil, fmt.Errorf("failed to open database: %w", err)
	}

	db.SetMaxOpenConns(cfg.MaxOpenConns)
	db.SetMaxIdleConns(cfg.MaxIdleConns)
	db.SetConnMaxLifetime(cfg.ConnMaxLifetime)

	if err := db.Ping(); err != nil {
		db.Close()
		return nil, fmt.Errorf("failed to ping database: %w", err)
	}

	slog.Info("database connection established",
		"driver", cfg.Driver,
		"max_open_conns", cfg.MaxOpenConns,
		"max_idle_conns", cfg.MaxIdleConns,
	)

	return db, nil
}
