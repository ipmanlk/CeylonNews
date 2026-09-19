// Package schemacheck asserts that a live database matches the expected v2
// schema. It backs the api-schema-check command used after the reset migration.
package schemacheck

import (
	"database/sql"
	"fmt"
	"sort"
	"strings"
)

// ExpectedColumns is the articles table shape, name to declared SQL type.
var ExpectedColumns = map[string]string{
	"id":                     "INTEGER",
	"source_id":              "TEXT",
	"canonical_url":          "TEXT",
	"url":                    "TEXT",
	"title":                  "TEXT",
	"excerpt":                "TEXT",
	"content_text":           "TEXT",
	"content_html":           "TEXT",
	"content_blocks":         "TEXT",
	"content_blocks_version": "INTEGER",
	"image_url":              "TEXT",
	"image_width":            "INTEGER",
	"image_height":           "INTEGER",
	"language":               "TEXT",
	"configured_language":    "TEXT",
	"language_source":        "TEXT",
	"extractor":              "TEXT",
	"ingested_at":            "INTEGER",
	"published_at_ms":        "INTEGER",
	"published_at_trusted":   "INTEGER",
	"updated_at":             "INTEGER",
}

// expectedIndexes maps each keyset/retention index to its ordered column list.
var expectedIndexes = map[string][]string{
	"idx_articles_ingested":          {"ingested_at", "id"},
	"idx_articles_language_ingested": {"language", "ingested_at", "id"},
	"idx_articles_source_ingested":   {"source_id", "ingested_at", "id"},
	"idx_articles_retention":         {"ingested_at"},
}

var expectedTriggers = map[string]struct{}{
	"articles_fts_insert": {},
	"articles_fts_delete": {},
	"articles_fts_update": {},
}

// Verify returns an error describing the first mismatch it finds.
func Verify(db *sql.DB) error {
	if err := verifyColumns(db); err != nil {
		return err
	}
	if err := verifyCanonicalUnique(db); err != nil {
		return err
	}
	for name, columns := range expectedIndexes {
		if err := verifyIndex(db, name, columns); err != nil {
			return err
		}
	}
	if err := verifyFTSTable(db); err != nil {
		return err
	}
	if err := verifyTriggers(db); err != nil {
		return err
	}
	return verifyScrapeStateTables(db)
}

// expectedScrapeTables are the tables the crawler uses to carry state between
// runs.
var expectedScrapeTables = []string{"feed_state", "source_health"}

// verifyScrapeStateTables checks that the crawl-state tables exist.
func verifyScrapeStateTables(db *sql.DB) error {
	for _, table := range expectedScrapeTables {
		var count int
		if err := db.QueryRow(
			`SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?`, table,
		).Scan(&count); err != nil {
			return fmt.Errorf("read %s table: %w", table, err)
		}
		if count == 0 {
			return fmt.Errorf("%s table is missing", table)
		}
	}
	return nil
}

func verifyColumns(db *sql.DB) error {
	rows, err := db.Query(`PRAGMA table_info(articles)`)
	if err != nil {
		return fmt.Errorf("read articles columns: %w", err)
	}
	defer rows.Close()

	found := map[string]string{}
	for rows.Next() {
		var cid, notNull, primaryKey int
		var name, columnType string
		var defaultValue any
		if err := rows.Scan(&cid, &name, &columnType, &notNull, &defaultValue, &primaryKey); err != nil {
			return fmt.Errorf("scan articles column: %w", err)
		}
		found[name] = strings.ToUpper(columnType)
	}
	if err := rows.Err(); err != nil {
		return fmt.Errorf("iterate articles columns: %w", err)
	}

	if len(found) == 0 {
		return fmt.Errorf("articles table is missing")
	}

	for name, expectedType := range ExpectedColumns {
		actualType, ok := found[name]
		if !ok {
			return fmt.Errorf("articles is missing column %q", name)
		}
		if actualType != expectedType {
			return fmt.Errorf("articles.%s has type %q, expected %q", name, actualType, expectedType)
		}
	}
	for name := range found {
		if _, ok := ExpectedColumns[name]; !ok {
			return fmt.Errorf("articles has unexpected column %q", name)
		}
	}
	return nil
}

