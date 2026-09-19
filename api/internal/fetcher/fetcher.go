// Package fetcher fetches article pages and RSS feeds, over plain HTTP or via
// an external headless browser API, and extracts structured content with
// trafilatura.
package fetcher

import (
	"bytes"
	"context"
	"fmt"
	"log/slog"
	"strings"
	"time"

	"ipmanlk/cnapi/internal/canonical"
	"ipmanlk/cnapi/internal/content"
	"ipmanlk/cnapi/internal/model"
	"ipmanlk/cnapi/internal/scraper"

	"github.com/PuerkitoBio/goquery"
	"github.com/go-shiori/dom"
	"github.com/markusmobius/go-trafilatura"
	"github.com/mmcdole/gofeed"
)

type Fetcher struct {
	httpClient    *HTTPClient
	browserClient *BrowserAPIClient
}

func NewFetcher(httpClient *HTTPClient, browserClient *BrowserAPIClient) *Fetcher {
	return &Fetcher{
		httpClient:    httpClient,
		browserClient: browserClient,
	}
}

func (f *Fetcher) FetchHTML(ctx context.Context, url string, useBrowser bool) ([]byte, error) {
	if useBrowser {
		if err := f.requireBrowser(url); err != nil {
			return nil, err
		}
		release, err := f.browserPoliteness(ctx, url)
		if err != nil {
			return nil, err
		}
		defer release()
		return f.browserClient.FetchHTML(ctx, url)
	}
	return f.httpClient.FetchHTML(ctx, url)
}

func (f *Fetcher) FetchHTMLDoc(ctx context.Context, url string, useBrowser bool) (*goquery.Document, error) {
	if useBrowser {
		if err := f.requireBrowser(url); err != nil {
			return nil, err
		}
		release, err := f.browserPoliteness(ctx, url)
		if err != nil {
			return nil, err
		}
		defer release()
		return f.browserClient.FetchHTMLDoc(ctx, url)
	}
	return f.httpClient.FetchHTMLDoc(ctx, url)
}

// requireBrowser reports whether a browser fetch can run, naming the URL when
// no browser client is configured.
func (f *Fetcher) requireBrowser(url string) error {
	if f.browserClient == nil {
		return fmt.Errorf("browser fetch of %s needs a browser client", url)
	}
	return nil
}

// browserPoliteness applies robots.txt and the per-host spacing limiter before
// a fetch that goes through the headless browser, which has no HTTP client of
// its own. A missing HTTP client skips the check.
func (f *Fetcher) browserPoliteness(ctx context.Context, url string) (func(), error) {
	if f.httpClient == nil {
		return func() {}, nil
	}
	return f.httpClient.RespectPoliteness(ctx, url)
}

func (f *Fetcher) extractRaw(ctx context.Context, url string, useBrowser bool) (*trafilatura.ExtractResult, []byte, error) {
	html, err := f.FetchHTML(ctx, url, useBrowser)
	if err != nil {
		return nil, nil, fmt.Errorf("failed to fetch HTML from %s: %w", url, err)
	}

	result, err := extractPreservingVideo(html, defaultExtractOpts())
	if err != nil {
		return nil, nil, fmt.Errorf("failed to extract content from %s: %w", url, err)
	}

	return result, html, nil
}

func (f *Fetcher) ExtractArticle(ctx context.Context, url, sourceID string, useBrowser bool) (model.ScrapedArticle, error) {
	result, html, err := f.extractRaw(ctx, url, useBrowser)
	if err != nil {
		return model.ScrapedArticle{}, err
	}

	return f.buildScrapedArticle(sourceID, result, url, &result.Metadata.Image, metadataPublishedAt(result.Metadata.Date), canonical.FromHTML(url, html), html), nil
}

// FetchRSS downloads a feed over plain HTTP and parses it. A feed that
// revalidates as unchanged returns notModified true with no body transfer.
func (f *Fetcher) FetchRSS(ctx context.Context, url string, maxItems int) ([]*gofeed.Item, bool, error) {
	body, notModified, err := f.httpClient.FetchFeed(ctx, url)
	if err != nil {
		return nil, false, fmt.Errorf("failed to fetch RSS feed: %w", err)
	}
	if notModified {
		return nil, true, nil
	}

	fp := gofeed.NewParser()
	feed, err := fp.ParseString(string(body))
	if err != nil {
		return nil, false, fmt.Errorf("failed to parse RSS feed: %w", err)
	}

	return deduplicateRSSItems(feed.Items, maxItems, url), false, nil
}

