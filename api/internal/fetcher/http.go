package fetcher

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"log/slog"
	"mime"
	"net"
	"net/http"
	"strings"
	"time"

	"ipmanlk/cnapi/internal/fetchpolicy"
	"ipmanlk/cnapi/internal/fetchstats"
	"ipmanlk/cnapi/internal/model"

	"github.com/PuerkitoBio/goquery"
)

// Response byte caps keep a hostile or broken server from exhausting memory.
const (
	maxHTMLBytes = 5 << 20
	maxFeedBytes = 512 << 10
)

const (
	acceptHTML = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
	acceptFeed = "application/rss+xml,application/atom+xml,application/xml,text/xml;q=0.9,*/*;q=0.8"
)

// defaultCrawlerUserAgent identifies the crawler when no contact URL is
// configured.
const defaultCrawlerUserAgent = "CeylonNewsBot/1.0"

// FeedStateStore persists the validators a feed hands out so the next poll can
// send a conditional request.
type FeedStateStore interface {
	GetFeedState(ctx context.Context, url string) (*model.FeedState, error)
	UpsertFeedState(ctx context.Context, state model.FeedState) error
}

// HTTPClientOptions configures the plain-HTTP fetch client.
type HTTPClientOptions struct {
	Timeout   time.Duration
	UserAgent string
	Retry     RetryPolicy
	Limiter   *HostLimiter
	FeedState FeedStateStore
	Stats     *fetchstats.Counters
	// AllowPrivateAddresses turns off the public-address guard. It exists so a
	// test can reach a loopback server; production leaves it false.
	AllowPrivateAddresses bool
}

// HTTPClient fetches pages and feeds over plain HTTP. It identifies itself
// honestly, honours robots.txt, keeps a minimum gap between requests to one
// host, retries transient failures and caps response bodies.
type HTTPClient struct {
	client       *http.Client
	userAgent    string
	retry        RetryPolicy
	limiter      *HostLimiter
	robots       *RobotsCache
	feedState    FeedStateStore
	stats        *fetchstats.Counters
	allowPrivate bool
}

type responseKind int

const (
	kindRaw responseKind = iota
	kindHTML
	kindFeed
)

// fetchResult is the outcome of one HTTP request after validation.
type fetchResult struct {
	body         []byte
	statusCode   int
	notModified  bool
	etag         string
	lastModified string
}

// BuildCrawlerUserAgent returns the identity presented to publishers. The
// contact URL is included so an operator can be reached about crawl traffic.
func BuildCrawlerUserAgent(contactURL string) string {
	contactURL = strings.TrimSpace(contactURL)
	if contactURL == "" {
		return defaultCrawlerUserAgent
	}
	return defaultCrawlerUserAgent + " (+" + contactURL + ")"
}

// NewHTTPClient builds a client with the default retry, limiter and robots
// settings. It is kept for callers that do not need to tune the pipeline.
func NewHTTPClient(timeout time.Duration) *HTTPClient {
	return NewHTTPClientWithOptions(HTTPClientOptions{Timeout: timeout})
}

// NewHTTPClientWithOptions builds a client and arms its robots cache.
func NewHTTPClientWithOptions(opts HTTPClientOptions) *HTTPClient {
	userAgent := strings.TrimSpace(opts.UserAgent)
	if userAgent == "" {
		userAgent = defaultCrawlerUserAgent
	}
	retry := opts.Retry
	if retry.MaxAttempts < 1 {
		retry = DefaultRetryPolicy()
	}
	limiter := opts.Limiter
	if limiter == nil {
		limiter = NewHostLimiter(HostLimiterOptions{})
	}

	client := &HTTPClient{
		client:       &http.Client{Timeout: opts.Timeout, Transport: guardedTransport(opts)},
		userAgent:    userAgent,
		retry:        retry,
		limiter:      limiter,
		feedState:    opts.FeedState,
		stats:        opts.Stats,
		allowPrivate: opts.AllowPrivateAddresses,
	}
	client.robots = NewRobotsCache(client, robotsCacheTTL)
	client.client.CheckRedirect = client.redirectGuard
	return client
}

