package scraper

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"strings"

	"ipmanlk/cnapi/internal/content"
	"ipmanlk/cnapi/internal/fetchpolicy"
	"ipmanlk/cnapi/internal/model"

	"github.com/mmcdole/gofeed"
)

// Source represents a single news source with scraping capabilities
type Source struct {
	config  Config
	fetcher PageFetcher
}

// NewSource creates a new Source instance
func NewSource(cfg Config, f PageFetcher) *Source {
	return &Source{config: cfg, fetcher: f}
}

// Name returns the source display name
func (s *Source) Name() string { return s.config.Name }

// ID returns the source unique identifier
func (s *Source) ID() string { return s.config.ID }

// Languages returns the list of supported languages
func (s *Source) Languages() []model.Language {
	langs := make([]model.Language, 0, len(s.config.Languages))
	for _, lc := range s.config.Languages {
		langs = append(langs, model.Language(lc.Language))
	}
	return langs
}

// Scrape scrapes articles for a given language
func (s *Source) Scrape(ctx context.Context, language model.Language) ([]model.ScrapedArticle, error) {
	for _, lc := range s.config.Languages {
		if model.Language(lc.Language) == language {
			ctx = fetchpolicy.With(ctx, s.fetchPolicy(lc))
			return s.scrapeLanguage(ctx, lc)
		}
	}
	return nil, nil
}

// fetchPolicy returns the per-source network settings for one language.
func (s *Source) fetchPolicy(lc LanguageConfig) fetchpolicy.Policy {
	return fetchpolicy.Policy{
		Language:     lc.Language,
		IgnoreRobots: s.config.Robots.Disabled,
		CrawlDelay:   s.config.CrawlDelay(),
	}
}

// UsesBrowser checks if this source requires a browser for any operation
func (s *Source) UsesBrowser(language model.Language) bool {
	for _, lc := range s.config.Languages {
		if model.Language(lc.Language) == language {
			return lc.Discovery.Browser || lc.Extraction.Browser
		}
	}
	return false
}

// scrapeLanguage executes the full pipeline for one language
func (s *Source) scrapeLanguage(ctx context.Context, lc LanguageConfig) ([]model.ScrapedArticle, error) {
	switch lc.Discovery.Type {
	case "rss":
		return s.scrapeRSS(ctx, lc)
	case "html":
		return s.scrapeHTML(ctx, lc)
	default:
		return nil, fmt.Errorf("unknown discovery type %q for source %q", lc.Discovery.Type, s.Name())
	}
}

// scrapeRSS handles RSS-based discovery
func (s *Source) scrapeRSS(ctx context.Context, lc LanguageConfig) ([]model.ScrapedArticle, error) {
	var items []*gofeed.Item
	var notModified bool
	var err error

	if lc.Discovery.Browser {
		items, _, err = s.fetcher.FetchRSSWithBrowser(ctx, lc.Discovery.URL, lc.MaxItems)
	} else {
		items, notModified, err = s.fetcher.FetchRSS(ctx, lc.Discovery.URL, lc.MaxItems)
	}
	if err != nil {
		return nil, err
	}
	if notModified {
		slog.Info("feed unchanged, skipping discovery",
			"source", s.Name(),
			"language", lc.Language,
			"url", lc.Discovery.URL,
		)
		return nil, nil
	}

	return s.extractFromRSSItems(ctx, lc, items)
}

// scrapeHTML handles HTML-based discovery
func (s *Source) scrapeHTML(ctx context.Context, lc LanguageConfig) ([]model.ScrapedArticle, error) {
	doc, err := s.fetcher.FetchHTMLDoc(ctx, lc.Discovery.URL, lc.Discovery.Browser)
	if err != nil {
		return nil, err
	}

	// Extract links from all selectors
	var links []string
	for _, sel := range lc.Discovery.HTML.LinkSelectors {
		links = append(links, s.fetcher.ExtractLinks(doc, sel)...)
	}

	// Apply URL transformation pipeline
	links = ApplyURLRules(links, lc.Discovery.HTML.URLRules)

	// Deduplicate links
	links = deduplicateStrings(links)

	// Limit to max items
	if lc.MaxItems > 0 && len(links) > lc.MaxItems {
		links = links[:lc.MaxItems]
	}

	return s.extractFromLinks(ctx, lc, links)
}

