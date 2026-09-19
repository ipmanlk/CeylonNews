package store

import (
	"context"
	"strings"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/model"
)

// TestListFeedPagesExactlyWhenBatchSharesOneTimestamp locks the keyset
// behaviour: 500 rows inserted in one transaction share an ingested_at, and the
// (ingested_at, id) cursor still visits each row exactly once.
func TestListFeedPagesExactlyWhenBatchSharesOneTimestamp(t *testing.T) {
	db := setupTestDB(t)
	store := NewArticleStore(db)
	ctx := context.Background()

	articles := newTestArticles(500)
	if _, err := store.BulkUpsert(ctx, articles); err != nil {
		t.Fatalf("BulkUpsert failed: %v", err)
	}

	var distinctTimestamps int
	if err := db.QueryRow(`SELECT COUNT(DISTINCT ingested_at) FROM articles`).Scan(&distinctTimestamps); err != nil {
		t.Fatalf("failed to count timestamps: %v", err)
	}
	if distinctTimestamps != 1 {
		t.Fatalf("expected one shared timestamp, got %d", distinctTimestamps)
	}

	const pageSize = 50
	seen := map[int64]int{}
	var cursor *model.Keyset

	for {
		page, err := store.ListFeed(ctx, model.FeedQuery{Cursor: cursor, Limit: pageSize})
		if err != nil {
			t.Fatalf("ListFeed failed: %v", err)
		}

		hasMore := len(page) > pageSize
		if hasMore {
			page = page[:pageSize]
		}
		for _, article := range page {
			seen[article.ID]++
		}

		if !hasMore {
			break
		}
		last := page[len(page)-1]
		cursor = &model.Keyset{IngestedAtMillis: last.IngestedAtMillis, ID: last.ID}
	}

	if len(seen) != 500 {
		t.Fatalf("expected 500 distinct rows, got %d", len(seen))
	}
	for id, count := range seen {
		if count != 1 {
			t.Fatalf("row %d was returned %d times", id, count)
		}
	}
}

func TestListFeedSinceIsInclusive(t *testing.T) {
	db := setupTestDB(t)
	store := NewArticleStore(db)
	ctx := context.Background()

	ids, err := store.BulkUpsert(ctx, newTestArticles(2))
	if err != nil {
		t.Fatalf("BulkUpsert failed: %v", err)
	}

	base := time.Date(2026, 9, 13, 5, 0, 0, 0, time.UTC).UnixMilli()
	for i, id := range ids {
		if _, err := db.ExecContext(ctx, `UPDATE articles SET ingested_at = ? WHERE id = ?`, base+int64(i)*1000, id); err != nil {
			t.Fatalf("failed to set timestamp: %v", err)
		}
	}

	all, err := store.ListFeed(ctx, model.FeedQuery{SinceMillis: &base, Limit: 10})
	if err != nil {
		t.Fatalf("ListFeed failed: %v", err)
	}
	if len(all) != 2 {
		t.Fatalf("since=base should include both rows, got %d", len(all))
	}

	latest := base + 1000
	recent, err := store.ListFeed(ctx, model.FeedQuery{SinceMillis: &latest, Limit: 10})
	if err != nil {
		t.Fatalf("ListFeed failed: %v", err)
	}
	if len(recent) != 1 {
		t.Fatalf("since=latest should include one row, got %d", len(recent))
	}
}

func TestUpsertDoesNotDowngradeContent(t *testing.T) {
	db := setupTestDB(t)
	store := NewArticleStore(db)
	ctx := context.Background()

	better := newTestArticle(func(a *model.ScrapedArticle) {
		a.URL = "https://example.com/story"
		a.Title = "The full title"
		a.ContentText = "A long and complete body that is definitely the best version of this story so far."
		a.ContentHTML = "<p>A long and complete body that is definitely the best version of this story so far.</p>"
	})
	if _, err := store.Upsert(ctx, better); err != nil {
		t.Fatalf("first Upsert failed: %v", err)
	}

	before, err := store.GetByIDV2(ctx, 1)
	if err != nil {
		t.Fatalf("GetByIDV2 failed: %v", err)
	}

	time.Sleep(5 * time.Millisecond)

	worse := newTestArticle(func(a *model.ScrapedArticle) {
		a.URL = "https://example.com/story"
		a.Title = ""
		a.ContentText = "short"
		a.ContentHTML = "<p>short</p>"
		a.ImageURL = nil
	})
	if _, err := store.Upsert(ctx, worse); err != nil {
		t.Fatalf("second Upsert failed: %v", err)
	}

	after, err := store.GetByIDV2(ctx, 1)
	if err != nil {
		t.Fatalf("GetByIDV2 failed: %v", err)
	}

	if after.Title != "The full title" {
		t.Errorf("title was downgraded to %q", after.Title)
	}
	if after.ContentText != better.ContentText {
		t.Errorf("content_text was downgraded to %q", after.ContentText)
	}
	if after.ContentHTML != better.ContentHTML {
		t.Errorf("content_html was downgraded to %q", after.ContentHTML)
	}
	if after.ImageURL == nil || *after.ImageURL != *better.ImageURL {
		t.Errorf("image_url was dropped")
	}
	if after.UpdatedAtMillis != before.UpdatedAtMillis {
		t.Errorf("updated_at churned with no material change: %d -> %d", before.UpdatedAtMillis, after.UpdatedAtMillis)
	}
}

