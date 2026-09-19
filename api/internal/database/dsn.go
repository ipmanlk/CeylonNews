// Package database holds shared database helpers and the schema migrations.
package database

import "strings"

// DSN adds the pragmas SQLite needs to survive concurrent readers and a
// periodic writer. Without them the driver opens with the journal in DELETE
// mode and no busy timeout, so an hourly scrape writing while a request reads
// surfaces as SQLITE_BUSY and a 500.
//
// An operator-supplied DSN that already sets _pragma is left untouched so the
// deployment keeps control.
func DSN(driver, dsn string) string {
	if driver != "sqlite" || strings.Contains(dsn, "_pragma=") {
		return dsn
	}

	separator := "?"
	if strings.Contains(dsn, "?") {
		separator = "&"
	}

	params := []string{
		"_pragma=busy_timeout(5000)",
		"_pragma=journal_mode(WAL)",
		"_pragma=synchronous(NORMAL)",
		"_pragma=foreign_keys(1)",
		// Take the write lock when a transaction begins instead of when it
		// first writes, which is where SQLITE_BUSY deadlocks come from.
		"_txlock=immediate",
	}

	return dsn + separator + strings.Join(params, "&")
}
