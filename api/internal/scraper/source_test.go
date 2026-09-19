package scraper_test

import (
	"context"
	"testing"

	"ipmanlk/cnapi/internal/model"
	"ipmanlk/cnapi/internal/scraper"

	"github.com/PuerkitoBio/goquery"
	"github.com/mmcdole/gofeed"
)

// stubPageFetcher is a hand-written PageFetcher that records article fetches.
type stubPageFetcher struct {
	rssItems       []*gofeed.Item
	notModified    bool
	articleFetches int
}

func (s *stubPageFetcher) FetchRSS(_ context.Context, _ string, maxItems int) ([]*gofeed.Item, bool, error) {
	if s.notModified {
		return nil, true, nil
	}
	items := s.rssItems
	if maxItems > 0 && len(items) > maxItems {
		items = items[:maxItems]
	}
	return items, false, nil
}

func (s *stubPageFetcher) FetchRSSWithBrowser(_ context.Context, _ string, maxItems int) ([]*gofeed.Item, bool, error) {
	return s.FetchRSS(context.Background(), "", maxItems)
}

func (s *stubPageFetcher) FetchHTMLDoc(_ context.Context, _ string, _ bool) (*goquery.Document, error) {
	return nil, nil
}

func (s *stubPageFetcher) ExtractLinks(_ *goquery.Document, _ string) []string { return nil }

func (s *stubPageFetcher) ExtractArticle(_ context.Context, url, sourceID string, _ bool) (model.ScrapedArticle, error) {
	s.articleFetches++
	return model.ScrapedArticle{SourceID: sourceID, URL: url, Title: "Article", ContentText: "body", ContentHTML: "<p>body</p>"}, nil
}

func (s *stubPageFetcher) ExtractArticleWithContentConfig(_ context.Context, url string, _ scraper.ContentConfig, _ bool) (model.ScrapedArticle, error) {
	s.articleFetches++
	return model.ScrapedArticle{URL: url, Title: "Article", ContentText: "body", ContentHTML: "<p>body</p>"}, nil
}

func (s *stubPageFetcher) ExtractArticleFromRSSItem(_ context.Context, item *gofeed.Item, _ bool) (model.ScrapedArticle, error) {
	s.articleFetches++
	return model.ScrapedArticle{URL: item.Link, Title: item.Title, ContentText: "body", ContentHTML: "<p>body</p>"}, nil
}

func (s *stubPageFetcher) ExtractArticleFromRSSItemWithSelector(_ context.Context, item *gofeed.Item, _ string, _ bool) (model.ScrapedArticle, error) {
	s.articleFetches++
	return model.ScrapedArticle{URL: item.Link, Title: item.Title, ContentText: "body", ContentHTML: "<p>body</p>"}, nil
}

func rssSourceConfig() scraper.Config {
	return scraper.Config{
		ID:   "test-source",
		Name: "Test Source",
		Languages: []scraper.LanguageConfig{{
			Language:  "en",
			MaxItems:  5,
			Discovery: scraper.DiscoveryConfig{Type: "rss", URL: "https://example.com/feed.xml"},
		}},
	}
}

// TestFeedNotModifiedSkipsArticleFetches checks that a feed which revalidates
// as unchanged ends discovery without fetching a single article page.
func TestFeedNotModifiedSkipsArticleFetches(t *testing.T) {
	stub := &stubPageFetcher{notModified: true}
	source := scraper.NewSource(rssSourceConfig(), stub)

	articles, err := source.Scrape(context.Background(), model.LangEn)
	if err != nil {
		t.Fatalf("scrape failed: %v", err)
	}
	if len(articles) != 0 {
		t.Fatalf("expected no articles from an unchanged feed, got %d", len(articles))
	}
	if stub.articleFetches != 0 {
		t.Fatalf("expected no article fetches after a 304, got %d", stub.articleFetches)
	}
}

// TestNewFeedItemsFetchArticles checks the contrast: a feed with items does
// fetch each article page.
func TestNewFeedItemsFetchArticles(t *testing.T) {
	stub := &stubPageFetcher{rssItems: []*gofeed.Item{{Title: "Story", Link: "https://example.com/story"}}}
	source := scraper.NewSource(rssSourceConfig(), stub)

	articles, err := source.Scrape(context.Background(), model.LangEn)
	if err != nil {
		t.Fatalf("scrape failed: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("expected 1 article, got %d", len(articles))
	}
	if stub.articleFetches != 1 {
		t.Fatalf("expected 1 article fetch, got %d", stub.articleFetches)
	}
}
