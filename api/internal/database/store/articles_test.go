package store

import (
	"context"
	"strings"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/model"
)

func TestArticleStore_Create(t *testing.T) {
	tests := []struct {
		name        string
		article     model.ScrapedArticle
		wantErr     bool
		errContains string
	}{
		{
			name:    "valid article with all fields",
			article: newTestArticle(),
			wantErr: false,
		},
		{
			name: "valid article with nil image URL",
			article: newTestArticle(func(a *model.ScrapedArticle) {
				a.ImageURL = nil
			}),
			wantErr: false,
		},
		{
			name: "valid article in Sinhala",
			article: newTestArticle(func(a *model.ScrapedArticle) {
				a.Language = model.LangSi
				a.SourceID = "Ada Derana"
			}),
			wantErr: false,
		},
		{
			name: "valid article in Tamil",
			article: newTestArticle(func(a *model.ScrapedArticle) {
				a.Language = model.LangTa
				a.SourceID = "BBC Tamil"
			}),
			wantErr: false,
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			db := setupTestDB(t)

			store := NewArticleStore(db)

			// Create the article
			id, err := store.Create(context.Background(), tt.article)

			// Check error expectations
			if tt.wantErr {
				if err == nil {
					t.Errorf("Create() expected error, got nil")
					return
				}
				if tt.errContains != "" && !strings.Contains(err.Error(), tt.errContains) {
					t.Errorf("Create() error = %v, want error containing %v", err, tt.errContains)
				}
				return
			}

			if err != nil {
				t.Fatalf("Create() unexpected error: %v", err)
			}

			// Verify ID is valid
			if id <= 0 {
				t.Errorf("Create() returned invalid id: %d", id)
			}

			// Retrieve the article and verify it matches
			stored, err := store.GetByID(context.Background(), id)
			if err != nil {
				t.Fatalf("GetByID() failed: %v", err)
			}

			if stored == nil {
				t.Fatal("GetByID() returned nil article")
			}

			// Verify stored ID matches returned ID
			if stored.ID != id {
				t.Errorf("Stored ID mismatch: got %d, want %d", stored.ID, id)
			}

			// Verify all fields match
			assertArticleEqual(t, stored, tt.article)
		})
	}
}

func TestArticleStore_Create_DuplicateURL(t *testing.T) {
	db := setupTestDB(t)

	store := NewArticleStore(db)

	// Create first article
	article := newTestArticle()
	id1, err := store.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("First Create() failed: %v", err)
	}

	// Try to create article with same URL
	article2 := newTestArticle()
	article2.URL = article.URL // Same URL
	article2.Title = "Different Title"

	id2, err := store.Create(context.Background(), article2)
	if err == nil {
		t.Errorf("Create() with duplicate URL should fail, but got id: %d", id2)
	}

	if !strings.Contains(err.Error(), "UNIQUE") && !strings.Contains(err.Error(), "constraint") {
		t.Errorf("Create() error should mention UNIQUE constraint, got: %v", err)
	}

	// Verify first article still exists and unchanged
	stored, err := store.GetByID(context.Background(), id1)
	if err != nil {
		t.Fatalf("GetByID() failed: %v", err)
	}

	if stored.Title != article.Title {
		t.Errorf("Original article was modified: got title %s, want %s", stored.Title, article.Title)
	}
}

func TestArticleStore_Create_Timestamps(t *testing.T) {
	db := setupTestDB(t)

	store := NewArticleStore(db)

	before := time.Now().Add(-time.Millisecond)
	article := newTestArticle()

	id, err := store.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	after := time.Now().Add(time.Millisecond)

	stored, err := store.GetByID(context.Background(), id)
	if err != nil {
		t.Fatalf("GetByID() failed: %v", err)
	}

	// Verify CreatedAt and UpdatedAt are set and within reasonable time range
	if stored.CreatedAt.Before(before) || stored.CreatedAt.After(after) {
		t.Errorf("CreatedAt %v is not within expected range [%v, %v]", stored.CreatedAt, before, after)
	}

	if stored.UpdatedAt.Before(before) || stored.UpdatedAt.After(after) {
		t.Errorf("UpdatedAt %v is not within expected range [%v, %v]", stored.UpdatedAt, before, after)
	}

	// For new articles, CreatedAt and UpdatedAt should be very close (within 1 second)
	timeDiff := stored.UpdatedAt.Sub(stored.CreatedAt)
	if timeDiff > time.Second {
		t.Errorf("CreatedAt and UpdatedAt differ by %v, expected them to be nearly equal for new article", timeDiff)
	}
}

