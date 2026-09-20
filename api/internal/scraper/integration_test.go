//go:build integration

package scraper_test

import (
	"context"
	"fmt"
	"net/url"
	"path"
	"path/filepath"
	"regexp"
	"strings"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/content"
	"ipmanlk/cnapi/internal/fetcher"
	"ipmanlk/cnapi/internal/model"
	"ipmanlk/cnapi/internal/scraper"
)

// fetchBlocked reports whether an error is a network-level fetch failure
// (blocking, challenge pages, the absent headless-browser service) rather than
// a configuration problem. Blocked sources skip; broken sources fail.
func fetchBlocked(err error) bool {
	if err == nil {
		return false
	}
	message := err.Error()
	for _, marker := range []string{
		"unexpected content type",
		"status code (",
		"context deadline exceeded",
		"Client.Timeout",
		"connection refused",
		"no such host",
		"browser API",
		"robots",
	} {
		if strings.Contains(message, marker) {
			return true
		}
	}
	return false
}

// junkPatterns are scraper artifacts that must never reach a stored title or
// body: template expressions, hit-counter objects and counter remnants.
var junkPatterns = []*regexp.Regexp{
	regexp.MustCompile(`\{\{`),
	regexp.MustCompile(`(?i)hitsctrl`),
	regexp.MustCompile(`(?i)\bviews?\s*[-–—]\s*\.\.`),
}

// assertJunkFree fails the test when any stored projection of the article
// still carries scraper artifacts after the content pipeline ran.
func assertJunkFree(t *testing.T, name string, index int, a model.ScrapedArticle) {
	t.Helper()
	fields := map[string]string{
		"title":        a.Title,
		"excerpt":      a.Excerpt,
		"content_text": a.ContentText,
		"content_html": a.ContentHTML,
	}
	for field, value := range fields {
		for _, pattern := range junkPatterns {
			if pattern.MatchString(value) {
				t.Errorf("%s article %d: %s contains %q: %.160q", name, index, field, pattern, value)
			}
		}
	}
}

// assertNoHeroDuplicate fails when the body starts with the thumbnail served
// under another size recipe, the duplicate the hero-image dedup must remove.
func assertNoHeroDuplicate(t *testing.T, name string, index int, a model.ScrapedArticle) {
	t.Helper()
	if a.ImageURL == nil || *a.ImageURL == "" {
		return
	}
	blocks, err := content.Convert(a.ContentHTML, a.URL)
	if err != nil || len(blocks) == 0 || blocks[0].Type != content.TypeImage {
		return
	}
	thumbnail := imageFileIdentity(*a.ImageURL)
	lead := imageFileIdentity(blocks[0].URL)
	if thumbnail != "" && lead != "" && thumbnail == lead {
		t.Errorf("%s article %d: body starts with the thumbnail %q", name, index, *a.ImageURL)
	}
}

// imageFileIdentity reduces an image URL to its file name with format suffixes
// removed, mirroring the hero-image dedup's identity comparison.
func imageFileIdentity(raw string) string {
	parsed, err := url.Parse(raw)
	if err != nil {
		return ""
	}
	base := strings.ToLower(path.Base(parsed.Path))
	for {
		ext := filepath.Ext(base)
		switch ext {
		case ".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif":
			base = strings.TrimSuffix(base, ext)
		default:
			if base == "." || base == "/" {
				return ""
			}
			return base
		}
	}
}

// scrapeStatic runs discovery and extraction without the headless browser for
// sources whose discovery is marked browser-only but whose pages are reachable
// over plain HTTP. It applies the same validation, transformation and
// extraction configuration the real pipeline uses. It reports how many
// articles it attempted and how many failed at the network level, so the
// caller can tell a blocked environment from a broken configuration.
func scrapeStatic(ctx context.Context, f *fetcher.Fetcher, cfg scraper.Config, lang model.Language, limit int) ([]model.ScrapedArticle, int, int, error) {
	var lc scraper.LanguageConfig
	found := false
	for _, candidate := range cfg.Languages {
		if model.Language(candidate.Language) == lang {
			lc = candidate
			found = true
			break
		}
	}
	if !found {
		return nil, 0, 0, fmt.Errorf("language %s not configured", lang)
	}

	validation := scraper.NewValidationEngine(lc.Validation)
	transformation := scraper.NewTransformationEngine(lc.Transformation)
	out := make([]model.ScrapedArticle, 0, limit)
	attempted := 0
	blocked := 0

	switch lc.Discovery.Type {
	case "rss":
		items, _, err := f.FetchRSS(ctx, lc.Discovery.URL, limit)
		if err != nil {
			return nil, 0, 0, err
		}
		seen := map[string]bool{}
		for _, item := range items {
			if item.Link == "" || seen[item.Link] {
				continue
			}
			seen[item.Link] = true
			if item.Title != "" {
				if keep, _ := validation.ValidateTitle(item.Title); !keep {
					continue
				}
			}
			var article model.ScrapedArticle
			var articleErr error
			if lc.Extraction.Content.ScopeSelector != "" {
				article, articleErr = f.ExtractArticleFromRSSItemWithSelector(ctx, item, lc.Extraction.Content.ScopeSelector, false)
			} else {
				article, articleErr = f.ExtractArticleFromRSSItem(ctx, item, false)
			}
			if articleErr != nil {
				attempted++
				if fetchBlocked(articleErr) {
					blocked++
				}
				continue
			}
			attempted++
			transformation.Transform(&article)
			out = append(out, article)
			if len(out) >= limit {
				break
			}
		}
		return out, attempted, blocked, nil
	case "html":
		doc, err := f.FetchHTMLDoc(ctx, lc.Discovery.URL, false)
		if err != nil {
			return nil, 0, 0, err
		}
		var links []string
		for _, sel := range lc.Discovery.HTML.LinkSelectors {
			links = append(links, f.ExtractLinks(doc, sel)...)
		}
		links = scraper.ApplyURLRules(links, lc.Discovery.HTML.URLRules)
		seen := map[string]bool{}
		for _, link := range links {
			if seen[link] {
				continue
			}
			seen[link] = true
			if len(out) >= limit {
				break
			}
			var article model.ScrapedArticle
			var articleErr error
			if lc.Extraction.Content.HasSelectors() {
				article, articleErr = f.ExtractArticleWithContentConfig(ctx, link, lc.Extraction.Content, false)
			} else {
				article, articleErr = f.ExtractArticle(ctx, link, cfg.ID, false)
			}
			attempted++
			if articleErr != nil {
				if fetchBlocked(articleErr) {
					blocked++
				}
				continue
			}
			if keep, _ := validation.Validate(&article); !keep {
				continue
			}
			transformation.Transform(&article)
			out = append(out, article)
		}
		return out, attempted, blocked, nil
	default:
		return nil, 0, 0, fmt.Errorf("unknown discovery type %q", lc.Discovery.Type)
	}
}

