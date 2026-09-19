package handler

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/model"
)

type stubArticleService struct {
	lastFilter model.ArticleFilter
	listFn     func(context.Context, model.ArticleFilter) (*model.Paginated[*model.Article], error)
	getFn      func(context.Context, int64, model.ArticleFilter) (*model.Article, error)
}

func (s *stubArticleService) ListPaginated(ctx context.Context, filter model.ArticleFilter) (*model.Paginated[*model.Article], error) {
	s.lastFilter = filter
	return s.listFn(ctx, filter)
}

func (s *stubArticleService) GetByIDWithFilter(ctx context.Context, id int64, filter model.ArticleFilter) (*model.Article, error) {
	return s.getFn(ctx, id, filter)
}

type stubSearchStore struct {
	lastFilter model.SearchFilter
	searchFn   func(context.Context, model.SearchFilter) (*model.Paginated[*model.SearchResult], error)
	sources    []model.SourceInfo
	recent     []*model.Article
}

func (s *stubSearchStore) Search(ctx context.Context, filter model.SearchFilter) (*model.Paginated[*model.SearchResult], error) {
	s.lastFilter = filter
	return s.searchFn(ctx, filter)
}

func (s *stubSearchStore) GetAvailableSources(context.Context) ([]string, error) { return nil, nil }
func (s *stubSearchStore) GetAvailableLanguages(context.Context) ([]string, error) {
	return nil, nil
}
func (s *stubSearchStore) GetSourcesByLanguage(context.Context, string) ([]model.SourceInfo, error) {
	return s.sources, nil
}
func (s *stubSearchStore) GetRecentArticles(context.Context, []string, []string, int) ([]*model.Article, error) {
	return s.recent, nil
}

type stubResolver struct{ names map[string]string }

func (r stubResolver) GetSourceNameByID(id string) (string, bool) {
	name, ok := r.names[id]
	return name, ok
}

func decodeBody(t *testing.T, recorder *httptest.ResponseRecorder) map[string]any {
	t.Helper()
	var body map[string]any
	if err := json.Unmarshal(recorder.Body.Bytes(), &body); err != nil {
		t.Fatalf("failed to decode response body %q: %v", recorder.Body.String(), err)
	}
	return body
}

func sampleArticle() *model.Article {
	published := time.Date(2026, 1, 2, 3, 4, 5, 0, time.UTC)
	created := time.Date(2026, 1, 2, 4, 5, 6, 0, time.UTC)
	return &model.Article{
		ID:          7,
		SourceID:    "bbc",
		Title:       "A story",
		URL:         "https://example.com/story",
		Language:    model.LangEn,
		PublishedAt: published,
		CreatedAt:   created,
		UpdatedAt:   created,
	}
}

func TestArticleList_IncludesCreatedAt(t *testing.T) {
	service := &stubArticleService{
		listFn: func(context.Context, model.ArticleFilter) (*model.Paginated[*model.Article], error) {
			return model.NewPaginated([]*model.Article{sampleArticle()}, 1, 1, 20), nil
		},
	}
	handler := NewArticleHandler(service, stubResolver{names: map[string]string{"bbc": "BBC"}})

	recorder := httptest.NewRecorder()
	handler.List(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/articles", nil))

	if recorder.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d", recorder.Code)
	}

	body := decodeBody(t, recorder)
	data, ok := body["data"].([]any)
	if !ok || len(data) != 1 {
		t.Fatalf("unexpected data: %v", body["data"])
	}
	article := data[0].(map[string]any)
	if article["created_at"] != "2026-01-02T04:05:06Z" {
		t.Errorf("unexpected created_at: %v", article["created_at"])
	}
	if article["source_name"] != "BBC" {
		t.Errorf("expected the resolver to fill source_name, got %v", article["source_name"])
	}
}

