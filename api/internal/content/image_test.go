package content

import "testing"

func TestExtractImagePrefersOpenGraph(t *testing.T) {
	page := []byte(`<html><head>
		<meta property="og:image" content="https://cdn.example.com/og.jpg">
		<meta property="og:image:width" content="1200">
		<meta property="og:image:height" content="630">
	</head><body></body></html>`)

	url, width, height := ExtractImage(page, "", fixtureBase, nil)

	if url != "https://cdn.example.com/og.jpg" {
		t.Errorf("unexpected url: %q", url)
	}
	if width == nil || *width != 1200 || height == nil || *height != 630 {
		t.Errorf("unexpected dimensions: %v x %v", width, height)
	}
}

func TestExtractImageUsesRssFallback(t *testing.T) {
	fallback := "https://cdn.example.com/rss.jpg"
	page := []byte(`<html><body><img src="https://cdn.example.com/rss.jpg" width="400" height="300"></body></html>`)

	url, width, height := ExtractImage(page, "", fixtureBase, &fallback)

	if url != fallback {
		t.Errorf("unexpected url: %q", url)
	}
	if width == nil || *width != 400 || height == nil || *height != 300 {
		t.Errorf("unexpected dimensions: %v x %v", width, height)
	}
}

func TestExtractImageFallsBackToFirstContentImage(t *testing.T) {
	content := `<div id="content-body"><p>text</p><img src="/media/lead.jpg" width="800"></div>`

	url, width, height := ExtractImage(nil, content, fixtureBase, nil)

	if url != "https://example.com/media/lead.jpg" {
		t.Errorf("unexpected url: %q", url)
	}
	if width == nil || *width != 800 || height != nil {
		t.Errorf("unexpected dimensions: %v x %v", width, height)
	}
}

func TestExtractImageWithoutCandidate(t *testing.T) {
	url, width, height := ExtractImage(nil, "<p>no images here</p>", fixtureBase, nil)
	if url != "" || width != nil || height != nil {
		t.Errorf("expected no image, got %q %v %v", url, width, height)
	}
}

func TestExtractImageIgnoresNonHttpSources(t *testing.T) {
	page := []byte(`<img src="data:image/png;base64,AAAA" width="10" height="10">`)

	url, _, _ := ExtractImage(page, "", fixtureBase, nil)
	if url != "" {
		t.Errorf("expected data URL to be ignored, got %q", url)
	}
}
