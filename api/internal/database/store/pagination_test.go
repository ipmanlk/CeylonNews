package store

import (
	"context"
	"fmt"
	"testing"

	"ipmanlk/cnapi/internal/model"
)

func seedArticles(t *testing.T, store *ArticleStore, count int, prefix string) {
	t.Helper()

	articles := newTestArticles(count)
	for i := range articles {
		articles[i].URL = fmt.Sprintf("https://example.com/%s-%d", prefix, i)
	}

	if _, err := store.BulkCreate(context.Background(), articles); err != nil {
		t.Fatalf("failed to seed articles: %v", err)
	}
}

func TestArticleStore_ListPaginated_HasNextTracksRemainingRows(t *testing.T) {
	store := NewArticleStore(setupTestDB(t))
	seedArticles(t, store, 5, "page")

	first, err := store.ListPaginated(context.Background(), model.ArticleFilter{Limit: 2})
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if len(first.Data) != 2 {
		t.Fatalf("expected 2 articles, got %d", len(first.Data))
	}
	if !first.HasNext {
		t.Error("expected has_next to be true while rows remain")
	}

	last, err := store.ListPaginated(context.Background(), model.ArticleFilter{Limit: 2, Offset: 4})
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if len(last.Data) != 1 {
		t.Fatalf("expected 1 remaining article, got %d", len(last.Data))
	}
	if last.HasNext {
		t.Error("expected has_next to be false on the last page")
	}
}

func TestArticleStore_ListPaginated_BeforeIDSkipsInserts(t *testing.T) {
	store := NewArticleStore(setupTestDB(t))
	seedArticles(t, store, 4, "cursor")

	ctx := context.Background()
	first, err := store.ListPaginated(ctx, model.ArticleFilter{Limit: 2})
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if len(first.Data) != 2 {
		t.Fatalf("expected 2 articles on the first page, got %d", len(first.Data))
	}
	if !first.HasNext {
		t.Fatal("expected another page after the first two articles")
	}

	// A scrape inserts a newer article between the two page requests. Offset
	// paging would shift the window and repeat or skip rows; the cursor must
	// not.
	seedArticles(t, store, 1, "cursor-new")

	cursor := first.Data[len(first.Data)-1].ID
	second, err := store.ListPaginated(ctx, model.ArticleFilter{Limit: 2, BeforeID: &cursor})
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}

	gotIDs := make([]int64, len(second.Data))
	for i, article := range second.Data {
		gotIDs[i] = article.ID
	}

	wantIDs := []int64{cursor - 1, cursor - 2}
	if len(gotIDs) != len(wantIDs) {
		t.Fatalf("expected ids %v, got %v", wantIDs, gotIDs)
	}
	for i := range wantIDs {
		if gotIDs[i] != wantIDs[i] {
			t.Fatalf("expected ids %v, got %v", wantIDs, gotIDs)
		}
	}
	if second.HasNext {
		t.Error("expected has_next to be false once the cursor passed the oldest row")
	}
}
