package scraper

import (
	"context"

	"ipmanlk/cnapi/internal/model"

	"github.com/PuerkitoBio/goquery"
	"github.com/mmcdole/gofeed"
)

// PageFetcher is the narrow interface Source needs to fetch pages and extract
// articles. It has two adapters: the production fetcher and test stubs.
type PageFetcher interface {
	FetchRSS(ctx context.Context, url string, maxItems int) ([]*gofeed.Item, bool, error)
	FetchRSSWithBrowser(ctx context.Context, url string, maxItems int) ([]*gofeed.Item, bool, error)
	FetchHTMLDoc(ctx context.Context, url string, useBrowser bool) (*goquery.Document, error)
	ExtractLinks(doc *goquery.Document, selector string) []string
	ExtractArticle(ctx context.Context, url, sourceID string, useBrowser bool) (model.ScrapedArticle, error)
	ExtractArticleWithContentConfig(ctx context.Context, url string, config ContentConfig, useBrowser bool) (model.ScrapedArticle, error)
	ExtractArticleFromRSSItem(ctx context.Context, item *gofeed.Item, useBrowser bool) (model.ScrapedArticle, error)
	ExtractArticleFromRSSItemWithSelector(ctx context.Context, item *gofeed.Item, contentSelector string, useBrowser bool) (model.ScrapedArticle, error)
}
