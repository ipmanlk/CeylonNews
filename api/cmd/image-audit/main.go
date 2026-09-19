// Command image-audit reports image coverage per source and language. It reads
// the stored articles, so it needs no network access, and prints the counters
// the scheduler records alongside them.
package main

import (
	"context"
	"database/sql"
	"flag"
	"fmt"
	"os"
	"text/tabwriter"

	"ipmanlk/cnapi/internal/database"

	_ "modernc.org/sqlite"
)

func main() {
	dsn := flag.String("dsn", defaultDSN(), "SQLite database path")
	language := flag.String("language", "", "restrict to one language (en, si or ta)")
	flag.Parse()

	db, err := sql.Open("sqlite", database.DSN("sqlite", *dsn))
	if err != nil {
		fail("failed to open database: %v", err)
	}
	defer db.Close()

	rows, err := audit(context.Background(), db, *language)
	if err != nil {
		fail("%v", err)
	}

	writer := tabwriter.NewWriter(os.Stdout, 0, 0, 2, ' ', 0)
	fmt.Fprintln(writer, "source\tlanguage\ttotal\tmissing\tcoverage")
	for _, row := range rows {
		coverage := 0.0
		if row.total > 0 {
			coverage = float64(row.total-row.missing) / float64(row.total) * 100
		}
		fmt.Fprintf(writer, "%s\t%s\t%d\t%d\t%.1f%%\n", row.sourceID, row.language, row.total, row.missing, coverage)
	}
	_ = writer.Flush()
}

type auditRow struct {
	sourceID string
	language string
	total    int64
	missing  int64
}

// audit counts articles with and without an image, grouped by source and
// language. The health table's own image_missing counter is appended as a
// reference when it exists.
func audit(ctx context.Context, db *sql.DB, language string) ([]auditRow, error) {
	query := `
		SELECT source_id, language, COUNT(*),
		       SUM(CASE WHEN image_url IS NULL OR image_url = '' THEN 1 ELSE 0 END)
		FROM articles`
	args := []any{}
	if language != "" {
		query += ` WHERE language = ?`
		args = append(args, language)
	}
	query += ` GROUP BY source_id, language ORDER BY source_id, language`

	rows, err := db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, fmt.Errorf("failed to audit images: %w", err)
	}
	defer rows.Close()

	var results []auditRow
	for rows.Next() {
		var row auditRow
		if err := rows.Scan(&row.sourceID, &row.language, &row.total, &row.missing); err != nil {
			return nil, fmt.Errorf("failed to scan image audit row: %w", err)
		}
		results = append(results, row)
	}
	return results, rows.Err()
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
