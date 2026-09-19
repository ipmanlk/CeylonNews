package fetcher

import (
	"context"
	"net/url"
	"sync"
	"time"
)

// DefaultHostMaxConcurrent and DefaultHostMinSpacing are the conservative
// defaults the limiter falls back to when options leave them unset.
const (
	DefaultHostMaxConcurrent = 2
	DefaultHostMinSpacing    = 250 * time.Millisecond
)

// HostLimiterOptions configures the shared per-host throttle.
type HostLimiterOptions struct {
	MaxConcurrent int
	MinSpacing    time.Duration
}

// HostLimiter caps how many requests run against one host at once and keeps a
// minimum gap between requests to that host. Discovery and article fetches
// share one limiter so a source with several languages cannot burst.
type HostLimiter struct {
	maxConcurrent int
	minSpacing    time.Duration
	mu            sync.Mutex
	hosts         map[string]*hostState
}

type hostState struct {
	slots chan struct{}
	mu    sync.Mutex
	next  time.Time
}

// NewHostLimiter builds a limiter. Values below one concurrency and below zero
// spacing fall back to the defaults.
func NewHostLimiter(opts HostLimiterOptions) *HostLimiter {
	maxConcurrent := opts.MaxConcurrent
	if maxConcurrent < 1 {
		maxConcurrent = DefaultHostMaxConcurrent
	}
	minSpacing := opts.MinSpacing
	if minSpacing < 0 {
		minSpacing = DefaultHostMinSpacing
	}

	return &HostLimiter{
		maxConcurrent: maxConcurrent,
		minSpacing:    minSpacing,
		hosts:         map[string]*hostState{},
	}
}

// Acquire reserves a slot for host and, once a slot is free, waits until the
// host's minimum spacing has elapsed. The returned function releases the slot.
// A larger per-request spacing, such as a crawl delay, overrides the default.
func (l *HostLimiter) Acquire(ctx context.Context, host string, minSpacing time.Duration) (func(), error) {
	state := l.stateFor(host)

	select {
	case state.slots <- struct{}{}:
	case <-ctx.Done():
		return nil, ctx.Err()
	}

	spacing := l.minSpacing
	if minSpacing > spacing {
		spacing = minSpacing
	}
	if spacing > 0 {
		state.mu.Lock()
		wait := time.Until(state.next)
		if wait > 0 {
			timer := time.NewTimer(wait)
			select {
			case <-timer.C:
			case <-ctx.Done():
				timer.Stop()
				state.mu.Unlock()
				<-state.slots
				return nil, ctx.Err()
			}
		}
		state.next = time.Now().Add(spacing)
		state.mu.Unlock()
	}

	return func() { <-state.slots }, nil
}

func (l *HostLimiter) stateFor(host string) *hostState {
	l.mu.Lock()
	defer l.mu.Unlock()

	state, ok := l.hosts[host]
	if !ok {
		state = &hostState{slots: make(chan struct{}, l.maxConcurrent)}
		l.hosts[host] = state
	}
	return state
}

// hostOfURL returns the host (including a non-default port) of a URL, or an
// empty string when the URL cannot be parsed.
func hostOfURL(rawURL string) string {
	parsed, err := url.Parse(rawURL)
	if err != nil {
		return ""
	}
	return parsed.Host
}
