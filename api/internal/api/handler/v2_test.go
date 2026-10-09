package handler

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"strconv"
	"testing"

	"ipmanlk/cnapi/internal/api/cursor"
	"ipmanlk/cnapi/internal/model"
)

type stubV2Articles struct {
	feed        []*model.Article
	recent      []*model.Article
	related     []*model.Article
	detail      *model.Article
	lastFeed    model.FeedQuery
	lastRecent  model.RecentQuery
	lastRelated model.RelatedQuery
}

func (s *stubV2Articles) ListFeed(_ context.Context, query model.FeedQuery) ([]*model.Article, error) {
	s.lastFeed = query
	return s.feed, nil
}

func (s *stubV2Articles) ListRecent(_ context.Context, query model.RecentQuery) ([]*model.Article, error) {
	s.lastRecent = query
	return s.recent, nil
}

func (s *stubV2Articles) ListRelated(_ context.Context, query model.RelatedQuery) ([]*model.Article, error) {
	s.lastRelated = query
	return s.related, nil
}

func (s *stubV2Articles) GetByIDV2(context.Context, int64) (*model.Article, error) {
	return s.detail, nil
}

type stubV2Search struct {
	results []*model.SearchResult
	err     error
}

func (s *stubV2Search) SearchV2(context.Context, model.SearchQueryV2) ([]*model.SearchResult, error) {
	return s.results, s.err
}

type stubCoverage struct {
	entries           []model.SourceCoverage
	requestedLanguage string
}

func (s *stubCoverage) ListSourceCoverage(_ context.Context, language string) ([]model.SourceCoverage, error) {
	s.requestedLanguage = language
	return s.entries, nil
}

type stubCatalog struct {
	sources []model.SourceMetadata
}

func (s *stubCatalog) AllSources() []model.SourceMetadata { return s.sources }

type stubPinger struct{ err error }

func (s *stubPinger) PingContext(context.Context) error { return s.err }

type stubHealthReader struct {
	rows []model.SourceHealth
}

func (s *stubHealthReader) ListSourceHealth(context.Context) ([]model.SourceHealth, error) {
	return s.rows, nil
}

func testV2Handler(articles *stubV2Articles, search *stubV2Search) *V2Handler {
	if articles == nil {
		articles = &stubV2Articles{}
	}
	if search == nil {
		search = &stubV2Search{}
	}
	return NewV2Handler(
		articles,
		search,
		&stubCoverage{},
		stubResolver{names: map[string]string{"example": "Example News"}},
		&stubCatalog{},
		&stubPinger{},
	)
}

func sampleV2Article(id int64, ingestedAt int64) *model.Article {
	return &model.Article{
		ID:               id,
		SourceID:         "example",
		CanonicalURL:     "https://example.com/" + strconv.FormatInt(id, 10),
		URL:              "https://example.com/" + strconv.FormatInt(id, 10),
		Title:            "Story " + strconv.FormatInt(id, 10),
		Language:         model.LangEn,
		IngestedAtMillis: ingestedAt,
		UpdatedAtMillis:  ingestedAt,
	}
}

func decodeJSON(t *testing.T, recorder *httptest.ResponseRecorder) map[string]any {
	t.Helper()
	var body map[string]any
	if err := json.Unmarshal(recorder.Body.Bytes(), &body); err != nil {
		t.Fatalf("failed to decode body %q: %v", recorder.Body.String(), err)
	}
	return body
}

func TestV2FeedEnvelopeAndCursor(t *testing.T) {
	articles := &stubV2Articles{feed: []*model.Article{
		sampleV2Article(3, 1000),
		sampleV2Article(2, 1000),
		sampleV2Article(1, 1000),
	}}
	handler := testV2Handler(articles, nil)

	recorder := httptest.NewRecorder()
	handler.List(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/articles?page_size=2", nil))

	if recorder.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d: %s", recorder.Code, recorder.Body.String())
	}
	body := decodeJSON(t, recorder)

	items, _ := body["items"].([]any)
	if len(items) != 2 {
		t.Fatalf("expected 2 items, got %d", len(items))
	}
	if body["has_more"] != true {
		t.Errorf("expected has_more true")
	}

	next, _ := body["next_cursor"].(string)
	if next == "" {
		t.Fatal("expected a next_cursor")
	}
	decoded, err := cursor.New().Decode(next)
	if err != nil {
		t.Fatalf("generated cursor is not decodable: %v", err)
	}
	if decoded.ID != 2 || decoded.IngestedAtMillis != 1000 {
		t.Fatalf("cursor carries the wrong keyset: %+v", decoded)
	}
	if articles.lastFeed.Limit != 2 {
		t.Errorf("expected page size 2 to reach the store, got %d", articles.lastFeed.Limit)
	}
}

