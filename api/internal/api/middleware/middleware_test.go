package middleware

import (
	"compress/gzip"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestRequestIDGeneratesAndEchoes(t *testing.T) {
	handler := RequestID(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if RequestIDFromContext(r.Context()) == "" {
			t.Error("expected a request id in the context")
		}
	}))

	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, httptest.NewRequest(http.MethodGet, "/", nil))

	if recorder.Header().Get("X-Request-ID") == "" {
		t.Fatal("expected an X-Request-ID response header")
	}
}

func TestRequestIDReusesSafeInboundHeader(t *testing.T) {
	handler := RequestID(http.HandlerFunc(func(http.ResponseWriter, *http.Request) {}))

	recorder := httptest.NewRecorder()
	request := httptest.NewRequest(http.MethodGet, "/", nil)
	request.Header.Set("X-Request-ID", "abc-123")
	handler.ServeHTTP(recorder, request)

	if got := recorder.Header().Get("X-Request-ID"); got != "abc-123" {
		t.Fatalf("expected the inbound id, got %q", got)
	}
}

func TestRequestIDDiscardsUnsafeInboundHeader(t *testing.T) {
	handler := RequestID(http.HandlerFunc(func(http.ResponseWriter, *http.Request) {}))

	recorder := httptest.NewRecorder()
	request := httptest.NewRequest(http.MethodGet, "/", nil)
	request.Header.Set("X-Request-ID", "bad value\ninjected")
	handler.ServeHTTP(recorder, request)

	if got := recorder.Header().Get("X-Request-ID"); got == "bad value\ninjected" {
		t.Fatalf("unsafe request id should not be reused")
	}
}

func TestRecoveryReturnsJSON(t *testing.T) {
	handler := Recovery(http.HandlerFunc(func(http.ResponseWriter, *http.Request) {
		panic("boom")
	}))

	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/articles", nil))

	if recorder.Code != http.StatusInternalServerError {
		t.Fatalf("expected 500, got %d", recorder.Code)
	}
	if contentType := recorder.Header().Get("Content-Type"); contentType != "application/json" {
		t.Fatalf("expected JSON, got %q", contentType)
	}
	if !strings.Contains(recorder.Body.String(), "internal server error") {
		t.Fatalf("unexpected body: %s", recorder.Body.String())
	}
}

func TestCORSAdvertisesOnlyReadMethods(t *testing.T) {
	recorder := httptest.NewRecorder()
	CORS(http.HandlerFunc(func(http.ResponseWriter, *http.Request) {
		t.Error("preflight should not reach the handler")
	})).ServeHTTP(recorder, httptest.NewRequest(http.MethodOptions, "/api/v1/articles", nil))

	if recorder.Code != http.StatusNoContent {
		t.Fatalf("expected 204, got %d", recorder.Code)
	}
	if got := recorder.Header().Get("Access-Control-Allow-Methods"); got != "GET, OPTIONS" {
		t.Fatalf("unexpected methods: %q", got)
	}
}

func TestCompressionGzipsJSON(t *testing.T) {
	handler := Compression(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"hello":"world"}`))
	}))

	recorder := httptest.NewRecorder()
	request := httptest.NewRequest(http.MethodGet, "/api/v1/articles", nil)
	request.Header.Set("Accept-Encoding", "gzip")
	handler.ServeHTTP(recorder, request)

	if got := recorder.Header().Get("Content-Encoding"); got != "gzip" {
		t.Fatalf("expected gzip encoding, got %q", got)
	}
	if !strings.Contains(recorder.Header().Get("Vary"), "Accept-Encoding") {
		t.Errorf("expected Vary: Accept-Encoding, got %q", recorder.Header().Get("Vary"))
	}

	reader, err := gzip.NewReader(recorder.Body)
	if err != nil {
		t.Fatalf("failed to open gzip body: %v", err)
	}
	defer reader.Close()
	body, err := io.ReadAll(reader)
	if err != nil {
		t.Fatalf("failed to read gzip body: %v", err)
	}
	if string(body) != `{"hello":"world"}` {
		t.Fatalf("unexpected decompressed body: %s", body)
	}
}

func TestCompressionLeavesUnsupportedResponsesAlone(t *testing.T) {
	handler := Compression(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "image/png")
		_, _ = w.Write([]byte("not really a png"))
	}))

	recorder := httptest.NewRecorder()
	request := httptest.NewRequest(http.MethodGet, "/img.png", nil)
	request.Header.Set("Accept-Encoding", "gzip")
	handler.ServeHTTP(recorder, request)

	if got := recorder.Header().Get("Content-Encoding"); got != "" {
		t.Fatalf("expected no compression, got %q", got)
	}
}

func TestCacheSetsEtagAndAnswersNotModified(t *testing.T) {
	handler := Cache(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"data":[]}`))
	}))

	first := httptest.NewRecorder()
	handler.ServeHTTP(first, httptest.NewRequest(http.MethodGet, "/api/v1/articles", nil))

	if !strings.Contains(first.Header().Get("Cache-Control"), "max-age=60") {
		t.Fatalf("unexpected cache-control: %q", first.Header().Get("Cache-Control"))
	}
	etag := first.Header().Get("ETag")
	if etag == "" {
		t.Fatal("expected an ETag")
	}
	if first.Body.String() != `{"data":[]}` {
		t.Fatalf("unexpected body: %s", first.Body.String())
	}

	second := httptest.NewRecorder()
	request := httptest.NewRequest(http.MethodGet, "/api/v1/articles", nil)
	request.Header.Set("If-None-Match", etag)
	handler.ServeHTTP(second, request)

	if second.Code != http.StatusNotModified {
		t.Fatalf("expected 304, got %d", second.Code)
	}
	if second.Body.Len() != 0 {
		t.Fatalf("expected an empty body, got %q", second.Body.String())
	}
}

