// Command reset-db deletes the local development database file and rebuilds
// the schema from the embedded migrations. Existing data is discarded, matching
// the schema-reset model.
package main

import (
	"database/sql"
	"flag"
	"fmt"
	"os"
	"strings"

	"ipmanlk/cnapi/internal/database"

	_ "modernc.org/sqlite"
)

func main() {
	dsn := flag.String("dsn", defaultDSN(), "SQLite database path")
	flag.Parse()

	if err := removeDatabaseFiles(*dsn); err != nil {
		fail("%v", err)
	}

	db, err := sql.Open("sqlite", database.DSN("sqlite", *dsn))
	if err != nil {
		fail("failed to open database: %v", err)
	}
	defer db.Close()

	if err := database.InitializeDatabase(db); err != nil {
		fail("failed to run migrations: %v", err)
	}

	fmt.Println("database reset and migrated")
}

func removeDatabaseFiles(dsn string) error {
	path := dsn
	if index := strings.IndexAny(path, "?"); index >= 0 {
		path = path[:index]
	}
	path = strings.TrimPrefix(path, "file:")
	if path == "" || path == ":memory:" {
		return nil
	}

	for _, suffix := range []string{"", "-wal", "-shm"} {
		if err := os.Remove(path + suffix); err != nil && !os.IsNotExist(err) {
			return fmt.Errorf("failed to remove %s%s: %w", path, suffix, err)
		}
	}
	return nil
}

func defaultDSN() string {
	if value := os.Getenv("DB_DSN"); value != "" {
		return value
	}
	return "./data/db.sqlite"
}

func fail(format string, args ...any) {
	fmt.Fprintf(os.Stderr, format+"\n", args...)
	os.Exit(1)
}