func TestV2FeedLastPageHasNullCursor(t *testing.T) {
	articles := &stubV2Articles{feed: []*model.Article{sampleV2Article(1, 1000)}}
	handler := testV2Handler(articles, nil)

	recorder := httptest.NewRecorder()
	handler.List(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/articles?page_size=2", nil))

	body := decodeJSON(t, recorder)
	if body["has_more"] != false {
		t.Errorf("expected has_more false")
	}
	if body["next_cursor"] != nil {
		t.Errorf("expected a null next_cursor, got %v", body["next_cursor"])
	}
}

func TestV2FeedIncludeExcerptFalseIsExplicitNull(t *testing.T) {
	excerpt := "A short summary."
	article := sampleV2Article(1, 1000)
	article.Excerpt = &excerpt

	articles := &stubV2Articles{feed: []*model.Article{article}}
	handler := testV2Handler(articles, nil)

	recorder := httptest.NewRecorder()
	handler.List(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/articles?include_excerpt=false", nil))

	body := decodeJSON(t, recorder)
	item := body["items"].([]any)[0].(map[string]any)
	if value, present := item["excerpt"]; !present || value != nil {
		t.Fatalf("expected an explicit null excerpt, got %v", item["excerpt"])
	}
}

func TestV2FeedInvalidCursorReturnsProblem(t *testing.T) {
	handler := testV2Handler(nil, nil)

	recorder := httptest.NewRecorder()
	handler.List(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/articles?cursor=not-a-cursor", nil))

	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", recorder.Code)
	}
	if got := recorder.Header().Get("Content-Type"); got != "application/problem+json" {
		t.Fatalf("expected problem+json, got %q", got)
	}
	body := decodeJSON(t, recorder)
	if body["code"] != "invalid_cursor" {
		t.Errorf("unexpected code: %v", body["code"])
	}
	if body["status"].(float64) != 400 {
		t.Errorf("unexpected status: %v", body["status"])
	}
}

func TestV2FeedRejectsTooManySources(t *testing.T) {
	handler := testV2Handler(nil, nil)
	sources := make([]string, 0, 31)
	for i := 0; i < 31; i++ {
		sources = append(sources, "s"+strconv.Itoa(i))
	}
	query := "/api/v2/articles?source_ids=" + joinStrings(sources, ",")

	recorder := httptest.NewRecorder()
	handler.List(recorder, httptest.NewRequest(http.MethodGet, query, nil))

	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", recorder.Code)
	}
	body := decodeJSON(t, recorder)
	if body["code"] != "too_many_sources" {
		t.Errorf("unexpected code: %v", body["code"])
	}
}

func TestV2FeedRejectsInvalidPageSize(t *testing.T) {
	handler := testV2Handler(nil, nil)

	recorder := httptest.NewRecorder()
	handler.List(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/articles?page_size=0", nil))

	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", recorder.Code)
	}
	body := decodeJSON(t, recorder)
	if body["code"] != "invalid_page_size" {
		t.Errorf("unexpected code: %v", body["code"])
	}
}

func TestV2DetailShapes(t *testing.T) {
	article := sampleV2Article(7, 1789285820000)
	article.ContentText = "Body text"
	article.ContentHTML = "<p>Body text</p>"
	article.ConfiguredLanguage = "en"
	article.LanguageSource = "config"

	articles := &stubV2Articles{detail: article}
	handler := testV2Handler(articles, nil)

	request := httptest.NewRequest(http.MethodGet, "/api/v2/articles/7?include_content_text=true", nil)
	request.SetPathValue("id", "7")
	recorder := httptest.NewRecorder()
	handler.Get(recorder, request)

	if recorder.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d: %s", recorder.Code, recorder.Body.String())
	}
	body := decodeJSON(t, recorder)
	if body["id"] != "7" {
		t.Errorf("expected a string id, got %v", body["id"])
	}
	if body["content_text"] != "Body text" {
		t.Errorf("unexpected content_text: %v", body["content_text"])
	}
	content, _ := body["content"].(map[string]any)
	if content == nil {
		t.Fatal("expected a content object")
	}
	blocks, _ := content["blocks"].([]any)
	if blocks == nil || len(blocks) != 0 {
		t.Errorf("expected an empty blocks array, got %v", content["blocks"])
	}
	if body["image"] != nil {
		t.Errorf("expected a null image, got %v", body["image"])
	}
}

