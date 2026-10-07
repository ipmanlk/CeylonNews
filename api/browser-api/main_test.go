package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// fakeEngine writes a shell script that stands in for the obscura binary.
// Every invocation appends its arguments to the log file, so tests can assert
// on the exact command the service built. The startup probe (--version) always
// succeeds. Setting FAKE_ENGINE_MODE changes what a page fetch does: "empty"
// prints nothing, "flaky" fails on the first fetch and succeeds afterwards,
// "fail" always fails, and "slow" sleeps.
func fakeEngine(t *testing.T, extraEnv ...string) (bin, logPath string) {
	t.Helper()
	dir := t.TempDir()
	logPath = filepath.Join(dir, "calls.log")

	var script strings.Builder
	script.WriteString("#!/bin/sh\n")
	script.WriteString(fmt.Sprintf("echo \"$@\" >> %q\n", logPath))
	for _, pair := range extraEnv {
		script.WriteString(fmt.Sprintf("export %q\n", pair))
	}
	script.WriteString("if [ \"$1\" = \"--version\" ]; then echo 'obscura test'; exit 0; fi\n")
	script.WriteString("case \"${FAKE_ENGINE_MODE:-}\" in\n")
	script.WriteString("  empty) exit 0 ;;\n")
	script.WriteString("  flaky) [ -f \"" + filepath.Join(dir, "called.once") + "\" ] || { touch \"" + filepath.Join(dir, "called.once") + "\"; echo boom >&2; exit 1; } ;;\n")
	script.WriteString("  fail) echo boom >&2; exit 1 ;;\n")
	script.WriteString("  slow) sleep 2 ;;\n")
	script.WriteString("esac\n")
	script.WriteString("printf '<html>fake page</html>'\n")

	bin = filepath.Join(dir, "fake-obscura")
	if err := os.WriteFile(bin, []byte(script.String()), 0o755); err != nil {
		t.Fatal(err)
	}
	return bin, logPath
}

func testConfig(bin string, overrides func(*config)) config {
	cfg := config{
		listenAddr:      "127.0.0.1:0",
		obscuraBin:      bin,
		maxConcurrency:  1,
		maxQueue:        8,
		queueTimeout:    5 * time.Second,
		maxWaitTime:     30,
		defaultWaitTime: 10,
		settleMax:       5,
	}
	if overrides != nil {
		overrides(&cfg)
	}
	return cfg
}

func newTestServer(t *testing.T, cfg config) *httptest.Server {
	t.Helper()
	scraper := newScraper(cfg)
	ts := httptest.NewServer((&server{scraper: scraper}).routes())
	t.Cleanup(ts.Close)
	return ts
}

func get(t *testing.T, ts *httptest.Server, path string) (int, map[string]any, http.Header) {
	t.Helper()
	resp, err := http.Get(ts.URL + path)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	var payload map[string]any
	if err := json.NewDecoder(resp.Body).Decode(&payload); err != nil {
		t.Fatal(err)
	}
	return resp.StatusCode, payload, resp.Header
}

func TestScrapeSuccess(t *testing.T) {
	bin, logPath := fakeEngine(t)
	ts := newTestServer(t, testConfig(bin, nil))

	status, payload, _ := get(t, ts, "/scrape?url=https://example.com&wait_time=5")
	if status != http.StatusOK {
		t.Fatalf("status %d, payload %v", status, payload)
	}
	if payload["success"] != true || payload["html"] != "<html>fake page</html>" {
		t.Fatalf("unexpected payload: %v", payload)
	}
	if payload["url"] != "https://example.com" {
		t.Fatalf("url not echoed back: %v", payload)
	}

	calls, err := os.ReadFile(logPath)
	if err != nil {
		t.Fatal(err)
	}
	logged := string(calls)
	if called := strings.Count(logged, "fetch https://example.com"); called != 1 {
		t.Fatalf("expected exactly one engine call, log: %s", logged)
	}
	// The caller's wait budget and the fixed navigation timeout reach the
	// engine as flags.
	if !strings.Contains(logged, "--wait 5") || !strings.Contains(logged, "--timeout 60") {
		t.Fatalf("wait and timeout flags not forwarded, args: %s", logged)
	}
}

