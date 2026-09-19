package migrations_test

import (
	"context"
	"database/sql"
	"path/filepath"
	"testing"
	"time"

	"github.com/pressly/goose/v3"

	"ipmanlk/cnapi/internal/database/migrations"
	"ipmanlk/cnapi/internal/database/schemacheck"
	"ipmanlk/cnapi/internal/database/store"
	"ipmanlk/cnapi/internal/model"

	_ "modernc.org/sqlite"
)

const legacyVersion int64 = 20260912000000

func openTestDB(t *testing.T) *sql.DB {
	t.Helper()

	db, err := sql.Open("sqlite", filepath.Join(t.TempDir(), "reset.sqlite"))
	if err != nil {
		t.Fatalf("failed to open database: %v", err)
	}
	t.Cleanup(func() { db.Close() })
	db.SetMaxOpenConns(1)

	return db
}

func runGoose(t *testing.T, db *sql.DB, version int64) {
	t.Helper()

	goose.SetBaseFS(migrations.FS)
	if err := goose.SetDialect("sqlite"); err != nil {
		t.Fatalf("failed to set dialect: %v", err)
	}

	var err error
	if version == 0 {
		err = goose.Up(db, ".")
	} else {
		err = goose.UpTo(db, ".", version)
	}
	if err != nil {
		t.Fatalf("goose migration failed: %v", err)
	}
}

// TestResetMigrationOnEmptyDatabase migrates an empty database to the current
// schema and checks that the result passes the schema check.
func TestResetMigrationOnEmptyDatabase(t *testing.T) {
	db := openTestDB(t)
	runGoose(t, db, 0)

	if err := schemacheck.Verify(db); err != nil {
		t.Fatalf("schema check failed on a fresh database: %v", err)
	}
}

// TestResetMigrationOnPopulatedLegacyDatabase resets a database that was on the
// old schema: the dropped columns are gone and id assignment continues above the
// old maximum.
func TestResetMigrationOnPopulatedLegacyDatabase(t *testing.T) {
	db := openTestDB(t)
	runGoose(t, db, legacyVersion)

	// Seed three old-schema rows with the broken text timestamps the reset
	// removes.
	for i := 1; i <= 3; i++ {
		if _, err := db.Exec(
			`INSERT INTO articles (source_id, title, url, content_text, content_html, language, published_at, created_at, updated_at)
			 VALUES (?, ?, ?, ?, ?, 'en', '2026-08-25 08:41:49.5 +0000 UTC m=+7', '2026-08-25 08:41:49.5 +0000 UTC m=+7', '2026-08-25 08:41:49.5 +0000 UTC m=+7')`,
			"legacy", "Legacy story", "https://example.com/legacy-"+string(rune('0'+i)), "legacy body text",
			"<p>legacy body text</p>",
		); err != nil {
			t.Fatalf("failed to seed legacy row: %v", err)
		}
	}

	var preMax int64
	if err := db.QueryRow(`SELECT COALESCE(MAX(id), 0) FROM articles`).Scan(&preMax); err != nil {
		t.Fatalf("failed to read pre-reset max id: %v", err)
	}
	if preMax != 3 {
		t.Fatalf("expected pre-reset max id 3, got %d", preMax)
	}

	// The reset runs.
	runGoose(t, db, 0)

	if err := schemacheck.Verify(db); err != nil {
		t.Fatalf("schema check failed after reset: %v", err)
	}

	// The old columns are gone.
	for _, column := range []string{"created_at", "published_at"} {
		if columnExists(t, db, "articles", column) {
			t.Errorf("legacy column %q survived the reset", column)
		}
	}

	// sqlite_sequence resumes above the old maximum.
	var seq int64
	if err := db.QueryRow(`SELECT seq FROM sqlite_sequence WHERE name = 'articles'`).Scan(&seq); err != nil {
		t.Fatalf("failed to read sqlite_sequence: %v", err)
	}
	if seq != preMax {
		t.Fatalf("expected sqlite_sequence %d, got %d", preMax, seq)
	}

	// The first post-reset insert must be strictly greater than the old max.
	articleStore := store.NewArticleStore(db)
	now := time.Now().UTC()
	ids, err := articleStore.BulkUpsert(context.Background(), []model.ScrapedArticle{{
		SourceID:    "fresh",
		Title:       "Fresh story",
		URL:         "https://example.com/fresh",
		ContentText: "fresh body text",
		ContentHTML: "<p>fresh body text</p>",
		Language:    model.LangEn,
		PublishedAt: &now,
	}})
	if err != nil {
		t.Fatalf("post-reset insert failed: %v", err)
	}
	if len(ids) != 1 || ids[0] <= preMax {
		t.Fatalf("expected a post-reset id greater than %d, got %v", preMax, ids)
	}

	// A stale pre-reset id returns not-found, never another article.
	stale, err := articleStore.GetByIDV2(context.Background(), preMax)
	if err != nil {
		t.Fatalf("stale id lookup failed: %v", err)
	}
	if stale != nil {
		t.Fatalf("stale id %d resolved to an article: %+v", preMax, stale)
	}

	// Running goose again is a no-op.
	runGoose(t, db, 0)
	var count int64
	if err := db.QueryRow(`SELECT COUNT(*) FROM articles`).Scan(&count); err != nil {
		t.Fatalf("failed to count articles: %v", err)
	}
	if count != 1 {
		t.Fatalf("expected the no-op migration to preserve 1 row, got %d", count)
	}
}

func columnExists(t *testing.T, db *sql.DB, table, column string) bool {
	t.Helper()

	rows, err := db.Query(`PRAGMA table_info(` + table + `)`)
	if err != nil {
		t.Fatalf("failed to read table info: %v", err)
	}
	defer rows.Close()

	for rows.Next() {
		var cid, notNull, primaryKey int
		var name, columnType string
		var defaultValue any
		if err := rows.Scan(&cid, &name, &columnType, &notNull, &defaultValue, &primaryKey); err != nil {
			t.Fatalf("failed to scan table info: %v", err)
		}
		if name == column {
			return true
		}
	}
	return false
}
