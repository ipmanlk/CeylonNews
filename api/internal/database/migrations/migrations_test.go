package migrations_test

import (
	"database/sql"
	"path/filepath"
	"testing"

	"ipmanlk/cnapi/internal/database/migrations"

	_ "modernc.org/sqlite"
)

func openTestDB(t *testing.T) *sql.DB {
	t.Helper()

	db, err := sql.Open("sqlite", filepath.Join(t.TempDir(), "init.sqlite"))
	if err != nil {
		t.Fatalf("failed to open database: %v", err)
	}
	t.Cleanup(func() { db.Close() })
	db.SetMaxOpenConns(1)
	return db
}

// TestRunBuildsTheSchema migrates an empty database and checks the tables the
// API depends on. A second run is a no-op.
func TestRunBuildsTheSchema(t *testing.T) {
	db := openTestDB(t)
	if err := migrations.Run(db); err != nil {
		t.Fatalf("migration failed: %v", err)
	}

	for _, table := range []string{"articles", "articles_fts", "feed_state", "source_health"} {
		if !tableExists(t, db, table) {
			t.Errorf("table %q is missing after migration", table)
		}
	}

	if err := migrations.Run(db); err != nil {
		t.Fatalf("re-running migrations failed: %v", err)
	}
}

// TestFtsTriggersTrackArticles inserts and deletes a row and checks the FTS
// index follows through the sync triggers.
func TestFtsTriggersTrackArticles(t *testing.T) {
	db := openTestDB(t)
	if err := migrations.Run(db); err != nil {
		t.Fatalf("migration failed: %v", err)
	}

	const insert = `INSERT INTO articles
		(source_id, canonical_url, url, title, excerpt, content_text, language,
		 configured_language, ingested_at, updated_at)
		VALUES ('src', 'https://example.com/a', 'https://example.com/a',
			'Earthquake shakes the island', 'A tremor was felt',
			'A tremor was felt across the island.', 'en', 'en', 1, 1)`
	if _, err := db.Exec(insert); err != nil {
		t.Fatalf("failed to insert article: %v", err)
	}
	assertSearchCount(t, db, "earthquake", 1)

	if _, err := db.Exec(
		`UPDATE articles SET title = 'Flood warning issued',
		 content_text = 'A flood warning covers the river valley.'
		 WHERE canonical_url = 'https://example.com/a'`,
	); err != nil {
		t.Fatalf("failed to update article: %v", err)
	}
	assertSearchCount(t, db, "earthquake", 0)
	assertSearchCount(t, db, "flood", 1)

	if _, err := db.Exec(`DELETE FROM articles WHERE canonical_url = 'https://example.com/a'`); err != nil {
		t.Fatalf("failed to delete article: %v", err)
	}
	assertSearchCount(t, db, "flood", 0)
}

func assertSearchCount(t *testing.T, db *sql.DB, term string, want int) {
	t.Helper()

	var count int
	if err := db.QueryRow(`SELECT COUNT(*) FROM articles_fts WHERE articles_fts MATCH ?`, term).Scan(&count); err != nil {
		t.Fatalf("FTS query failed: %v", err)
	}
	if count != want {
		t.Fatalf("FTS search %q returned %d rows, want %d", term, count, want)
	}
}

func tableExists(t *testing.T, db *sql.DB, name string) bool {
	t.Helper()

	var count int
	if err := db.QueryRow(
		`SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?`, name,
	).Scan(&count); err != nil {
		t.Fatalf("failed to read sqlite_master: %v", err)
	}
	return count > 0
}
