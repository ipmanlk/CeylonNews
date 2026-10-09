package fetcher

import (
	"bytes"
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/content"
	"ipmanlk/cnapi/internal/scraper"

	"github.com/PuerkitoBio/goquery"
	"golang.org/x/net/html"
)

func TestSwapVideoIframesHoistsPastWrappers(t *testing.T) {
	const page = `<!DOCTYPE html><html><head><title>T</title></head><body>
		<div class="entry-content">
		<p>Lead paragraph.</p>
		<figure class="wp-block-embed"><div class="wrapper">
		<iframe title="Clip one" src="https://www.youtube.com/embed/abc123?feature=oembed"></iframe>
		</div></figure>
		<iframe src="//www.dianomi.com/smartads.epl?id=1"></iframe>
		<p>Tail paragraph.</p>
		</div>
	</body></html>`

	doc := mustParseDoc(t, page)
	swaps := swapVideoIframes(doc)
	if len(swaps) != 1 {
		t.Fatalf("expected one swap, got %d", len(swaps))
	}
	marker, ok := swaps["https://www.youtube.com/watch?v=abc123"]
	if !ok || marker.title != "Clip one" {
		t.Fatalf("expected swap for abc123 with title, got %v", swaps)
	}

	rendered := mustRenderDoc(t, doc)
	if strings.Contains(rendered, "<iframe title=\"Clip one\"") {
		t.Error("expected the video iframe to be replaced")
	}
	if !strings.Contains(rendered, "<p>Video: Clip one https://www.youtube.com/embed/abc123?feature=oembed</p>") {
		t.Errorf("expected a marker paragraph, got %s", rendered)
	}
	if strings.Index(rendered, "Video: Clip one") > strings.Index(rendered, "<figure") {
		t.Error("expected the marker hoisted before the figure wrapper")
	}
	if !strings.Contains(rendered, "dianomi.com") {
		t.Error("expected the advertisement iframe to be left alone")
	}
}

func TestSwapVideoIframesCoversAllProviders(t *testing.T) {
	const page = `<!DOCTYPE html><html><head><title>T</title></head><body>
		<main><article><h1>Headline</h1>
		<p>Body paragraph with enough real prose to anchor the fixture.</p>
		<iframe title="FB clip" src="https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fnews%2Fvideos%2F456"></iframe>
		<iframe title="Vimeo clip" src="https://player.vimeo.com/video/789"></iframe>
		<video src="https://example.com/clip.mp4"></video>
		<video><source src="https://example.com/multi.webm"><source src="https://example.com/multi.mp4"></video>
		<iframe src="https://www.googletagmanager.com/ns.html?id=container"></iframe>
		</article></main>
	</body></html>`

	doc := mustParseDoc(t, page)
	swaps := swapVideoIframes(doc)
	want := []string{
		"https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fnews%2Fvideos%2F456&show_text=false",
		"https://vimeo.com/789",
		"https://example.com/clip.mp4",
		"https://example.com/multi.webm",
	}
	if len(swaps) != len(want) {
		t.Fatalf("expected %d swaps, got %v", len(want), swaps)
	}
	for _, key := range want {
		if _, ok := swaps[key]; !ok {
			t.Errorf("expected a swap for %s, got %v", key, swaps)
		}
	}
	rendered := mustRenderDoc(t, doc)
	if strings.Count(rendered, "<p>Video: ") != len(want) {
		t.Errorf("expected %d marker paragraphs, got %s", len(want), rendered)
	}
	if !strings.Contains(rendered, "googletagmanager") {
		t.Error("expected the tracker iframe to be left alone")
	}
}

func TestSwapVideoIframesFallsBackToSourceChild(t *testing.T) {
	const page = `<!DOCTYPE html><html><head><title>T</title></head><body>
		<main><article><h1>Headline</h1>
		<p>Body paragraph with enough real prose to anchor the fixture.</p>
		<video src="https://example.com/poster.jpg"><source src="https://example.com/clip.mp4"></video>
		</article></main>
	</body></html>`

	doc := mustParseDoc(t, page)
	swaps := swapVideoIframes(doc)
	if len(swaps) != 1 {
		t.Fatalf("expected the source child to be swapped, got %v", swaps)
	}
	if _, ok := swaps["https://example.com/clip.mp4"]; !ok {
		t.Errorf("expected a swap for the mp4 source, got %v", swaps)
	}
}

