package fetcher

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/fetchpolicy"
)

func cacheTestClient() *HTTPClient {
	return NewHTTPClientWithOptions(HTTPClientOptions{
		Timeout:               2 * time.Second,
		Retry:                 RetryPolicy{MaxAttempts: 1},
		AllowPrivateAddresses: true,
	})
}

func TestRobotsCacheAllowsWhenRobotsIsMissing(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(http.NotFound))
	defer server.Close()

	cache := NewRobotsCache(cacheTestClient(), time.Hour)

	allowed, _, err := cache.Allowed(context.Background(), server.URL+"/story", false)
	if err != nil {
		t.Fatalf("a missing robots.txt must not be an error: %v", err)
	}
	if !allowed {
		t.Fatal("a missing robots.txt must allow the request")
	}
}

func TestRobotsCacheAllowsAndRemembersAFailure(t *testing.T) {
	hits := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hits++
		w.WriteHeader(http.StatusServiceUnavailable)
	}))
	defer server.Close()

	cache := NewRobotsCache(cacheTestClient(), time.Hour)

	for i := 0; i < 3; i++ {
		allowed, _, _ := cache.Allowed(context.Background(), server.URL+"/story", false)
		if !allowed {
			t.Fatal("a failed robots.txt fetch must allow the request")
		}
	}

	if hits != 1 {
		t.Fatalf("expected the failure to be remembered, got %d robots.txt fetches", hits)
	}
}

func TestRobotsRedirectHonoursIgnoreRobots(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/robots.txt":
			w.Header().Set("Content-Type", "text/plain")
			_, _ = w.Write([]byte("User-agent: *\nDisallow: /blocked\n"))
		case "/start":
			http.Redirect(w, r, "/blocked", http.StatusFound)
		case "/blocked":
			w.Header().Set("Content-Type", "text/html")
			_, _ = w.Write([]byte("<html><body>reached</body></html>"))
		default:
			http.NotFound(w, r)
		}
	}))
	defer server.Close()

	client := cacheTestClient()
	strict, cancelStrict := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancelStrict()
	if _, err := client.FetchHTML(strict, server.URL+"/start"); err == nil {
		t.Fatal("expected the redirect target to be refused while robots is enforced")
	}

	relaxed, cancelRelaxed := context.WithTimeout(
		fetchpolicy.With(context.Background(), fetchpolicy.Policy{IgnoreRobots: true}),
		3*time.Second,
	)
	defer cancelRelaxed()
	if _, err := client.FetchHTML(relaxed, server.URL+"/start"); err != nil {
		t.Fatalf("expected the redirect target to be allowed when robots is off: %v", err)
	}
}

func TestRobotsRedirectToAnotherPathDoesNotRecurse(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/robots.txt":
			http.Redirect(w, r, "/welcome", http.StatusFound)
		case "/welcome":
			w.Header().Set("Content-Type", "text/html")
			_, _ = w.Write([]byte("<html><body>welcome</body></html>"))
		default:
			http.NotFound(w, r)
		}
	}))
	defer server.Close()

	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()

	body, err := cacheTestClient().FetchHTML(ctx, server.URL+"/welcome")
	if err != nil {
		t.Fatalf("a robots.txt redirect must not recurse or block: %v", err)
	}
	if !strings.Contains(string(body), "welcome") {
		t.Fatalf("unexpected body: %s", body)
	}
}