func TestArticleStore_GetByID(t *testing.T) {
	db := setupTestDB(t)

	store := NewArticleStore(db)

	t.Run("existing article", func(t *testing.T) {
		article := newTestArticle()
		id, err := store.Create(context.Background(), article)
		if err != nil {
			t.Fatalf("Create() failed: %v", err)
		}

		stored, err := store.GetByID(context.Background(), id)
		if err != nil {
			t.Fatalf("GetByID() failed: %v", err)
		}

		if stored == nil {
			t.Fatal("GetByID() returned nil")
		}

		assertArticleEqual(t, stored, article)
	})

	t.Run("non-existing article", func(t *testing.T) {
		stored, err := store.GetByID(context.Background(), 99999)
		if err != nil {
			t.Fatalf("GetByID() should not error for non-existing ID: %v", err)
		}

		if stored != nil {
			t.Errorf("GetByID() should return nil for non-existing ID, got: %+v", stored)
		}
	})
}

func TestArticleStore_GetByURL(t *testing.T) {
	db := setupTestDB(t)

	store := NewArticleStore(db)

	t.Run("existing article", func(t *testing.T) {
		article := newTestArticle()
		_, err := store.Create(context.Background(), article)
		if err != nil {
			t.Fatalf("Create() failed: %v", err)
		}

		stored, err := store.GetByURL(context.Background(), article.URL)
		if err != nil {
			t.Fatalf("GetByURL() failed: %v", err)
		}

		if stored == nil {
			t.Fatal("GetByURL() returned nil")
		}

		assertArticleEqual(t, stored, article)
	})

	t.Run("non-existing article", func(t *testing.T) {
		stored, err := store.GetByURL(context.Background(), "https://nonexistent.com/article")
		if err != nil {
			t.Fatalf("GetByURL() should not error for non-existing URL: %v", err)
		}

		if stored != nil {
			t.Errorf("GetByURL() should return nil for non-existing URL, got: %+v", stored)
		}
	})
}

func TestArticleStore_ExistsByURL(t *testing.T) {
	db := setupTestDB(t)

	store := NewArticleStore(db)

	article := newTestArticle()
	_, err := store.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	t.Run("existing article", func(t *testing.T) {
		exists, err := store.ExistsByURL(context.Background(), article.URL)
		if err != nil {
			t.Fatalf("ExistsByURL() failed: %v", err)
		}

		if !exists {
			t.Error("ExistsByURL() should return true for existing URL")
		}
	})

	t.Run("non-existing article", func(t *testing.T) {
		exists, err := store.ExistsByURL(context.Background(), "https://nonexistent.com/article")
		if err != nil {
			t.Fatalf("ExistsByURL() failed: %v", err)
		}

		if exists {
			t.Error("ExistsByURL() should return false for non-existing URL")
		}
	})
}