// TestV2DetailReturnsStructuredBlocks proves the detail response carries the
// converter output and its version once a row has been converted.
func TestV2DetailReturnsStructuredBlocks(t *testing.T) {
	article := sampleV2Article(7, 1789285820000)
	blocks := `[{"type":"paragraph","spans":[{"text":"Hello","marks":[]}]}]`
	version := int64(1)
	article.ContentBlocks = &blocks
	article.ContentBlocksVersion = &version

	handler := testV2Handler(&stubV2Articles{detail: article}, nil)
	request := httptest.NewRequest(http.MethodGet, "/api/v2/articles/7", nil)
	request.SetPathValue("id", "7")
	recorder := httptest.NewRecorder()
	handler.Get(recorder, request)

	if recorder.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d: %s", recorder.Code, recorder.Body.String())
	}
	body := decodeJSON(t, recorder)
	content, _ := body["content"].(map[string]any)
	if content == nil {
		t.Fatal("expected a content object")
	}
	if content["version"] != float64(1) {
		t.Errorf("unexpected content version: %v", content["version"])
	}
	blockList, _ := content["blocks"].([]any)
	if len(blockList) != 1 {
		t.Fatalf("expected one block, got %v", content["blocks"])
	}
}

func TestV2DetailWithoutContentTextIsExplicitNull(t *testing.T) {
	articles := &stubV2Articles{detail: sampleV2Article(7, 1000)}
	handler := testV2Handler(articles, nil)

	request := httptest.NewRequest(http.MethodGet, "/api/v2/articles/7", nil)
	request.SetPathValue("id", "7")
	recorder := httptest.NewRecorder()
	handler.Get(recorder, request)

	body := decodeJSON(t, recorder)
	value, present := body["content_text"]
	if !present || value != nil {
		t.Fatalf("expected an explicit null content_text, got %v", body["content_text"])
	}
}

func TestV2DetailNotFound(t *testing.T) {
	handler := testV2Handler(&stubV2Articles{detail: nil}, nil)

	request := httptest.NewRequest(http.MethodGet, "/api/v2/articles/99", nil)
	request.SetPathValue("id", "99")
	recorder := httptest.NewRecorder()
	handler.Get(recorder, request)

	if recorder.Code != http.StatusNotFound {
		t.Fatalf("expected 404, got %d", recorder.Code)
	}
	body := decodeJSON(t, recorder)
	if body["code"] != "article_not_found" {
		t.Errorf("unexpected code: %v", body["code"])
	}
}

func TestV2RelatedUsesTheArticleSource(t *testing.T) {
	articles := &stubV2Articles{
		detail:  sampleV2Article(7, 1000),
		related: []*model.Article{sampleV2Article(6, 900)},
	}
	handler := testV2Handler(articles, nil)

	request := httptest.NewRequest(http.MethodGet, "/api/v2/articles/7/related?limit=3", nil)
	request.SetPathValue("id", "7")
	recorder := httptest.NewRecorder()
	handler.Related(recorder, request)

	if recorder.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d: %s", recorder.Code, recorder.Body.String())
	}
	if articles.lastRelated.SourceID != "example" || articles.lastRelated.ArticleID != 7 {
		t.Errorf("unexpected related query: %+v", articles.lastRelated)
	}
	if articles.lastRelated.Limit != 3 {
		t.Errorf("expected limit 3, got %d", articles.lastRelated.Limit)
	}
}