func TestArticleList_PassesCursorAndLimit(t *testing.T) {
	service := &stubArticleService{
		listFn: func(context.Context, model.ArticleFilter) (*model.Paginated[*model.Article], error) {
			return model.NewPaginated([]*model.Article{}, 0, 1, 2), nil
		},
	}
	handler := NewArticleHandler(service, stubResolver{})

	recorder := httptest.NewRecorder()
	request := httptest.NewRequest(http.MethodGet, "/api/v1/articles?limit=2&before_id=10", nil)
	handler.List(recorder, request)

	if recorder.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d: %s", recorder.Code, recorder.Body.String())
	}
	if service.lastFilter.BeforeID == nil || *service.lastFilter.BeforeID != 10 {
		t.Fatalf("expected before_id 10 to reach the store, got %v", service.lastFilter.BeforeID)
	}
	if service.lastFilter.Limit != 2 {
		t.Fatalf("expected limit 2, got %d", service.lastFilter.Limit)
	}
}

func TestArticleList_RejectsInvalidCursor(t *testing.T) {
	handler := NewArticleHandler(&stubArticleService{}, stubResolver{})

	recorder := httptest.NewRecorder()
	handler.List(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/articles?before_id=0", nil))

	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", recorder.Code)
	}
	body := decodeBody(t, recorder)
	if body["message"] != "before_id must be a positive integer" {
		t.Errorf("unexpected message: %v", body["message"])
	}
}

func TestArticleGetByID_NotFoundReturnsJSON(t *testing.T) {
	service := &stubArticleService{
		getFn: func(context.Context, int64, model.ArticleFilter) (*model.Article, error) {
			return nil, nil
		},
	}
	handler := NewArticleHandler(service, stubResolver{})

	recorder := httptest.NewRecorder()
	request := httptest.NewRequest(http.MethodGet, "/api/v1/articles/99", nil)
	request.SetPathValue("id", "99")
	handler.GetByID(recorder, request)

	if recorder.Code != http.StatusNotFound {
		t.Fatalf("expected 404, got %d", recorder.Code)
	}
	if contentType := recorder.Header().Get("Content-Type"); contentType != "application/json" {
		t.Errorf("expected JSON, got %q", contentType)
	}
}

func TestArticleGetByID_InvalidID(t *testing.T) {
	handler := NewArticleHandler(&stubArticleService{}, stubResolver{})

	recorder := httptest.NewRecorder()
	request := httptest.NewRequest(http.MethodGet, "/api/v1/articles/abc", nil)
	request.SetPathValue("id", "abc")
	handler.GetByID(recorder, request)

	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", recorder.Code)
	}
}

func TestSearch_ShortQueryReturnsActionableMessage(t *testing.T) {
	store := &stubSearchStore{
		searchFn: func(context.Context, model.SearchFilter) (*model.Paginated[*model.SearchResult], error) {
			return nil, model.ErrQueryTooShort
		},
	}
	handler := NewSearchHandler(store, stubResolver{})

	recorder := httptest.NewRecorder()
	handler.Search(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/search?query=co", nil))

	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", recorder.Code)
	}
	body := decodeBody(t, recorder)
	if body["error"] != http.StatusText(http.StatusBadRequest) {
		t.Errorf("unexpected error field: %v", body["error"])
	}
	if body["message"] != "search query must be at least 3 characters" {
		t.Errorf("unexpected message field: %v", body["message"])
	}
}

