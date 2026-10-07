// Headless-browser fetch service for Ceylon News.
//
// The API calls this service for pages that need JavaScript to render. The
// rendering engine is obscura, a standalone headless browser with stealth
// transport built in. Every scrape runs in its own short-lived process: each
// page gets a clean session, a failure cannot poison the next one, and no
// engine state is held in memory between scrapes.
//
// Access to the engine stays narrow, as it is the most expensive step of the
// pipeline: a semaphore allows BROWSER_MAX_CONCURRENCY scrapes at a time,
// requests wait in a bounded queue and receive a 503 with a Retry-After hint
// rather than piling up forever.

package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"math"
	"net/http"
	"os"
	"os/exec"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

// navTimeoutSeconds bounds how long a single page may take to navigate,
// including scripts that keep running after the load event.
const navTimeoutSeconds = 60

type config struct {
	listenAddr      string
	obscuraBin      string
	maxConcurrency  int
	maxQueue        int
	queueTimeout    time.Duration
	maxWaitTime     float64
	defaultWaitTime float64
	settleMax       float64
	logJSON         bool
}

func configFromEnv() config {
	return config{
		listenAddr:      envDefault("BROWSER_LISTEN_ADDR", ":8000"),
		obscuraBin:      envDefault("BROWSER_OBSCURA_BIN", "/app/obscura"),
		maxConcurrency:  max(1, envInt("BROWSER_MAX_CONCURRENCY", 1)),
		maxQueue:        max(0, envInt("BROWSER_MAX_QUEUE", 8)),
		queueTimeout:    time.Duration(max(1, envFloat("BROWSER_QUEUE_TIMEOUT", 60))) * time.Second,
		maxWaitTime:     max(1, envFloat("BROWSER_WAIT_TIME_MAX", 30)),
		defaultWaitTime: max(1, envFloat("BROWSER_WAIT_TIME_DEFAULT", 10)),
		settleMax:       max(1, envFloat("BROWSER_SETTLE_MAX", 5)),
		logJSON:         strings.EqualFold(envDefault("LOG_FORMAT", ""), "json"),
	}
}

func envDefault(name, fallback string) string {
	if value := strings.TrimSpace(os.Getenv(name)); value != "" {
		return value
	}
	return fallback
}

func envInt(name string, fallback int) int {
	raw := strings.TrimSpace(os.Getenv(name))
	value, err := strconv.Atoi(raw)
	if err != nil {
		return fallback
	}
	return value
}

func envFloat(name string, fallback float64) float64 {
	raw := strings.TrimSpace(os.Getenv(name))
	value, err := strconv.ParseFloat(raw, 64)
	if err != nil {
		return fallback
	}
	return value
}

var (
	errQueueFull    = errors.New("queue is full")
	errQueueTimeout = errors.New("timed out waiting for a browser slot")
)

// gate limits how many scrapes use the engine and how many wait for it.
//
// acquire returns errQueueFull straight away when the wait list is full, and
// errQueueTimeout when the caller's budget runs out first, so a saturated
// service sheds load instead of holding requests open.
type gate struct {
	concurrency int
	maxQueue    int

	slots   chan struct{}
	mu      sync.Mutex
	waiting int
}

func newGate(concurrency, maxQueue int) *gate {
	return &gate{
		concurrency: concurrency,
		maxQueue:    maxQueue,
		slots:       make(chan struct{}, concurrency),
	}
}

func (g *gate) acquire(timeout time.Duration) error {
	select {
	case g.slots <- struct{}{}:
		return nil
	default:
	}

	g.mu.Lock()
	if g.waiting >= g.maxQueue {
		g.mu.Unlock()
		return fmt.Errorf("%w (%d waiting)", errQueueFull, g.maxQueue)
	}
	g.waiting++
	g.mu.Unlock()
	defer func() {
		g.mu.Lock()
		g.waiting--
		g.mu.Unlock()
	}()

	timer := time.NewTimer(timeout)
	defer timer.Stop()
	select {
	case g.slots <- struct{}{}:
		return nil
	case <-timer.C:
		return errQueueTimeout
	}
}

func (g *gate) release() {
	<-g.slots
}

func (g *gate) snapshot() map[string]int {
	g.mu.Lock()
	waiting := g.waiting
	g.mu.Unlock()
	return map[string]int{
		"active":      len(g.slots),
		"waiting":     waiting,
		"concurrency": g.concurrency,
		"max_queue":   g.maxQueue,
	}
}

