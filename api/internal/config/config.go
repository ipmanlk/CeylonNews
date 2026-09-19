// Package config loads application configuration from environment variables
// (and a local .env file in development) and validates it.
package config

import (
	"fmt"
	"log/slog"
	"os"
	"strconv"
	"time"

	"github.com/joho/godotenv"
)

type Config struct {
	Database    DatabaseConfig
	Fetcher     FetcherConfig
	Logger      LoggerConfig
	Scheduler   SchedulerConfig
	HTTP        HTTPConfig
	SourcesPath string
}

type SchedulerConfig struct {
	ScrapeInterval time.Duration
	Enabled        bool
	HTTPWorkers    int
	BrowserWorkers int
	// RetentionDays of 0 disables pruning.
	RetentionDays int
	// Jitter spreads each wake-up by plus or minus this amount.
	Jitter time.Duration
	// BackoffBase and BackoffMax bound the adaptive backoff for failing sources.
	BackoffBase time.Duration
	BackoffMax  time.Duration
	// CoverageMinimum is the healthy-source floor per language.
	CoverageMinimum int
}

type DatabaseConfig struct {
	Driver          string
	DSN             string
	MaxOpenConns    int
	MaxIdleConns    int
	ConnMaxLifetime time.Duration
}

type FetcherConfig struct {
	HTTPTimeout           time.Duration
	BrowserAPIURL         string
	BrowserTimeout        time.Duration
	BrowserWaitTime       int
	BrowserMaxConcurrency int
	BrowserMaxAttempts    int
	// CrawlerContactURL is published in the crawler's User-Agent.
	CrawlerContactURL string
	// HostMaxConcurrency and HostMinSpacing throttle requests per host.
	HostMaxConcurrency int
	HostMinSpacing     time.Duration
	// RetryMaxAttempts and RetryBaseBackoff control the plain-HTTP retry policy.
	RetryMaxAttempts int
	RetryBaseBackoff time.Duration
}

type LoggerConfig struct {
	Level     string
	Format    string
	AddSource bool
}

type HTTPConfig struct {
	Host            string
	Port            int
	ReadTimeout     time.Duration
	WriteTimeout    time.Duration
	IdleTimeout     time.Duration
	ShutdownTimeout time.Duration
	// RateLimitPerMinute of 0 disables rate limiting.
	RateLimitPerMinute int
	RateLimitBurst     int
	TrustProxy         bool
}

func Load() (*Config, error) {
	// Load .env file if present (silently ignore if not found — e.g. in production)
	_ = godotenv.Load()

	cfg := &Config{
		Database: DatabaseConfig{
			Driver:          getEnv("DB_DRIVER", "sqlite"),
			DSN:             getEnv("DB_DSN", "./data/db.sqlite"),
			MaxOpenConns:    getEnvInt("DB_MAX_OPEN_CONNS", 25),
			MaxIdleConns:    getEnvInt("DB_MAX_IDLE_CONNS", 5),
			ConnMaxLifetime: getEnvDuration("DB_CONN_MAX_LIFETIME", 5*time.Minute),
		},
		Fetcher: FetcherConfig{
			HTTPTimeout:           getEnvDuration("FETCHER_HTTP_TIMEOUT", 15*time.Second),
			BrowserAPIURL:         getEnv("FETCHER_BROWSER_API_URL", "http://localhost:8000"),
			BrowserTimeout:        getEnvDuration("FETCHER_BROWSER_TIMEOUT", 120*time.Second),
			BrowserWaitTime:       getEnvInt("FETCHER_BROWSER_WAIT_TIME", 15),
			BrowserMaxConcurrency: getEnvInt("FETCHER_BROWSER_MAX_CONCURRENCY", 1),
			BrowserMaxAttempts:    getEnvInt("FETCHER_BROWSER_MAX_ATTEMPTS", 2),
			CrawlerContactURL:     getEnv("FETCHER_CRAWLER_CONTACT_URL", "https://ceylonnews.lk/about"),
			HostMaxConcurrency:    getEnvInt("FETCHER_HOST_MAX_CONCURRENCY", 2),
			HostMinSpacing:        getEnvDuration("FETCHER_HOST_MIN_SPACING", 250*time.Millisecond),
			RetryMaxAttempts:      getEnvInt("FETCHER_RETRY_MAX_ATTEMPTS", 3),
			RetryBaseBackoff:      getEnvDuration("FETCHER_RETRY_BASE_BACKOFF", 500*time.Millisecond),
		},
		Logger: LoggerConfig{
			Level:     getEnv("LOG_LEVEL", "info"),
			Format:    getEnv("LOG_FORMAT", "json"),
			AddSource: getEnvBool("LOG_ADD_SOURCE", true),
		},
		Scheduler: SchedulerConfig{
			ScrapeInterval:  getEnvDuration("SCHEDULER_SCRAPE_INTERVAL", 1*time.Hour),
			Enabled:         getEnvBool("SCHEDULER_ENABLED", true),
			HTTPWorkers:     getEnvInt("SCHEDULER_HTTP_WORKERS", 4),
			BrowserWorkers:  getEnvInt("SCHEDULER_BROWSER_WORKERS", 1),
			RetentionDays:   getEnvInt("SCHEDULER_RETENTION_DAYS", 90),
			Jitter:          getEnvDuration("SCHEDULER_JITTER", 5*time.Minute),
			BackoffBase:     getEnvDuration("SCHEDULER_BACKOFF_BASE", 15*time.Minute),
			BackoffMax:      getEnvDuration("SCHEDULER_BACKOFF_MAX", 6*time.Hour),
			CoverageMinimum: getEnvInt("SCHEDULER_COVERAGE_MINIMUM", 6),
		},
		HTTP: HTTPConfig{
			Host:               getEnv("HTTP_HOST", "0.0.0.0"),
			Port:               getEnvInt("HTTP_PORT", 8080),
			ReadTimeout:        getEnvDuration("HTTP_READ_TIMEOUT", 30*time.Second),
			WriteTimeout:       getEnvDuration("HTTP_WRITE_TIMEOUT", 30*time.Second),
			IdleTimeout:        getEnvDuration("HTTP_IDLE_TIMEOUT", 120*time.Second),
			ShutdownTimeout:    getEnvDuration("HTTP_SHUTDOWN_TIMEOUT", 15*time.Second),
			RateLimitPerMinute: getEnvInt("HTTP_RATE_LIMIT_PER_MINUTE", 240),
			RateLimitBurst:     getEnvInt("HTTP_RATE_LIMIT_BURST", 60),
			TrustProxy:         getEnvBool("HTTP_TRUST_PROXY", false),
		},
		SourcesPath: getEnv("SOURCES_PATH", "./sources"),
	}

	if err := cfg.Validate(); err != nil {
		return nil, fmt.Errorf("invalid configuration: %w", err)
	}

	return cfg, nil
}

