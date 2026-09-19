package store

import (
	"context"
	"database/sql"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/model"
)

// insertRow inserts one article with explicit epoch-millisecond timestamps so
// the frozen v1 derivations can be checked exactly.
func insertRow(t *testing.T, db *sql.DB, sourceID, slug string, ingestedAt int64, publishedAt *int64) int64 {
	t.Helper()

	result, err := db.Exec(
		`INSERT INTO articles (source_id, canonical_url, url, title, excerpt, content_text, content_html,
		    language, configured_language, language_source, ingested_at, published_at_ms, published_at_trusted, updated_at)
		 VALUES (?, ?, ?, ?, NULL, ?, ?, 'en', 'en', 'config', ?, ?, 0, ?)`,
		sourceID,
		"https://example.com/"+slug,
		"https://example.com/"+slug,
		"Title "+slug,
		"Content about "+slug+" and the weather forecast for the weekend.",
		"<p>Content about "+slug+"</p>",
		ingestedAt,
		publishedAt,
		ingestedAt,
	)
	if err != nil {
		t.Fatalf("failed to insert row: %v", err)
	}
	id, err := result.LastInsertId()
	if err != nil {
		t.Fatalf("failed to read insert id: %v", err)
	}
	return id
}

func millis(value int64) *int64 { return &value }

func TestV1ListFiltersOnCoalescedPublishedAt(t *testing.T) {
	db := setupTestDB(t)
	store := NewArticleStore(db)
	ctx := context.Background()

	insertRow(t, db, "alpha", "old", 1000, millis(1000))
	insertRow(t, db, "alpha", "new-pub", 2000, millis(5000))
	insertRow(t, db, "alpha", "no-pub", 9000, nil)

	start := time.UnixMilli(3000).UTC()
	result, err := store.List(ctx, model.ArticleFilter{StartDate: &start, Limit: 10})
	if err != nil {
		t.Fatalf("List failed: %v", err)
	}
	if len(result) != 2 {
		t.Fatalf("expected 2 rows at or after the cutoff, got %d", len(result))
	}
	for _, article := range result {
		if article.URL == "https://example.com/old" {
			t.Errorf("the old row leaked past the start filter")
		}
	}

	end := time.UnixMilli(3000).UTC()
	result, err = store.List(ctx, model.ArticleFilter{EndDate: &end, Limit: 10})
	if err != nil {
		t.Fatalf("List failed: %v", err)
	}
	if len(result) != 1 || result[0].URL != "https://example.com/old" {
		t.Fatalf("expected only the old row before the end filter, got %+v", result)
	}
}

func TestV1ListBeforeIDAndOffsetPaging(t *testing.T) {
	db := setupTestDB(t)
	store := NewArticleStore(db)
	ctx := context.Background()

	for i := 0; i < 4; i++ {
		insertRow(t, db, "alpha", string(rune('a'+i)), int64(1000+i), nil)
	}

	first, err := store.ListPaginated(ctx, model.ArticleFilter{Limit: 2})
	if err != nil {
		t.Fatalf("ListPaginated failed: %v", err)
	}
	if len(first.Data) != 2 || first.Data[0].ID != 4 || first.Data[1].ID != 3 {
		t.Fatalf("expected ids [4 3], got %+v", idsOf(first.Data))
	}
	if !first.HasNext {
		t.Errorf("expected has_next")
	}

	cursor := int64(3)
	second, err := store.ListPaginated(ctx, model.ArticleFilter{Limit: 2, BeforeID: &cursor})
	if err != nil {
		t.Fatalf("ListPaginated failed: %v", err)
	}
	if idsOf(second.Data)[0] != 2 || idsOf(second.Data)[1] != 1 {
		t.Fatalf("expected ids [2 1], got %+v", idsOf(second.Data))
	}

	offset, err := store.ListPaginated(ctx, model.ArticleFilter{Limit: 2, Offset: 2})
	if err != nil {
		t.Fatalf("ListPaginated failed: %v", err)
	}
	if idsOf(offset.Data)[0] != 2 || idsOf(offset.Data)[1] != 1 {
		t.Fatalf("expected offset paging to return [2 1], got %+v", idsOf(offset.Data))
	}
}

func TestV1SearchRanksDescending(t *testing.T) {
	db := setupTestDB(t)
	store := NewSearchStore(db)
	ctx := context.Background()

	insertRow(t, db, "alpha", "one", 1000, nil)
	insertRow(t, db, "alpha", "two", 2000, nil)

	results, err := store.Search(ctx, model.SearchFilter{Query: "weather", Limit: 10})
	if err != nil {
		t.Fatalf("Search failed: %v", err)
	}
	if len(results.Data) != 2 {
		t.Fatalf("expected 2 hits, got %d", len(results.Data))
	}
	for i := 1; i < len(results.Data); i++ {
		if results.Data[i].RelevanceScore > results.Data[i-1].RelevanceScore {
			t.Fatalf("search results are not ranked descending: %v", results.Data)
		}
	}
}

func TestV1RecentOrdersByIDDescending(t *testing.T) {
	db := setupTestDB(t)
	store := NewSearchStore(db)
	ctx := context.Background()

	for i := 0; i < 3; i++ {
		insertRow(t, db, "alpha", string(rune('a'+i)), int64(1000+i), nil)
	}

	recent, err := store.GetRecentArticles(ctx, nil, nil, 10)
	if err != nil {
		t.Fatalf("GetRecentArticles failed: %v", err)
	}
	if len(recent) != 3 || recent[0].ID != 3 || recent[2].ID != 1 {
		t.Fatalf("expected ids [3 2 1], got %+v", idsOf(recent))
	}
}

func idsOf(articles []*model.Article) []int64 {
	ids := make([]int64, len(articles))
	for i, article := range articles {
		ids[i] = article.ID
	}
	return ids
}