// scraper fetches pages by running the obscura binary once per scrape.
type scraper struct {
	cfg     config
	gate    *gate
	ready   atomic.Bool
	pages   atomic.Int64
	started time.Time

	// statsMu guards the outcome counters the health endpoint reports.
	statsMu     sync.Mutex
	scrapesOK   int64
	scrapesFail int64
	consecFail  int
	lastErr     string
	lastErrAt   time.Time
	lastOKAt    time.Time
}

func newScraper(cfg config) *scraper {
	s := &scraper{
		cfg:     cfg,
		gate:    newGate(cfg.maxConcurrency, cfg.maxQueue),
		started: time.Now(),
	}
	// The engine is exercised once at startup, so a deployment whose binary
	// cannot run reports unhealthy instead of claiming to be healthy until the
	// first scrape fails.
	if err := probeEngine(cfg.obscuraBin); err != nil {
		slog.Warn("engine probe failed; browser scrapes will fail until it runs",
			"path", cfg.obscuraBin, "error", err)
	} else {
		s.ready.Store(true)
	}
	return s
}

// probeEngine runs the engine's version command once to confirm the binary can
// actually start, not merely that the file exists. It catches a missing shared
// library, a wrong architecture or a broken binary.
func probeEngine(bin string) error {
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	cmd := exec.CommandContext(ctx, bin, "--version")
	var errOut bytes.Buffer
	cmd.Stderr = &errOut
	if err := cmd.Run(); err != nil {
		detail := strings.TrimSpace(errOut.String())
		if detail == "" {
			detail = err.Error()
		}
		return errors.New(detail)
	}
	return nil
}

// scraperStats is a snapshot of the scrape outcome counters.
type scraperStats struct {
	OK         int64
	Failed     int64
	ConsecFail int
	LastErr    string
	LastErrAt  time.Time
	LastOKAt   time.Time
}

func (s *scraper) healthStats() scraperStats {
	s.statsMu.Lock()
	defer s.statsMu.Unlock()
	return scraperStats{
		OK:         s.scrapesOK,
		Failed:     s.scrapesFail,
		ConsecFail: s.consecFail,
		LastErr:    s.lastErr,
		LastErrAt:  s.lastErrAt,
		LastOKAt:   s.lastOKAt,
	}
}

// recordOutcome updates the health counters with the result of one scrape. A
// caller that disconnected is not a service failure and is not counted.
func (s *scraper) recordOutcome(err error) {
	s.statsMu.Lock()
	defer s.statsMu.Unlock()

	now := time.Now().UTC()
	if err == nil {
		s.scrapesOK++
		s.consecFail = 0
		s.lastOKAt = now
		return
	}
	if errors.Is(err, context.Canceled) {
		return
	}
	s.scrapesFail++
	s.consecFail++
	s.lastErr = err.Error()
	s.lastErrAt = now
}

// scrape fetches one page, retrying once before giving up, and records the
// outcome for the health endpoint.
func (s *scraper) scrape(ctx context.Context, url string, waitTime float64) (string, error) {
	html, err := s.scrapePage(ctx, url, waitTime)
	s.recordOutcome(err)
	return html, err
}

// scrapePage fetches one page, retrying once before giving up. Each attempt is
// a fresh process, and cancelling the caller's context stops the running engine.
func (s *scraper) scrapePage(ctx context.Context, url string, waitTime float64) (string, error) {
	if err := s.gate.acquire(s.cfg.queueTimeout); err != nil {
		return "", err
	}
	defer s.gate.release()

	// A request may have been abandoned while it waited for its turn.
	if err := ctx.Err(); err != nil {
		return "", err
	}

	s.pages.Add(1)
	html, err := s.fetch(ctx, url, waitTime)
	if err == nil {
		return html, nil
	}
	if ctx.Err() != nil {
		// Cancellation is not a page failure, so there is nothing to retry.
		return "", ctx.Err()
	}

	slog.Warn("scrape failed, retrying once", "url", url, "error", err)
	html, err = s.fetch(ctx, url, waitTime)
	if err != nil && ctx.Err() != nil {
		return "", ctx.Err()
	}
	return html, err
}

