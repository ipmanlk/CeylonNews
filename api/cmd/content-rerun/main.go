// Command content-rerun rebuilds the structured body blocks for articles whose
// stored converter version is older than the current one. It walks rows in id
// order and updates the version as it goes, so an interrupted run resumes where
// it stopped and a repeated run makes no further changes.
package main

import (
	"context"
	"database/sql"
	"encoding/json"
	"flag"
	"fmt"
	"os"
	"time"

	"ipmanlk/cnapi/internal/content"
	"ipmanlk/cnapi/internal/database"
	"ipmanlk/cnapi/internal/database/store"

	_ "modernc.org/sqlite"
)

func main() {
	dsn := flag.String("dsn", defaultDSN(), "SQLite database path")
	batchSize := flag.Int("batch", 200, "articles to convert per page")
	maxRows := flag.Int64("limit", 0, "stop after this many articles (0 means all)")
	dryRun := flag.Bool("dry-run", false, "convert without writing changes")
	clean := flag.Bool("clean", false, "re-run the content cleanup over stored text and rewrite the projections that changed")
	flag.Parse()

	if *batchSize < 1 {
		fail("batch must be at least 1")
	}

	db, err := sql.Open("sqlite", database.DSN("sqlite", *dsn))
	if err != nil {
		fail("failed to open database: %v", err)
	}
	defer db.Close()

	var runErr error
	if *clean {
		runErr = runClean(context.Background(), db, *batchSize, *maxRows, *dryRun)
	} else {
		runErr = run(context.Background(), db, *batchSize, *maxRows, *dryRun)
	}
	if runErr != nil {
		fail("%v", runErr)
	}
}

// runClean walks the articles whose stored projections still carry scraper
// artifacts, re-runs the content cleanup over each one, and rewrites every
// changed projection including the structured blocks. An interrupted run
// resumes where it stopped and a repeated run makes no further changes.
func runClean(ctx context.Context, db *sql.DB, batchSize int, maxRows int64, dryRun bool) error {
	articleStore := store.NewArticleStore(db)

	fmt.Println("walking articles with scraper artifacts in stored text")

	var lastID int64
	var cleaned int64
	var failed int64
	start := time.Now()

	for {
		if maxRows > 0 && cleaned+failed >= maxRows {
			break
		}
		limit := batchSize
		if maxRows > 0 {
			if left := maxRows - (cleaned + failed); int64(limit) > left {
				limit = int(left)
			}
		}

		rows, err := articleStore.ListDirtyText(ctx, lastID, limit)
		if err != nil {
			return err
		}
		if len(rows) == 0 {
			break
		}

		for _, row := range rows {
			lastID = row.ID

			storedExcerpt := ""
			if row.Excerpt != nil {
				storedExcerpt = *row.Excerpt
			}
			title, cleanHTML, cleanText := content.CleanStoredArticle(row.Title, row.ContentHTML, row.ContentText)
			excerpt := content.Excerpt(cleanText, content.ExcerptLength)

			blocks, err := content.Convert(cleanHTML, row.URL)
			if err != nil {
				failed++
				fmt.Fprintf(os.Stderr, "article %d: conversion failed: %v\n", row.ID, err)
				continue
			}
			encoded, err := json.Marshal(blocks)
			if err != nil {
				failed++
				fmt.Fprintf(os.Stderr, "article %d: encoding failed: %v\n", row.ID, err)
				continue
			}

			if !dryRun &&
				title == row.Title && cleanHTML == row.ContentHTML &&
				cleanText == row.ContentText && excerpt == storedExcerpt {
				continue
			}

			if dryRun {
				cleaned++
				fmt.Printf("article %d would be cleaned\n", row.ID)
				continue
			}

			if err := articleStore.UpdateCleanedProjection(ctx, row.ID, title, cleanHTML, cleanText, excerpt, string(encoded), content.BlocksVersion); err != nil {
				return err
			}
			cleaned++
		}

		fmt.Printf("cleaned %d of %d (failed %d)\n", cleaned, cleaned+int64(len(rows)), failed)
	}

	fmt.Printf("done: cleaned=%d failed=%d elapsed=%s\n", cleaned, failed, time.Since(start).Round(time.Second))
	return nil
}

func run(ctx context.Context, db *sql.DB, batchSize int, maxRows int64, dryRun bool) error {
	articleStore := store.NewArticleStore(db)

	remaining, err := articleStore.CountStaleContent(ctx, content.BlocksVersion)
	if err != nil {
		return err
	}
	fmt.Printf("articles needing conversion: %d\n", remaining)

	var lastID int64
	var converted int64
	var failed int64
	start := time.Now()

	for {
		if maxRows > 0 && converted+failed >= maxRows {
			break
		}
		limit := batchSize
		if maxRows > 0 {
			if left := maxRows - (converted + failed); int64(limit) > left {
				limit = int(left)
			}
		}

		rows, err := articleStore.ListStaleContent(ctx, content.BlocksVersion, lastID, limit)
		if err != nil {
			return err
		}
		if len(rows) == 0 {
			break
		}

		for _, row := range rows {
			lastID = row.ID
			blocks, err := content.Convert(row.ContentHTML, row.URL)
			if err != nil {
				failed++
				fmt.Fprintf(os.Stderr, "article %d: conversion failed: %v\n", row.ID, err)
				continue
			}

			encoded, err := json.Marshal(blocks)
			if err != nil {
				failed++
				fmt.Fprintf(os.Stderr, "article %d: encoding failed: %v\n", row.ID, err)
				continue
			}

			if dryRun {
				converted++
				continue
			}

			excerpt := ""
			if row.Excerpt != nil {
				excerpt = *row.Excerpt
			}
			if err := articleStore.UpdateContentProjection(ctx, row.ID, row.ContentText, excerpt, string(encoded), content.BlocksVersion); err != nil {
				return err
			}
			converted++
		}

		fmt.Printf("converted %d of %d\n", converted, remaining)
	}

	watermark, err := articleStore.StaleContentWatermark(ctx, content.BlocksVersion)
	if err != nil {
		return err
	}

	fmt.Printf("done: converted=%d failed=%d leftover=%d watermark=%d elapsed=%s\n",
		converted, failed, remaining-int64(converted), watermark, time.Since(start).Round(time.Second))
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
