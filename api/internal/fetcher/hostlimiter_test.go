package fetcher

import (
	"context"
	"sync"
	"testing"
	"time"
)

// TestHostLimiterCapsConcurrency checks that no more than the configured number
// of requests run against one host at once.
func TestHostLimiterCapsConcurrency(t *testing.T) {
	limiter := NewHostLimiter(HostLimiterOptions{MaxConcurrent: 2, MinSpacing: 0})

	var mu sync.Mutex
	active := 0
	maxActive := 0
	var wg sync.WaitGroup

	for i := 0; i < 8; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()

			release, err := limiter.Acquire(context.Background(), "example.com", 0)
			if err != nil {
				t.Errorf("acquire failed: %v", err)
				return
			}
			defer release()

			mu.Lock()
			active++
			if active > maxActive {
				maxActive = active
			}
			mu.Unlock()

			time.Sleep(5 * time.Millisecond)

			mu.Lock()
			active--
			mu.Unlock()
		}()
	}

	wg.Wait()

	if maxActive > 2 {
		t.Fatalf("expected at most 2 concurrent requests, saw %d", maxActive)
	}
}

// TestHostLimiterSpacesRequests checks that consecutive requests to one host
// are separated by at least the configured minimum spacing.
func TestHostLimiterSpacesRequests(t *testing.T) {
	limiter := NewHostLimiter(HostLimiterOptions{MaxConcurrent: 1, MinSpacing: 30 * time.Millisecond})

	releaseFirst, err := limiter.Acquire(context.Background(), "example.com", 0)
	if err != nil {
		t.Fatalf("first acquire failed: %v", err)
	}
	releaseFirst()

	start := time.Now()
	releaseSecond, err := limiter.Acquire(context.Background(), "example.com", 0)
	if err != nil {
		t.Fatalf("second acquire failed: %v", err)
	}
	releaseSecond()

	if elapsed := time.Since(start); elapsed < 30*time.Millisecond {
		t.Fatalf("expected at least the minimum spacing, waited %v", elapsed)
	}
}

// TestHostLimiterDoesNotBlockOtherHosts checks that one host's spacing does not
// delay a different host.
func TestHostLimiterDoesNotBlockOtherHosts(t *testing.T) {
	limiter := NewHostLimiter(HostLimiterOptions{MaxConcurrent: 1, MinSpacing: time.Second})

	releaseA, err := limiter.Acquire(context.Background(), "a.example.com", 0)
	if err != nil {
		t.Fatalf("acquire a failed: %v", err)
	}
	releaseA()

	start := time.Now()
	releaseB, err := limiter.Acquire(context.Background(), "b.example.com", 0)
	if err != nil {
		t.Fatalf("acquire b failed: %v", err)
	}
	releaseB()

	if elapsed := time.Since(start); elapsed >= time.Second {
		t.Fatalf("a different host should not inherit the first host's spacing, waited %v", elapsed)
	}
}