func TestCacheUsesNoStoreForUnknownPaths(t *testing.T) {
	handler := Cache(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte("ok"))
	}))

	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, httptest.NewRequest(http.MethodGet, "/health", nil))

	if got := recorder.Header().Get("Cache-Control"); got != "no-store" {
		t.Fatalf("expected no-store, got %q", got)
	}
}

func TestCacheCompressesBodyWithEtag(t *testing.T) {
	handler := Compression(Cache(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"data":[1,2,3]}`))
	})))

	request := httptest.NewRequest(http.MethodGet, "/api/v1/articles/1", nil)
	request.Header.Set("Accept-Encoding", "gzip")
	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, request)

	if recorder.Header().Get("ETag") == "" {
		t.Fatal("expected an ETag on the compressed response")
	}
	reader, err := gzip.NewReader(recorder.Body)
	if err != nil {
		t.Fatalf("failed to open gzip body: %v", err)
	}
	defer reader.Close()
	body, _ := io.ReadAll(reader)
	if string(body) != `{"data":[1,2,3]}` {
		t.Fatalf("unexpected body: %s", body)
	}
}

func TestRateLimiterBlocksAfterBurst(t *testing.T) {
	limiter := NewRateLimiter(1, 1, false)
	handler := limiter.Middleware(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))

	first := httptest.NewRecorder()
	handler.ServeHTTP(first, httptest.NewRequest(http.MethodGet, "/api/v1/articles", nil))
	if first.Code != http.StatusOK {
		t.Fatalf("expected the first request through, got %d", first.Code)
	}

	second := httptest.NewRecorder()
	handler.ServeHTTP(second, httptest.NewRequest(http.MethodGet, "/api/v1/articles", nil))
	if second.Code != http.StatusTooManyRequests {
		t.Fatalf("expected 429, got %d", second.Code)
	}
	if second.Header().Get("Retry-After") == "" {
		t.Error("expected a Retry-After header")
	}
}

func TestRateLimiterAlwaysAllowsHealth(t *testing.T) {
	limiter := NewRateLimiter(1, 1, false)
	handler := limiter.Middleware(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))

	for i := 0; i < 5; i++ {
		recorder := httptest.NewRecorder()
		handler.ServeHTTP(recorder, httptest.NewRequest(http.MethodGet, "/health", nil))
		if recorder.Code != http.StatusOK {
			t.Fatalf("health check should not be limited, got %d", recorder.Code)
		}
	}
}

func TestClientIPIgnoresForwardedHeaderByDefault(t *testing.T) {
	request := httptest.NewRequest(http.MethodGet, "/", nil)
	request.RemoteAddr = "10.0.0.5:1234"
	request.Header.Set("X-Forwarded-For", "203.0.113.9")

	if got := clientIP(request, false); got != "10.0.0.5" {
		t.Fatalf("expected the socket address, got %q", got)
	}
	if got := clientIP(request, true); got != "203.0.113.9" {
		t.Fatalf("expected the forwarded address, got %q", got)
	}
}

func TestETagMatching(t *testing.T) {
	etag := weakETag([]byte("body"))

	if !etagMatches(etag, etag) {
		t.Error("an identical etag should match")
	}
	if !etagMatches("*", etag) {
		t.Error("wildcard should match")
	}
	if !etagMatches(trimWeak(etag), etag) {
		t.Error("a strong etag of the same value should match")
	}
	if etagMatches(`W/"different"`, etag) {
		t.Error("a different etag should not match")
	}
	if etagMatches("", etag) {
		t.Error("an empty header should not match")
	}
}

func TestCachePolicyFor(t *testing.T) {
	tests := []struct {
		path      string
		cacheable bool
	}{
		{"/api/v1/articles", true},
		{"/api/v1/articles/42", true},
		{"/api/v1/search", true},
		{"/api/v1/search/recent", true},
		{"/api/v1/search/sources", true},
		{"/api/v1/search/languages", true},
		{"/api/v1/search/sources/by-language", true},
		{"/api/v2/articles", true},
		{"/api/v2/articles/recent", true},
		{"/api/v2/articles/42", true},
		{"/api/v2/articles/42/related", true},
		{"/api/v2/search", true},
		{"/api/v2/sources", true},
		{"/api/v2/health", false},
		{"/health", false},
		{"/api/v1/nope", false},
	}

	for _, test := range tests {
		if got := cachePolicyFor(test.path).cacheable; got != test.cacheable {
			t.Errorf("path %q: expected cacheable=%v, got %v", test.path, test.cacheable, got)
		}
	}
}

func TestCachePolicyForV2Directives(t *testing.T) {
	tests := []struct {
		path     string
		contains string
	}{
		{"/api/v2/articles", "stale-while-revalidate=300"},
		{"/api/v2/articles/recent", "stale-while-revalidate=300"},
		{"/api/v2/articles/42", "max-age=3600"},
		{"/api/v2/articles/42/related", "max-age=300"},
		{"/api/v2/search", "max-age=60"},
		{"/api/v2/sources", "max-age=60"},
		{"/api/v2/sources", "stale-while-revalidate=300"},
	}

	for _, test := range tests {
		policy := cachePolicyFor(test.path)
		if !strings.Contains(policy.cacheControl, test.contains) {
			t.Errorf("path %q: expected %q in %q", test.path, test.contains, policy.cacheControl)
		}
	}
}

func TestValidatorIgnoresGeneratedAt(t *testing.T) {
	first := []byte(`{"items":[],"generated_at":"2026-01-01T00:00:00Z"}`)
	second := []byte(`{"items":[],"generated_at":"2026-01-01T00:00:01Z"}`)

	if weakETag(validatorBody(first)) != weakETag(validatorBody(second)) {
		t.Fatal("expected the validator to ignore generated_at")
	}
}

func TestValidatorTracksDataChanges(t *testing.T) {
	first := []byte(`{"items":[{"id":"1"}],"generated_at":"2026-01-01T00:00:00Z"}`)
	second := []byte(`{"items":[{"id":"2"}],"generated_at":"2026-01-01T00:00:00Z"}`)

	if weakETag(validatorBody(first)) == weakETag(validatorBody(second)) {
		t.Fatal("expected a data change to change the validator")
	}
}

// TestCacheAnswersNotModifiedAcrossGeneratedAt checks that a revalidation with
// the previous validator returns 304 even though the fresh body carries a new
// generated_at timestamp.
func TestCacheAnswersNotModifiedAcrossGeneratedAt(t *testing.T) {
	handler := Cache(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"items":[],"generated_at":"2026-01-01T00:00:05Z"}`))
	}))

	first := httptest.NewRecorder()
	handler.ServeHTTP(first, httptest.NewRequest(http.MethodGet, "/api/v2/articles", nil))
	etag := first.Header().Get("ETag")
	if etag == "" {
		t.Fatal("expected an ETag on the first response")
	}

	request := httptest.NewRequest(http.MethodGet, "/api/v2/articles", nil)
	request.Header.Set("If-None-Match", etag)
	second := httptest.NewRecorder()
	handler.ServeHTTP(second, request)

	if second.Code != http.StatusNotModified {
		t.Fatalf("expected 304, got %d", second.Code)
	}
}

