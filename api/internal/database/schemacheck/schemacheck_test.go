package schemacheck_test

import (
	"database/sql"
	"path/filepath"
	"strings"
	"testing"

	"github.com/pressly/goose/v3"

	"ipmanlk/cnapi/internal/database/migrations"
	"ipmanlk/cnapi/internal/database/schemacheck"

	_ "modernc.org/sqlite"
)

func migratedDB(t *testing.T) *sql.DB {
	t.Helper()

	db, err := sql.Open("sqlite", filepath.Join(t.TempDir(), "schema.sqlite"))
	if err != nil {
		t.Fatalf("failed to open database: %v", err)
	}
	t.Cleanup(func() { db.Close() })
	db.SetMaxOpenConns(1)

	goose.SetBaseFS(migrations.FS)
	if err := goose.SetDialect("sqlite"); err != nil {
		t.Fatalf("failed to set dialect: %v", err)
	}
	if err := goose.Up(db, "."); err != nil {
		t.Fatalf("failed to migrate: %v", err)
	}
	return db
}

func TestVerifyAcceptsMigratedSchema(t *testing.T) {
	if err := schemacheck.Verify(migratedDB(t)); err != nil {
		t.Fatalf("Verify rejected the migrated schema: %v", err)
	}
}

func TestVerifyRejectsMissingIndex(t *testing.T) {
	db := migratedDB(t)
	if _, err := db.Exec(`DROP INDEX idx_articles_source_ingested`); err != nil {
		t.Fatalf("failed to drop index: %v", err)
	}

	err := schemacheck.Verify(db)
	if err == nil || !strings.Contains(err.Error(), "idx_articles_source_ingested") {
		t.Fatalf("expected a missing-index error, got %v", err)
	}
}

func TestVerifyRejectsMissingTrigger(t *testing.T) {
	db := migratedDB(t)
	if _, err := db.Exec(`DROP TRIGGER articles_fts_update`); err != nil {
		t.Fatalf("failed to drop trigger: %v", err)
	}

	if err := schemacheck.Verify(db); err == nil {
		t.Fatal("expected a missing-trigger error, got nil")
	}
}