// extractFromRSSItems processes RSS feed items
func (s *Source) extractFromRSSItems(ctx context.Context, lc LanguageConfig, items []*gofeed.Item) ([]model.ScrapedArticle, error) {
	articles := make([]model.ScrapedArticle, 0, len(items))
	seen := make(map[string]bool)
	validationEngine := NewValidationEngine(lc.Validation)

	for _, item := range items {
		if seen[item.Link] {
			continue
		}
		seen[item.Link] = true

		// Early validation on RSS title
		if item.Title != "" {
			if keep, reason := validationEngine.ValidateTitle(item.Title); !keep {
				slog.Debug("skipping article by early validation", "source", s.Name(), "url", item.Link, "reason", reason)
				continue
			}
		}

		// Extract article content
		var article model.ScrapedArticle
		var err error

		if lc.Extraction.Content.ScopeSelector != "" {
			article, err = s.fetcher.ExtractArticleFromRSSItemWithSelector(ctx, item, lc.Extraction.Content.ScopeSelector, lc.Extraction.Browser)
		} else {
			article, err = s.fetcher.ExtractArticleFromRSSItem(ctx, item, lc.Extraction.Browser)
		}

		if err != nil {
			if errors.Is(err, fetchpolicy.ErrRobotsDisallowed) && !lc.Extraction.Browser {
				fallback, ok := articleFromFeedItem(item)
				if !ok {
					slog.Warn("robots.txt disallows article fetch and the feed carries no body",
						"source", s.Name(),
						"url", item.Link,
					)
					continue
				}
				slog.Info("robots.txt disallows article fetch, using feed content",
					"source", s.Name(),
					"url", item.Link,
				)
				article = fallback
			} else {
				slog.Warn("failed to extract article", "source", s.Name(), "url", item.Link, "error", err)
				continue
			}
		}

		// Check for required fields
		if article.Title == "" || article.ContentText == "" || article.ContentHTML == "" {
			slog.Debug("skipping article with missing content", "source", s.Name(), "url", item.Link)
			continue
		}

		article.SourceID = s.ID()
		applyLanguageConfig(&article, lc)
		articles = append(articles, article)
	}

	return s.extractPipeline(ctx, lc, articles), nil
}

// extractFromLinks processes HTML links
func (s *Source) extractFromLinks(ctx context.Context, lc LanguageConfig, links []string) ([]model.ScrapedArticle, error) {
	articles := make([]model.ScrapedArticle, 0, len(links))
	seen := make(map[string]bool)

	for _, link := range links {
		if seen[link] {
			continue
		}
		seen[link] = true

		// Extract article
		article, err := s.extractArticle(ctx, lc, link)
		if err != nil {
			slog.Warn("failed to extract article", "source", s.Name(), "url", link, "error", err)
			continue
		}

		article.SourceID = s.ID()
		applyLanguageConfig(&article, lc)
		articles = append(articles, article)
	}

	return s.extractPipeline(ctx, lc, articles), nil
}

// extractPipeline runs each article through validation and transformation.
// It returns only articles that pass validation.
func (s *Source) extractPipeline(ctx context.Context, lc LanguageConfig, articles []model.ScrapedArticle) []model.ScrapedArticle {
	if len(articles) == 0 {
		return nil
	}

	result := make([]model.ScrapedArticle, 0, len(articles))
	validationEngine := NewValidationEngine(lc.Validation)
	transformationEngine := NewTransformationEngine(lc.Transformation)

	for _, article := range articles {
		if keep, reason := validationEngine.Validate(&article); !keep {
			slog.Debug("skipping article by validation", "source", s.Name(), "url", article.URL, "reason", reason)
			continue
		}

		transformationEngine.Transform(&article)
		result = append(result, article)
	}

	return result
}

// applyLanguageConfig records the source's configured language and any quality
// gate overrides on the article. The ingest pipeline uses these to detect a
// language mismatch and to decide whether the gate applies.
func applyLanguageConfig(article *model.ScrapedArticle, lc LanguageConfig) {
	article.Language = model.Language(lc.Language)
	article.ConfiguredLanguage = model.Language(lc.Language)

	gate := lc.Extraction.Content.Gate
	if gate.HasAny() {
		article.QualityGate = &model.QualityGate{
			Disabled:       gate.Disabled,
			MinTextLength:  gate.MinTextLength,
			MaxLinkDensity: gate.MaxLinkDensity,
		}
	}
}

func (s *Source) extractArticle(ctx context.Context, lc LanguageConfig, url string) (model.ScrapedArticle, error) {
	if lc.Extraction.Content.HasSelectors() {
		return s.fetcher.ExtractArticleWithContentConfig(ctx, url, lc.Extraction.Content, lc.Extraction.Browser)
	}

	return s.fetcher.ExtractArticle(ctx, url, s.ID(), lc.Extraction.Browser)
}

// deduplicateStrings removes duplicates from a string slice
func deduplicateStrings(items []string) []string {
	seen := make(map[string]bool)
	result := make([]string, 0, len(items))
	for _, item := range items {
		if !seen[item] {
			seen[item] = true
			result = append(result, item)
		}
	}
	return result
}

// articleFromFeedItem builds an article from the feed entry alone. It is the
// fallback when robots.txt allows the feed but forbids the article page.
func articleFromFeedItem(item *gofeed.Item) (model.ScrapedArticle, bool) {
	raw := strings.TrimSpace(item.Content)
	if raw == "" {
		raw = strings.TrimSpace(item.Description)
	}
	text := content.NormalizeText(content.VisibleText(raw))
	if strings.TrimSpace(item.Title) == "" || text == "" {
		return model.ScrapedArticle{}, false
	}

	article := model.ScrapedArticle{
		Title:       item.Title,
		URL:         item.Link,
		ContentText: text,
		ContentHTML: raw,
		Extractor:   "feed",
	}
	switch {
	case item.PublishedParsed != nil:
		published := item.PublishedParsed.UTC()
		article.PublishedAt = &published
	case item.UpdatedParsed != nil:
		updated := item.UpdatedParsed.UTC()
		article.PublishedAt = &updated
	}
	return article, true
}
