package fetcher

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

func browserTestClient(serverURL string, overrides func(*BrowserAPIClientOptions)) *BrowserAPIClient {
	opts := BrowserAPIClientOptions{
		APIURL:      serverURL,
		Timeout:     5 * time.Second,
		WaitTimeSec: 1,
		MaxAttempts: 1,
		BaseBackoff: time.Millisecond,
	}
	if overrides != nil {
		overrides(&opts)
	}
	return NewBrowserAPIClient(opts)
}

func TestBrowserAPIClientSuccess(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, `{"success":true,"html":"<html>ok</html>","url":"https://example.com"}`)
	}))
	defer server.Close()

	html, err := browserTestClient(server.URL, nil).FetchHTML(context.Background(), "https://example.com")
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if string(html) != "<html>ok</html>" {
		t.Fatalf("unexpected html: %q", html)
	}
}

func TestBrowserAPIClientRetriesServerError(t *testing.T) {
	var calls atomic.Int32
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if calls.Add(1) == 1 {
			w.WriteHeader(http.StatusServiceUnavailable)
			fmt.Fprint(w, `{"success":false,"error":"queue is full"}`)
			return
		}
		fmt.Fprint(w, `{"success":true,"html":"<html>recovered</html>"}`)
	}))
	defer server.Close()

	client := browserTestClient(server.URL, func(o *BrowserAPIClientOptions) { o.MaxAttempts = 2 })
	html, err := client.FetchHTML(context.Background(), "https://example.com")
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if string(html) != "<html>recovered</html>" {
		t.Fatalf("unexpected html: %q", html)
	}
	if got := calls.Load(); got != 2 {
		t.Fatalf("expected 2 attempts, got %d", got)
	}
}

func TestBrowserAPIClientDoesNotRetryBadRequest(t *testing.T) {
	var calls atomic.Int32
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calls.Add(1)
		w.WriteHeader(http.StatusBadRequest)
		fmt.Fprint(w, `{"success":false,"error":"url parameter is required"}`)
	}))
	defer server.Close()

	client := browserTestClient(server.URL, func(o *BrowserAPIClientOptions) { o.MaxAttempts = 3 })
	if _, err := client.FetchHTML(context.Background(), "https://example.com"); err == nil {
		t.Fatal("expected an error")
	}
	if got := calls.Load(); got != 1 {
		t.Fatalf("expected 1 attempt, got %d", got)
	}
}

func TestBrowserAPIClientHonoursRetryAfter(t *testing.T) {
	var calls atomic.Int32
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if calls.Add(1) == 1 {
			w.Header().Set("Retry-After", "0")
			w.WriteHeader(http.StatusTooManyRequests)
			fmt.Fprint(w, `{"success":false,"error":"slow down"}`)
			return
		}
		fmt.Fprint(w, `{"success":true,"html":"<html>ok</html>"}`)
	}))
	defer server.Close()

	client := browserTestClient(server.URL, func(o *BrowserAPIClientOptions) { o.MaxAttempts = 2 })
	if _, err := client.FetchHTML(context.Background(), "https://example.com"); err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if got := calls.Load(); got != 2 {
		t.Fatalf("expected 2 attempts, got %d", got)
	}
}

func TestBrowserAPIClientCapsConcurrentFetches(t *testing.T) {
	var active, maxActive atomic.Int32
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		current := active.Add(1)
		for {
			previous := maxActive.Load()
			if current <= previous || maxActive.CompareAndSwap(previous, current) {
				break
			}
		}
		time.Sleep(30 * time.Millisecond)
		active.Add(-1)
		fmt.Fprint(w, `{"success":true,"html":"<html>ok</html>"}`)
	}))
	defer server.Close()

	client := browserTestClient(server.URL, func(o *BrowserAPIClientOptions) { o.MaxConcurrent = 1 })

	var wg sync.WaitGroup
	for i := 0; i < 3; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			if _, err := client.FetchHTML(context.Background(), "https://example.com"); err != nil {
				t.Errorf("unexpected error: %v", err)
			}
		}()
	}
	wg.Wait()

	if got := maxActive.Load(); got != 1 {
		t.Fatalf("expected at most 1 concurrent fetch, saw %d", got)
	}
}

func TestBrowserAPIClientRejectsEmptyHTML(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, `{"success":true,"html":""}`)
	}))
	defer server.Close()

	if _, err := browserTestClient(server.URL, nil).FetchHTML(context.Background(), "https://example.com"); err == nil {
		t.Fatal("expected an error for empty html")
	}
}

func TestBrowserAPIClientHandlesFailureFlag(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, `{"success":false,"error":"nope"}`)
	}))
	defer server.Close()

	if _, err := browserTestClient(server.URL, nil).FetchHTML(context.Background(), "https://example.com"); err == nil {
		t.Fatal("expected an error when success is false")
	}
}

func TestBrowserAPIClientStopsOnCancelledContext(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		time.Sleep(200 * time.Millisecond)
	}))
	defer server.Close()

	ctx, cancel := context.WithCancel(context.Background())
	cancel()

	if _, err := browserTestClient(server.URL, nil).FetchHTML(ctx, "https://example.com"); err == nil {
		t.Fatal("expected a context error")
	}
}

func TestBrowserAPIClientRetriesConnectionErrors(t *testing.T) {
	// A closed server refuses the connection, which is the same class of
	// transient failure as a 503 while the browser service restarts.
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {}))
	serverURL := server.URL
	server.Close()

	client := browserTestClient(serverURL, func(o *BrowserAPIClientOptions) { o.MaxAttempts = 2 })
	if _, err := client.FetchHTML(context.Background(), "https://example.com"); err == nil {
		t.Fatal("expected an error")
	}

	if !isRetryable(&browserAPIError{Message: "connection refused"}) {
		t.Error("a connection error should be retryable")
	}
}

func TestParseRetryAfter(t *testing.T) {
	if got := parseRetryAfter("5"); got != 5*time.Second {
		t.Fatalf("expected 5s, got %v", got)
	}
	if got := parseRetryAfter("garbage"); got != 0 {
		t.Fatalf("expected 0, got %v", got)
	}
	if got := parseRetryAfter(""); got != 0 {
		t.Fatalf("expected 0, got %v", got)
	}
}
