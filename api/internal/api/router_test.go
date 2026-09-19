package api

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"ipmanlk/cnapi/internal/model"
)

type routerArticles struct {
	detail *model.Article
	feed   []*model.Article
}

func (r *routerArticles) GetByIDWithFilter(context.Context, int64, model.ArticleFilter) (*model.Article, error) {
	return r.detail, nil
}

func (r *routerArticles) ListPaginated(context.Context, model.ArticleFilter) (*model.Paginated[*model.Article], error) {
	return model.NewPaginated(r.feed, int64(len(r.feed)), 1, 20), nil
}

func (r *routerArticles) ListFeed(context.Context, model.FeedQuery) ([]*model.Article, error) {
	return r.feed, nil
}

func (r *routerArticles) ListRecent(context.Context, model.RecentQuery) ([]*model.Article, error) {
	return r.feed, nil
}

func (r *routerArticles) ListRelated(context.Context, model.RelatedQuery) ([]*model.Article, error) {
	return r.feed, nil
}

func (r *routerArticles) GetByIDV2(context.Context, int64) (*model.Article, error) {
	return r.detail, nil
}

type routerSearch struct{}

func (routerSearch) Search(context.Context, model.SearchFilter) (*model.Paginated[*model.SearchResult], error) {
	return model.NewPaginated([]*model.SearchResult{}, 0, 1, 20), nil
}
func (routerSearch) GetAvailableSources(context.Context) ([]string, error) { return []string{}, nil }
func (routerSearch) GetAvailableLanguages(context.Context) ([]string, error) {
	return []string{}, nil
}
func (routerSearch) GetSourcesByLanguage(context.Context, string) ([]model.SourceInfo, error) {
	return []model.SourceInfo{}, nil
}
func (routerSearch) GetRecentArticles(context.Context, []string, []string, int) ([]*model.Article, error) {
	return []*model.Article{}, nil
}
func (routerSearch) SearchV2(context.Context, model.SearchQueryV2) ([]*model.SearchResult, error) {
	return []*model.SearchResult{}, nil
}
func (routerSearch) ListSourceCoverage(context.Context, string) ([]model.SourceCoverage, error) {
	return []model.SourceCoverage{}, nil
}

type routerResolver struct{}

func (routerResolver) GetSourceNameByID(string) (string, bool) { return "Source", true }

type routerCatalog struct{}

func (routerCatalog) AllSources() []model.SourceMetadata { return nil }

type routerPinger struct{}

func (routerPinger) PingContext(context.Context) error { return nil }

func newTestRouter() http.Handler {
	articles := &routerArticles{
		detail: &model.Article{
			ID:               7,
			SourceID:         "alpha",
			URL:              "https://example.com/7",
			Title:            "Story",
			Language:         model.LangEn,
			IngestedAtMillis: 1789285820000,
			UpdatedAtMillis:  1789285820000,
		},
		feed: []*model.Article{{
			ID:               7,
			SourceID:         "alpha",
			URL:              "https://example.com/7",
			Title:            "Story",
			Language:         model.LangEn,
			IngestedAtMillis: 1789285820000,
			UpdatedAtMillis:  1789285820000,
		}},
	}

	return NewServer(Dependencies{
		Articles:   articles,
		Search:     routerSearch{},
		Sources:    routerResolver{},
		V2Articles: articles,
		V2Search:   routerSearch{},
		Coverage:   routerSearch{},
		Catalog:    routerCatalog{},
		DBPinger:   routerPinger{},
	}, Config{Host: "127.0.0.1", Port: 8080}).httpServer.Handler
}

