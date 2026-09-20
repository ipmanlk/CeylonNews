package store

import (
	"database/sql"
	"fmt"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/database/migrations"
	"ipmanlk/cnapi/internal/model"

	_ "modernc.org/sqlite"
)

// setupTestDB creates an in-memory SQLite database with migrations applied
func setupTestDB(t *testing.T) *sql.DB {
	t.Helper()

	// Create in-memory database with FTS5 support
	db, err := sql.Open("sqlite", ":memory:?_pragma=foreign_keys(1)")
	if err != nil {
		t.Fatalf("failed to open test database: %v", err)
	}

	t.Cleanup(func() { db.Close() })

	if err := migrations.Run(db); err != nil {
		t.Fatalf("failed to run migrations: %v", err)
	}

	return db
}

// timePtr returns a pointer to t for ScrapedArticle.PublishedAt.
func timePtr(t time.Time) *time.Time {
	return &t
}

// cleanTestBody is body prose with no scraper artifacts, used as the repair
// target in upsert and cleaning tests.
const cleanTestBody = "මහවැලි ගංගාවේ ඉහළ ධාරා ප්රදේශයට අධික වර්ෂාපතනය හේතුවෙන් ගංවතුර අවධානමක් පවතී."

// newTestArticle creates a test ScrapedArticle with sensible defaults
func newTestArticle(overrides ...func(*model.ScrapedArticle)) model.ScrapedArticle {
	now := time.Now().Truncate(time.Second)
	imageURL := "https://example.com/image.jpg"

	article := model.ScrapedArticle{
		SourceID:    "TestSource",
		Title:       "Test Article Title",
		URL:         fmt.Sprintf("https://example.com/article-%d", now.UnixNano()),
		ContentText: "This is test article content with some text to make it realistic.",
		ContentHTML: "<p>This is test article content with some text to make it realistic.</p>",
		ImageURL:    &imageURL,
		Language:    model.LangEn,
		PublishedAt: &now,
	}

	// Apply overrides
	for _, override := range overrides {
		override(&article)
	}

	return article
}

// newTestArticles creates multiple test articles with unique URLs
func newTestArticles(count int, overrides ...func(int, *model.ScrapedArticle)) []model.ScrapedArticle {
	articles := make([]model.ScrapedArticle, count)
	for i := 0; i < count; i++ {
		articles[i] = newTestArticle()
		articles[i].URL = fmt.Sprintf("https://example.com/article-%d", time.Now().UnixNano()+int64(i))
		articles[i].Title = fmt.Sprintf("Test Article %d", i+1)

		// Apply index-specific overrides
		for _, override := range overrides {
			override(i, &articles[i])
		}
	}
	return articles
}

// assertArticleEqual compares a stored article with the original scraped article
func assertArticleEqual(t *testing.T, stored *model.Article, scraped model.ScrapedArticle) {
	t.Helper()

	if stored.SourceID != scraped.SourceID {
		t.Errorf("SourceID mismatch: got %s, want %s", stored.SourceID, scraped.SourceID)
	}
	if stored.Title != scraped.Title {
		t.Errorf("Title mismatch: got %s, want %s", stored.Title, scraped.Title)
	}
	if stored.URL != scraped.URL {
		t.Errorf("URL mismatch: got %s, want %s", stored.URL, scraped.URL)
	}
	if stored.ContentText != scraped.ContentText {
		t.Errorf("ContentText mismatch: got %s, want %s", stored.ContentText, scraped.ContentText)
	}
	if stored.ContentHTML != scraped.ContentHTML {
		t.Errorf("ContentHTML mismatch: got %s, want %s", stored.ContentHTML, scraped.ContentHTML)
	}
	if stored.Language != scraped.Language {
		t.Errorf("Language mismatch: got %s, want %s", stored.Language, scraped.Language)
	}

	// Check image URL (handle nil cases)
	if (stored.ImageURL == nil) != (scraped.ImageURL == nil) {
		t.Errorf("ImageURL nil mismatch: stored=%v, scraped=%v", stored.ImageURL, scraped.ImageURL)
	} else if stored.ImageURL != nil && scraped.ImageURL != nil && *stored.ImageURL != *scraped.ImageURL {
		t.Errorf("ImageURL mismatch: got %s, want %s", *stored.ImageURL, *scraped.ImageURL)
	}

	// Check the publisher date: the store keeps the claim as epoch millis, and
	// a missing claim is stored as NULL.
	if scraped.PublishedAt == nil {
		if stored.PublishedAtMillis != nil {
			t.Errorf("PublishedAtMillis mismatch: got %v, want nil", *stored.PublishedAtMillis)
		}
	} else if stored.PublishedAtMillis == nil || *stored.PublishedAtMillis != scraped.PublishedAt.UTC().UnixMilli() {
		t.Errorf("PublishedAtMillis mismatch: got %v, want %d", stored.PublishedAtMillis, scraped.PublishedAt.UTC().UnixMilli())
	}

	// Verify timestamps are set on both the clean and frozen projections.
	if stored.IngestedAtMillis == 0 {
		t.Error("IngestedAtMillis is zero")
	}
	if stored.UpdatedAtMillis == 0 {
		t.Error("UpdatedAtMillis is zero")
	}
	if stored.CreatedAt.IsZero() {
		t.Error("CreatedAt is zero")
	}
	if stored.UpdatedAt.IsZero() {
		t.Error("UpdatedAt is zero")
	}
}
