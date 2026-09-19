// Package fetchpolicy carries the per-source settings the network layer needs
// on the request context. The scraper sets them; the fetcher reads them.
package fetchpolicy

import (
	"context"
	"errors"
	"time"
)

// Policy is the fetch configuration for one source language.
type Policy struct {
	// Language is the target locale used for the Accept-Language header.
	Language string
	// IgnoreRobots turns off robots.txt checks for a source that has been
	// granted permission to crawl.
	IgnoreRobots bool
	// CrawlDelay overrides the delay read from robots.txt.
	CrawlDelay time.Duration
}

type contextKey struct{}

// With returns a context carrying the fetch policy.
func With(ctx context.Context, policy Policy) context.Context {
	return context.WithValue(ctx, contextKey{}, policy)
}

// From reads the fetch policy, returning a zero policy when none was set.
func From(ctx context.Context) Policy {
	policy, _ := ctx.Value(contextKey{}).(Policy)
	return policy
}

// ErrRobotsDisallowed reports that robots.txt forbids fetching a URL.
var ErrRobotsDisallowed = errors.New("robots.txt disallows this request")
