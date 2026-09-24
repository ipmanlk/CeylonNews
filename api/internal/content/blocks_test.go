package content

import (
	"strings"
	"testing"
)

const fixtureBase = "https://example.com/news/story"

const articleFixture = `<article>
  <h2>Storm warning</h2>
  <p>Hello <strong>world</strong> and <a href="/more">more</a>.</p>
  <ul><li>One</li><li>Two <em>emph</em></li></ul>
  <blockquote><p>Quote text.</p></blockquote>
  <figure><img src="/img/photo.jpg" alt="A photo" width="1200" height="630"><figcaption>Caption text</figcaption></figure>
  <table><thead><tr><th>H1</th><th>H2</th></tr></thead><tbody><tr><td>a</td><td>b</td></tr></tbody></table>
  <hr>
</article>`

func TestConvertBuildsEveryBlockType(t *testing.T) {
	blocks, err := Convert(articleFixture, fixtureBase)
	if err != nil {
		t.Fatalf("Convert failed: %v", err)
	}

	wantTypes := []string{
		TypeHeading, TypeParagraph, TypeList, TypeQuote, TypeImage, TypeTable, TypeDivider,
	}
	if len(blocks) != len(wantTypes) {
		t.Fatalf("expected %d blocks, got %d: %+v", len(wantTypes), len(blocks), blocks)
	}
	for i, want := range wantTypes {
		if blocks[i].Type != want {
			t.Errorf("block %d: expected type %q, got %q", i, want, blocks[i].Type)
		}
	}

	heading := blocks[0]
	if heading.Level != 2 || len(heading.Spans) != 1 || heading.Spans[0].Text != "Storm warning" {
		t.Errorf("unexpected heading: %+v", heading)
	}

	paragraph := blocks[1]
	if len(paragraph.Spans) != 5 {
		t.Fatalf("unexpected paragraph spans: %+v", paragraph.Spans)
	}
	if paragraph.Spans[0].Text != "Hello " {
		t.Errorf("first span changed: %q", paragraph.Spans[0].Text)
	}
	if paragraph.Spans[1].Text != "world" || !hasMark(paragraph.Spans[1], MarkBold) {
		t.Errorf("bold span changed: %+v", paragraph.Spans[1])
	}
	if paragraph.Spans[3].Text != "more" || paragraph.Spans[3].Href != "https://example.com/more" {
		t.Errorf("link span changed: %+v", paragraph.Spans[3])
	}

	list := blocks[2]
	if list.Ordered == nil || *list.Ordered {
		t.Errorf("expected an unordered list")
	}
	if len(list.Items) != 2 || list.Items[1][0].Spans[1].Text != "emph" {
		t.Errorf("unexpected list items: %+v", list.Items)
	}

	quote := blocks[3]
	if len(quote.Blocks) != 1 || quote.Blocks[0].Type != TypeParagraph {
		t.Errorf("unexpected quote: %+v", quote)
	}

	image := blocks[4]
	if image.URL != "https://example.com/img/photo.jpg" || image.Alt != "A photo" {
		t.Errorf("unexpected image: %+v", image)
	}
	if image.Width == nil || *image.Width != 1200 || image.Height == nil || *image.Height != 630 {
		t.Errorf("image dimensions missing: %+v", image)
	}
	if len(image.Caption) != 1 || image.Caption[0].Text != "Caption text" {
		t.Errorf("unexpected image caption: %+v", image.Caption)
	}

	table := blocks[5]
	if len(table.Header) != 2 || table.Header[0][0].Text != "H1" {
		t.Errorf("unexpected table header: %+v", table.Header)
	}
	if len(table.Rows) != 1 || table.Rows[0][0][0].Text != "a" {
		t.Errorf("unexpected table rows: %+v", table.Rows)
	}
}

func hasMark(span Span, mark string) bool {
	for _, existing := range span.Marks {
		if existing == mark {
			return true
		}
	}
	return false
}