func (s *scraper) fetch(ctx context.Context, url string, waitTime float64) (string, error) {
	args := []string{"fetch", url, "--quiet", "--stealth"}
	// Feed URLs are answered from the raw response body: the navigation
	// itself carries whatever cookies the site sets, and the XML needs no
	// rendering. Everything else is read from the rendered DOM after the
	// page goes network-quiet plus a fixed settle window, which lets scripts
	// that fetch their data after the load event finish rendering.
	if looksLikeFeed(url) {
		args = append(args, "--dump", "original", "--wait-until", "domcontentloaded")
	} else {
		args = append(args, "--dump", "html", "--wait-until", "networkidle0")
	}
	wait := int(clampWait(waitTime, s.cfg))
	args = append(args,
		"--timeout", strconv.Itoa(navTimeoutSeconds),
		"--wait", strconv.Itoa(wait),
	)

	budget := time.Duration(navTimeoutSeconds+wait+15) * time.Second
	ctx, cancel := context.WithTimeout(ctx, budget)
	defer cancel()

	var out, errOut bytes.Buffer
	cmd := exec.CommandContext(ctx, s.cfg.obscuraBin, args...)
	cmd.Stdout = &out
	cmd.Stderr = &errOut
	if err := cmd.Run(); err != nil {
		detail := strings.TrimSpace(errOut.String())
		if detail == "" {
			detail = err.Error()
		}
		return "", fmt.Errorf("engine fetch failed for %s: %s", url, detail)
	}

	html := strings.TrimSpace(out.String())
	if html == "" {
		return "", fmt.Errorf("empty page source from %s", url)
	}
	return html, nil
}

// clampWait turns the caller's wait budget into the fixed settle window the
// engine waits after the page goes network-quiet. The caller sends the
// maximum seconds a page may take to settle, so the service may return
// sooner; the window is capped at BROWSER_SETTLE_MAX because the pages here
// finish their late data fetches within a few seconds of going quiet.
func clampWait(waitTime float64, cfg config) float64 {
	if waitTime <= 0 || math.IsNaN(waitTime) {
		waitTime = cfg.defaultWaitTime
	}
	ceiling := math.Min(cfg.maxWaitTime, cfg.settleMax)
	return math.Min(ceiling, math.Max(1, waitTime))
}

// looksLikeFeed reports whether a URL should be served its raw response body
// instead of a rendered DOM. It matches the same URL shapes the fetcher
// treats as feeds.
func looksLikeFeed(url string) bool {
	lowered := strings.ToLower(url)
	return strings.Contains(lowered, "rss") ||
		strings.Contains(lowered, "feed") ||
		strings.Contains(lowered, "xml")
}

type server struct {
	scraper *scraper
}

func (s *server) routes() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /{$}", s.handleHome)
	mux.HandleFunc("GET /scrape", s.handleScrape)
	mux.HandleFunc("GET /health", s.handleHealth)
	return mux
}

func (s *server) handleHome(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"message":  "Headless browser fetch API",
		"endpoint": "/scrape",
		"method":   "GET",
		"params": map[string]string{
			"url":       "URL to fetch (required)",
			"wait_time": "Maximum seconds to wait for the page to settle",
		},
		"example": "/scrape?url=https://example.com&wait_time=10",
	})
}

func (s *server) handleScrape(w http.ResponseWriter, r *http.Request) {
	targetURL := r.URL.Query().Get("url")
	if targetURL == "" {
		writeJSON(w, http.StatusBadRequest, map[string]any{
			"success": false,
			"error":   "URL parameter is required",
		})
		return
	}

	waitTime := s.scraper.cfg.defaultWaitTime
	if raw := r.URL.Query().Get("wait_time"); raw != "" {
		if parsed, err := strconv.ParseFloat(raw, 64); err == nil {
			waitTime = parsed
		}
	}

	html, err := s.scraper.scrape(r.Context(), targetURL, waitTime)
	if err != nil {
		if errors.Is(err, errQueueFull) || errors.Is(err, errQueueTimeout) {
			w.Header().Set("Retry-After", "30")
			writeJSON(w, http.StatusServiceUnavailable, map[string]any{
				"success": false,
				"error":   err.Error(),
			})
			return
		}
		if errors.Is(err, context.Canceled) || errors.Is(err, context.DeadlineExceeded) {
			// The caller disconnected; there is nobody left to answer.
			return
		}
		slog.Error("scrape failed", "url", targetURL, "error", err)
		writeJSON(w, http.StatusInternalServerError, map[string]any{
			"success": false,
			"error":   err.Error(),
			"url":     targetURL,
		})
		return
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"success": true,
		"html":    html,
		"url":     targetURL,
	})
}