// FetchRSSWithBrowser fetches a feed through the headless browser, for hosts
// that serve the feed behind a challenge.
func (f *Fetcher) FetchRSSWithBrowser(ctx context.Context, url string, maxItems int) ([]*gofeed.Item, bool, error) {
	if err := f.requireBrowser(url); err != nil {
		return nil, false, err
	}
	release, err := f.browserPoliteness(ctx, url)
	if err != nil {
		return nil, false, err
	}
	defer release()

	html, err := f.browserClient.FetchHTML(ctx, url)
	if err != nil {
		return nil, false, fmt.Errorf("failed to fetch RSS feed with browser: %w", err)
	}

	fp := gofeed.NewParser()
	feed, err := fp.ParseString(string(html))
	if err != nil {
		return nil, false, fmt.Errorf("failed to parse RSS feed from browser content: %w", err)
	}

	return deduplicateRSSItems(feed.Items, maxItems, url), false, nil
}

func deduplicateRSSItems(items []*gofeed.Item, maxItems int, feedURL string) []*gofeed.Item {
	if maxItems > 0 && len(items) > maxItems {
		items = items[:maxItems]
	}

	seen := make(map[string]struct{}, len(items))
	result := make([]*gofeed.Item, 0, len(items))

	for _, item := range items {
		if item.Link == "" {
			slog.Warn("skipping item with empty link", "feed_url", feedURL, "item_title", item.Title)
			continue
		}
		if _, exists := seen[item.Link]; exists {
			slog.Debug("skipping duplicate item", "feed_url", feedURL, "item_link", item.Link)
			continue
		}
		seen[item.Link] = struct{}{}
		result = append(result, item)
	}

	return result
}

func (f *Fetcher) ExtractArticleFromRSSItem(ctx context.Context, item *gofeed.Item, useBrowser bool) (model.ScrapedArticle, error) {
	result, html, err := f.extractRaw(ctx, item.Link, useBrowser)
	if err != nil {
		return model.ScrapedArticle{}, fmt.Errorf("failed to extract article: %w", err)
	}

	return f.buildArticleFromRSSItem(item, result, canonical.FromHTML(item.Link, html), html), nil
}

func (f *Fetcher) extractRawWithSelector(ctx context.Context, url, contentSelector string, useBrowser bool) (*trafilatura.ExtractResult, *goquery.Document, error) {
	doc, err := f.FetchHTMLDoc(ctx, url, useBrowser)
	if err != nil {
		return nil, nil, fmt.Errorf("failed to fetch HTML doc from %s: %w", url, err)
	}
	swaps := swapVideoIframes(doc)

	contentNode, err := f.extractNodeWithSelector(doc, contentSelector)
	if err != nil {
		return nil, nil, fmt.Errorf("failed to extract content node from %s: %w", url, err)
	}

	result, err := trafilatura.ExtractDocument(contentNode.Get(0), defaultExtractOpts())
	if err != nil {
		return nil, nil, fmt.Errorf("failed to extract content from %s: %w", url, err)
	}
	restoreVideoIframes(result.ContentNode, swaps)

	return result, doc, nil
}

func (f *Fetcher) ExtractArticleFromRSSItemWithSelector(ctx context.Context, item *gofeed.Item, contentSelector string, useBrowser bool) (model.ScrapedArticle, error) {
	result, doc, err := f.extractRawWithSelector(ctx, item.Link, contentSelector, useBrowser)
	if err != nil {
		return model.ScrapedArticle{}, fmt.Errorf("failed to extract article: %w", err)
	}

	return f.buildArticleFromRSSItem(item, result, declaredIdentity(item.Link, doc), []byte(dom.OuterHTML(doc.Get(0)))), nil
}

func (f *Fetcher) buildArticleFromRSSItem(item *gofeed.Item, result *trafilatura.ExtractResult, canonicalURL string, pageHTML []byte) model.ScrapedArticle {
	raw := dom.OuterHTML(trafilatura.CreateReadableDocument(result))
	text, extractor := extractResultText(result)

	fallback := f.getImageURL(item)
	imageURL, width, height := content.ExtractImage(pageHTML, raw, item.Link, fallback)

	return model.ScrapedArticle{
		Title:        item.Title,
		URL:          item.Link,
		CanonicalURL: canonicalURL,
		ContentText:  text,
		ContentHTML:  CleanContentHTML(raw, item.Link, optionalString(imageURL)),
		ImageURL:     optionalString(imageURL),
		ImageWidth:   width,
		ImageHeight:  height,
		Extractor:    extractor,
		PublishedAt:  f.parsePublishedAt(item, result.Metadata.Date),
	}
}