func TestV2SearchAddsRelevanceAndRejectsBadQueries(t *testing.T) {
	article := sampleV2Article(1, 1000)
	search := &stubV2Search{results: []*model.SearchResult{{Article: *article, RelevanceScore: 2.5, Snippet: "plain snippet"}}}
	handler := testV2Handler(nil, search)

	recorder := httptest.NewRecorder()
	handler.Search(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/search?q=story", nil))
	if recorder.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d: %s", recorder.Code, recorder.Body.String())
	}
	body := decodeJSON(t, recorder)
	item := body["items"].([]any)[0].(map[string]any)
	if item["relevance"].(float64) != 2.5 {
		t.Errorf("unexpected relevance: %v", item["relevance"])
	}
	if item["snippet"] != "plain snippet" {
		t.Errorf("unexpected snippet: %v", item["snippet"])
	}

	recorder = httptest.NewRecorder()
	handler.Search(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/search", nil))
	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("expected 400 for a missing query, got %d: %s", recorder.Code, recorder.Body.String())
	}

	recorder = httptest.NewRecorder()
	handler.Search(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/search?q="+repeatString("a", 201), nil))
	if recorder.Code != http.StatusUnprocessableEntity {
		t.Fatalf("expected 422 for an over-long query, got %d: %s", recorder.Code, recorder.Body.String())
	}
}

func TestV2SearchMalformedQueryIsBadRequest(t *testing.T) {
	search := &stubV2Search{err: errors.Join(model.ErrMalformedQuery, errors.New("syntax"))}
	handler := testV2Handler(nil, search)

	recorder := httptest.NewRecorder()
	handler.Search(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/search?q=valid", nil))

	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", recorder.Code)
	}
	body := decodeJSON(t, recorder)
	if body["code"] != "invalid_query" {
		t.Errorf("unexpected code: %v", body["code"])
	}
}

func TestV2SourcesMergesCoverageAndCatalog(t *testing.T) {
	coverage := &stubCoverage{entries: []model.SourceCoverage{
		{SourceID: "second", Language: "si", Count: 3},
		{SourceID: "example", Language: "en", Count: 5},
		{SourceID: "example", Language: "ta", Count: 2},
	}}
	handler := NewV2Handler(
		&stubV2Articles{},
		&stubV2Search{},
		coverage,
		stubResolver{},
		&stubCatalog{sources: []model.SourceMetadata{
			{ID: "example", Name: "Example News", Homepage: "https://example.com"},
			{ID: "second", Name: "Second News", Homepage: "https://example.com/second"},
		}},
		&stubPinger{},
	)

	recorder := httptest.NewRecorder()
	handler.Sources(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/sources", nil))

	body := decodeJSON(t, recorder)
	items := body["items"].([]any)
	if len(items) != 2 {
		t.Fatalf("expected 2 sources, got %d", len(items))
	}
	first := items[0].(map[string]any)
	if first["id"] != "example" || first["name"] != "Example News" || first["homepage"] != "https://example.com" {
		t.Errorf("unexpected first source: %v", first)
	}
	languages := first["languages"].([]any)
	if len(languages) != 2 || languages[0] != "en" || languages[1] != "ta" {
		t.Errorf("expected all observed languages for example, got %v", languages)
	}
	if coverage.requestedLanguage != "" {
		t.Errorf("expected full language coverage query, got %q", coverage.requestedLanguage)
	}
}

func TestV2SourcesLanguageFilterPreservesFullCoverage(t *testing.T) {
	coverage := &stubCoverage{entries: []model.SourceCoverage{
		{SourceID: "example", Language: "en", Count: 5},
		{SourceID: "example", Language: "ta", Count: 2},
		{SourceID: "second", Language: "si", Count: 3},
	}}
	handler := NewV2Handler(
		&stubV2Articles{},
		&stubV2Search{},
		coverage,
		stubResolver{},
		&stubCatalog{sources: []model.SourceMetadata{
			{ID: "example", Name: "Example News"},
			{ID: "second", Name: "Second News"},
		}},
		&stubPinger{},
	)

	recorder := httptest.NewRecorder()
	handler.Sources(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/sources?language=en", nil))

	body := decodeJSON(t, recorder)
	items := body["items"].([]any)
	if len(items) != 1 {
		t.Fatalf("expected one English source, got %d", len(items))
	}
	item := items[0].(map[string]any)
	if item["id"] != "example" {
		t.Fatalf("expected example source, got %v", item["id"])
	}
	languages := item["languages"].([]any)
	if len(languages) != 2 || languages[0] != "en" || languages[1] != "ta" {
		t.Errorf("expected full observed languages in filtered result, got %v", languages)
	}
	if coverage.requestedLanguage != "" {
		t.Errorf("expected full language coverage query, got %q", coverage.requestedLanguage)
	}
}

func TestV2SourcesRejectsUnsupportedLanguage(t *testing.T) {
	handler := testV2Handler(nil, nil)

	recorder := httptest.NewRecorder()
	handler.Sources(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/sources?language=fr", nil))

	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", recorder.Code)
	}
	body := decodeJSON(t, recorder)
	if body["code"] != "invalid_language" {
		t.Errorf("unexpected error code: %v", body["code"])
	}
}

func TestV2SourcesLanguageFilterWithNoCoverageReturnsEmptyList(t *testing.T) {
	handler := NewV2Handler(
		&stubV2Articles{},
		&stubV2Search{},
		&stubCoverage{entries: []model.SourceCoverage{
			{SourceID: "example", Language: "en", Count: 5},
		}},
		stubResolver{},
		&stubCatalog{},
		&stubPinger{},
	)

	recorder := httptest.NewRecorder()
	handler.Sources(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/sources?language=si", nil))

	body := decodeJSON(t, recorder)
	items, ok := body["items"].([]any)
	if !ok || items == nil || len(items) != 0 {
		t.Errorf("expected an empty source list, got %v", body["items"])
	}
}

func TestV2HealthReportsBuildIdentity(t *testing.T) {
	handler := NewV2Handler(&stubV2Articles{}, &stubV2Search{}, &stubCoverage{}, stubResolver{}, &stubCatalog{}, &stubPinger{})

	recorder := httptest.NewRecorder()
	handler.Health(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/health", nil))

	if recorder.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d", recorder.Code)
	}
	body := decodeJSON(t, recorder)
	if body["status"] != "ok" || body["db"] != "ok" {
		t.Errorf("unexpected health: %v", body)
	}
	if _, ok := body["git_sha"]; !ok {
		t.Errorf("expected git_sha in health: %v", body)
	}
}

func TestV2HealthDegradedWhenDatabaseIsDown(t *testing.T) {
	handler := NewV2Handler(&stubV2Articles{}, &stubV2Search{}, &stubCoverage{}, stubResolver{}, &stubCatalog{}, &stubPinger{err: errors.New("down")})

	recorder := httptest.NewRecorder()
	handler.Health(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/health", nil))

	if recorder.Code != http.StatusServiceUnavailable {
		t.Fatalf("expected 503, got %d", recorder.Code)
	}
	body := decodeJSON(t, recorder)
	if body["db"] != "error" {
		t.Errorf("expected db=error, got %v", body["db"])
	}
}

// TestV2HealthCountsOnlyKnownSourceIDs checks that a health row stored under a
// key the catalog does not know, such as a display name left by an older build,
// does not deflate the healthy source count.
func TestV2HealthCountsOnlyKnownSourceIDs(t *testing.T) {
	handler := NewV2Handler(
		&stubV2Articles{},
		&stubV2Search{},
		&stubCoverage{},
		stubResolver{},
		&stubCatalog{sources: []model.SourceMetadata{
			{ID: "derana", Name: "Derana"},
			{ID: "bbc", Name: "BBC"},
		}},
		&stubPinger{},
		&stubHealthReader{rows: []model.SourceHealth{
			{SourceID: "Derana", Language: "en", ConsecutiveFailures: 5, LastAttemptMillis: 2000},
			{SourceID: "bbc", Language: "en", ConsecutiveFailures: 2, LastAttemptMillis: 1000},
		}},
	)

	recorder := httptest.NewRecorder()
	handler.Health(recorder, httptest.NewRequest(http.MethodGet, "/api/v2/health", nil))

	body := decodeJSON(t, recorder)
	if body["sources_total"] != float64(2) {
		t.Errorf("expected sources_total 2, got %v", body["sources_total"])
	}
	if body["sources_healthy"] != float64(1) {
		t.Errorf("expected sources_healthy 1 (only bbc is unhealthy), got %v", body["sources_healthy"])
	}
}

func joinStrings(values []string, separator string) string {
	result := ""
	for i, value := range values {
		if i > 0 {
			result += separator
		}
		result += value
	}
	return result
}

func repeatString(value string, count int) string {
	result := ""
	for i := 0; i < count; i++ {
		result += value
	}
	return result
}