func (c *Config) Validate() error {
	if c.Database.DSN == "" {
		return fmt.Errorf("database DSN is required")
	}

	if c.Fetcher.BrowserAPIURL == "" {
		return fmt.Errorf("browser API URL is required")
	}

	if c.Fetcher.BrowserMaxConcurrency < 1 {
		return fmt.Errorf("FETCHER_BROWSER_MAX_CONCURRENCY must be at least 1, got: %d", c.Fetcher.BrowserMaxConcurrency)
	}

	if c.Fetcher.BrowserMaxAttempts < 1 {
		return fmt.Errorf("FETCHER_BROWSER_MAX_ATTEMPTS must be at least 1, got: %d", c.Fetcher.BrowserMaxAttempts)
	}

	if c.Fetcher.HostMaxConcurrency < 1 {
		return fmt.Errorf("FETCHER_HOST_MAX_CONCURRENCY must be at least 1, got: %d", c.Fetcher.HostMaxConcurrency)
	}

	if c.Fetcher.RetryMaxAttempts < 1 {
		return fmt.Errorf("FETCHER_RETRY_MAX_ATTEMPTS must be at least 1, got: %d", c.Fetcher.RetryMaxAttempts)
	}

	validLogLevels := map[string]bool{
		"debug": true,
		"info":  true,
		"warn":  true,
		"error": true,
	}
	if !validLogLevels[c.Logger.Level] {
		return fmt.Errorf("invalid log level: %s", c.Logger.Level)
	}

	if c.Logger.Format != "json" && c.Logger.Format != "text" {
		return fmt.Errorf("invalid log format: %s (must be 'json' or 'text')", c.Logger.Format)
	}

	if c.Scheduler.Enabled && c.Scheduler.ScrapeInterval < 1*time.Minute {
		return fmt.Errorf("scrape interval must be at least 1 minute, got: %v", c.Scheduler.ScrapeInterval)
	}

	if c.Scheduler.HTTPWorkers < 1 {
		return fmt.Errorf("SCHEDULER_HTTP_WORKERS must be at least 1, got: %d", c.Scheduler.HTTPWorkers)
	}

	if c.Scheduler.BrowserWorkers < 1 {
		return fmt.Errorf("SCHEDULER_BROWSER_WORKERS must be at least 1, got: %d", c.Scheduler.BrowserWorkers)
	}

	if c.Scheduler.RetentionDays < 0 {
		return fmt.Errorf("SCHEDULER_RETENTION_DAYS cannot be negative, got: %d", c.Scheduler.RetentionDays)
	}

	if c.HTTP.Port < 1 || c.HTTP.Port > 65535 {
		return fmt.Errorf("invalid HTTP port: %d (must be between 1 and 65535)", c.HTTP.Port)
	}

	if c.HTTP.RateLimitPerMinute < 0 {
		return fmt.Errorf("HTTP_RATE_LIMIT_PER_MINUTE cannot be negative, got: %d", c.HTTP.RateLimitPerMinute)
	}

	if c.HTTP.RateLimitPerMinute > 0 && c.HTTP.RateLimitBurst < 1 {
		return fmt.Errorf("HTTP_RATE_LIMIT_BURST must be at least 1 when rate limiting is on, got: %d", c.HTTP.RateLimitBurst)
	}

	return nil
}

func getEnv(key, defaultValue string) string {
	if value := os.Getenv(key); value != "" {
		return value
	}
	return defaultValue
}

func getEnvInt(key string, defaultValue int) int {
	valueStr := os.Getenv(key)
	if valueStr == "" {
		return defaultValue
	}

	value, err := strconv.Atoi(valueStr)
	if err != nil {
		slog.Warn("ignoring an invalid integer environment value",
			"key", key, "value", valueStr, "default", defaultValue)
		return defaultValue
	}

	return value
}

func getEnvBool(key string, defaultValue bool) bool {
	valueStr := os.Getenv(key)
	if valueStr == "" {
		return defaultValue
	}

	value, err := strconv.ParseBool(valueStr)
	if err != nil {
		slog.Warn("ignoring an invalid boolean environment value",
			"key", key, "value", valueStr, "default", defaultValue)
		return defaultValue
	}

	return value
}

func getEnvDuration(key string, defaultValue time.Duration) time.Duration {
	valueStr := os.Getenv(key)
	if valueStr == "" {
		return defaultValue
	}

	if valueStr == "0" {
		return 0
	}

	value, err := time.ParseDuration(valueStr)
	if err != nil {
		slog.Warn("ignoring an invalid duration environment value",
			"key", key, "value", valueStr, "default", defaultValue)
		return defaultValue
	}

	return value
}
