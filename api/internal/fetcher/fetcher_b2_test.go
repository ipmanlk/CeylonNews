package fetcher

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/scraper"

	"github.com/markusmobius/go-trafilatura"
	"golang.org/x/net/html"
)

func TestExtractArticleRecordsProvenance(t *testing.T) {
	const page = `<!DOCTYPE html><html><head><title>Test</title></head><body>
		<article id="content"><h1>Test Title</h1>
		<p>This is the first paragraph of the article body with enough prose to extract. </p>
		<p>This is the second paragraph with more content that makes the extraction realistic.</p></article>
	</body></html>`

	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, page)
	}))
	defer server.Close()

	fetcher := NewFetcher(testClient(5*time.Second), nil)
	ctx := context.Background()

	defaultArticle, err := fetcher.ExtractArticle(ctx, server.URL, "Test", false)
	if err != nil {
		t.Fatalf("ExtractArticle failed: %v", err)
	}
	if defaultArticle.Extractor != "readability" {
		t.Errorf("expected readability provenance, got %q", defaultArticle.Extractor)
	}
	if !strings.HasPrefix(defaultArticle.ContentHTML, `<div id="content-body">`) {
		t.Errorf("expected a clean fragment, got %q", defaultArticle.ContentHTML)
	}

	scopedArticle, err := fetcher.ExtractArticleWithContentConfig(ctx, server.URL, scraper.ContentConfig{ScopeSelector: "#content"}, false)
	if err != nil {
		t.Fatalf("ExtractArticleWithContentConfig failed: %v", err)
	}
	if scopedArticle.Extractor != "scope-selector" {
		t.Errorf("expected scope-selector provenance, got %q", scopedArticle.Extractor)
	}
}

func TestExtractResultTextFallsBackToHeuristic(t *testing.T) {
	node, err := html.Parse(strings.NewReader("<div><p>Only the DOM has this prose.</p></div>"))
	if err != nil {
		t.Fatalf("failed to build node: %v", err)
	}

	text, extractor := extractResultText(&trafilatura.ExtractResult{ContentNode: node})
	if extractor != "heuristic" {
		t.Errorf("expected heuristic provenance, got %q", extractor)
	}
	if !strings.Contains(text, "Only the DOM has this prose.") {
		t.Errorf("expected heuristic text, got %q", text)
	}

	text, extractor = extractResultText(&trafilatura.ExtractResult{ContentText: "proper text"})
	if extractor != "readability" || text != "proper text" {
		t.Errorf("expected readability text, got %q/%q", extractor, text)
	}
}

func TestExtractArticleReadsImageDimensions(t *testing.T) {
	const page = `<!DOCTYPE html><html><head>
		<meta property="og:image" content="https://cdn.example.com/lead.jpg">
		<meta property="og:image:width" content="1200">
		<meta property="og:image:height" content="630">
	</head><body><article><p>Enough body text to extract a readable article from this page for the test. This second sentence gives the extractor something to work with.</p></article></body></html>`

	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, page)
	}))
	defer server.Close()

	fetcher := NewFetcher(testClient(5*time.Second), nil)
	article, err := fetcher.ExtractArticle(context.Background(), server.URL, "Test", false)
	if err != nil {
		t.Fatalf("ExtractArticle failed: %v", err)
	}
	if article.ImageURL == nil || *article.ImageURL != "https://cdn.example.com/lead.jpg" {
		t.Errorf("unexpected image url: %v", article.ImageURL)
	}
	if article.ImageWidth == nil || *article.ImageWidth != 1200 || article.ImageHeight == nil || *article.ImageHeight != 630 {
		t.Errorf("unexpected dimensions: %v x %v", article.ImageWidth, article.ImageHeight)
	}
}

