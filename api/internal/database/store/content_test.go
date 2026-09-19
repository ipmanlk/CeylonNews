package store

import (
	"context"
	"encoding/json"
	"strings"
	"testing"

	"ipmanlk/cnapi/internal/content"
	"ipmanlk/cnapi/internal/model"
)

func TestBulkUpsertPersistsPreparedFields(t *testing.T) {
	db := setupTestDB(t)
	articleStore := NewArticleStore(db)
	ctx := context.Background()

	width, height := 1200, 630
	body := strings.Repeat("A complete sentence. ", 20)
	article := newTestArticle(func(a *model.ScrapedArticle) {
		a.URL = "https://example.com/prepared"
		a.ContentText = body
		a.ContentHTML = `<div id="content-body"><h2>Heading</h2><p>` + body + `</p></div>`
		a.ConfiguredLanguage = model.LangEn
		a.Extractor = "readability"
		a.ImageURL = ptrString("https://example.com/photo.jpg")
		a.ImageWidth = &width
		a.ImageHeight = &height
	})

	prepared, reason := content.Prepare(article, content.DefaultGateOptions())
	if reason != "" {
		t.Fatalf("unexpected skip: %s", reason)
	}

	if _, err := articleStore.BulkUpsert(ctx, []model.ScrapedArticle{prepared}); err != nil {
		t.Fatalf("BulkUpsert failed: %v", err)
	}

	stored, err := articleStore.GetByIDV2(ctx, 1)
	if err != nil {
		t.Fatalf("GetByIDV2 failed: %v", err)
	}

	if stored.Excerpt == nil || *stored.Excerpt == "" {
		t.Error("excerpt was not stored")
	}
	if stored.ContentBlocks == nil || stored.ContentBlocksVersion == nil {
		t.Fatal("content blocks were not stored")
	}
	if *stored.ContentBlocksVersion != content.BlocksVersion {
		t.Errorf("unexpected block version: %d", *stored.ContentBlocksVersion)
	}
	if stored.Extractor == nil || *stored.Extractor != "readability" {
		t.Errorf("extractor was not stored: %v", stored.Extractor)
	}
	if stored.LanguageSource != content.LanguageSourceDetected {
		t.Errorf("unexpected language source: %q", stored.LanguageSource)
	}
	if stored.ImageWidth == nil || *stored.ImageWidth != 1200 {
		t.Errorf("image width was not stored: %v", stored.ImageWidth)
	}
	if stored.ImageHeight == nil || *stored.ImageHeight != 630 {
		t.Errorf("image height was not stored: %v", stored.ImageHeight)
	}
}

// TestContentRerunIsResumableAndIdempotent walks a snapshot of unconverted rows
// in two interrupted batches and checks that a second pass finds nothing left
// and no row changes on a repeated conversion.
func TestContentRerunIsResumableAndIdempotent(t *testing.T) {
	db := setupTestDB(t)
	articleStore := NewArticleStore(db)
	ctx := context.Background()

	articles := newTestArticles(5, func(i int, a *model.ScrapedArticle) {
		a.ContentHTML = `<div id="content-body"><p>` + strings.Repeat("A full sentence. ", 20) + `</p></div>`
	})
	if _, err := articleStore.BulkUpsert(ctx, articles); err != nil {
		t.Fatalf("BulkUpsert failed: %v", err)
	}

	total, err := articleStore.CountStaleContent(ctx, content.BlocksVersion)
	if err != nil {
		t.Fatalf("CountStaleContent failed: %v", err)
	}
	if total != 5 {
		t.Fatalf("expected 5 stale rows, got %d", total)
	}

	// First run processes two rows and then stops.
	if converted := convertStaleBatch(t, ctx, articleStore, 0, 2); converted != 2 {
		t.Fatalf("expected 2 converted rows, got %d", converted)
	}

	remainingRows, err := articleStore.ListStaleContent(ctx, content.BlocksVersion, 0, 100)
	if err != nil {
		t.Fatalf("ListStaleContent failed: %v", err)
	}
	if len(remainingRows) != 3 {
		t.Fatalf("expected 3 remaining rows after the interrupted run, got %d", len(remainingRows))
	}

	// A fresh run resumes after the highest converted id and finishes the rest.
	if converted := convertStaleBatch(t, ctx, articleStore, 2, 100); converted != 3 {
		t.Fatalf("expected 3 converted rows on resume, got %d", converted)
	}

	remaining, err := articleStore.CountStaleContent(ctx, content.BlocksVersion)
	if err != nil {
		t.Fatalf("CountStaleContent failed: %v", err)
	}
	if remaining != 0 {
		t.Errorf("expected no stale rows after the re-run, got %d", remaining)
	}

	// Converting the same body again must leave the stored blocks identical.
	convertedRow, err := articleStore.GetByIDV2(ctx, 1)
	if err != nil {
		t.Fatalf("GetByIDV2 failed: %v", err)
	}
	if convertedRow.ContentBlocks == nil {
		t.Fatal("expected converted blocks")
	}
	blocksBefore := *convertedRow.ContentBlocks

	blocks, err := content.Convert(convertedRow.ContentHTML, convertedRow.URL)
	if err != nil {
		t.Fatalf("Convert failed: %v", err)
	}
	if err := articleStore.UpdateContentProjection(ctx, convertedRow.ID, convertedRow.ContentText, "", encodeTestBlocks(t, blocks), content.BlocksVersion); err != nil {
		t.Fatalf("UpdateContentProjection failed: %v", err)
	}

	after, err := articleStore.GetByIDV2(ctx, 1)
	if err != nil {
		t.Fatalf("GetByIDV2 failed: %v", err)
	}
	if *after.ContentBlocks != blocksBefore {
		t.Errorf("re-running the converter changed the stored blocks")
	}
}

func convertStaleBatch(t *testing.T, ctx context.Context, articleStore *ArticleStore, afterID int64, limit int) int {
	t.Helper()
	rows, err := articleStore.ListStaleContent(ctx, content.BlocksVersion, afterID, limit)
	if err != nil {
		t.Fatalf("ListStaleContent failed: %v", err)
	}
	converted := 0
	for _, row := range rows {
		blocks, err := content.Convert(row.ContentHTML, row.URL)
		if err != nil {
			t.Fatalf("Convert failed: %v", err)
		}
		if err := articleStore.UpdateContentProjection(ctx, row.ID, row.ContentText, "", encodeTestBlocks(t, blocks), content.BlocksVersion); err != nil {
			t.Fatalf("UpdateContentProjection failed: %v", err)
		}
		converted++
	}
	return converted
}

func encodeTestBlocks(t *testing.T, blocks []content.Block) string {
	t.Helper()
	encoded, err := json.Marshal(blocks)
	if err != nil {
		t.Fatalf("failed to encode blocks: %v", err)
	}
	return string(encoded)
}

func ptrString(value string) *string { return &value }