func TestScrapeRequiresURL(t *testing.T) {
	bin, _ := fakeEngine(t)
	ts := newTestServer(t, testConfig(bin, nil))

	status, payload, _ := get(t, ts, "/scrape")
	if status != http.StatusBadRequest {
		t.Fatalf("status %d, payload %v", status, payload)
	}
	if payload["success"] != false {
		t.Fatalf("expected failure payload: %v", payload)
	}
}

func TestScrapeEmptyOutputFails(t *testing.T) {
	bin, _ := fakeEngine(t, "FAKE_ENGINE_MODE=empty")
	ts := newTestServer(t, testConfig(bin, nil))

	status, payload, _ := get(t, ts, "/scrape?url=https://example.com")
	if status != http.StatusInternalServerError {
		t.Fatalf("status %d, payload %v", status, payload)
	}
	if payload["success"] != false {
		t.Fatalf("expected failure payload: %v", payload)
	}
}

func TestScrapeFeedUsesRawDump(t *testing.T) {
	bin, logPath := fakeEngine(t)
	ts := newTestServer(t, testConfig(bin, nil))

	status, payload, _ := get(t, ts, "/scrape?url=https://example.com/rss.xml")
	if status != http.StatusOK {
		t.Fatalf("status %d, payload %v", status, payload)
	}
	calls, err := os.ReadFile(logPath)
	if err != nil {
		t.Fatal(err)
	}
	logged := string(calls)
	if !strings.Contains(logged, "--dump original") {
		t.Fatalf("feed scrape should use the raw dump, args: %s", logged)
	}
	if !strings.Contains(logged, "domcontentloaded") {
		t.Fatalf("feed scrape should not wait for network idle, args: %s", logged)
	}
	if !strings.Contains(logged, "--stealth") {
		t.Fatalf("stealth mode must always be enabled, args: %s", logged)
	}
}

func TestScrapePageUsesRenderedDump(t *testing.T) {
	bin, logPath := fakeEngine(t)
	ts := newTestServer(t, testConfig(bin, nil))

	if status, _, _ := get(t, ts, "/scrape?url=https://example.com/news"); status != http.StatusOK {
		t.Fatal("scrape should succeed")
	}
	calls, err := os.ReadFile(logPath)
	if err != nil {
		t.Fatal(err)
	}
	logged := string(calls)
	if !strings.Contains(logged, "--dump html") || !strings.Contains(logged, "networkidle0") {
		t.Fatalf("page scrape should use the rendered dump, args: %s", logged)
	}
}

func TestScrapeRetriesOnce(t *testing.T) {
	bin, logPath := fakeEngine(t, "FAKE_ENGINE_MODE=flaky")
	ts := newTestServer(t, testConfig(bin, nil))

	status, payload, _ := get(t, ts, "/scrape?url=https://example.com")
	if status != http.StatusOK {
		t.Fatalf("a flaky first attempt should still succeed, payload %v", payload)
	}
	calls, err := os.ReadFile(logPath)
	if err != nil {
		t.Fatal(err)
	}
	if got := strings.Count(string(calls), "fetch https://example.com"); got != 2 {
		t.Fatalf("expected exactly two engine calls, log: %s", calls)
	}
}

func TestScrapeFailsAfterRetry(t *testing.T) {
	bin, _ := fakeEngine(t, "FAKE_ENGINE_MODE=fail")
	ts := newTestServer(t, testConfig(bin, nil))

	status, payload, _ := get(t, ts, "/scrape?url=https://example.com")
	if status != http.StatusInternalServerError {
		t.Fatalf("status %d, payload %v", status, payload)
	}
	if payload["success"] != false || payload["url"] != "https://example.com" {
		t.Fatalf("unexpected payload: %v", payload)
	}
}