func TestSearch_EmptyQueryMessage(t *testing.T) {
	store := &stubSearchStore{
		searchFn: func(context.Context, model.SearchFilter) (*model.Paginated[*model.SearchResult], error) {
			return nil, model.ErrEmptyQuery
		},
	}
	handler := NewSearchHandler(store, stubResolver{})

	recorder := httptest.NewRecorder()
	handler.Search(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/search?query=", nil))

	body := decodeBody(t, recorder)
	if recorder.Code != http.StatusBadRequest || body["message"] != "search query is required" {
		t.Fatalf("unexpected response %d: %v", recorder.Code, body)
	}
}

func TestSearch_MalformedQueryStaysGeneric(t *testing.T) {
	store := &stubSearchStore{
		searchFn: func(context.Context, model.SearchFilter) (*model.Paginated[*model.SearchResult], error) {
			return nil, errors.Join(model.ErrMalformedQuery, errors.New("near \"AND\": syntax error"))
		},
	}
	handler := NewSearchHandler(store, stubResolver{})

	recorder := httptest.NewRecorder()
	handler.Search(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/search?query=abc", nil))

	body := decodeBody(t, recorder)
	if recorder.Code != http.StatusBadRequest || body["message"] != model.ErrMalformedQuery.Error() {
		t.Fatalf("unexpected response %d: %v", recorder.Code, body)
	}
}

func TestSearch_SuccessIncludesCreatedAtAndSnippet(t *testing.T) {
	article := sampleArticle()
	store := &stubSearchStore{
		searchFn: func(context.Context, model.SearchFilter) (*model.Paginated[*model.SearchResult], error) {
			return model.NewPaginated([]*model.SearchResult{{Article: *article, RelevanceScore: 1.5, Snippet: "<b>story</b>"}}, 1, 1, 20), nil
		},
	}
	handler := NewSearchHandler(store, stubResolver{names: map[string]string{"bbc": "BBC"}})

	recorder := httptest.NewRecorder()
	handler.Search(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/search?query=story", nil))

	if recorder.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d", recorder.Code)
	}
	body := decodeBody(t, recorder)
	result := body["data"].([]any)[0].(map[string]any)
	if result["created_at"] != "2026-01-02T04:05:06Z" {
		t.Errorf("unexpected created_at: %v", result["created_at"])
	}
	if result["snippet"] != "<b>story</b>" {
		t.Errorf("unexpected snippet: %v", result["snippet"])
	}
}

func TestSearch_PassesBeforeID(t *testing.T) {
	store := &stubSearchStore{
		searchFn: func(context.Context, model.SearchFilter) (*model.Paginated[*model.SearchResult], error) {
			return model.NewPaginated([]*model.SearchResult{}, 0, 1, 20), nil
		},
	}
	handler := NewSearchHandler(store, stubResolver{})

	recorder := httptest.NewRecorder()
	handler.Search(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/search?query=story&before_id=42", nil))

	if recorder.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d: %s", recorder.Code, recorder.Body.String())
	}
	if store.lastFilter.BeforeID == nil || *store.lastFilter.BeforeID != 42 {
		t.Fatalf("expected before_id 42 to reach the store, got %v", store.lastFilter.BeforeID)
	}
}

func TestSourcesByLanguage_RequiresLanguage(t *testing.T) {
	handler := NewSearchHandler(&stubSearchStore{}, stubResolver{})

	recorder := httptest.NewRecorder()
	handler.GetSourcesByLanguage(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/search/sources/by-language", nil))

	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", recorder.Code)
	}
}

func TestSourcesByLanguage_ResolvesNames(t *testing.T) {
	store := &stubSearchStore{sources: []model.SourceInfo{{ID: "bbc"}}}
	handler := NewSearchHandler(store, stubResolver{names: map[string]string{"bbc": "BBC"}})

	recorder := httptest.NewRecorder()
	handler.GetSourcesByLanguage(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/search/sources/by-language?language=en", nil))

	body := decodeBody(t, recorder)
	sources := body["sources"].([]any)
	if len(sources) != 1 || sources[0].(map[string]any)["name"] != "BBC" {
		t.Fatalf("unexpected sources: %v", sources)
	}
}

func TestRecentArticles_CountAndCreatedAt(t *testing.T) {
	store := &stubSearchStore{recent: []*model.Article{sampleArticle()}}
	handler := NewSearchHandler(store, stubResolver{})

	recorder := httptest.NewRecorder()
	handler.GetRecentArticles(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/search/recent", nil))

	body := decodeBody(t, recorder)
	if body["count"].(float64) != 1 {
		t.Fatalf("unexpected count: %v", body["count"])
	}
	article := body["articles"].([]any)[0].(map[string]any)
	if article["created_at"] != "2026-01-02T04:05:06Z" {
		t.Errorf("unexpected created_at: %v", article["created_at"])
	}
}
