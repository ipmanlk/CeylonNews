//go:build integration

package scraper_test

import (
	"context"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/fetcher"
	"ipmanlk/cnapi/internal/scraper"
)

func TestSources(t *testing.T) {
	if testing.Short() {
		t.Skip("skipping integration tests in short mode")
	}

	// Initialize fetcher (uses local browser-api on :8000)
	httpClient := fetcher.NewHTTPClient(15 * time.Second)
	browserClient := fetcher.NewBrowserAPIClient(fetcher.BrowserAPIClientOptions{
		APIURL:      "http://localhost:8000",
		Timeout:     30 * time.Second,
		WaitTimeSec: 3,
	})
	f := fetcher.NewFetcher(httpClient, browserClient)

	registry, err := scraper.NewRegistry(f, "../../sources")
	if err != nil {
		t.Fatalf("NewRegistry failed: %v", err)
	}

	// Semaphore to limit concurrent scrapes (avoid rate-limiting news sites)
	sem := make(chan struct{}, 3)

	for _, s := range registry.GetScrapers() {
		for _, lang := range s.Languages() {
			name := s.ID() + "/" + string(lang)
			t.Run(name, func(t *testing.T) {
				t.Parallel()
				sem <- struct{}{}
				defer func() { <-sem }()

				ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
				defer cancel()

				articles, err := s.Scrape(ctx, lang)
				if err != nil {
					t.Errorf("Scrape failed: %v", err)
					return
				}
				if len(articles) == 0 {
					t.Error("Scrape returned 0 articles")
					return
				}
				// Verify first article invariants
				a := articles[0]
				if a.Title == "" {
					t.Error("first article has empty title")
				}
				if a.URL == "" {
					t.Error("first article has empty URL")
				}
				t.Logf("%s/%s: %d articles (first: %q)", s.ID(), lang, len(articles), a.Title)
			})
		}
	}
}