func (f *Fetcher) ExtractLinks(doc *goquery.Document, selector string) []string {
	var links []string
	doc.Find(selector).Each(func(i int, selection *goquery.Selection) {
		href, exists := selection.Attr("href")
		if exists && href != "" {
			links = append(links, href)
		}
	})
	return links
}

func (f *Fetcher) buildScrapedArticle(sourceID string, result *trafilatura.ExtractResult, url string, imageURL *string, publishedAt *time.Time, canonicalURL string, pageHTML []byte) model.ScrapedArticle {
	raw := dom.OuterHTML(trafilatura.CreateReadableDocument(result))
	text, extractor := extractResultText(result)

	chosen, width, height := content.ExtractImage(pageHTML, raw, url, imageURL)

	return model.ScrapedArticle{
		SourceID:     sourceID,
		Title:        result.Metadata.Title,
		URL:          url,
		CanonicalURL: canonicalURL,
		ContentText:  text,
		ContentHTML:  CleanContentHTML(raw, url, optionalString(chosen)),
		ImageURL:     optionalString(chosen),
		ImageWidth:   width,
		ImageHeight:  height,
		Extractor:    extractor,
		PublishedAt:  publishedAt,
	}
}

// extractResultText reads the body text trafilatura produced. When trafilatura
// found no prose but did find a content node, the node's text is used instead
// and the extractor is recorded as heuristic.
func extractResultText(result *trafilatura.ExtractResult) (string, string) {
	if strings.TrimSpace(result.ContentText) != "" {
		return result.ContentText, "readability"
	}
	if result.ContentNode != nil {
		if text := strings.TrimSpace(dom.InnerText(result.ContentNode)); text != "" {
			return text, "heuristic"
		}
	}
	return "", "readability"
}

func optionalString(value string) *string {
	if value == "" {
		return nil
	}
	return &value
}

func (f *Fetcher) getImageURL(item *gofeed.Item) *string {
	if item.Image != nil {
		return &item.Image.URL
	}

	if url := f.getFirstImageFromHTML([]byte(item.Content)); url != nil {
		return url
	}

	if url := f.getFirstImageFromHTML([]byte(item.Description)); url != nil {
		return url
	}

	imageTypes := map[string]struct{}{
		"image/jpeg": {},
		"image/png":  {},
		"image/webp": {},
		"image/jpg":  {},
	}

	for _, enclosure := range item.Enclosures {
		if _, ok := imageTypes[enclosure.Type]; ok {
			return &enclosure.URL
		}
	}

	return nil
}

// parsePublishedAt returns what the publisher claims when it is parseable and
// nil otherwise. It never substitutes the current time, because scraped dates
// are unreliable and the ingest time is the product timestamp.
func (f *Fetcher) parsePublishedAt(item *gofeed.Item, metadataDate time.Time) *time.Time {
	if item.PublishedParsed != nil {
		return item.PublishedParsed
	}
	if item.UpdatedParsed != nil {
		return item.UpdatedParsed
	}
	if item.Published != "" || item.Updated != "" {
		slog.Warn("discarding unparseable publisher date",
			"title", item.Title,
			"published", item.Published,
			"updated", item.Updated,
		)
	}
	return metadataPublishedAt(metadataDate)
}

// metadataPublishedAt wraps a page-declared date when it is present.
func metadataPublishedAt(date time.Time) *time.Time {
	if date.IsZero() {
		return nil
	}
	utc := date.UTC()
	return &utc
}

// declaredIdentity reads a page's canonical link or og:url and applies the
// canonicalisation policy.
func declaredIdentity(raw string, doc *goquery.Document) string {
	var canonicalHref, ogURL string
	if selection := doc.Find(`link[rel="canonical"]`).First(); selection.Length() > 0 {
		canonicalHref = selection.AttrOr("href", "")
	}
	if selection := doc.Find(`meta[property="og:url"]`).First(); selection.Length() > 0 {
		ogURL = selection.AttrOr("content", "")
	}
	return canonical.FromValues(raw, canonicalHref, ogURL)
}

func (f *Fetcher) getFirstImageFromHTML(html []byte) *string {
	doc, err := goquery.NewDocumentFromReader(bytes.NewReader(html))
	if err != nil {
		return nil
	}
	src := doc.Find("img").First().AttrOr("src", "")
	if src == "" {
		return nil
	}
	return &src
}

