package store

import (
	"context"
	"testing"

	"ipmanlk/cnapi/internal/model"
)

// TestScrapeStoreWritesAndReadsSourceHealth checks that every field survives a
// round trip and that a later upsert replaces the row.
func TestScrapeStoreWritesAndReadsSourceHealth(t *testing.T) {
	db := setupTestDB(t)
	scrapeStore := NewScrapeStore(db)
	ctx := context.Background()

	health := newTestSourceHealth()
	if err := scrapeStore.UpsertSourceHealth(ctx, health); err != nil {
		t.Fatalf("failed to write source health: %v", err)
	}

	stored, err := scrapeStore.GetSourceHealth(ctx, "bbc", "en")
	if err != nil {
		t.Fatalf("failed to read source health: %v", err)
	}
	if stored == nil {
		t.Fatal("expected a stored source health row")
	}
	if stored.ConsecutiveFailures != 2 || stored.Discovered != 5 || stored.Inserted != 3 || stored.Updated != 1 {
		t.Errorf("unexpected counters: %+v", stored)
	}
	if stored.SkippedByReason["too_short"] != 1 {
		t.Errorf("expected the skip reason map to round trip, got %v", stored.SkippedByReason)
	}
	if stored.DisabledReason != "robots_disallowed" || stored.LastError != "boom" || stored.ImageMissing != 2 {
		t.Errorf("unexpected diagnostics: %+v", stored)
	}
	if stored.LastSuccessMillis == nil {
		t.Error("expected a last success timestamp")
	}

	health.ConsecutiveFailures = 0
	health.LastError = ""
	health.DisabledReason = ""
	health.Inserted = 9
	if err := scrapeStore.UpsertSourceHealth(ctx, health); err != nil {
		t.Fatalf("failed to update source health: %v", err)
	}

	stored, err = scrapeStore.GetSourceHealth(ctx, "bbc", "en")
	if err != nil {
		t.Fatalf("failed to read updated source health: %v", err)
	}
	if stored.ConsecutiveFailures != 0 || stored.LastError != "" || stored.Inserted != 9 {
		t.Errorf("expected the upsert to replace the row, got %+v", stored)
	}
}

// TestScrapeStoreListsEverySourceLanguage checks the summary read used by the
// health endpoint.
func TestScrapeStoreListsEverySourceLanguage(t *testing.T) {
	db := setupTestDB(t)
	scrapeStore := NewScrapeStore(db)
	ctx := context.Background()

	first := newTestSourceHealth()
	if err := scrapeStore.UpsertSourceHealth(ctx, first); err != nil {
		t.Fatalf("failed to write first row: %v", err)
	}
	second := newTestSourceHealth()
	second.SourceID = "bbc"
	second.Language = "si"
	if err := scrapeStore.UpsertSourceHealth(ctx, second); err != nil {
		t.Fatalf("failed to write second row: %v", err)
	}

	rows, err := scrapeStore.ListSourceHealth(ctx)
	if err != nil {
		t.Fatalf("failed to list source health: %v", err)
	}
	if len(rows) != 2 {
		t.Fatalf("expected 2 rows, got %d", len(rows))
	}
	if rows[0].SourceID != "bbc" || rows[0].Language != "en" || rows[1].Language != "si" {
		t.Errorf("unexpected ordering: %+v", rows)
	}
}

// TestScrapeStoreRoundTripsFeedState checks the validators used by conditional
// requests.
func TestScrapeStoreRoundTripsFeedState(t *testing.T) {
	db := setupTestDB(t)
	scrapeStore := NewScrapeStore(db)
	ctx := context.Background()

	missing, err := scrapeStore.GetFeedState(ctx, "https://example.com/feed.xml")
	if err != nil {
		t.Fatalf("failed to read a missing feed state: %v", err)
	}
	if missing != nil {
		t.Fatal("expected no feed state before it is written")
	}

	state := newTestFeedState()
	if err := scrapeStore.UpsertFeedState(ctx, state); err != nil {
		t.Fatalf("failed to write feed state: %v", err)
	}
	stored, err := scrapeStore.GetFeedState(ctx, state.URL)
	if err != nil {
		t.Fatalf("failed to read feed state: %v", err)
	}
	if stored == nil || stored.ETag != `"v1"` || stored.LastModified != "Wed, 21 Oct 2015 07:28:00 GMT" {
		t.Fatalf("unexpected feed state: %+v", stored)
	}
}

// TestBulkUpsertStatsCountsInsertedAndUpdated checks the counters the run
// summary reports.
func TestBulkUpsertStatsCountsInsertedAndUpdated(t *testing.T) {
	db := setupTestDB(t)
	articleStore := NewArticleStore(db)
	ctx := context.Background()

	articles := newTestArticles(2)
	stats, err := articleStore.BulkUpsertStats(ctx, articles)
	if err != nil {
		t.Fatalf("first bulk upsert failed: %v", err)
	}
	if stats.Inserted != 2 || stats.Updated != 0 {
		t.Fatalf("expected 2 inserted, got %+v", stats)
	}

	stats, err = articleStore.BulkUpsertStats(ctx, articles)
	if err != nil {
		t.Fatalf("second bulk upsert failed: %v", err)
	}
	if stats.Inserted != 0 || stats.Updated != 2 {
		t.Fatalf("expected 2 updated, got %+v", stats)
	}
}

func newTestSourceHealth() model.SourceHealth {
	return model.SourceHealth{
		SourceID:            "bbc",
		Language:            "en",
		LastAttemptMillis:   1_700_000_000_000,
		LastSuccessMillis:   int64Ptr(1_699_999_000_000),
		ConsecutiveFailures: 2,
		Discovered:          5,
		Inserted:            3,
		Updated:             1,
		Skipped:             1,
		SkippedByReason:     map[string]int{"too_short": 1},
		MeanDurationMillis:  42,
		LastError:           "boom",
		DisabledReason:      "robots_disallowed",
		ImageMissing:        2,
		UpdatedAtMillis:     1_700_000_000_000,
	}
}

func newTestFeedState() model.FeedState {
	return model.FeedState{
		URL:             "https://example.com/feed.xml",
		ETag:            `"v1"`,
		LastModified:    "Wed, 21 Oct 2015 07:28:00 GMT",
		UpdatedAtMillis: 1_700_000_000_000,
	}
}

func int64Ptr(value int64) *int64 { return &value }
