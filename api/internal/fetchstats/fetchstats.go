// Package fetchstats holds process-wide counters for outbound scraping
// requests. The scheduler reports a snapshot in its run summary so operators
// can see how much bandwidth conditional requests saved.
package fetchstats

import "sync/atomic"

// Counters are safe for concurrent use. One instance is shared by the HTTP
// fetcher and the scheduler.
type Counters struct {
	requests      atomic.Int64
	notModified   atomic.Int64
	robotsBlocked atomic.Int64
	bytesIn       atomic.Int64
}

// Snapshot is a consistent read of the counters at one moment.
type Snapshot struct {
	Requests      int64
	NotModified   int64
	RobotsBlocked int64
	BytesIn       int64
}

// New returns a counters set ready for use.
func New() *Counters { return &Counters{} }

// Request counts one outbound HTTP request that was sent.
func (c *Counters) Request() { c.requests.Add(1) }

// NotModified counts a feed response answered with 304, where no body was
// transferred.
func (c *Counters) NotModified() { c.notModified.Add(1) }

// RobotsBlocked counts a request that robots.txt forbade.
func (c *Counters) RobotsBlocked() { c.robotsBlocked.Add(1) }

// AddBytes records the size of a response body that was read.
func (c *Counters) AddBytes(n int64) { c.bytesIn.Add(n) }

// Snapshot reads all counters.
func (c *Counters) Snapshot() Snapshot {
	return Snapshot{
		Requests:      c.requests.Load(),
		NotModified:   c.notModified.Load(),
		RobotsBlocked: c.robotsBlocked.Load(),
		BytesIn:       c.bytesIn.Load(),
	}
}