func TestArticleStore_Upsert(t *testing.T) {
	t.Run("insert new article", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		article := newTestArticle()
		id, err := store.Upsert(context.Background(), article)
		if err != nil {
			t.Fatalf("Upsert() failed: %v", err)
		}

		if id <= 0 {
			t.Errorf("Upsert() returned invalid id: %d", id)
		}

		// Verify article was inserted
		stored, err := store.GetByID(context.Background(), id)
		if err != nil {
			t.Fatalf("GetByID() failed: %v", err)
		}

		if stored == nil {
			t.Fatal("GetByID() returned nil")
		}

		assertArticleEqual(t, stored, article)
	})

	t.Run("update existing article", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		// Create initial article
		original := newTestArticle()
		id1, err := store.Create(context.Background(), original)
		if err != nil {
			t.Fatalf("Create() failed: %v", err)
		}

		// Small delay to ensure different timestamps
		time.Sleep(10 * time.Millisecond)

		// Upsert with same URL but different content
		updated := newTestArticle()
		updated.URL = original.URL // Same URL
		updated.Title = "Updated Title"
		updated.ContentText = "Updated content with new information that is deliberately longer than the original body text."
		updated.ContentHTML = "<p>Updated content with new information that is deliberately longer than the original body text.</p>"
		newImageURL := "https://example.com/new-image.jpg"
		updated.ImageURL = &newImageURL

		id2, err := store.Upsert(context.Background(), updated)
		if err != nil {
			t.Fatalf("Upsert() failed: %v", err)
		}

		// ID should be the same (it's an update, not a new insert)
		if id2 != id1 {
			t.Errorf("Upsert() returned different ID: got %d, want %d", id2, id1)
		}

		// Verify article was updated
		stored, err := store.GetByID(context.Background(), id1)
		if err != nil {
			t.Fatalf("GetByID() failed: %v", err)
		}

		if stored.Title != updated.Title {
			t.Errorf("Title not updated: got %s, want %s", stored.Title, updated.Title)
		}
		if stored.ContentText != updated.ContentText {
			t.Errorf("ContentText not updated: got %s, want %s", stored.ContentText, updated.ContentText)
		}
		if stored.ContentHTML != updated.ContentHTML {
			t.Errorf("ContentHTML not updated: got %s, want %s", stored.ContentHTML, updated.ContentHTML)
		}
		if stored.ImageURL == nil || *stored.ImageURL != *updated.ImageURL {
			t.Errorf("ImageURL not updated")
		}

		// Verify only one article exists (no duplicate was created)
		count, err := store.Count(context.Background(), model.ArticleFilter{})
		if err != nil {
			t.Fatalf("Count() failed: %v", err)
		}
		if count != 1 {
			t.Errorf("Expected 1 article, found %d", count)
		}
	})

	t.Run("update preserves CreatedAt but updates UpdatedAt", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		// Create initial article
		original := newTestArticle()
		id, err := store.Create(context.Background(), original)
		if err != nil {
			t.Fatalf("Create() failed: %v", err)
		}

		firstStored, err := store.GetByID(context.Background(), id)
		if err != nil {
			t.Fatalf("GetByID() failed: %v", err)
		}

		// Wait a bit to ensure timestamp difference
		time.Sleep(10 * time.Millisecond)

		// Upsert the same URL with updated content
		updated := newTestArticle()
		updated.URL = original.URL
		updated.Title = "Updated Title"

		_, err = store.Upsert(context.Background(), updated)
		if err != nil {
			t.Fatalf("Upsert() failed: %v", err)
		}

		secondStored, err := store.GetByID(context.Background(), id)
		if err != nil {
			t.Fatalf("GetByID() failed: %v", err)
		}

		// CreatedAt should remain the same
		if !secondStored.CreatedAt.Equal(firstStored.CreatedAt) {
			t.Errorf("CreatedAt changed: before=%v, after=%v", firstStored.CreatedAt, secondStored.CreatedAt)
		}

		// UpdatedAt should be later
		if !secondStored.UpdatedAt.After(firstStored.UpdatedAt) {
			t.Errorf("UpdatedAt not updated: before=%v, after=%v", firstStored.UpdatedAt, secondStored.UpdatedAt)
		}
	})

	t.Run("upsert multiple times with same URL", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		article := newTestArticle()

		// First upsert (insert)
		id1, err := store.Upsert(context.Background(), article)
		if err != nil {
			t.Fatalf("First Upsert() failed: %v", err)
		}

		// Second upsert (update)
		article.Title = "Updated Once"
		id2, err := store.Upsert(context.Background(), article)
		if err != nil {
			t.Fatalf("Second Upsert() failed: %v", err)
		}

		// Third upsert (update again)
		article.Title = "Updated Twice"
		id3, err := store.Upsert(context.Background(), article)
		if err != nil {
			t.Fatalf("Third Upsert() failed: %v", err)
		}

		// All IDs should be the same
		if id1 != id2 || id2 != id3 {
			t.Errorf("IDs should be same: id1=%d, id2=%d, id3=%d", id1, id2, id3)
		}

		// Verify only one article exists
		count, err := store.Count(context.Background(), model.ArticleFilter{})
		if err != nil {
			t.Fatalf("Count() failed: %v", err)
		}
		if count != 1 {
			t.Errorf("Expected 1 article after multiple upserts, found %d", count)
		}

		// Verify final title
		stored, err := store.GetByID(context.Background(), id1)
		if err != nil {
			t.Fatalf("GetByID() failed: %v", err)
		}
		if stored.Title != "Updated Twice" {
			t.Errorf("Title not updated to final value: got %s", stored.Title)
		}
	})
}