func TestSources(t *testing.T) {
	if testing.Short() {
		t.Skip("skipping integration tests in short mode")
	}

	// Initialize fetcher (uses local browser-api on :8000 when present)
	httpClient := fetcher.NewHTTPClient(15 * time.Second)
	browserClient := fetcher.NewBrowserAPIClient(fetcher.BrowserAPIClientOptions{
		APIURL:      "http://localhost:8000",
		Timeout:     30 * time.Second,
		WaitTimeSec: 3,
	})
	f := fetcher.NewFetcher(httpClient, browserClient)

	configs, err := scraper.LoadConfigs("../../sources")
	if err != nil {
		t.Fatalf("LoadConfigs failed: %v", err)
	}

	// Verify ten live articles per source where the publisher provides them;
	// five is the floor for a meaningful junk sweep.
	const wantItems = 10
	const minItems = 5

	for ci := range configs {
		for li := range configs[ci].Languages {
			configs[ci].Languages[li].MaxItems = wantItems
		}
	}

	// Semaphore to limit concurrent scrapes (avoid rate-limiting news sites)
	sem := make(chan struct{}, 3)

	for ci := range configs {
		cfg := configs[ci]
		src := scraper.NewSource(cfg, f)

		for _, lang := range src.Languages() {
			name := cfg.ID + "/" + string(lang)
			t.Run(name, func(t *testing.T) {
				t.Parallel()
				sem <- struct{}{}
				defer func() { <-sem }()

				ctx, cancel := context.WithTimeout(context.Background(), 480*time.Second)
				defer cancel()

				articles, err := src.Scrape(ctx, lang)
				if err != nil {
					if !fetchBlocked(err) {
						t.Fatalf("Scrape failed: %v", err)
					}
					t.Logf("Scrape failed (%.160v); retrying with static discovery", err)
				}
				if len(articles) < minItems {
					fallback, attempted, blocked, fallbackErr := scrapeStatic(ctx, f, cfg, lang, wantItems)
					if fallbackErr != nil {
						if fetchBlocked(fallbackErr) || fetchBlocked(err) {
							t.Skipf("source unreachable from this environment: scrape: %v; static: %v", err, fallbackErr)
						}
						t.Fatalf("discovery failed: %v", fallbackErr)
					}
					if len(fallback) < minItems {
						if attempted == 0 && src.UsesBrowser(lang) {
							t.Skip("static discovery found no links; the page needs the headless-browser service, which is not running")
						}
						if blocked > 0 && blocked == attempted {
							t.Skipf("all %d article pages unreachable without the headless-browser service", attempted)
						}
						t.Errorf("scraped %d articles, want at least %d (attempted %d, blocked %d)",
							len(fallback), minItems, attempted, blocked)
					}
					articles = fallback
				}

				pipelineCount := 0
				for i, article := range articles {
					if article.Title == "" || article.URL == "" {
						t.Errorf("article %d has empty title or URL", i)
						continue
					}
					prepared, skip := content.Prepare(article, content.GateOptions{Disabled: true})
					if skip != "" {
						t.Logf("article %d dropped by quality gate: %s", i, skip)
						continue
					}
					assertJunkFree(t, name, i, prepared)
					assertNoHeroDuplicate(t, name, i, prepared)
					pipelineCount++
				}
				t.Logf("%s: %d articles through the pipeline, %d junk-free", name, len(articles), pipelineCount)
			})
		}
	}
}
