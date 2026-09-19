package middleware

import (
	"net/http"
	"sync"
	"time"

	"golang.org/x/time/rate"

	"ipmanlk/cnapi/pkg/httpx"
)

// RateLimiter is a per-client token bucket. It exists to keep a single noisy
// caller from consuming the API, not to shape normal traffic; the default
// allowance is far above what the app uses.
type RateLimiter struct {
	mu         sync.Mutex
	visitors   map[string]*visitor
	limit      rate.Limit
	burst      int
	trustProxy bool
}

type visitor struct {
	limiter  *rate.Limiter
	lastSeen time.Time
}

func NewRateLimiter(perMinute, burst int, trustProxy bool) *RateLimiter {
	return &RateLimiter{
		visitors:   make(map[string]*visitor),
		limit:      rate.Limit(float64(perMinute) / 60.0),
		burst:      burst,
		trustProxy: trustProxy,
	}
}

func (rl *RateLimiter) Middleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// Health checks come from the container runtime and must always pass.
		if r.URL.Path == "/health" {
			next.ServeHTTP(w, r)
			return
		}

		if !rl.limiterFor(clientIP(r, rl.trustProxy)).Allow() {
			w.Header().Set("Retry-After", "5")
			httpx.RespondError(w, http.StatusTooManyRequests, "rate limit exceeded")
			return
		}

		next.ServeHTTP(w, r)
	})
}

// maxVisitors bounds the tracked clients. Beyond it the least recently seen
// entry is dropped so a caller sending unique keys cannot grow the map without
// limit.
const maxVisitors = 10_000

func (rl *RateLimiter) limiterFor(key string) *rate.Limiter {
	rl.mu.Lock()
	defer rl.mu.Unlock()

	if entry, ok := rl.visitors[key]; ok {
		entry.lastSeen = time.Now()
		return entry.limiter
	}

	if len(rl.visitors) >= maxVisitors {
		rl.evictStaleLocked()
	}
	if len(rl.visitors) >= maxVisitors {
		rl.evictOldestLocked()
	}

	entry := &visitor{limiter: rate.NewLimiter(rl.limit, rl.burst), lastSeen: time.Now()}
	rl.visitors[key] = entry
	return entry.limiter
}

// evictStaleLocked drops entries that have not been seen for a while.
func (rl *RateLimiter) evictStaleLocked() {
	cutoff := time.Now().Add(-10 * time.Minute)
	for key, entry := range rl.visitors {
		if entry.lastSeen.Before(cutoff) {
			delete(rl.visitors, key)
		}
	}
}

// evictOldestLocked drops the single least recently seen entry, keeping the
// map at its cap even when every key is fresh.
func (rl *RateLimiter) evictOldestLocked() {
	var oldestKey string
	var oldest time.Time
	for key, entry := range rl.visitors {
		if oldestKey == "" || entry.lastSeen.Before(oldest) {
			oldestKey = key
			oldest = entry.lastSeen
		}
	}
	if oldestKey != "" {
		delete(rl.visitors, oldestKey)
	}
}