// redirectGuard applies robots.txt to a redirect target before the request is
// followed. Redirects to a different host would otherwise bypass the check
// applied to the original URL. A robots.txt request is exempt so this cannot
// recurse.
func (h *HTTPClient) redirectGuard(req *http.Request, via []*http.Request) error {
	if len(via) >= 10 {
		return fmt.Errorf("stopped after 10 redirects")
	}
	if h.robots == nil || strings.HasSuffix(req.URL.Path, "/robots.txt") {
		return nil
	}
	for _, previous := range via {
		if strings.HasSuffix(previous.URL.Path, "/robots.txt") {
			// A robots.txt fetch is never subject to a robots check, so following
			// its redirects must not re-enter the cache for the same host.
			return nil
		}
	}

	policy := fetchpolicy.From(req.Context())
	allowed, _, err := h.robots.Allowed(req.Context(), req.URL.String(), policy.IgnoreRobots)
	if err != nil {
		slog.Debug("robots.txt unavailable for redirect target, proceeding",
			"url", req.URL.String(), "error", err)
		return nil
	}
	if !allowed {
		return fmt.Errorf("redirect to %s: %w", req.URL.String(), fetchpolicy.ErrRobotsDisallowed)
	}
	return nil
}

// guardedTransport clones the default transport and replaces its dialer with
// one that refuses non-public addresses.
func guardedTransport(opts HTTPClientOptions) *http.Transport {
	transport := http.DefaultTransport.(*http.Transport).Clone()
	dialer := &net.Dialer{Timeout: opts.Timeout, KeepAlive: 30 * time.Second}
	transport.DialContext = guardDialContext(dialer, opts.AllowPrivateAddresses)
	return transport
}

// FetchHTML downloads a page and returns its body.
func (h *HTTPClient) FetchHTML(ctx context.Context, url string) ([]byte, error) {
	result, err := h.fetch(ctx, url, acceptHTML, kindHTML, nil, maxHTMLBytes)
	if err != nil {
		return nil, err
	}
	return result.body, nil
}

// FetchHTMLDoc downloads and parses a page.
func (h *HTTPClient) FetchHTMLDoc(ctx context.Context, url string) (*goquery.Document, error) {
	html, err := h.FetchHTML(ctx, url)
	if err != nil {
		return nil, err
	}

	doc, err := goquery.NewDocumentFromReader(bytes.NewReader(html))
	if err != nil {
		return nil, fmt.Errorf("failed to parse HTML from %s: %w", url, err)
	}
	return doc, nil
}

// FetchFeed downloads a feed. When the server answers 304 the body is empty and
// notModified is true; no article fetches follow and no bytes were transferred.
func (h *HTTPClient) FetchFeed(ctx context.Context, url string) ([]byte, bool, error) {
	var state *model.FeedState
	if h.feedState != nil {
		stored, err := h.feedState.GetFeedState(ctx, url)
		if err != nil {
			slog.Warn("failed to read feed state", "url", url, "error", err)
		} else {
			state = stored
		}
	}

	result, err := h.fetch(ctx, url, acceptFeed, kindFeed, state, maxFeedBytes)
	if err != nil {
		return nil, false, err
	}
	if result.notModified {
		if h.stats != nil {
			h.stats.NotModified()
		}
		return nil, true, nil
	}

	if h.feedState != nil && (result.etag != "" || result.lastModified != "") {
		stored := model.FeedState{
			URL:             url,
			ETag:            result.etag,
			LastModified:    result.lastModified,
			UpdatedAtMillis: time.Now().UTC().UnixMilli(),
		}
		if err := h.feedState.UpsertFeedState(ctx, stored); err != nil {
			slog.Warn("failed to store feed state", "url", url, "error", err)
		}
	}

	return result.body, false, nil
}

// fetchBytesDirect fetches a small text resource without a robots check. The
// robots cache uses it to retrieve robots.txt itself.
func (h *HTTPClient) fetchBytesDirect(ctx context.Context, url, accept string) ([]byte, int, error) {
	result, err := h.performRequest(ctx, url, accept, kindRaw, nil, maxHTMLBytes, 0)
	if err != nil {
		return nil, 0, err
	}
	return result.body, result.statusCode, nil
}