func TestArticleStore_BulkCreate(t *testing.T) {
	t.Run("create multiple valid articles", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		articles := newTestArticles(5)
		ids, err := store.BulkCreate(context.Background(), articles)
		if err != nil {
			t.Fatalf("BulkCreate() failed: %v", err)
		}

		if len(ids) != 5 {
			t.Errorf("Expected 5 IDs, got %d", len(ids))
		}

		// Verify all articles were created
		for i, id := range ids {
			if id <= 0 {
				t.Errorf("Invalid ID at index %d: %d", i, id)
			}

			stored, err := store.GetByID(context.Background(), id)
			if err != nil {
				t.Fatalf("GetByID(%d) failed: %v", id, err)
			}

			if stored == nil {
				t.Fatalf("Article %d not found", id)
			}

			assertArticleEqual(t, stored, articles[i])
		}
	})

	t.Run("empty slice", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		ids, err := store.BulkCreate(context.Background(), []model.ScrapedArticle{})
		if err != nil {
			t.Fatalf("BulkCreate() with empty slice failed: %v", err)
		}

		if len(ids) != 0 {
			t.Errorf("Expected 0 IDs for empty slice, got %d", len(ids))
		}
	})

	t.Run("transaction rollback on duplicate URL", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		// Create first article
		firstArticle := newTestArticle()
		_, err := store.Create(context.Background(), firstArticle)
		if err != nil {
			t.Fatalf("Create() failed: %v", err)
		}

		// Try to bulk create with one duplicate URL
		articles := newTestArticles(3)
		articles[1].URL = firstArticle.URL // Duplicate URL in the middle

		ids, err := store.BulkCreate(context.Background(), articles)
		if err == nil {
			t.Errorf("BulkCreate() should fail with duplicate URL, got ids: %v", ids)
		}

		// Verify none of the bulk articles were created (transaction rollback)
		count, err := store.Count(context.Background(), model.ArticleFilter{})
		if err != nil {
			t.Fatalf("Count() failed: %v", err)
		}

		// Only the first article should exist
		if count != 1 {
			t.Errorf("Expected 1 article (transaction should rollback), found %d", count)
		}
	})

	t.Run("large batch", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		articles := newTestArticles(100)
		ids, err := store.BulkCreate(context.Background(), articles)
		if err != nil {
			t.Fatalf("BulkCreate() with 100 articles failed: %v", err)
		}

		if len(ids) != 100 {
			t.Errorf("Expected 100 IDs, got %d", len(ids))
		}

		// Verify count
		count, err := store.Count(context.Background(), model.ArticleFilter{})
		if err != nil {
			t.Fatalf("Count() failed: %v", err)
		}

		if count != 100 {
			t.Errorf("Expected 100 articles in DB, found %d", count)
		}
	})

	t.Run("mixed languages", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		articles := newTestArticles(3, func(i int, a *model.ScrapedArticle) {
			switch i {
			case 0:
				a.Language = model.LangEn
			case 1:
				a.Language = model.LangSi
			case 2:
				a.Language = model.LangTa
			}
		})

		ids, err := store.BulkCreate(context.Background(), articles)
		if err != nil {
			t.Fatalf("BulkCreate() failed: %v", err)
		}

		if len(ids) != 3 {
			t.Errorf("Expected 3 IDs, got %d", len(ids))
		}

		// Verify languages
		for i, id := range ids {
			stored, err := store.GetByID(context.Background(), id)
			if err != nil {
				t.Fatalf("GetByID(%d) failed: %v", id, err)
			}

			expectedLang := articles[i].Language
			if stored.Language != expectedLang {
				t.Errorf("Article %d: expected language %s, got %s", i, expectedLang, stored.Language)
			}
		}
	})
}

