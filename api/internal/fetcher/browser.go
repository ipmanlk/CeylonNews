package fetcher

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"math/rand"
	"net/http"
	"net/url"
	"strconv"
	"time"

	"github.com/PuerkitoBio/goquery"
)

// maxBrowserResponseBytes caps how much of a browser response is read. Pages
// are normally well under a megabyte; the limit is here so a hostile or broken
// page cannot exhaust memory.
const maxBrowserResponseBytes = 16 << 20

// BrowserAPIClientOptions configures the headless-browser fetch client.
type BrowserAPIClientOptions struct {
	APIURL        string
	Timeout       time.Duration
	WaitTimeSec   int
	MaxConcurrent int
	MaxAttempts   int
	BaseBackoff   time.Duration
}

// BrowserAPIClient fetches pages via an external headless browser API service.
//
// The browser service is the expensive part of the pipeline, so this client
// also acts as the last-resort throttle: it will never run more than
// MaxConcurrent fetches at once, even if its callers are more aggressive, and
// it retries transient failures with backoff.
type BrowserAPIClient struct {
	apiURL      string
	client      *http.Client
	waitTimeSec int
	maxAttempts int
	baseBackoff time.Duration
	slots       chan struct{}
}

type browserAPIResponse struct {
	Success bool   `json:"success"`
	HTML    string `json:"html"`
	URL     string `json:"url"`
	Error   string `json:"error,omitempty"`
}

// browserAPIError carries the response status and any Retry-After hint so the
// retry loop can decide whether another attempt is worthwhile.
type browserAPIError struct {
	StatusCode int
	RetryAfter time.Duration
	Message    string
}

func (e *browserAPIError) Error() string {
	if e.StatusCode == 0 {
		return e.Message
	}
	return fmt.Sprintf("%s (status %d)", e.Message, e.StatusCode)
}

func NewBrowserAPIClient(opts BrowserAPIClientOptions) *BrowserAPIClient {
	maxConcurrent := opts.MaxConcurrent
	if maxConcurrent < 1 {
		maxConcurrent = 1
	}

	maxAttempts := opts.MaxAttempts
	if maxAttempts < 1 {
		maxAttempts = 1
	}

	baseBackoff := opts.BaseBackoff
	if baseBackoff <= 0 {
		baseBackoff = 500 * time.Millisecond
	}

	return &BrowserAPIClient{
		apiURL:      opts.APIURL,
		client:      &http.Client{Timeout: opts.Timeout},
		waitTimeSec: opts.WaitTimeSec,
		maxAttempts: maxAttempts,
		baseBackoff: baseBackoff,
		slots:       make(chan struct{}, maxConcurrent),
	}
}

func (b *BrowserAPIClient) FetchHTML(ctx context.Context, targetURL string) ([]byte, error) {
	if err := b.acquireSlot(ctx); err != nil {
		return nil, err
	}
	defer b.releaseSlot()

	var lastErr error
	for attempt := 1; attempt <= b.maxAttempts; attempt++ {
		html, err := b.fetchOnce(ctx, targetURL)
		if err == nil {
			return html, nil
		}
		lastErr = err

		if attempt == b.maxAttempts || !isRetryable(err) {
			break
		}

		delay := b.backoffFor(attempt, err)
		slog.Warn("retrying browser fetch",
			"url", targetURL,
			"attempt", attempt,
			"delay", delay.Round(time.Millisecond),
			"error", err,
		)

		select {
		case <-time.After(delay):
		case <-ctx.Done():
			return nil, ctx.Err()
		}
	}

	return nil, lastErr
}

func (b *BrowserAPIClient) acquireSlot(ctx context.Context) error {
	select {
	case b.slots <- struct{}{}:
		return nil
	case <-ctx.Done():
		return ctx.Err()
	}
}

func (b *BrowserAPIClient) releaseSlot() {
	<-b.slots
}

func (b *BrowserAPIClient) backoffFor(attempt int, err error) time.Duration {
	var apiErr *browserAPIError
	if errors.As(err, &apiErr) && apiErr.RetryAfter > 0 {
		return apiErr.RetryAfter
	}

	// Exponential backoff with jitter so retries from several workers do not
	// line up on the browser service at the same moment.
	delay := b.baseBackoff * time.Duration(1<<(attempt-1))
	if delay > 10*time.Second {
		delay = 10 * time.Second
	}
	return delay + time.Duration(rand.Int63n(int64(delay/2+1)))
}

func (b *BrowserAPIClient) fetchOnce(ctx context.Context, targetURL string) ([]byte, error) {
	params := url.Values{}
	params.Set("url", targetURL)
	params.Set("wait_time", strconv.Itoa(b.waitTimeSec))
	requestURL := b.apiURL + "/scrape?" + params.Encode()

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, requestURL, nil)
	if err != nil {
		return nil, fmt.Errorf("failed to create request for browser API: %w", err)
	}

	resp, err := b.client.Do(req)
	if err != nil {
		return nil, &browserAPIError{Message: fmt.Sprintf("failed to call browser API for %s: %v", targetURL, err)}
	}
	defer resp.Body.Close()

	body, err := io.ReadAll(io.LimitReader(resp.Body, maxBrowserResponseBytes))
	if err != nil {
		return nil, fmt.Errorf("failed to read browser API response: %w", err)
	}

	if resp.StatusCode != http.StatusOK {
		return nil, &browserAPIError{
			StatusCode: resp.StatusCode,
			RetryAfter: parseRetryAfter(resp.Header.Get("Retry-After")),
			Message:    fmt.Sprintf("browser API returned %d for %s: %s", resp.StatusCode, targetURL, summarise(body)),
		}
	}

	var apiResp browserAPIResponse
	if err := json.Unmarshal(body, &apiResp); err != nil {
		return nil, fmt.Errorf("failed to parse browser API response: %w", err)
	}

	if !apiResp.Success {
		return nil, &browserAPIError{StatusCode: resp.StatusCode, Message: fmt.Sprintf("browser API failed for %s: %s", targetURL, apiResp.Error)}
	}

	if apiResp.HTML == "" {
		return nil, fmt.Errorf("empty HTML response from browser API for %s", targetURL)
	}

	return []byte(apiResp.HTML), nil
}

func (b *BrowserAPIClient) FetchHTMLDoc(ctx context.Context, targetURL string) (*goquery.Document, error) {
	html, err := b.FetchHTML(ctx, targetURL)
	if err != nil {
		return nil, err
	}

	doc, err := goquery.NewDocumentFromReader(bytes.NewReader(html))
	if err != nil {
		return nil, fmt.Errorf("failed to parse HTML from browser API for %s: %w", targetURL, err)
	}

	return doc, nil
}

// isRetryable reports whether another attempt could plausibly succeed. A
// missing URL or a bad request will fail the same way forever; a connection
// error or a 429/5xx may not.
func isRetryable(err error) bool {
	var apiErr *browserAPIError
	if errors.As(err, &apiErr) {
		// Status 0 means the request never got an answer, so the service was
		// probably restarting or momentarily unreachable.
		if apiErr.StatusCode == 0 {
			return true
		}

		switch apiErr.StatusCode {
		case http.StatusTooManyRequests, http.StatusBadGateway, http.StatusServiceUnavailable, http.StatusGatewayTimeout:
			return true
		}
		return apiErr.StatusCode >= 500
	}
	return false
}

// summarise keeps error bodies short in logs and errors.
func summarise(body []byte) string {
	const limit = 200
	if len(body) > limit {
		return string(body[:limit]) + "..."
	}
	return string(body)
}