// fetch runs the robots check, then the request under the host limiter.
func (h *HTTPClient) fetch(ctx context.Context, url, accept string, kind responseKind, conditional *model.FeedState, maxBytes int64) (fetchResult, error) {
	spacing, err := h.robotsSpacing(ctx, url)
	if err != nil {
		return fetchResult{}, err
	}

	return h.performRequest(ctx, url, accept, kind, conditional, maxBytes, spacing)
}

// RespectPoliteness applies the robots.txt decision and the per-host spacing
// limiter for a URL that another transport, such as the browser service, will
// fetch. The returned release must run once the request finishes.
func (h *HTTPClient) RespectPoliteness(ctx context.Context, url string) (func(), error) {
	if err := checkPublicURL(ctx, url, h.allowPrivate); err != nil {
		return nil, err
	}
	spacing, err := h.robotsSpacing(ctx, url)
	if err != nil {
		return nil, err
	}
	release, err := h.limiter.Acquire(ctx, hostOfURL(url), spacing)
	if err != nil {
		return nil, err
	}
	return release, nil
}

// robotsSpacing consults robots.txt and returns how long to wait between
// requests to the URL's host.
func (h *HTTPClient) robotsSpacing(ctx context.Context, url string) (time.Duration, error) {
	policy := fetchpolicy.From(ctx)
	spacing := policy.CrawlDelay
	if h.robots != nil && !policy.IgnoreRobots {
		allowed, crawlDelay, err := h.robots.Allowed(ctx, url, false)
		if err != nil {
			slog.Debug("robots.txt unavailable, proceeding", "url", url, "error", err)
		}
		if !allowed {
			if h.stats != nil {
				h.stats.RobotsBlocked()
			}
			return 0, fmt.Errorf("fetching %s: %w", url, fetchpolicy.ErrRobotsDisallowed)
		}
		if spacing == 0 {
			spacing = crawlDelay
		}
	}
	return spacing, nil
}

// performRequest runs one request under the host limiter and retry policy,
// validating the response before returning it.
func (h *HTTPClient) performRequest(ctx context.Context, rawURL, accept string, kind responseKind, conditional *model.FeedState, maxBytes int64, minSpacing time.Duration) (fetchResult, error) {
	host := hostOfURL(rawURL)

	release, err := h.limiter.Acquire(ctx, host, minSpacing)
	if err != nil {
		return fetchResult{}, err
	}
	defer release()

	var result fetchResult
	runErr := h.retry.Do(ctx, rawURL, func() error {
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
		if err != nil {
			return fmt.Errorf("failed to create request for %s: %w", rawURL, err)
		}
		h.applyHeaders(req, accept, conditional)

		if h.stats != nil {
			h.stats.Request()
		}
		resp, err := h.client.Do(req)
		if err != nil {
			return &RetryableError{Err: fmt.Errorf("failed to fetch %s: %w", rawURL, err)}
		}
		defer resp.Body.Close()

		if resp.StatusCode == http.StatusNotModified && kind == kindFeed {
			result = fetchResult{notModified: true, statusCode: resp.StatusCode}
			return nil
		}

		if isRetryableStatus(resp.StatusCode) {
			return &RetryableError{
				RetryAfter: parseRetryAfter(resp.Header.Get("Retry-After")),
				Err:        fmt.Errorf("received retryable status code (%d) for %s", resp.StatusCode, rawURL),
			}
		}
		if kind == kindRaw {
			// A status-only fetch (robots.txt) reports the code to the caller;
			// a missing or forbidden file is not an error, and an empty body is
			// a valid "allow everything" file.
			body, readErr := readCapped(resp.Body, maxBytes)
			if readErr != nil {
				return fmt.Errorf("failed to read response body for %s: %w", rawURL, readErr)
			}
			result = fetchResult{body: body, statusCode: resp.StatusCode}
			return nil
		}

		if resp.StatusCode != http.StatusOK {
			return fmt.Errorf("received non-200 status code (%d) for %s", resp.StatusCode, rawURL)
		}

		if !isAllowedContentType(kind, resp.Header.Get("Content-Type")) {
			return fmt.Errorf("unexpected content type %q for %s", resp.Header.Get("Content-Type"), rawURL)
		}

		body, err := readCapped(resp.Body, maxBytes)
		if err != nil {
			return fmt.Errorf("failed to read response body for %s: %w", rawURL, err)
		}
		if len(body) == 0 {
			return fmt.Errorf("empty response body for %s", rawURL)
		}
		if !looksLike(kind, body) {
			return fmt.Errorf("response body for %s does not look like the expected content", rawURL)
		}

		result = fetchResult{
			body:         body,
			statusCode:   resp.StatusCode,
			etag:         resp.Header.Get("ETag"),
			lastModified: resp.Header.Get("Last-Modified"),
		}
		if h.stats != nil {
			h.stats.AddBytes(int64(len(body)))
		}
		return nil
	})

	if runErr != nil {
		return fetchResult{}, runErr
	}
	return result, nil
}