func TestArticleStore_BulkUpsert(t *testing.T) {
	t.Run("insert all new articles", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		articles := newTestArticles(5)
		ids, err := store.BulkUpsert(context.Background(), articles)
		if err != nil {
			t.Fatalf("BulkUpsert() failed: %v", err)
		}

		if len(ids) != 5 {
			t.Errorf("Expected 5 IDs, got %d", len(ids))
		}

		// Verify all articles were created
		count, err := store.Count(context.Background(), model.ArticleFilter{})
		if err != nil {
			t.Fatalf("Count() failed: %v", err)
		}

		if count != 5 {
			t.Errorf("Expected 5 articles in DB, found %d", count)
		}
	})

	t.Run("update all existing articles", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		// Create initial articles
		original := newTestArticles(3)
		_, err := store.BulkCreate(context.Background(), original)
		if err != nil {
			t.Fatalf("BulkCreate() failed: %v", err)
		}

		time.Sleep(10 * time.Millisecond)

		// Update all with same URLs
		updated := make([]model.ScrapedArticle, 3)
		for i := range updated {
			updated[i] = newTestArticle()
			updated[i].URL = original[i].URL // Keep same URL
			updated[i].Title = "Updated Title " + string(rune('A'+i))
			updated[i].ContentText = "Updated content " + string(rune('A'+i)) + " that is deliberately longer than the original body text."
			updated[i].ContentHTML = "<p>Updated content " + string(rune('A'+i)) + " that is deliberately longer than the original body text.</p>"
		}

		updatedIDs, err := store.BulkUpsert(context.Background(), updated)
		if err != nil {
			t.Fatalf("BulkUpsert() failed: %v", err)
		}

		if len(updatedIDs) != 3 {
			t.Errorf("Expected 3 IDs, got %d", len(updatedIDs))
		}

		// Verify only 3 articles exist (no duplicates created)
		count, err := store.Count(context.Background(), model.ArticleFilter{})
		if err != nil {
			t.Fatalf("Count() failed: %v", err)
		}

		if count != 3 {
			t.Errorf("Expected 3 articles (no duplicates), found %d", count)
		}

		// Verify updates were applied by checking URLs
		for i, updatedArticle := range updated {
			stored, err := store.GetByURL(context.Background(), updatedArticle.URL)
			if err != nil {
				t.Fatalf("GetByURL() failed: %v", err)
			}

			if stored == nil {
				t.Fatalf("Article %d not found by URL", i)
			}

			if stored.Title != updatedArticle.Title {
				t.Errorf("Article %d title not updated: got %s, want %s", i, stored.Title, updatedArticle.Title)
			}
			if stored.ContentText != updatedArticle.ContentText {
				t.Errorf("Article %d content text not updated: got %s, want %s", i, stored.ContentText, updatedArticle.ContentText)
			}
			if stored.ContentHTML != updatedArticle.ContentHTML {
				t.Errorf("Article %d content html not updated: got %s, want %s", i, stored.ContentHTML, updatedArticle.ContentHTML)
			}
		}
	})

	t.Run("mix of new and existing articles", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		// Create 2 existing articles
		existing := newTestArticles(2)
		_, err := store.BulkCreate(context.Background(), existing)
		if err != nil {
			t.Fatalf("BulkCreate() failed: %v", err)
		}

		time.Sleep(10 * time.Millisecond)

		// Prepare upsert batch: 2 updates + 3 new inserts
		articles := newTestArticles(5)
		articles[0].URL = existing[0].URL // Update first existing
		articles[0].Title = "Updated First"
		articles[2].URL = existing[1].URL // Update second existing
		articles[2].Title = "Updated Second"
		// articles[1], [3], [4] are new

		ids, err := store.BulkUpsert(context.Background(), articles)
		if err != nil {
			t.Fatalf("BulkUpsert() failed: %v", err)
		}

		if len(ids) != 5 {
			t.Errorf("Expected 5 IDs, got %d", len(ids))
		}

		// Verify total count (2 existing + 3 new = 5)
		count, err := store.Count(context.Background(), model.ArticleFilter{})
		if err != nil {
			t.Fatalf("Count() failed: %v", err)
		}

		if count != 5 {
			t.Errorf("Expected 5 articles total, found %d", count)
		}

		// Verify updates were applied by checking URLs
		stored, err := store.GetByURL(context.Background(), articles[0].URL)
		if err != nil {
			t.Fatalf("GetByURL() failed: %v", err)
		}
		if stored == nil {
			t.Fatal("First updated article not found")
		}
		if stored.Title != "Updated First" {
			t.Errorf("First article not updated: got %s", stored.Title)
		}

		stored, err = store.GetByURL(context.Background(), articles[2].URL)
		if err != nil {
			t.Fatalf("GetByURL() failed: %v", err)
		}
		if stored == nil {
			t.Fatal("Second updated article not found")
		}
		if stored.Title != "Updated Second" {
			t.Errorf("Second article not updated: got %s", stored.Title)
		}

		// Verify new articles were created
		for _, idx := range []int{1, 3, 4} {
			stored, err := store.GetByURL(context.Background(), articles[idx].URL)
			if err != nil {
				t.Fatalf("GetByURL() failed for new article %d: %v", idx, err)
			}
			if stored == nil {
				t.Errorf("New article %d not found", idx)
			}
		}
	})

	t.Run("empty slice", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		ids, err := store.BulkUpsert(context.Background(), []model.ScrapedArticle{})
		if err != nil {
			t.Fatalf("BulkUpsert() with empty slice failed: %v", err)
		}

		if len(ids) != 0 {
			t.Errorf("Expected 0 IDs for empty slice, got %d", len(ids))
		}
	})

	t.Run("large batch with mixed operations", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		// Create 50 existing articles
		existing := newTestArticles(50)
		_, err := store.BulkCreate(context.Background(), existing)
		if err != nil {
			t.Fatalf("BulkCreate() failed: %v", err)
		}

		time.Sleep(10 * time.Millisecond)

		// Prepare batch: 50 updates + 50 new inserts
		articles := newTestArticles(100)
		for i := 0; i < 50; i++ {
			articles[i].URL = existing[i].URL // Reuse URLs for update
			articles[i].Title = "Updated " + articles[i].Title
		}
		// articles[50:100] are new

		ids, err := store.BulkUpsert(context.Background(), articles)
		if err != nil {
			t.Fatalf("BulkUpsert() with 100 articles failed: %v", err)
		}

		if len(ids) != 100 {
			t.Errorf("Expected 100 IDs, got %d", len(ids))
		}

		// Verify total count (50 updated + 50 new = 100 total)
		count, err := store.Count(context.Background(), model.ArticleFilter{})
		if err != nil {
			t.Fatalf("Count() failed: %v", err)
		}

		if count != 100 {
			t.Errorf("Expected 100 articles total, found %d", count)
		}
	})

	t.Run("verify CreatedAt preserved on update", func(t *testing.T) {
		db := setupTestDB(t)

		store := NewArticleStore(db)

		// Create initial articles
		original := newTestArticles(2)
		originalIDs, err := store.BulkCreate(context.Background(), original)
		if err != nil {
			t.Fatalf("BulkCreate() failed: %v", err)
		}

		// Get original timestamps
		firstStored, err := store.GetByID(context.Background(), originalIDs[0])
		if err != nil {
			t.Fatalf("GetByID() failed: %v", err)
		}

		time.Sleep(10 * time.Millisecond)

		// Upsert with same URLs
		updated := newTestArticles(2)
		for i := range updated {
			updated[i].URL = original[i].URL
			updated[i].Title = "Updated Title"
		}

		_, err = store.BulkUpsert(context.Background(), updated)
		if err != nil {
			t.Fatalf("BulkUpsert() failed: %v", err)
		}

		// Verify CreatedAt unchanged but UpdatedAt changed
		secondStored, err := store.GetByID(context.Background(), originalIDs[0])
		if err != nil {
			t.Fatalf("GetByID() failed: %v", err)
		}

		if !secondStored.CreatedAt.Equal(firstStored.CreatedAt) {
			t.Errorf("CreatedAt changed: before=%v, after=%v", firstStored.CreatedAt, secondStored.CreatedAt)
		}

		if !secondStored.UpdatedAt.After(firstStored.UpdatedAt) {
			t.Errorf("UpdatedAt not updated: before=%v, after=%v", firstStored.UpdatedAt, secondStored.UpdatedAt)
		}
	})
}

