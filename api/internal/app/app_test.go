package app

import (
	"database/sql"
	"ipmanlk/cnapi/internal/database"
	"path/filepath"
	"strings"
	"testing"

	_ "modernc.org/sqlite"
)

func TestDatabaseDSNAddsPragmasForSQLite(t *testing.T) {
	dsn := database.DSN("sqlite", "./data/db.sqlite")

	for _, want := range []string{
		"_pragma=busy_timeout(5000)",
		"_pragma=journal_mode(WAL)",
		"_pragma=synchronous(NORMAL)",
		"_pragma=foreign_keys(1)",
		"_txlock=immediate",
	} {
		if !strings.Contains(dsn, want) {
			t.Errorf("dsn %q is missing %q", dsn, want)
		}
	}
}

func TestDatabaseDSNKeepsExistingQueryParameters(t *testing.T) {
	dsn := database.DSN("sqlite", "file:shared.db?cache=shared")
	if !strings.Contains(dsn, "cache=shared") || !strings.Contains(dsn, "&_pragma=") {
		t.Fatalf("unexpected dsn: %q", dsn)
	}
}

func TestDatabaseDSNLeavesConfiguredDSNAlone(t *testing.T) {
	configured := "file:db.sqlite?_pragma=busy_timeout(100)"
	if got := database.DSN("sqlite", configured); got != configured {
		t.Fatalf("expected configured dsn to be preserved, got %q", got)
	}
}

func TestDatabaseDSNIgnoresOtherDrivers(t *testing.T) {
	dsn := "postgres://localhost/ceylon"
	if got := database.DSN("postgres", dsn); got != dsn {
		t.Fatalf("expected non-sqlite dsn to be preserved, got %q", got)
	}
}

func TestDatabaseDSNPragmasTakeEffect(t *testing.T) {
	dsn := database.DSN("sqlite", filepath.Join(t.TempDir(), "test.sqlite"))

	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		t.Fatalf("failed to open database: %v", err)
	}
	defer db.Close()
	db.SetMaxOpenConns(1)

	var journalMode string
	if err := db.QueryRow("PRAGMA journal_mode").Scan(&journalMode); err != nil {
		t.Fatalf("failed to read journal_mode: %v", err)
	}
	if strings.ToLower(journalMode) != "wal" {
		t.Fatalf("expected wal journal mode, got %q", journalMode)
	}

	var busyTimeout int
	if err := db.QueryRow("PRAGMA busy_timeout").Scan(&busyTimeout); err != nil {
		t.Fatalf("failed to read busy_timeout: %v", err)
	}
	if busyTimeout != 5000 {
		t.Fatalf("expected busy_timeout 5000, got %d", busyTimeout)
	}

	var foreignKeys int
	if err := db.QueryRow("PRAGMA foreign_keys").Scan(&foreignKeys); err != nil {
		t.Fatalf("failed to read foreign_keys: %v", err)
	}
	if foreignKeys != 1 {
		t.Fatalf("expected foreign_keys on, got %d", foreignKeys)
	}
}