// verifyCanonicalUnique checks that canonical_url carries a unique index.
func verifyCanonicalUnique(db *sql.DB) error {
	indexes, err := listIndexes(db)
	if err != nil {
		return err
	}
	for name, unique := range indexes {
		if !unique {
			continue
		}
		columns, err := indexColumns(db, name)
		if err != nil {
			return err
		}
		if len(columns) == 1 && columns[0] == "canonical_url" {
			return nil
		}
	}
	return fmt.Errorf("canonical_url has no unique constraint")
}

func verifyIndex(db *sql.DB, name string, expected []string) error {
	rows, err := db.Query(`PRAGMA index_info(` + name + `)`)
	if err != nil {
		return fmt.Errorf("read index %s: %w", name, err)
	}
	defer rows.Close()

	columns, err := scanIndexColumns(rows)
	if err != nil {
		return err
	}
	if len(columns) == 0 {
		return fmt.Errorf("index %s is missing", name)
	}
	if strings.Join(columns, ",") != strings.Join(expected, ",") {
		return fmt.Errorf("index %s has columns %v, expected %v", name, columns, expected)
	}
	return nil
}

func verifyFTSTable(db *sql.DB) error {
	var count int
	if err := db.QueryRow(`SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'articles_fts'`).Scan(&count); err != nil {
		return fmt.Errorf("read FTS table: %w", err)
	}
	if count == 0 {
		return fmt.Errorf("articles_fts table is missing")
	}
	return nil
}

func verifyTriggers(db *sql.DB) error {
	rows, err := db.Query(`SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'articles_fts_%'`)
	if err != nil {
		return fmt.Errorf("read FTS triggers: %w", err)
	}
	defer rows.Close()

	found := map[string]struct{}{}
	for rows.Next() {
		var name string
		if err := rows.Scan(&name); err != nil {
			return fmt.Errorf("scan FTS trigger: %w", err)
		}
		found[name] = struct{}{}
	}
	if err := rows.Err(); err != nil {
		return fmt.Errorf("iterate FTS triggers: %w", err)
	}

	if len(found) != len(expectedTriggers) {
		names := make([]string, 0, len(found))
		for name := range found {
			names = append(names, name)
		}
		sort.Strings(names)
		return fmt.Errorf("articles_fts has triggers %v, expected three sync triggers", names)
	}
	for name := range expectedTriggers {
		if _, ok := found[name]; !ok {
			return fmt.Errorf("FTS trigger %q is missing", name)
		}
	}
	return nil
}

func listIndexes(db *sql.DB) (map[string]bool, error) {
	rows, err := db.Query(`PRAGMA index_list(articles)`)
	if err != nil {
		return nil, fmt.Errorf("read index list: %w", err)
	}
	defer rows.Close()

	indexes := map[string]bool{}
	for rows.Next() {
		var seq, unique, partial int
		var name, origin string
		if err := rows.Scan(&seq, &name, &unique, &origin, &partial); err != nil {
			return nil, fmt.Errorf("scan index list: %w", err)
		}
		indexes[name] = unique == 1
	}
	return indexes, rows.Err()
}

func indexColumns(db *sql.DB, name string) ([]string, error) {
	rows, err := db.Query(`PRAGMA index_info(` + name + `)`)
	if err != nil {
		return nil, fmt.Errorf("read index %s: %w", name, err)
	}
	defer rows.Close()
	return scanIndexColumns(rows)
}

func scanIndexColumns(rows *sql.Rows) ([]string, error) {
	var columns []string
	for rows.Next() {
		var seqno, cid int
		var name string
		if err := rows.Scan(&seqno, &cid, &name); err != nil {
			return nil, fmt.Errorf("scan index column: %w", err)
		}
		columns = append(columns, name)
	}
	return columns, rows.Err()
}