func TestArticleStore_UpsertRepairsJunkText(t *testing.T) {
	t.Run("clean re-scrape replaces stored template junk regardless of length", func(t *testing.T) {
		db := setupTestDB(t)
		store := NewArticleStore(db)

		junkBody := "- 20 09 2026 - 12:34 - {{hitsCtrl.values.hits}} views - .. " +
			"මහවැලි ගංගාවේ ඉහළ ධාරා ප්රදේශයට අධික වර්ෂාපතනය හේතුවෙන් ගංවතුර අවධානමක් පවතී."
		dirty := newTestArticle(func(a *model.ScrapedArticle) {
			a.ContentText = junkBody
			a.ContentHTML = "<p>" + junkBody + "</p>"
			a.Excerpt = junkBody
		})
		id, err := store.Create(context.Background(), dirty)
		if err != nil {
			t.Fatalf("Create() failed: %v", err)
		}

		time.Sleep(10 * time.Millisecond)

		cleanBody := "මහවැලි ගංගාවේ ඉහළ ධාරා ප්රදේශයට අධික වර්ෂාපතනය හේතුවෙන් ගංවතුර අවධානමක් පවතී."
		repaired := newTestArticle()
		repaired.URL = dirty.URL
		repaired.ContentText = cleanBody
		repaired.ContentHTML = "<p>" + cleanBody + "</p>"
		repaired.Excerpt = cleanBody

		if _, err := store.Upsert(context.Background(), repaired); err != nil {
			t.Fatalf("Upsert() failed: %v", err)
		}

		stored, err := store.GetByID(context.Background(), id)
		if err != nil {
			t.Fatalf("GetByID() failed: %v", err)
		}
		for field, got := range map[string]string{
			"content_text": stored.ContentText,
			"content_html": stored.ContentHTML,
		} {
			if strings.Contains(got, "{{") || strings.Contains(got, "12:34") {
				t.Errorf("%s kept the dirty value: %q", field, got)
			}
		}
		if stored.ContentText != cleanBody {
			t.Errorf("content_text = %q, want %q", stored.ContentText, cleanBody)
		}

		var excerpt *string
		if err := db.QueryRowContext(context.Background(),
			`SELECT excerpt FROM articles WHERE id = ?`, id).Scan(&excerpt); err != nil {
			t.Fatalf("excerpt query failed: %v", err)
		}
		if excerpt == nil || strings.Contains(*excerpt, "{{") || strings.Contains(*excerpt, "12:34") {
			t.Errorf("excerpt kept the dirty value: %v", excerpt)
		}
	})

	t.Run("clean re-scrape replaces stored artifact text without templates", func(t *testing.T) {
		for name, junkBody := range map[string]string{
			"hit counter without braces": "hitsCtrl.values.hits views " + cleanTestBody,
			"counter remnant":            "- 1,234 views - .. " + cleanTestBody,
		} {
			t.Run(name, func(t *testing.T) {
				db := setupTestDB(t)
				store := NewArticleStore(db)

				dirty := newTestArticle(func(a *model.ScrapedArticle) {
					a.ContentText = junkBody
					a.Excerpt = junkBody
				})
				id, err := store.Create(context.Background(), dirty)
				if err != nil {
					t.Fatalf("Create() failed: %v", err)
				}

				repaired := newTestArticle()
				repaired.URL = dirty.URL
				repaired.ContentText = cleanTestBody
				repaired.Excerpt = cleanTestBody
				if _, err := store.Upsert(context.Background(), repaired); err != nil {
					t.Fatalf("Upsert() failed: %v", err)
				}

				stored, err := store.GetByID(context.Background(), id)
				if err != nil {
					t.Fatalf("GetByID() failed: %v", err)
				}
				if stored.ContentText != cleanTestBody {
					t.Errorf("content_text = %q, want %q", stored.ContentText, cleanTestBody)
				}
			})
		}
	})

	t.Run("shorter clean re-scrape without stored junk still keeps the longer body", func(t *testing.T) {
		db := setupTestDB(t)
		store := NewArticleStore(db)

		original := newTestArticle()
		id, err := store.Create(context.Background(), original)
		if err != nil {
			t.Fatalf("Create() failed: %v", err)
		}

		time.Sleep(10 * time.Millisecond)

		shorter := newTestArticle()
		shorter.URL = original.URL
		shorter.ContentText = "Short clean body."
		shorter.ContentHTML = "<p>Short clean body.</p>"
		shorter.Excerpt = "Short clean body."

		if _, err := store.Upsert(context.Background(), shorter); err != nil {
			t.Fatalf("Upsert() failed: %v", err)
		}

		stored, err := store.GetByID(context.Background(), id)
		if err != nil {
			t.Fatalf("GetByID() failed: %v", err)
		}
		if stored.ContentText != original.ContentText {
			t.Errorf("content_text was downgraded: %q", stored.ContentText)
		}
	})
}

