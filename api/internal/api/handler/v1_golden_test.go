package handler

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"reflect"
	"testing"

	"ipmanlk/cnapi/internal/model"
)

// TestV1ShapeLock pins the field set and JSON types of every v1 response. The
// v1 contract is frozen for the released app, so adding, removing or retyping a
// field fails the build.
func TestV1ShapeLock(t *testing.T) {
	article := sampleArticle()
	article.ImageURL = nil
	article.ContentHTML = "<p>Body</p>"

	service := &stubArticleService{
		listFn: func(context.Context, model.ArticleFilter) (*model.Paginated[*model.Article], error) {
			return model.NewPaginated([]*model.Article{article}, 1, 1, 20), nil
		},
		getFn: func(context.Context, int64, model.ArticleFilter) (*model.Article, error) {
			return article, nil
		},
	}
	searchStore := &stubSearchStore{
		searchFn: func(context.Context, model.SearchFilter) (*model.Paginated[*model.SearchResult], error) {
			return model.NewPaginated([]*model.SearchResult{{Article: *article, RelevanceScore: 1.0, Snippet: "<b>Story</b>"}}, 1, 1, 20), nil
		},
		sources: []model.SourceInfo{{ID: "bbc", Name: "BBC"}},
		recent:  []*model.Article{article},
	}

	articleHandler := NewArticleHandler(service, stubResolver{names: map[string]string{"bbc": "BBC"}})
	searchHandler := NewSearchHandler(searchStore, stubResolver{names: map[string]string{"bbc": "BBC"}})

	recorder := httptest.NewRecorder()
	articleHandler.List(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/articles", nil))
	articlesList := jsonShape(t, recorder.Body.Bytes())

	recorder = httptest.NewRecorder()
	request := httptest.NewRequest(http.MethodGet, "/api/v1/articles/7?include_text=true", nil)
	request.SetPathValue("id", "7")
	articleHandler.GetByID(recorder, request)
	articleDetail := jsonShape(t, recorder.Body.Bytes())

	recorder = httptest.NewRecorder()
	searchHandler.Search(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/search?query=story", nil))
	search := jsonShape(t, recorder.Body.Bytes())

	recorder = httptest.NewRecorder()
	searchHandler.GetRecentArticles(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/search/recent", nil))
	recent := jsonShape(t, recorder.Body.Bytes())

	recorder = httptest.NewRecorder()
	searchHandler.GetSourcesByLanguage(recorder, httptest.NewRequest(http.MethodGet, "/api/v1/search/sources/by-language?language=en", nil))
	sourcesByLanguage := jsonShape(t, recorder.Body.Bytes())

	articleFields := func(extra map[string]any) map[string]any {
		fields := map[string]any{
			"id": "number", "source_id": "string", "source_name": "string",
			"title": "string", "url": "string", "language": "string",
			"published_at": "string", "created_at": "string",
		}
		for key, value := range extra {
			fields[key] = value
		}
		return fields
	}
	pageFields := map[string]any{
		"has_next": "bool", "has_prev": "bool", "page": "number",
		"per_page": "number", "total": "number", "total_pages": "number",
	}

	wantList := map[string]any{"data": []any{articleFields(nil)}}
	wantSearch := map[string]any{"data": []any{articleFields(map[string]any{"relevance_score": "number", "snippet": "string"})}}
	wantRecent := map[string]any{"articles": []any{articleFields(map[string]any{"relevance_score": "number"})}, "count": "number"}
	for key, value := range pageFields {
		wantList[key] = value
		wantSearch[key] = value
	}

	want := map[string]any{
		"articles_list": wantList,
		"article_detail": articleFields(map[string]any{
			"content_html": "string", "content_text": "string",
		}),
		"search":              wantSearch,
		"recent":              wantRecent,
		"sources_by_language": map[string]any{"language": "string", "sources": []any{map[string]any{"id": "string", "name": "string"}}},
	}

	got := map[string]any{
		"articles_list":       articlesList,
		"article_detail":      articleDetail,
		"search":              search,
		"recent":              recent,
		"sources_by_language": sourcesByLanguage,
	}

	if !reflect.DeepEqual(got, want) {
		t.Fatalf("v1 response shape drifted:\n got: %#v\nwant: %#v", got, want)
	}
}

// jsonShape renders a JSON document as a nested type description.
func jsonShape(t *testing.T, body []byte) any {
	t.Helper()

	var value any
	if err := json.Unmarshal(body, &value); err != nil {
		t.Fatalf("failed to decode body: %v", err)
	}
	return describeShape(value)
}

func describeShape(value any) any {
	switch typed := value.(type) {
	case nil:
		return "null"
	case bool:
		return "bool"
	case float64:
		return "number"
	case string:
		return "string"
	case []any:
		if len(typed) == 0 {
			return []any{"empty"}
		}
		return []any{describeShape(typed[0])}
	case map[string]any:
		shape := map[string]any{}
		for key, nested := range typed {
			shape[key] = describeShape(nested)
		}
		return shape
	default:
		return "unknown"
	}
}