func TestUpsertBumpsUpdatedAtOnMaterialChange(t *testing.T) {
	db := setupTestDB(t)
	store := NewArticleStore(db)
	ctx := context.Background()

	original := newTestArticle(func(a *model.ScrapedArticle) {
		a.URL = "https://example.com/story"
		a.ContentText = "short body"
		a.ContentHTML = "<p>short body</p>"
	})
	if _, err := store.Upsert(ctx, original); err != nil {
		t.Fatalf("first Upsert failed: %v", err)
	}
	before, err := store.GetByIDV2(ctx, 1)
	if err != nil {
		t.Fatalf("GetByIDV2 failed: %v", err)
	}

	time.Sleep(5 * time.Millisecond)

	longer := newTestArticle(func(a *model.ScrapedArticle) {
		a.URL = "https://example.com/story"
		a.ContentText = "a materially longer body that replaces the earlier version"
		a.ContentHTML = "<p>a materially longer body that replaces the earlier version</p>"
	})
	if _, err := store.Upsert(ctx, longer); err != nil {
		t.Fatalf("second Upsert failed: %v", err)
	}
	after, err := store.GetByIDV2(ctx, 1)
	if err != nil {
		t.Fatalf("GetByIDV2 failed: %v", err)
	}

	if after.ContentText != longer.ContentText {
		t.Errorf("longer content was not stored: got %q", after.ContentText)
	}
	if after.UpdatedAtMillis <= before.UpdatedAtMillis {
		t.Errorf("updated_at was not bumped on a material change: %d -> %d", before.UpdatedAtMillis, after.UpdatedAtMillis)
	}
}

func TestUpsertDedupesTrackingVariants(t *testing.T) {
	db := setupTestDB(t)
	store := NewArticleStore(db)
	ctx := context.Background()

	first := newTestArticle(func(a *model.ScrapedArticle) {
		a.URL = "https://example.com/story?utm_source=twitter&utm_medium=social"
	})
	second := newTestArticle(func(a *model.ScrapedArticle) {
		a.URL = "https://example.com/story?fbclid=abc123"
	})
	third := newTestArticle(func(a *model.ScrapedArticle) {
		a.URL = "https://example.com/story"
	})

	for _, article := range []model.ScrapedArticle{first, second, third} {
		if _, err := store.Upsert(ctx, article); err != nil {
			t.Fatalf("Upsert failed: %v", err)
		}
	}

	count, err := store.Count(ctx, model.ArticleFilter{})
	if err != nil {
		t.Fatalf("Count failed: %v", err)
	}
	if count != 1 {
		t.Fatalf("expected one deduplicated row, got %d", count)
	}

	stored, err := store.GetByIDV2(ctx, 1)
	if err != nil {
		t.Fatalf("GetByIDV2 failed: %v", err)
	}
	if stored.CanonicalURL != "https://example.com/story" {
		t.Fatalf("unexpected canonical url: %q", stored.CanonicalURL)
	}
}

func TestSearchV2ReturnsPlainSnippets(t *testing.T) {
	db := setupTestDB(t)
	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)
	ctx := context.Background()

	articles := newTestArticles(3, func(i int, a *model.ScrapedArticle) {
		a.Title = "Weather update"
		a.ContentText = "The weather forecast for the weekend mentions heavy rain across the island."
	})
	if _, err := articleStore.BulkCreate(ctx, articles); err != nil {
		t.Fatalf("BulkCreate failed: %v", err)
	}

	results, err := searchStore.SearchV2(ctx, model.SearchQueryV2{Query: "weather", Limit: 10})
	if err != nil {
		t.Fatalf("SearchV2 failed: %v", err)
	}
	if len(results) != 3 {
		t.Fatalf("expected 3 results, got %d", len(results))
	}
	for _, result := range results {
		if result.RelevanceScore <= 0 {
			t.Errorf("expected a positive relevance, got %f", result.RelevanceScore)
		}
		if result.Snippet == "" {
			t.Errorf("expected a snippet")
		}
		for _, marker := range []string{"<b>", "</b>"} {
			if strings.Contains(result.Snippet, marker) {
				t.Errorf("v2 snippet contains %q: %q", marker, result.Snippet)
			}
		}
	}
}

func TestListSourceCoverage(t *testing.T) {
	db := setupTestDB(t)
	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)
	ctx := context.Background()

	articles := newTestArticles(3, func(i int, a *model.ScrapedArticle) {
		switch i {
		case 0:
			a.SourceID = "alpha"
			a.Language = model.LangEn
		case 1:
			a.SourceID = "alpha"
			a.Language = model.LangSi
		default:
			a.SourceID = "beta"
			a.Language = model.LangEn
		}
	})
	if _, err := articleStore.BulkCreate(ctx, articles); err != nil {
		t.Fatalf("BulkCreate failed: %v", err)
	}

	coverage, err := searchStore.ListSourceCoverage(ctx, "")
	if err != nil {
		t.Fatalf("ListSourceCoverage failed: %v", err)
	}
	if len(coverage) != 3 {
		t.Fatalf("expected 3 coverage rows, got %d", len(coverage))
	}

	english, err := searchStore.ListSourceCoverage(ctx, "en")
	if err != nil {
		t.Fatalf("ListSourceCoverage failed: %v", err)
	}
	if len(english) != 2 {
		t.Fatalf("expected 2 English coverage rows, got %d", len(english))
	}
}