// applyHeaders sets the crawler identity, the accepted content and any
// conditional-request validators.
func (h *HTTPClient) applyHeaders(req *http.Request, accept string, conditional *model.FeedState) {
	req.Header.Set("User-Agent", h.userAgent)
	req.Header.Set("Accept", accept)
	if locale := acceptLanguage(fetchpolicy.From(req.Context()).Language); locale != "" {
		req.Header.Set("Accept-Language", locale)
	}
	if conditional != nil {
		if conditional.ETag != "" {
			req.Header.Set("If-None-Match", conditional.ETag)
		}
		if conditional.LastModified != "" {
			req.Header.Set("If-Modified-Since", conditional.LastModified)
		}
	}
}

// readCapped reads at most maxBytes and reports an error when the server sent
// more, so an oversized page is rejected rather than truncated silently.
func readCapped(reader io.Reader, maxBytes int64) ([]byte, error) {
	if maxBytes <= 0 {
		return io.ReadAll(reader)
	}
	body, err := io.ReadAll(io.LimitReader(reader, maxBytes+1))
	if err != nil {
		return nil, err
	}
	if int64(len(body)) > maxBytes {
		return nil, fmt.Errorf("response exceeds the %d byte limit", maxBytes)
	}
	return body, nil
}

// isAllowedContentType rejects a clearly wrong media type for the fetcher. A
// missing header is allowed because some servers omit it.
func isAllowedContentType(kind responseKind, contentType string) bool {
	if strings.TrimSpace(contentType) == "" {
		return true
	}

	mediaType := ""
	if parsed, _, err := mime.ParseMediaType(contentType); err == nil {
		mediaType = strings.ToLower(parsed)
	} else {
		mediaType = strings.ToLower(strings.TrimSpace(strings.Split(contentType, ";")[0]))
	}

	switch kind {
	case kindHTML:
		return mediaType == "text/html" || mediaType == "application/xhtml+xml" ||
			mediaType == "text/plain" || mediaType == "application/octet-stream"
	case kindFeed:
		switch mediaType {
		case "application/rss+xml", "application/atom+xml", "application/xml",
			"text/xml", "application/json", "text/plain", "application/octet-stream":
			return true
		}
		return false
	default:
		return true
	}
}

// looksLike checks the first non-whitespace bytes against the expected kind so
// an error page served with a 200 is not stored as an article or feed.
func looksLike(kind responseKind, body []byte) bool {
	trimmed := bytes.TrimLeft(bytes.TrimPrefix(body, []byte{0xEF, 0xBB, 0xBF}), " \t\r\n")
	if len(trimmed) == 0 {
		return false
	}

	switch kind {
	case kindHTML:
		return trimmed[0] == '<'
	case kindFeed:
		return trimmed[0] == '<' || trimmed[0] == '{' || trimmed[0] == '['
	default:
		return true
	}
}

// acceptLanguage maps a supported article language to a preference header.
func acceptLanguage(language string) string {
	switch language {
	case "si":
		return "si-LK,si;q=0.9,en;q=0.5"
	case "ta":
		return "ta-LK,ta;q=0.9,en;q=0.5"
	case "en":
		return "en-LK,en;q=0.9"
	default:
		return ""
	}
}