func TestSwapVideoIframesReadsLazyPlaceholder(t *testing.T) {
	// The WordPress "Lazy Load for Videos" plugin leaves a placeholder div and
	// hides the real iframe inside noscript, which the parser stores as text.
	const page = `<!DOCTYPE html><html><head><title>T</title></head><body>
		<main><article><h1>Headline</h1>
		<p>Body paragraph with enough real prose to anchor the fixture.</p>
		<figure class="wp-block-embed is-type-video is-provider-youtube"><div class="wp-block-embed__wrapper">
		<div class="rll-youtube-player" data-src="https://www.youtube.com/embed/lazy123" data-id="lazy123" data-query="feature=oembed"></div><noscript><iframe title="Lazy clip" width="696" height="392" src="https://www.youtube.com/embed/lazy123?feature=oembed"></iframe></noscript>
		</div></figure>
		</article></main>
	</body></html>`

	doc := mustParseDoc(t, page)
	swaps := swapVideoIframes(doc)
	if len(swaps) != 1 {
		t.Fatalf("expected one swap, got %v", swaps)
	}
	if _, ok := swaps["https://www.youtube.com/watch?v=lazy123"]; !ok {
		t.Fatalf("expected a swap for lazy123, got %v", swaps)
	}

	rendered := mustRenderDoc(t, doc)
	if strings.Contains(rendered, "<iframe") || strings.Contains(rendered, "<noscript") {
		t.Errorf("expected the placeholder and fallback removed, got %s", rendered)
	}
	if strings.Count(rendered, "<p>Video: ") != 1 {
		t.Errorf("expected exactly one marker paragraph, got %s", rendered)
	}
	if strings.Index(rendered, "Video: ") > strings.Index(rendered, "<figure") {
		t.Error("expected the marker hoisted before the figure wrapper")
	}
}

func TestSwapVideoIframesReadsLiteSpeedLazyIframe(t *testing.T) {
	// Divaina serves the iframe but blanks its src and parks the player URL in
	// data-litespeed-src until the cache script runs.
	const page = `<!DOCTYPE html><html><head><title>T</title></head><body>
		<main><article><h1>Headline</h1>
		<p>Body paragraph with enough real prose to anchor the fixture.</p>
		<div class="pvideo-embed"><div class="embed-holder">
		<iframe data-lazyloaded="1" src="about:blank" title="Live clip" width="738" height="415" data-litespeed-src="https://www.youtube.com/embed/vO7Ttm6P7hA?feature=oembed" allowfullscreen></iframe>
		</div></div>
		</article></main>
	</body></html>`

	doc := mustParseDoc(t, page)
	swaps := swapVideoIframes(doc)
	if len(swaps) != 1 {
		t.Fatalf("expected one swap, got %v", swaps)
	}
	marker, ok := swaps["https://www.youtube.com/watch?v=vO7Ttm6P7hA"]
	if !ok || marker.title != "Live clip" {
		t.Fatalf("expected a swap for the lazy iframe, got %v", swaps)
	}
}

func TestSwapVideoIframesReadsLiteYouTubeID(t *testing.T) {
	const page = `<!DOCTYPE html><html><head><title>T</title></head><body>
		<main><article><h1>Headline</h1>
		<p>Body paragraph with enough real prose to anchor the fixture.</p>
		<lite-youtube videoid="lite1234567" title="Lite clip"></lite-youtube>
		<div class="yt-lazy" data-id="notavideoid"></div>
		</article></main>
	</body></html>`

	doc := mustParseDoc(t, page)
	swaps := swapVideoIframes(doc)
	if len(swaps) != 1 {
		t.Fatalf("expected one swap, got %v", swaps)
	}
	if _, ok := swaps["https://www.youtube.com/watch?v=lite1234567"]; !ok {
		t.Fatalf("expected the bare id swapped, got %v", swaps)
	}
}

func TestSwapVideoIframesReadsNoscriptFallback(t *testing.T) {
	const page = `<!DOCTYPE html><html><head><title>T</title></head><body>
		<main><article><h1>Headline</h1>
		<p>Body paragraph with enough real prose to anchor the fixture.</p>
		<noscript><iframe title="Fallback clip" src="https://www.youtube.com/embed/noscript1?feature=oembed"></iframe></noscript>
		</article></main>
	</body></html>`

	doc := mustParseDoc(t, page)
	swaps := swapVideoIframes(doc)
	if len(swaps) != 1 {
		t.Fatalf("expected one swap, got %v", swaps)
	}
	marker, ok := swaps["https://www.youtube.com/watch?v=noscript1"]
	if !ok || marker.title != "Fallback clip" {
		t.Fatalf("expected a swap for noscript1 with its title, got %v", swaps)
	}
	if rendered := mustRenderDoc(t, doc); !strings.Contains(rendered, "<p>Video: Fallback clip") {
		t.Errorf("expected a marker paragraph, got %s", rendered)
	}
}

