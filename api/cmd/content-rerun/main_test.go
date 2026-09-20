package main

import (
	"context"
	"database/sql"
	"strings"
	"testing"

	"ipmanlk/cnapi/internal/database"
	"ipmanlk/cnapi/internal/database/store"
	"ipmanlk/cnapi/internal/model"
)

// TestRunCleanRepairsDirtyRows proves the cleaning pass end to end: a database
// holding rows stored before a cleanup improvement gets its projections
// rewritten, and a second run changes nothing.
func TestRunCleanRepairsDirtyRows(t *testing.T) {
	db, err := sql.Open("sqlite", ":memory:")
	if err != nil {
		t.Fatalf("open failed: %v", err)
	}
	defer db.Close()
	if err := database.InitializeDatabase(db); err != nil {
		t.Fatalf("migrations failed: %v", err)
	}

	articles := store.NewArticleStore(db)
	dirtyBody := "- 20 09 2026 - 12:34 - {{hitsCtrl.values.hits}} views - .. " +
		"මහවැලි ගංගාවේ ඉහළ ධාරා ප්රදේශයට අධික වර්ෂාපතනය හේතුවෙන් ගංවතුර අවධානමක් පවතී."
	dirty := model.ScrapedArticle{
		SourceID:    "ada",
		Title:       "මහවැලිය පිටාර ගලයි - {{hitsCtrl.values.hits}} views",
		URL:         "https://www.ada.lk/breaking_news/11-424282",
		ContentText: dirtyBody,
		ContentHTML: "<p>" + dirtyBody + "</p>",
		Language:    model.LangSi,
	}
	dirtyID, err := articles.Create(context.Background(), dirty)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	ctx := context.Background()
	if err := runClean(ctx, db, 10, 0, false); err != nil {
		t.Fatalf("runClean() failed: %v", err)
	}

	remaining, err := articles.ListDirtyText(ctx, 0, 100)
	if err != nil {
		t.Fatalf("ListDirtyText() failed: %v", err)
	}
	if len(remaining) != 0 {
		t.Fatalf("runClean left %d dirty rows: %+v", len(remaining), remaining)
	}

	stored, err := articles.GetByID(ctx, dirtyID)
	if err != nil {
		t.Fatalf("GetByID() failed: %v", err)
	}
	if stored == nil {
		t.Fatal("GetByID() returned nil")
	}
	if strings.Contains(stored.Title, "{{") || stored.Title != "මහවැලිය පිටාර ගලයි" {
		t.Errorf("title = %q, want the cleaned headline", stored.Title)
	}
	if strings.Contains(stored.ContentText, "{{") || strings.Contains(stored.ContentText, "12:34") {
		t.Errorf("content_text = %q, want the cleaned body", stored.ContentText)
	}
	if !strings.Contains(stored.ContentText, "මහවැලි ගංගාවේ") {
		t.Errorf("content_text = %q, want the body prose", stored.ContentText)
	}

	// A repeated run must change nothing: the pass is idempotent.
	if err := runClean(ctx, db, 10, 0, false); err != nil {
		t.Fatalf("second runClean() failed: %v", err)
	}
	again, err := articles.ListDirtyText(ctx, 0, 100)
	if err != nil {
		t.Fatalf("ListDirtyText() failed: %v", err)
	}
	if len(again) != 0 {
		t.Errorf("second run left %d dirty rows", len(again))
	}
}