func TestArticleStore_ListTextProjections(t *testing.T) {
	db := setupTestDB(t)
	store := NewArticleStore(db)

	first := newTestArticle()
	firstID, err := store.Create(context.Background(), first)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	second := newTestArticle()
	second.URL = "https://example.com/second-article"
	secondID, err := store.Create(context.Background(), second)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	rows, err := store.ListTextProjections(context.Background(), 0, 100)
	if err != nil {
		t.Fatalf("ListTextProjections() failed: %v", err)
	}
	if len(rows) != 2 || rows[0].ID != firstID || rows[1].ID != secondID {
		t.Fatalf("ListTextProjections() = %+v, want both articles in id order", rows)
	}

	afterFirst, err := store.ListTextProjections(context.Background(), firstID, 100)
	if err != nil {
		t.Fatalf("ListTextProjections() failed: %v", err)
	}
	if len(afterFirst) != 1 || afterFirst[0].ID != secondID {
		t.Fatalf("ListTextProjections(after %d) = %+v, want only the second article", firstID, afterFirst)
	}

	title, contentHTML := "මහවැලිය පිටාර ගලයි", "<p>මහවැලි ගංගාවේ</p>"
	cleanBody := "මහවැලි ගංගාවේ ඉහළ ධාරා ප්රදේශයට අධික වර්ෂාපතනය හේතුවෙන් ගංවතුර අවධානමක් පවතී."
	if err := store.UpdateCleanedProjection(context.Background(), firstID,
		title, contentHTML, cleanBody, cleanBody,
		`[{"type":"paragraph"}]`, 1); err != nil {
		t.Fatalf("UpdateCleanedProjection() failed: %v", err)
	}

	var gotTitle, gotHTML string
	if err := db.QueryRowContext(context.Background(),
		`SELECT title, content_html FROM articles WHERE id = ?`, firstID).
		Scan(&gotTitle, &gotHTML); err != nil {
		t.Fatalf("query failed: %v", err)
	}
	if gotTitle != title || gotHTML != contentHTML {
		t.Errorf("cleaned projection not stored: title=%q html=%q", gotTitle, gotHTML)
	}
}