func TestConvertKeepsBodyText(t *testing.T) {
	blocks, err := Convert(articleFixture, fixtureBase)
	if err != nil {
		t.Fatalf("Convert failed: %v", err)
	}

	got := NormalizeText(PlainText(blocks))
	want := NormalizeText(VisibleText(articleFixture))
	if got != want {
		t.Fatalf("converted text lost content\n got: %q\nwant: %q", got, want)
	}
}

func TestConvertCleansTrackingLinkTargets(t *testing.T) {
	blocks, err := Convert(`<p><a href="/story?utm_source=feed&amp;fbclid=tracking&amp;page=2#comments">Read the story</a>.</p>`, fixtureBase)
	if err != nil {
		t.Fatalf("Convert failed: %v", err)
	}
	if len(blocks) != 1 || len(blocks[0].Spans) == 0 {
		t.Fatalf("expected one linked paragraph, got %+v", blocks)
	}
	if blocks[0].Spans[0].Href != "https://example.com/story?page=2" {
		t.Errorf("tracking parameters survived link cleanup: %q", blocks[0].Spans[0].Href)
	}
}

func TestConvertSanitisesHostileHTML(t *testing.T) {
	const hostile = `<p onclick="steal()">Safe <script>alert('xss')</script>
		<a href="javascript:alert(1)">click</a>
		<img src="x" onerror="steal()">
		<iframe src="https://evil.example/embed"></iframe>
		<strong>bold</strong></p>`

	blocks, err := Convert(hostile, fixtureBase)
	if err != nil {
		t.Fatalf("Convert failed: %v", err)
	}

	lower := strings.ToLower(PlainText(blocks))
	for _, forbidden := range []string{"alert", "steal", "javascript", "evil.example"} {
		if strings.Contains(lower, forbidden) {
			t.Errorf("hostile content survived sanitisation: %q in %q", forbidden, lower)
		}
	}
	if !strings.Contains(lower, "safe") || !strings.Contains(lower, "bold") {
		t.Errorf("safe text was dropped: %q", lower)
	}

	// The javascript: link keeps its text but loses the href.
	for _, block := range blocks {
		for _, span := range block.Spans {
			if strings.HasPrefix(span.Href, "javascript:") {
				t.Errorf("javascript URL survived: %+v", span)
			}
		}
	}
}

func TestConvertCapsPathologicalPayloads(t *testing.T) {
	t.Run("hundred thousand spans", func(t *testing.T) {
		var builder strings.Builder
		builder.WriteString("<p>")
		for i := 0; i < 100000; i++ {
			builder.WriteString("<span>x</span>")
		}
		builder.WriteString("</p>")

		blocks, err := Convert(builder.String(), fixtureBase)
		if err != nil {
			t.Fatalf("Convert failed: %v", err)
		}
		if len(blocks) != 1 {
			t.Fatalf("expected one block, got %d", len(blocks))
		}
		if len(blocks[0].Spans) > maxSpansPerBlock {
			t.Errorf("span cap not applied: %d", len(blocks[0].Spans))
		}
	})

	t.Run("forty levels of nesting", func(t *testing.T) {
		var builder strings.Builder
		for i := 0; i < 40; i++ {
			builder.WriteString("<div>")
		}
		builder.WriteString("<p>deep text</p>")
		for i := 0; i < 40; i++ {
			builder.WriteString("</div>")
		}

		if _, err := Convert(builder.String(), fixtureBase); err != nil {
			t.Fatalf("Convert failed on deep nesting: %v", err)
		}
	})

	t.Run("huge text node", func(t *testing.T) {
		huge := strings.Repeat("a", 250000)
		blocks, err := Convert("<p>"+huge+"</p>", fixtureBase)
		if err != nil {
			t.Fatalf("Convert failed: %v", err)
		}
		if len(blocks) != 1 || len([]rune(blocks[0].Spans[0].Text)) > maxSpanText {
			t.Errorf("text cap not applied: %d", len(blocks[0].Spans[0].Text))
		}
	})
}