// TestV2RouteSpecificity locks the ServeMux resolution of /articles/recent
// against the /articles/{id} wildcard.
func TestV2RouteSpecificity(t *testing.T) {
	handler := newTestRouter()

	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/articles/recent", nil))

	if recorder.Code != http.StatusOK {
		t.Fatalf("expected /recent to be handled by Recent, got %d: %s", recorder.Code, recorder.Body.String())
	}
	var body map[string]any
	if err := json.Unmarshal(recorder.Body.Bytes(), &body); err != nil {
		t.Fatalf("failed to decode: %v", err)
	}
	if _, ok := body["items"]; !ok {
		t.Fatalf("expected a list envelope from /recent, got %v", body)
	}

	// The wildcard route still resolves to the detail handler.
	recorder = httptest.NewRecorder()
	handler.ServeHTTP(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/articles/7", nil))
	if recorder.Code != http.StatusOK {
		t.Fatalf("expected detail 200, got %d: %s", recorder.Code, recorder.Body.String())
	}
	if err := json.Unmarshal(recorder.Body.Bytes(), &body); err != nil {
		t.Fatalf("failed to decode: %v", err)
	}
	if body["id"] != "7" {
		t.Fatalf("expected the detail shape, got %v", body)
	}
}

func TestV2DetailETagAndNotModified(t *testing.T) {
	handler := newTestRouter()

	first := httptest.NewRecorder()
	handler.ServeHTTP(first, httptest.NewRequest(http.MethodGet, "/api/v2/articles/7", nil))

	if first.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d", first.Code)
	}
	etag := first.Header().Get("ETag")
	if etag == "" {
		t.Fatal("expected an ETag on the v2 detail response")
	}
	if cacheControl := first.Header().Get("Cache-Control"); !strings.Contains(cacheControl, "max-age=3600") {
		t.Fatalf("unexpected Cache-Control: %q", cacheControl)
	}

	second := httptest.NewRequest(http.MethodGet, "/api/v2/articles/7", nil)
	second.Header.Set("If-None-Match", etag)
	notModified := httptest.NewRecorder()
	handler.ServeHTTP(notModified, second)

	if notModified.Code != http.StatusNotModified {
		t.Fatalf("expected 304, got %d", notModified.Code)
	}
	if notModified.Body.Len() != 0 {
		t.Fatalf("expected an empty 304 body, got %q", notModified.Body.String())
	}
}

func TestV2FeedCacheControlAndValidators(t *testing.T) {
	handler := newTestRouter()

	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/articles", nil))

	if cacheControl := recorder.Header().Get("Cache-Control"); !strings.Contains(cacheControl, "stale-while-revalidate=300") {
		t.Fatalf("unexpected feed Cache-Control: %q", cacheControl)
	}
	if recorder.Header().Get("ETag") == "" {
		t.Fatal("expected an ETag on the v2 feed")
	}
}

func TestV2SecurityHeadersAndCORS(t *testing.T) {
	handler := newTestRouter()

	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/articles", nil))

	if got := recorder.Header().Get("X-Content-Type-Options"); got != "nosniff" {
		t.Errorf("expected nosniff, got %q", got)
	}
	if got := recorder.Header().Get("Referrer-Policy"); got != "no-referrer" {
		t.Errorf("expected no-referrer, got %q", got)
	}
	if got := recorder.Header().Get("Vary"); !strings.Contains(got, "Accept-Encoding") {
		t.Errorf("expected Vary: Accept-Encoding, got %q", got)
	}
	if got := recorder.Header().Get("Access-Control-Allow-Methods"); got != "GET, OPTIONS" {
		t.Errorf("expected GET, OPTIONS, got %q", got)
	}
}

func TestV2ProblemEchoesRequestID(t *testing.T) {
	handler := newTestRouter()

	request := httptest.NewRequest(http.MethodGet, "/api/v2/articles?cursor=bad-cursor", nil)
	request.Header.Set("X-Request-ID", "abc-123")
	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, request)

	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", recorder.Code)
	}
	if got := recorder.Header().Get("X-Request-ID"); got != "abc-123" {
		t.Fatalf("expected the propagated request id, got %q", got)
	}
	var problem map[string]any
	if err := json.Unmarshal(recorder.Body.Bytes(), &problem); err != nil {
		t.Fatalf("failed to decode problem: %v", err)
	}
	if problem["request_id"] != "abc-123" {
		t.Errorf("expected request_id in the problem body, got %v", problem["request_id"])
	}
	if problem["code"] != "invalid_cursor" {
		t.Errorf("expected invalid_cursor, got %v", problem["code"])
	}
}