func TestScrapeQueueFullIsRejected(t *testing.T) {
	bin, _ := fakeEngine(t, "FAKE_ENGINE_MODE=slow")
	cfg := testConfig(bin, func(c *config) {
		c.maxQueue = 0
	})
	ts := newTestServer(t, cfg)

	// Start a slow scrape and wait until it actually holds the slot. The
	// service reports that state on the health endpoint, so the test never
	// races on a sleep.
	firstDone := make(chan error, 1)
	go func() {
		resp, err := http.Get(ts.URL + "/scrape?url=https://busy.example")
		if err != nil {
			firstDone <- err
			return
		}
		defer resp.Body.Close()
		if resp.StatusCode != http.StatusOK {
			firstDone <- fmt.Errorf("first scrape: status %d", resp.StatusCode)
			return
		}
		firstDone <- nil
	}()

	deadline := time.Now().Add(5 * time.Second)
	for {
		_, health, _ := get(t, ts, "/health")
		if health["active"] == float64(1) {
			break
		}
		if time.Now().After(deadline) {
			t.Fatal("slow scrape never became active")
		}
		time.Sleep(10 * time.Millisecond)
	}

	// A request arriving while the slot is held and the queue is disabled
	// is shed immediately with a retry hint.
	status, payload, headers := get(t, ts, "/scrape?url=https://second.example")
	if status != http.StatusServiceUnavailable {
		t.Fatalf("expected 503 while the queue is full, got %d: %v", status, payload)
	}
	if headers.Get("Retry-After") != "30" {
		t.Fatalf("expected a Retry-After hint, headers: %v", headers)
	}
	if err := <-firstDone; err != nil {
		t.Fatal(err)
	}
}

func TestScrapeWaitTimeClampedToMaximum(t *testing.T) {
	bin, logPath := fakeEngine(t)
	cfg := testConfig(bin, func(c *config) {
		c.maxWaitTime = 7
		c.settleMax = 7
	})
	ts := newTestServer(t, cfg)

	if status, _, _ := get(t, ts, "/scrape?url=https://example.com&wait_time=100"); status != http.StatusOK {
		t.Fatal("scrape should succeed")
	}
	calls, err := os.ReadFile(logPath)
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(calls), "--wait 7") {
		t.Fatalf("wait should be clamped to the configured maximum, args: %s", calls)
	}
}

func TestScrapeWaitTimeCappedBySettleCeiling(t *testing.T) {
	bin, logPath := fakeEngine(t)
	cfg := testConfig(bin, func(c *config) {
		c.maxWaitTime = 30
	})
	ts := newTestServer(t, cfg)

	if status, _, _ := get(t, ts, "/scrape?url=https://example.com&wait_time=100"); status != http.StatusOK {
		t.Fatal("scrape should succeed")
	}
	calls, err := os.ReadFile(logPath)
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(calls), "--wait 5") {
		t.Fatalf("wait should be capped by the settle ceiling, args: %s", calls)
	}
}

func TestHealthReportsGateState(t *testing.T) {
	bin, _ := fakeEngine(t)
	ts := newTestServer(t, testConfig(bin, nil))

	status, payload, _ := get(t, ts, "/health")
	if status != http.StatusOK {
		t.Fatalf("status %d", status)
	}
	for _, field := range []string{
		"status", "browser_ready", "pages_fetched", "uptime_seconds",
		"active", "waiting", "concurrency", "max_queue",
		"scrapes_ok", "scrapes_failed", "consecutive_failures",
		"last_error", "last_error_at", "last_success_at",
	} {
		if _, ok := payload[field]; !ok {
			t.Fatalf("health response missing %q: %v", field, payload)
		}
	}
	if payload["status"] != "healthy" || payload["browser_ready"] != true {
		t.Fatalf("unexpected health payload: %v", payload)
	}
}

// TestHealthUnhealthyWhenEngineCannotRun checks that an engine binary which
// cannot run makes the service answer unhealthy, so the container healthcheck
// fails instead of passing while every scrape 500s.
func TestHealthUnhealthyWhenEngineCannotRun(t *testing.T) {
	cfg := testConfig(filepath.Join(t.TempDir(), "missing-obscura"), nil)
	ts := newTestServer(t, cfg)

	status, payload, _ := get(t, ts, "/health")
	if status != http.StatusServiceUnavailable {
		t.Fatalf("expected 503 when the engine cannot run, got %d: %v", status, payload)
	}
	if payload["status"] != "unhealthy" || payload["browser_ready"] != false {
		t.Fatalf("unexpected health payload: %v", payload)
	}
}