func TestExtractArticlePrunesCaptionAndByline(t *testing.T) {
	cfg, err := scraper.LoadConfig("../../sources/bbc.yaml")
	if err != nil {
		t.Fatalf("failed to load BBC config: %v", err)
	}
	configs := map[string]scraper.ContentConfig{}
	for _, language := range cfg.Languages {
		prune := language.Extraction.Content.PruneSelector
		if prune == "" {
			t.Errorf("BBC %s has no prune selector", language.Language)
			continue
		}
		configs[language.Language] = language.Extraction.Content
	}
	config, ok := configs["si"]
	if !ok {
		t.Fatal("BBC si config missing, cannot run extraction")
	}

	const page = `<!DOCTYPE html><html><head><title>Headline</title></head><body>
		<main><h1>Headline</h1>
		<figure><img src="/img/photo.jpg"><div><p>Photo credit, Example Agency</p></div></figure>
		<section data-testid="byline"><ul>
		<li>Author, Example News</li>
		<li>Published <time>16 September 2026</time></li>
		<li>Reading time: 2 minutes</li>
		</ul></section>
		<div><p>First body paragraph with enough real prose to survive extraction and dominate the readable document.</p></div>
		<div><p>Second body paragraph continuing the story with further detail and background for the reader.</p></div>
		<div><p>Third body paragraph closing out the fixture so the extractor keeps the content.</p></div>
		</main>
	</body></html>`

	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, page)
	}))
	defer server.Close()

	fetcher := NewFetcher(testClient(5*time.Second), nil)
	article, err := fetcher.ExtractArticleWithContentConfig(context.Background(), server.URL, config, false)
	if err != nil {
		t.Fatalf("ExtractArticleWithContentConfig failed: %v", err)
	}
	for _, junk := range []string{"Photo credit", "Author,", "Published", "Reading time"} {
		if strings.Contains(article.ContentText, junk) {
			t.Errorf("expected %q to be pruned, got %q", junk, article.ContentText)
		}
	}
	if !strings.Contains(article.ContentText, "First body paragraph") {
		t.Errorf("expected body prose to be kept, got %q", article.ContentText)
	}
}

func TestExtractArticlePrunesAdaChrome(t *testing.T) {
	cfg, err := scraper.LoadConfig("../../sources/ada.yaml")
	if err != nil {
		t.Fatalf("failed to load Ada config: %v", err)
	}
	if len(cfg.Languages) != 1 {
		t.Fatalf("expected one Ada language config, got %d", len(cfg.Languages))
	}
	prune := cfg.Languages[0].Extraction.Content.PruneSelector
	for _, selector := range []string{".sr-time", ".sr-views", ".single-bottom"} {
		if !strings.Contains(prune, selector) {
			t.Errorf("Ada prune selector is missing %s: %q", selector, prune)
		}
	}

	const page = `<!DOCTYPE html><html><head><title>Headline</title></head><body>
		<div class="single-left-grid">
		<div class="sr-time">- 19 09 2026</div>
		<div class="sr-views">- {{hitsCtrl.values.hits}} views</div>
		<div class="article-body">
		<p>First body paragraph with enough real prose to survive extraction and dominate the readable document.</p>
		<p>Second body paragraph continuing the story with further detail and background for the reader.</p>
		<p>Third body paragraph closing out the fixture so the extractor keeps the content.</p>
		</div>
		<div class="single-bottom"><ul><li><a href="#">POLITICS</a></li><li><a href="#">0 Comments</a></li></ul></div>
		</div>
	</body></html>`

	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, page)
	}))
	defer server.Close()

	fetcher := NewFetcher(testClient(5*time.Second), nil)
	article, err := fetcher.ExtractArticleWithContentConfig(
		context.Background(), server.URL, cfg.Languages[0].Extraction.Content, false,
	)
	if err != nil {
		t.Fatalf("ExtractArticleWithContentConfig failed: %v", err)
	}
	for _, junk := range []string{"hitsCtrl", "views", "19 09 2026", "POLITICS", "Comments"} {
		if strings.Contains(article.ContentText, junk) {
			t.Errorf("expected %q to be pruned, got %q", junk, article.ContentText)
		}
	}
	if !strings.Contains(article.ContentText, "First body paragraph") {
		t.Errorf("expected body prose to be kept, got %q", article.ContentText)
	}
}

// TestSourcePruneSelectorsCoverKnownChrome pins the per-source selectors that
// remove publisher chrome the shared cleaner cannot infer. Dropping one of
// these reintroduces the block into every stored article.
func TestSourcePruneSelectorsCoverKnownChrome(t *testing.T) {
	cases := map[string][]string{
		"ada":          {".sr-time", ".sr-views", ".single-bottom"},
		"bbc":          {`[data-e2e="podcast-promo"]`, `[data-testid="portrait-video-carousel"]`},
		"daily-ft":     {".toptext", ".gtime", ".tby"},
		"sunday-times": {"h1", ".hitAddBlock"},
		"divaina":      {".s-title-sticky"},
		"aljazeera":    {".article-info", ".article-header"},
		"mawrata":      {".entry-header"},
	}
	for source, selectors := range cases {
		t.Run(source, func(t *testing.T) {
			cfg, err := scraper.LoadConfig("../../sources/" + source + ".yaml")
			if err != nil {
				t.Fatalf("failed to load %s config: %v", source, err)
			}
			if len(cfg.Languages) == 0 {
				t.Fatalf("%s has no languages", source)
			}
			for _, language := range cfg.Languages {
				prune := language.Extraction.Content.PruneSelector
				for _, selector := range selectors {
					if !strings.Contains(prune, selector) {
						t.Errorf("%s/%s prune selector is missing %q: %q", source, language.Language, selector, prune)
					}
				}
			}
		})
	}
}
