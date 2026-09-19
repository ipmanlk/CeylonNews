// Command schema-check asserts that the configured database matches the v2
// schema, so a deploy can prove the reset migration ran.
package main

import (
	"database/sql"
	"flag"
	"fmt"
	"os"

	"ipmanlk/cnapi/internal/database"
	"ipmanlk/cnapi/internal/database/schemacheck"

	_ "modernc.org/sqlite"
)

func main() {
	dsn := flag.String("dsn", defaultDSN(), "SQLite database path")
	flag.Parse()

	db, err := sql.Open("sqlite", database.DSN("sqlite", *dsn))
	if err != nil {
		fail("failed to open database: %v", err)
	}
	defer db.Close()

	if err := schemacheck.Verify(db); err != nil {
		fail("schema check failed: %v", err)
	}

	fmt.Println("schema check passed")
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