func (s *server) handleHealth(w http.ResponseWriter, _ *http.Request) {
	snapshot := s.scraper.gate.snapshot()
	stats := s.scraper.healthStats()
	ready := s.scraper.ready.Load()

	// An engine that cannot run means the service cannot do its one job, so it
	// answers unhealthy and the container healthcheck fails instead of passing.
	status := "healthy"
	code := http.StatusOK
	if !ready {
		status = "unhealthy"
		code = http.StatusServiceUnavailable
	}

	writeJSON(w, code, map[string]any{
		"status":               status,
		"browser_ready":        ready,
		"pages_fetched":        s.scraper.pages.Load(),
		"uptime_seconds":       math.Round(time.Since(s.scraper.started).Seconds()*10) / 10,
		"active":               snapshot["active"],
		"waiting":              snapshot["waiting"],
		"concurrency":          snapshot["concurrency"],
		"max_queue":            snapshot["max_queue"],
		"scrapes_ok":           stats.OK,
		"scrapes_failed":       stats.Failed,
		"consecutive_failures": stats.ConsecFail,
		"last_error":           stats.LastErr,
		"last_error_at":        formatHealthTime(stats.LastErrAt),
		"last_success_at":      formatHealthTime(stats.LastOKAt),
	})
}

// formatHealthTime renders a timestamp for the health payload, or an empty
// string when the event has not happened yet.
func formatHealthTime(t time.Time) string {
	if t.IsZero() {
		return ""
	}
	return t.Format(time.RFC3339)
}

func writeJSON(w http.ResponseWriter, status int, payload map[string]any) {
	body, err := json.Marshal(payload)
	if err != nil {
		body = []byte(`{"success":false,"error":"failed to encode response"}`)
		status = http.StatusInternalServerError
	}
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Content-Length", strconv.Itoa(len(body)))
	w.WriteHeader(status)
	_, _ = w.Write(body)
}

// runHealthcheck performs the container health probe. The runtime image has
// no shell or download tools, so the service answers its own health checks by
// making the request and exiting with a status code.
func runHealthcheck(args []string) int {
	if len(args) != 1 {
		fmt.Fprintln(os.Stderr, "usage: browser-api -healthcheck <url>")
		return 2
	}
	client := &http.Client{Timeout: 5 * time.Second}
	resp, err := client.Get(args[0])
	if err != nil {
		fmt.Fprintf(os.Stderr, "healthcheck failed: %v\n", err)
		return 1
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		fmt.Fprintf(os.Stderr, "healthcheck failed: status %d\n", resp.StatusCode)
		return 1
	}
	return 0
}

func setupLogging(cfg config) {
	level := slog.LevelInfo
	switch strings.ToLower(envDefault("LOG_LEVEL", "info")) {
	case "debug":
		level = slog.LevelDebug
	case "warn":
		level = slog.LevelWarn
	case "error":
		level = slog.LevelError
	}
	opts := &slog.HandlerOptions{Level: level}
	var handler slog.Handler
	if cfg.logJSON {
		handler = slog.NewJSONHandler(os.Stdout, opts)
	} else {
		handler = slog.NewTextHandler(os.Stdout, opts)
	}
	slog.SetDefault(slog.New(handler))
}

func main() {
	if len(os.Args) > 1 && os.Args[1] == "-healthcheck" {
		os.Exit(runHealthcheck(os.Args[2:]))
	}

	cfg := configFromEnv()
	setupLogging(cfg)

	s := newScraper(cfg)

	httpServer := &http.Server{
		Addr:              cfg.listenAddr,
		Handler:           (&server{scraper: s}).routes(),
		ReadHeaderTimeout: 10 * time.Second,
		WriteTimeout:      5 * time.Minute,
		IdleTimeout:       60 * time.Second,
	}
	slog.Info("browser fetch service listening",
		"addr", cfg.listenAddr,
		"engine", cfg.obscuraBin,
		"engine_ready", s.ready.Load(),
		"concurrency", cfg.maxConcurrency,
		"max_queue", cfg.maxQueue,
	)
	if err := httpServer.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
		slog.Error("server stopped", "error", err)
		os.Exit(1)
	}
}