func TestSwapVideoIframesIgnoresLazyImages(t *testing.T) {
	const page = `<!DOCTYPE html><html><head><title>T</title></head><body>
		<main><article><h1>Headline</h1>
		<p>Body paragraph with enough real prose to anchor the fixture.</p>
		<img class="lazy" data-src="https://example.com/photo.jpg" src="data:image/gif;base64,R0lGOD">
		<div class="ad" data-url="https://ads.example.com/slot"></div>
		</article></main>
	</body></html>`

	doc := mustParseDoc(t, page)
	if swaps := swapVideoIframes(doc); len(swaps) != 0 {
		t.Fatalf("expected lazy images and ads ignored, got %v", swaps)
	}
}

func TestRestoreVideoIframes(t *testing.T) {
	swaps := map[string]videoMarker{
		"abc123": {src: "https://www.youtube.com/embed/abc123", title: "Clip one"},
	}
	const extracted = `<div id="content-body"><p>Lead paragraph.</p>` +
		`<p>Video: Clip one https://www.youtube.com/embed/abc123</p>` +
		`<p>Read more <a href="https://example.com/more">here</a> for background.</p>` +
		`<p>Video: Unknown https://www.youtube.com/embed/zzz999</p></div>`

	root := mustParseFragment(t, extracted)
	restoreVideoIframes(root, swaps)
	got := mustRenderNode(t, root)

	if !strings.Contains(got, `<iframe src="https://www.youtube.com/embed/abc123" title="Clip one"/>`) &&
		!strings.Contains(got, `<iframe src="https://www.youtube.com/embed/abc123" title="Clip one"></iframe>`) {
		t.Errorf("expected the marker restored to an iframe, got %s", got)
	}
	if !strings.Contains(got, `<a href="https://example.com/more">here</a>`) {
		t.Errorf("expected the genuine link untouched, got %s", got)
	}
	if !strings.Contains(got, "zzz999") {
		t.Errorf("expected the unknown marker left as text, got %s", got)
	}
}

func TestExtractArticleKeepsVideoEmbeds(t *testing.T) {
	// The fixture mirrors the Mawrata exclusive that motivated video support:
	// WordPress figure-wrapped YouTube embeds carrying the publisher's own
	// titles, between body paragraphs.
	const page = `<!DOCTYPE html><html><head><title>Video story</title></head><body>
		<main><article><h1>Video story</h1>
		<div class="entry-content">
		<p>First body paragraph with enough real prose to survive extraction and dominate the readable document.</p>
		<figure class="wp-block-embed is-type-video is-provider-youtube"><div class="wp-block-embed__wrapper"><div class="jeg_video_container">
		<iframe title="ස.ජ.බ 22 විරෝධී රැළියට එ.ජ.ප.යත්" width="500" height="281" src="https://www.youtube.com/embed/70cVxeKKGWg?feature=oembed"></iframe>
		</div></div></figure>
		<p>Second body paragraph continuing the story with further detail and background for the reader.</p>
		<figure class="wp-block-embed is-type-video is-provider-youtube"><div class="wp-block-embed__wrapper"><div class="jeg_video_container">
		<iframe title="WhatsApp Video 2026 09 17 at 2 29 06 PM" width="500" height="375" src="https://www.youtube.com/embed/uD-dM6vukb4?feature=oembed"></iframe>
		</div></div></figure>
		<p>Third body paragraph closing out the fixture so the extractor keeps the content.</p>
		</div>
		</article></main>
	</body></html>`

	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, page)
	}))
	defer server.Close()

	fetcher := NewFetcher(testClient(5*time.Second), nil)
	ctx := context.Background()

	t.Run("generic path", func(t *testing.T) {
		article, err := fetcher.ExtractArticle(ctx, server.URL, "test", false)
		if err != nil {
			t.Fatalf("ExtractArticle failed: %v", err)
		}
		assertVideoIframes(t, article.ContentHTML, []string{"70cVxeKKGWg", "uD-dM6vukb4"})
	})

	t.Run("scoped path", func(t *testing.T) {
		article, err := fetcher.ExtractArticleWithContentConfig(ctx, server.URL, testVideoConfig(), false)
		if err != nil {
			t.Fatalf("ExtractArticleWithContentConfig failed: %v", err)
		}
		assertVideoIframes(t, article.ContentHTML, []string{"70cVxeKKGWg", "uD-dM6vukb4"})
	})
}