func TestConvertHandlesEmptyInput(t *testing.T) {
	for _, input := range []string{"", "   ", "<script>only()</script>"} {
		blocks, err := Convert(input, fixtureBase)
		if err != nil {
			t.Fatalf("Convert(%q) failed: %v", input, err)
		}
		if len(blocks) != 0 {
			t.Errorf("Convert(%q) expected no blocks, got %+v", input, blocks)
		}
	}
}

func TestConvertBuildsYouTubeEmbed(t *testing.T) {
	html := `<p>Watch</p><iframe src="https://www.youtube.com/embed/abc123?start=1" title="Clip"></iframe>`

	blocks, err := Convert(html, fixtureBase)
	if err != nil {
		t.Fatalf("Convert failed: %v", err)
	}
	if len(blocks) != 2 || blocks[1].Type != TypeEmbed {
		t.Fatalf("expected an embed block, got %+v", blocks)
	}
	if blocks[1].Provider != "youtube" || blocks[1].URL != "https://www.youtube.com/watch?v=abc123" {
		t.Errorf("unexpected embed: %+v", blocks[1])
	}
}

func TestConvertDropsUnsupportedBlockLinks(t *testing.T) {
	html := `<p><a href="ftp://example.com/file">download</a></p>`

	blocks, err := Convert(html, fixtureBase)
	if err != nil {
		t.Fatalf("Convert failed: %v", err)
	}
	if len(blocks) != 1 || len(blocks[0].Spans) != 1 {
		t.Fatalf("unexpected blocks: %+v", blocks)
	}
	if blocks[0].Spans[0].Href != "" {
		t.Errorf("unsupported scheme was kept: %+v", blocks[0].Spans[0])
	}
}

func TestConvertBuildsVideoEmbeds(t *testing.T) {
	tests := []struct {
		name     string
		html     string
		provider string
		url      string
		blocks   int
	}{
		{
			name:     "facebook plugin",
			html:     `<p>Watch</p><iframe src="https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fnews%2Fvideos%2F456" title="FB clip"></iframe>`,
			provider: "facebook",
			url:      "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fnews%2Fvideos%2F456&show_text=false",
			blocks:   2,
		},
		{
			name:     "facebook reel iframe",
			html:     `<p>Watch</p><iframe src="https://web.facebook.com/reel/1544813924115389/"></iframe>`,
			provider: "facebook",
			url:      "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Freel%2F1544813924115389&show_text=false",
			blocks:   2,
		},
		{
			name:     "vimeo player",
			html:     `<p>Watch</p><iframe src="https://player.vimeo.com/video/789" title="Vimeo clip"></iframe>`,
			provider: "vimeo",
			url:      "https://vimeo.com/789",
			blocks:   2,
		},
		{
			name:     "direct file iframe",
			html:     `<p>Watch</p><iframe src="https://example.com/clip.mp4"></iframe>`,
			provider: "",
			url:      "https://example.com/clip.mp4",
			blocks:   2,
		},
		{
			name:     "video element",
			html:     `<p>Watch</p><video src="https://example.com/clip.mp4"></video>`,
			provider: "",
			url:      "https://example.com/clip.mp4",
			blocks:   2,
		},
		{
			name:     "video element source child",
			html:     `<p>Watch</p><video><source src="https://example.com/clip.webm"></video>`,
			provider: "",
			url:      "https://example.com/clip.webm",
			blocks:   2,
		},
		{
			name:     "video element falls back to later source",
			html:     `<p>Watch</p><video><source src="https://example.com/poster.jpg"><source src="https://example.com/clip.mp4"></video>`,
			provider: "",
			url:      "https://example.com/clip.mp4",
			blocks:   2,
		},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			blocks, err := Convert(tt.html, fixtureBase)
			if err != nil {
				t.Fatalf("Convert failed: %v", err)
			}
			if len(blocks) != tt.blocks || blocks[1].Type != TypeEmbed {
				t.Fatalf("expected an embed block, got %+v", blocks)
			}
			if blocks[1].Provider != tt.provider || blocks[1].URL != tt.url {
				t.Errorf("unexpected embed: %+v", blocks[1])
			}
		})
	}
}
