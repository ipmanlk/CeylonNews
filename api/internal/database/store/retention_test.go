package store

import (
	"context"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/model"
)

func TestArticleStore_PruneOlderThan(t *testing.T) {
	db := setupTestDB(t)
	store := NewArticleStore(db)
	searchStore := NewSearchStore(db)
	ctx := context.Background()

	seedArticles(t, store, 3, "old")
	seedArticles(t, store, 2, "new")

	// Age the old rows and give them a word that only they contain, so the FTS
	// index can be checked after the delete.
	past := time.Now().AddDate(0, 0, -200)
	if _, err := db.ExecContext(ctx,
		`UPDATE articles SET ingested_at = ?, title = 'zebraword story', content_text = 'zebraword content'
		 WHERE url LIKE 'https://example.com/old-%'`, past.UTC().UnixMilli()); err != nil {
		t.Fatalf("failed to age articles: %v", err)
	}

	before, err := searchStore.Search(ctx, model.SearchFilter{Query: "zebraword", Limit: 10})
	if err != nil {
		t.Fatalf("unexpected search error: %v", err)
	}
	if len(before.Data) != 3 {
		t.Fatalf("expected 3 searchable old articles, got %d", len(before.Data))
	}

	deleted, err := store.PruneOlderThan(ctx, time.Now().AddDate(0, 0, -90))
	if err != nil {
		t.Fatalf("unexpected prune error: %v", err)
	}
	if deleted != 3 {
		t.Fatalf("expected 3 articles pruned, got %d", deleted)
	}

	remaining, err := store.Count(ctx, model.ArticleFilter{})
	if err != nil {
		t.Fatalf("unexpected count error: %v", err)
	}
	if remaining != 2 {
		t.Fatalf("expected 2 articles to remain, got %d", remaining)
	}

	after, err := searchStore.Search(ctx, model.SearchFilter{Query: "zebraword", Limit: 10})
	if err != nil {
		t.Fatalf("unexpected search error: %v", err)
	}
	if len(after.Data) != 0 {
		t.Fatalf("expected the FTS index to drop pruned rows, got %d results", len(after.Data))
	}
}
