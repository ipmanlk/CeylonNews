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

	"ipmanlk/cnapi/internal/fetchstats"
	"ipmanlk/cnapi/internal/model"
)

// fakeFeedState stores feed validators in memory for the conditional-get tests.
type fakeFeedState struct {
	mu     sync.Mutex
	states map[string]model.FeedState
}

func newFakeFeedState() *fakeFeedState {
	return &fakeFeedState{states: map[string]model.FeedState{}}
}

func (f *fakeFeedState) GetFeedState(_ context.Context, url string) (*model.FeedState, error) {
	f.mu.Lock()
	defer f.mu.Unlock()

	state, ok := f.states[url]
	if !ok {
		return nil, nil
	}
	return &state, nil
}

func (f *fakeFeedState) UpsertFeedState(_ context.Context, state model.FeedState) error {
	f.mu.Lock()
	defer f.mu.Unlock()

	f.states[state.URL] = state
	return nil
}

// TestFetchFeedRevalidatesWithConditionalGet checks that the second request
// carries the stored validator, that a 304 returns no body, and that the
// conditional-GET counter records the hit.
func TestFetchFeedRevalidatesWithConditionalGet(t *testing.T) {
	store := newFakeFeedState()
	stats := fetchstats.New()

	var feedRequests int64
	var sawIfNoneMatch int64

	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/robots.txt" {
			http.NotFound(w, r)
			return
		}

		atomic.AddInt64(&feedRequests, 1)
		if r.Header.Get("If-None-Match") == `"v1"` {
			atomic.StoreInt64(&sawIfNoneMatch, 1)
			w.Header().Set("ETag", `"v1"`)
			w.WriteHeader(http.StatusNotModified)
			return
		}

		w.Header().Set("Content-Type", "application/rss+xml")
		w.Header().Set("ETag", `"v1"`)
		fmt.Fprint(w, "<rss><channel></channel></rss>")
	}))
	defer server.Close()

	client := NewHTTPClientWithOptions(HTTPClientOptions{
		Timeout:               5 * time.Second,
		FeedState:             store,
		Stats:                 stats,
		Retry:                 RetryPolicy{MaxAttempts: 1},
		Limiter:               NewHostLimiter(HostLimiterOptions{MaxConcurrent: 1, MinSpacing: 0}),
		AllowPrivateAddresses: true,
	})

	body, notModified, err := client.FetchFeed(context.Background(), server.URL+"/feed.xml")
	if err != nil {
		t.Fatalf("first fetch failed: %v", err)
	}
	if notModified || len(body) == 0 {
		t.Fatalf("expected a body on the first fetch, got notModified=%v body=%d bytes", notModified, len(body))
	}

	state, err := store.GetFeedState(context.Background(), server.URL+"/feed.xml")
	if err != nil {
		t.Fatalf("failed to read stored feed state: %v", err)
	}
	if state == nil || state.ETag != `"v1"` {
		t.Fatalf("expected the ETag to be stored, got %+v", state)
	}

	body, notModified, err = client.FetchFeed(context.Background(), server.URL+"/feed.xml")
	if err != nil {
		t.Fatalf("second fetch failed: %v", err)
	}
	if !notModified {
		t.Fatal("expected the second fetch to report not modified")
	}
	if len(body) != 0 {
		t.Fatalf("expected no body on a 304, got %d bytes", len(body))
	}
	if atomic.LoadInt64(&sawIfNoneMatch) == 0 {
		t.Error("expected If-None-Match to be sent on revalidation")
	}
	if got := atomic.LoadInt64(&feedRequests); got != 2 {
		t.Errorf("expected 2 feed requests, got %d", got)
	}
	if snapshot := stats.Snapshot(); snapshot.NotModified != 1 {
		t.Errorf("expected 1 conditional-GET hit in the counters, got %d", snapshot.NotModified)
	}
}

// TestFetchFeedTreatsMissingContentTypeAsAnonymous checks that a feed with no
// Content-Type header is still accepted when its bytes look like XML.
func TestFetchFeedTreatsMissingContentTypeAsAnonymous(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header()["Content-Type"] = nil
		fmt.Fprint(w, "<rss><channel></channel></rss>")
	}))
	defer server.Close()

	client := NewHTTPClientWithOptions(HTTPClientOptions{
		Timeout:               5 * time.Second,
		Retry:                 RetryPolicy{MaxAttempts: 1},
		Limiter:               NewHostLimiter(HostLimiterOptions{MaxConcurrent: 1, MinSpacing: 0}),
		AllowPrivateAddresses: true,
	})

	body, notModified, err := client.FetchFeed(context.Background(), server.URL+"/feed")
	if err != nil {
		t.Fatalf("fetch failed: %v", err)
	}
	if notModified || len(body) == 0 {
		t.Fatalf("expected a body, got notModified=%v body=%d bytes", notModified, len(body))
	}
}