func TestRecoveryReturnsProblemJSONForV2(t *testing.T) {
	handler := Recovery(http.HandlerFunc(func(http.ResponseWriter, *http.Request) {
		panic("boom")
	}))

	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/articles", nil))

	if recorder.Code != http.StatusInternalServerError {
		t.Fatalf("expected 500, got %d", recorder.Code)
	}
	if contentType := recorder.Header().Get("Content-Type"); contentType != "application/problem+json" {
		t.Fatalf("expected a problem document, got %q", contentType)
	}
	if !strings.Contains(recorder.Body.String(), "internal_error") {
		t.Fatalf("unexpected body: %s", recorder.Body.String())
	}
}

func TestRecoveryAnswers500ThroughTheCacheAndCompressionChain(t *testing.T) {
	inner := http.HandlerFunc(func(http.ResponseWriter, *http.Request) {
		panic("boom")
	})
	handler := Recovery(Compression(Cache(inner)))

	recorder := httptest.NewRecorder()
	request := httptest.NewRequest(http.MethodGet, "/api/v2/articles", nil)
	request.Header.Set("Accept-Encoding", "gzip")
	handler.ServeHTTP(recorder, request)

	if recorder.Code != http.StatusInternalServerError {
		t.Fatalf("expected 500, got %d", recorder.Code)
	}
}