func (f *Fetcher) extractNodeWithSelector(doc *goquery.Document, selector string) (*goquery.Selection, error) {
	selection := doc.Find(selector)
	if selection.Length() == 0 {
		return nil, fmt.Errorf("no elements found with selector: %s", selector)
	}
	return selection, nil
}

// ExtractArticleWithContentConfig extracts an article using configured selectors.
// Title is taken from TitleSelector when set; content is scoped to ScopeSelector
// when set, otherwise the full page is extracted via trafilatura. PruneSelector
// removes unwanted elements within the extraction scope.
func (f *Fetcher) ExtractArticleWithContentConfig(ctx context.Context, url string, config scraper.ContentConfig, useBrowser bool) (model.ScrapedArticle, error) {
	doc, err := f.FetchHTMLDoc(ctx, url, useBrowser)
	if err != nil {
		return model.ScrapedArticle{}, fmt.Errorf("failed to fetch HTML doc: %w", err)
	}
	pageHTML := []byte(dom.OuterHTML(doc.Get(0)))

	article := model.ScrapedArticle{
		URL:          url,
		CanonicalURL: declaredIdentity(url, doc),
	}

	// Extract title
	if config.TitleSelector != "" {
		article.Title = doc.Find(config.TitleSelector).First().Text()
	}

	// Extract content using scope selector
	var contentNode *goquery.Selection
	if config.ScopeSelector != "" {
		contentNode = doc.Find(config.ScopeSelector)
	}
	swaps := swapVideoIframes(doc)

	if contentNode != nil && contentNode.Length() > 0 {
		opts := defaultExtractOpts()
		opts.PruneSelector = config.PruneSelector

		result, err := trafilatura.ExtractDocument(contentNode.Get(0), opts)
		if err != nil {
			return model.ScrapedArticle{}, fmt.Errorf("failed to extract content: %w", err)
		}
		restoreVideoIframes(result.ContentNode, swaps)

		// If title not extracted by selector, use trafilatura's
		if article.Title == "" {
			article.Title = result.Metadata.Title
		}

		text, extractor := extractResultText(result)
		article.ContentText = text
		article.Extractor = extractor
		if extractor == "readability" {
			article.Extractor = "scope-selector"
		}
		article.PublishedAt = metadataPublishedAt(result.Metadata.Date)
		docResult := trafilatura.CreateReadableDocument(result)
		raw := dom.OuterHTML(docResult)

		fallback := article.ImageURL
		if fallback == nil && result.Metadata.Image != "" {
			fallback = &result.Metadata.Image
		}
		chosen, width, height := content.ExtractImage(pageHTML, raw, url, fallback)
		article.ImageURL = optionalString(chosen)
		article.ImageWidth = width
		article.ImageHeight = height
		article.ContentHTML = CleanContentHTML(raw, url, article.ImageURL)
	} else {
		// Fallback to full page extraction with PruneSelector
		html, err := f.FetchHTML(ctx, url, useBrowser)
		if err != nil {
			return model.ScrapedArticle{}, fmt.Errorf("failed to fetch HTML: %w", err)
		}

		opts := defaultExtractOpts()
		opts.PruneSelector = config.PruneSelector

		result, err := extractPreservingVideo(html, opts)
		if err != nil {
			return model.ScrapedArticle{}, fmt.Errorf("failed to extract content: %w", err)
		}

		if article.Title == "" {
			article.Title = result.Metadata.Title
		}

		fallback := article.ImageURL
		if fallback == nil && result.Metadata.Image != "" {
			fallback = &result.Metadata.Image
		}
		text, extractor := extractResultText(result)
		article.ContentText = text
		article.Extractor = extractor
		article.PublishedAt = metadataPublishedAt(result.Metadata.Date)
		docResult := trafilatura.CreateReadableDocument(result)
		raw := dom.OuterHTML(docResult)
		chosen, width, height := content.ExtractImage(pageHTML, raw, url, fallback)
		article.ImageURL = optionalString(chosen)
		article.ImageWidth = width
		article.ImageHeight = height
		article.ContentHTML = CleanContentHTML(raw, url, article.ImageURL)
	}

	return article, nil
}

// defaultExtractOpts returns the base trafilatura options used across all
// extraction paths. Callers may add PruneSelector on top.
func defaultExtractOpts() trafilatura.Options {
	return trafilatura.Options{
		IncludeLinks:    true,
		IncludeImages:   true,
		ExcludeComments: true,
		EnableFallback:  true,
		Deduplicate:     true,
	}
}
