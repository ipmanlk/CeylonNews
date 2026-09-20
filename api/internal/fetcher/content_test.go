package fetcher

import (
	"strings"
	"testing"
)

func TestCleanContentHTMLRemovesHeroDuplicate(t *testing.T) {
	hero := "https://example.com/img/photo.jpg?w=800"
	html := `<figure><img src="/img/photo.jpg?w=1200"></figure><p>Story text.</p>`

	got := CleanContentHTML(html, "https://example.com/article", &hero)

	if strings.Contains(got, "photo.jpg") {
		t.Errorf("expected hero image to be removed, got %s", got)
	}
	if !strings.Contains(got, "Story text.") {
		t.Errorf("expected body text to be kept, got %s", got)
	}
}

func TestCleanContentHTMLRemovesHeroServedUnderAnotherRecipe(t *testing.T) {
	// The og:image and the body image can carry different size recipes and
	// format suffixes while pointing at the same file, as on ichef.bbci.co.uk.
	hero := "https://ichef.bbci.co.uk/news/1200/branded_sinhala/861f/live/be493ae0-b264-11f1-a430-4d16ee157c41.jpg"
	html := `<figure class="css-1qn0xuy"><div style="padding-bottom:74.49%">` +
		`<img src="https://ichef.bbci.co.uk/ace/ws/640/cpsprodpb/861f/live/be493ae0-b264-11f1-a430-4d16ee157c41.jpg.webp" alt="x">` +
		`</div><figcaption>ඡායාරූප මූලාශ්‍රය, Getty Images</figcaption></figure><p>මහවැලි ගංගාවේ ඉහළ ධාරා.</p>`

	got := CleanContentHTML(html, "https://www.bbc.com/sinhala/articles/1", &hero)

	if strings.Contains(got, "be493ae0") {
		t.Errorf("expected the hero image removed despite the recipe URL, got %s", got)
	}
	if strings.Contains(got, "Getty Images") {
		t.Errorf("expected the orphaned caption removed with the hero, got %s", got)
	}
	if !strings.Contains(got, "මහවැලි ගංගාවේ") {
		t.Errorf("expected body text kept, got %s", got)
	}
}

func TestCleanContentHTMLKeepsFigureWithOwnText(t *testing.T) {
	hero := "https://example.com/img/photo.jpg"
	html := `<figure><img src="/img/photo.jpg"><p>Chart notes in prose.</p></figure><p>Story text.</p>`

	got := CleanContentHTML(html, "https://example.com/article", &hero)

	if strings.Contains(got, "photo.jpg") {
		t.Errorf("expected hero image removed, got %s", got)
	}
	if !strings.Contains(got, "Chart notes in prose.") {
		t.Errorf("expected the figure's own text kept, got %s", got)
	}
}

func TestCleanContentHTMLKeepsDataURIImages(t *testing.T) {
	hero := "https://example.com/img/photo.jpg"
	html := `<img src="data:image/gif;base64,R0lGODlhAQABAAAAACw="><p>Story text.</p>`

	got := CleanContentHTML(html, "https://example.com/article", &hero)

	if !strings.Contains(got, "data:image/gif") {
		t.Errorf("expected the data URI image kept, got %s", got)
	}
}

func TestCleanContentHTMLKeepsLaterHeroReuse(t *testing.T) {
	hero := "https://example.com/img/photo.jpg"
	html := `<p>Story text.</p><img src="/img/other.jpg"><img src="/img/photo.jpg">`

	got := CleanContentHTML(html, "https://example.com/article", &hero)

	if !strings.Contains(got, "photo.jpg") {
		t.Errorf("expected a later reuse of the hero image to be kept, got %s", got)
	}
	if !strings.Contains(got, "other.jpg") {
		t.Errorf("expected unrelated image to be kept, got %s", got)
	}
}

func TestCleanContentHTMLKeepsUnrelatedImages(t *testing.T) {
	hero := "https://example.com/img/photo.jpg"
	html := `<p>Story text.</p><img src="https://cdn.example.com/other.jpg">`

	got := CleanContentHTML(html, "https://example.com/article", &hero)

	if !strings.Contains(got, "other.jpg") {
		t.Errorf("expected unrelated image to be kept, got %s", got)
	}
}

func TestCleanContentHTMLDropsTrackingPixels(t *testing.T) {
	tests := []struct {
		name string
		html string
	}{
		{"width attr", `<img src="https://t.example/p" width="1" height="1"><p>text</p>`},
		{"height attr", `<img src="https://t.example/p" height="2"><p>text</p>`},
		{"inline style", `<img src="https://t.example/p" style="width:1px;height:1px"><p>text</p>`},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := CleanContentHTML(tt.html, "https://example.com/article", nil)
			if strings.Contains(got, "t.example/p") {
				t.Errorf("expected tracking pixel removed, got %s", got)
			}
		})
	}
}

func TestCleanContentHTMLAddsLazyLoading(t *testing.T) {
	html := `<p>text</p><img src="https://example.com/inline.jpg">`

	got := CleanContentHTML(html, "https://example.com/article", nil)

	if !strings.Contains(got, `loading="lazy"`) {
		t.Errorf("expected lazy loading attribute, got %s", got)
	}
}

func TestCleanContentHTMLEmptyAndGarbage(t *testing.T) {
	if got := CleanContentHTML("", "https://example.com/article", nil); got != "" {
		t.Errorf("expected empty in, empty out, got %q", got)
	}
	got := CleanContentHTML("<p>plain</p>", "https://example.com/article", nil)
	if !strings.Contains(got, "<p>plain</p>") {
		t.Errorf("expected simple paragraph preserved, got %q", got)
	}
	if !strings.HasPrefix(got, `<div id="content-body">`) {
		t.Errorf("expected the fragment to be wrapped in the body container, got %q", got)
	}
}

func TestCleanContentHTMLResolvesRelativeImageSources(t *testing.T) {
	html := `<div id="content-body"><img src="/media/photo.jpg" width="800" height="600"></div>`

	got := CleanContentHTML(html, "https://example.com/news/story", nil)

	if !strings.Contains(got, `src="https://example.com/media/photo.jpg"`) {
		t.Errorf("expected an absolute image source, got %s", got)
	}
	if !strings.Contains(got, `width="800"`) || !strings.Contains(got, `height="600"`) {
		t.Errorf("expected image dimensions preserved, got %s", got)
	}
}

func TestCleanContentHTMLDropsDocumentHead(t *testing.T) {
	html := `<html><head><meta name="title" content=""><meta name="author" content=""></head><body><div id="content-body"><p>Body</p></div></body></html>`

	got := CleanContentHTML(html, "https://example.com/article", nil)

	if strings.Contains(got, "<head") || strings.Contains(got, "<meta") {
		t.Errorf("expected no head or meta placeholders, got %s", got)
	}
	if !strings.Contains(got, "<p>Body</p>") {
		t.Errorf("expected body preserved, got %s", got)
	}
}
