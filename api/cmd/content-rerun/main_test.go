package main

import (
	"context"
	"database/sql"
	"strings"
	"testing"

	"ipmanlk/cnapi/internal/content"
	"ipmanlk/cnapi/internal/database"
	"ipmanlk/cnapi/internal/database/store"
	"ipmanlk/cnapi/internal/model"
)

// TestRunCleanRepairsDirtyRows proves the cleaning pass end to end: a database
// holding rows stored before a cleanup improvement gets its projections
// rewritten, including rows whose dirt is a counter remnant rather than a
// template, and a second run changes nothing.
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
	prose := "මහවැලි ගංගාවේ ඉහළ ධාරා ප්රදේශයට අධික වර්ෂාපතනය හේතුවෙන් ගංවතුර අවධානමක් පවතී."

	templateBody := "- 20 09 2026 - 12:34 - {{hitsCtrl.values.hits}} views - .. " + prose
	templateDirty := model.ScrapedArticle{
		SourceID:    "ada",
		Title:       "මහවැලිය පිටාර ගලයි - {{hitsCtrl.values.hits}} views",
		URL:         "https://www.ada.lk/breaking_news/11-424282",
		ContentText: templateBody,
		ContentHTML: "<p>" + templateBody + "</p>",
		Language:    model.LangSi,
	}
	templateID, err := articles.Create(context.Background(), templateDirty)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	// The remnant row carries no template expression: the dirt is a counter
	// remnant and a glued dateline, the shape the upsert guard cannot match
	// in SQL.
	remnantBody := "- 20 09 2026 - 12:34 -  views - .. " + prose
	remnantDirty := model.ScrapedArticle{
		SourceID:    "ada",
		Title:       "ගංවතුර අවධානම - 1,234 views",
		URL:         "https://www.ada.lk/breaking_news/12-424283",
		ContentText: remnantBody,
		ContentHTML: "<p>" + remnantBody + "</p>",
		Language:    model.LangSi,
	}
	remnantID, err := articles.Create(context.Background(), remnantDirty)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	ctx := context.Background()
	if err := runClean(ctx, db, 10, 0, false); err != nil {
		t.Fatalf("runClean() failed: %v", err)
	}

	templateStored, err := articles.GetByID(ctx, templateID)
	if err != nil {
		t.Fatalf("GetByID() failed: %v", err)
	}
	if templateStored == nil {
		t.Fatal("GetByID() returned nil for the template row")
	}
	if templateStored.Title != "මහවැලිය පිටාර ගලයි" {
		t.Errorf("title = %q, want the cleaned headline", templateStored.Title)
	}
	if strings.Contains(templateStored.ContentText, "{{") || strings.Contains(templateStored.ContentText, "12:34") {
		t.Errorf("content_text = %q, want the cleaned body", templateStored.ContentText)
	}
	if !strings.Contains(templateStored.ContentText, "මහවැලි ගංගාවේ") {
		t.Errorf("content_text = %q, want the body prose", templateStored.ContentText)
	}

	remnantStored, err := articles.GetByID(ctx, remnantID)
	if err != nil {
		t.Fatalf("GetByID() failed: %v", err)
	}
	if remnantStored == nil {
		t.Fatal("GetByID() returned nil for the remnant row")
	}
	if remnantStored.Title != "ගංවතුර අවධානම" {
		t.Errorf("title = %q, want the headline without the counter", remnantStored.Title)
	}
	if remnantStored.ContentText != prose {
		t.Errorf("content_text = %q, want the prose without the dateline or counter", remnantStored.ContentText)
	}

	// A repeated run must change nothing: the pass is idempotent on the exact
	// dirty definition it uses.
	if err := runClean(ctx, db, 10, 0, false); err != nil {
		t.Fatalf("second runClean() failed: %v", err)
	}
	projections, err := articles.ListTextProjections(ctx, 0, 100)
	if err != nil {
		t.Fatalf("ListTextProjections() failed: %v", err)
	}
	if len(projections) != 2 {
		t.Fatalf("ListTextProjections() = %d rows, want 2", len(projections))
	}
	for _, row := range projections {
		title, cleanHTML, cleanText := content.CleanStoredArticle(row.Title, row.ContentHTML, row.ContentText)
		excerpt := content.Excerpt(cleanText, content.ExcerptLength)
		storedExcerpt := ""
		if row.Excerpt != nil {
			storedExcerpt = *row.Excerpt
		}
		if title != row.Title || cleanHTML != row.ContentHTML ||
			cleanText != row.ContentText || excerpt != storedExcerpt {
			t.Errorf("second run left row %d dirty: title=%q text=%q", row.ID, row.Title, row.ContentText)
		}
	}
}