// TestHealthTracksFailedScrapes checks that runtime scrape failures are
// visible on the health endpoint even while the engine itself is ready.
func TestHealthTracksFailedScrapes(t *testing.T) {
	bin, _ := fakeEngine(t, "FAKE_ENGINE_MODE=fail")
	ts := newTestServer(t, testConfig(bin, nil))

	if status, _, _ := get(t, ts, "/scrape?url=https://example.com"); status != http.StatusInternalServerError {
		t.Fatal("scrape should fail")
	}
	status, payload, _ := get(t, ts, "/health")
	if status != http.StatusOK {
		t.Fatalf("a ready engine should stay healthy, got %d: %v", status, payload)
	}
	if payload["scrapes_failed"] != float64(1) {
		t.Fatalf("expected scrapes_failed 1, got %v", payload["scrapes_failed"])
	}
	if payload["consecutive_failures"] != float64(1) {
		t.Fatalf("expected consecutive_failures 1, got %v", payload["consecutive_failures"])
	}
	if payload["last_error"] == "" {
		t.Fatalf("expected last_error to be set: %v", payload)
	}
}

func TestHomeDescribesContract(t *testing.T) {
	bin, _ := fakeEngine(t)
	ts := newTestServer(t, testConfig(bin, nil))

	status, payload, _ := get(t, ts, "/")
	if status != http.StatusOK || payload["endpoint"] != "/scrape" {
		t.Fatalf("unexpected home payload: %v", payload)
	}
}

func TestGateSerialization(t *testing.T) {
	g := newGate(1, 5)
	if err := g.acquire(time.Second); err != nil {
		t.Fatalf("first acquire should pass: %v", err)
	}
	if err := g.acquire(50 * time.Millisecond); err == nil {
		t.Fatal("a short wait should time out while the slot is held")
	}
	g.release()
	if err := g.acquire(time.Second); err != nil {
		t.Fatalf("acquire after release should pass: %v", err)
	}
	g.release()
}

func TestGateFullQueueRejectedImmediately(t *testing.T) {
	g := newGate(1, 0)
	if err := g.acquire(time.Second); err != nil {
		t.Fatalf("first acquire should pass: %v", err)
	}
	defer g.release()
	if err := g.acquire(time.Second); !strings.Contains(err.Error(), "queue is full") {
		t.Fatalf("a full queue should be rejected immediately, got: %v", err)
	}
}

func TestGateSnapshotCountsWaiters(t *testing.T) {
	g := newGate(1, 5)
	if err := g.acquire(time.Second); err != nil {
		t.Fatal(err)
	}

	waiterDone := make(chan error, 1)
	go func() {
		waiterDone <- g.acquire(5 * time.Second)
	}()

	deadline := time.Now().Add(2 * time.Second)
	for g.snapshot()["waiting"] == 0 && time.Now().Before(deadline) {
		time.Sleep(5 * time.Millisecond)
	}
	snapshot := g.snapshot()
	if snapshot["active"] != 1 || snapshot["waiting"] != 1 {
		t.Fatalf("expected one active and one waiting, got %v", snapshot)
	}

	// Hand the slot to the waiter, then account for both releases.
	g.release()
	if err := <-waiterDone; err != nil {
		t.Fatalf("waiter should get the slot: %v", err)
	}
	g.release()
}

func TestRunHealthcheck(t *testing.T) {
	healthy := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	t.Cleanup(healthy.Close)
	if code := runHealthcheck([]string{healthy.URL}); code != 0 {
		t.Fatalf("healthy endpoint should exit 0, got %d", code)
	}

	unhealthy := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusServiceUnavailable)
	}))
	t.Cleanup(unhealthy.Close)
	if code := runHealthcheck([]string{unhealthy.URL}); code != 1 {
		t.Fatalf("unhealthy endpoint should exit 1, got %d", code)
	}

	if code := runHealthcheck([]string{"http://127.0.0.1:1/health"}); code != 1 {
		t.Fatalf("unreachable endpoint should exit 1, got %d", code)
	}
	if code := runHealthcheck(nil); code != 2 {
		t.Fatalf("missing arguments should exit 2, got %d", code)
	}
}