func assertVideoIframes(t *testing.T, contentHTML string, ids []string) {
	t.Helper()
	positions := make([]int, 0, len(ids))
	for _, id := range ids {
		index := strings.Index(contentHTML, "youtube.com/embed/"+id)
		if index < 0 {
			t.Errorf("expected video %s in content, got %q", id, contentHTML)
			continue
		}
		positions = append(positions, index)
	}
	for i := 1; i < len(positions); i++ {
		if positions[i] <= positions[i-1] {
			t.Errorf("expected videos in page order, got positions %v", positions)
		}
	}
	first := strings.Index(contentHTML, "First body paragraph")
	if first < 0 || first > positions[0] {
		t.Errorf("expected the first video after the lead paragraph, got %q", contentHTML)
	}
	if strings.Contains(contentHTML, "Video: Clip") {
		t.Errorf("expected no marker text to leak, got %q", contentHTML)
	}
}

func TestExtractArticleKeepsLazyVideoEmbed(t *testing.T) {
	// Dasatha Lanka serves the YouTube embed through the WordPress lazy-load
	// plugin, which leaves a data-src placeholder and hides the real iframe in
	// noscript. The video must still reach the stored body and convert to an
	// embed block.
	const page = `<!DOCTYPE html><html><head><title>Lazy video story</title></head><body>
		<main><article><h1>Lazy video story</h1>
		<div class="entry-content">
		<p>First body paragraph with enough real prose to survive extraction and dominate the readable document.</p>
		<figure class="wp-block-embed is-type-video is-provider-youtube wp-block-embed-youtube wp-embed-aspect-16-9 wp-has-aspect-ratio"><div class="wp-block-embed__wrapper">
		<div class="rll-youtube-player" data-src="https://www.youtube.com/embed/lazy456" data-id="lazy456" data-query="feature=oembed"></div><noscript><iframe title="Lazy clip" width="696" height="392" src="https://www.youtube.com/embed/lazy456?feature=oembed"></iframe></noscript>
		</div></figure>
		<p>Second body paragraph continuing the story with further detail and background for the reader.</p>
		</div>
		</article></main>
	</body></html>`

	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, page)
	}))
	defer server.Close()

	fetcher := NewFetcher(testClient(5*time.Second), nil)
	article, err := fetcher.ExtractArticle(context.Background(), server.URL, "test", false)
	if err != nil {
		t.Fatalf("ExtractArticle failed: %v", err)
	}
	assertVideoIframes(t, article.ContentHTML, []string{"lazy456"})

	blocks, err := content.Convert(article.ContentHTML, article.URL)
	if err != nil {
		t.Fatalf("Convert failed: %v", err)
	}
	var embed *content.Block
	for i := range blocks {
		if blocks[i].Type == content.TypeEmbed {
			embed = &blocks[i]
			break
		}
	}
	if embed == nil {
		t.Fatalf("expected an embed block, got %+v", blocks)
	}
	if embed.Provider != string(content.ProviderYouTube) || embed.URL != "https://www.youtube.com/watch?v=lazy456" {
		t.Errorf("unexpected embed block: %+v", *embed)
	}
}

func mustParseDoc(t *testing.T, page string) *goquery.Document {
	t.Helper()
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(page))
	if err != nil {
		t.Fatalf("failed to parse fixture: %v", err)
	}
	return doc
}

func mustRenderDoc(t *testing.T, doc *goquery.Document) string {
	t.Helper()
	rendered, err := doc.Html()
	if err != nil {
		t.Fatalf("failed to render fixture: %v", err)
	}
	return rendered
}

func mustParseFragment(t *testing.T, fragment string) *html.Node {
	t.Helper()
	doc, err := html.Parse(strings.NewReader("<html><body>" + fragment + "</body></html>"))
	if err != nil {
		t.Fatalf("failed to parse fragment: %v", err)
	}
	return doc
}

func mustRenderNode(t *testing.T, node *html.Node) string {
	t.Helper()
	var rendered bytes.Buffer
	if err := html.Render(&rendered, node); err != nil {
		t.Fatalf("failed to render node: %v", err)
	}
	return rendered.String()
}

func testVideoConfig() scraper.ContentConfig {
	return scraper.ContentConfig{ScopeSelector: ".entry-content"}
}
