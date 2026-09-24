package content

import (
	"strings"
	"testing"

	"ipmanlk/cnapi/internal/model"
)

func TestPrepareFillsDerivedFields(t *testing.T) {
	article := model.ScrapedArticle{
		Title:              "Heavy rain",
		URL:                "https://example.com/story",
		ContentText:        "  Heavy  rain is expected.  ",
		ContentHTML:        `<div id="content-body"><p>Heavy rain is expected.</p></div>`,
		ConfiguredLanguage: model.LangEn,
	}

	prepared, reason := Prepare(article, GateOptions{Disabled: true})
	if reason != "" {
		t.Fatalf("unexpected skip: %s", reason)
	}
	if prepared.ContentText != "Heavy rain is expected." {
		t.Errorf("content text was not normalised: %q", prepared.ContentText)
	}
	if prepared.Excerpt != "Heavy rain is expected." {
		t.Errorf("unexpected excerpt: %q", prepared.Excerpt)
	}
	if prepared.ContentBlocks == nil || prepared.ContentBlocksVersion == nil {
		t.Fatalf("blocks were not produced: %v", prepared.ContentBlocks)
	}
	if *prepared.ContentBlocksVersion != BlocksVersion {
		t.Errorf("unexpected block version: %d", *prepared.ContentBlocksVersion)
	}
	if prepared.LanguageSource != LanguageSourceDetected {
		t.Errorf("unexpected language source: %q", prepared.LanguageSource)
	}
}

func TestPrepareCleansArticleProjections(t *testing.T) {
	article := model.ScrapedArticle{
		Title: "Sri Lanka clash headlines big sports day",
		URL:   "https://example.com/story",
		ContentHTML: `<div id="content-body">
			<h1>Sri Lanka clash headlines big sports day</h1>
			<p>The article body has enough prose to explain what happened in this story.</p>
			<p>Read more <a href="https://example.com/story?utm_source=feed&amp;fbclid=tracking">from the publisher</a>.</p>
			<p class="more-link">Click here to read more</p>
			<p>Views - {{hitsCtrl.values.hits}}</p>
			<p>Views - 1234</p>
			<p>- {{hitsCtrl.values.hits}} views</p>
			<p>- ..</p>
			<p>The post <a href="https://example.com/story">Story</a> appeared first on <a href="https://example.com">Example News</a>.</p>
		</div>`,
		ConfiguredLanguage: model.LangEn,
	}

	prepared, reason := Prepare(article, GateOptions{Disabled: true})
	if reason != "" {
		t.Fatalf("unexpected skip: %s", reason)
	}

	if strings.Contains(prepared.ContentHTML, article.Title) {
		t.Errorf("repeated title was stored in body: %q", prepared.ContentHTML)
	}
	for _, unwanted := range []string{"Click here", "hitsCtrl", "1234", "views", "The post", "utm_source", "fbclid"} {
		if strings.Contains(prepared.ContentHTML, unwanted) || strings.Contains(prepared.ContentText, unwanted) {
			t.Errorf("unwanted body data %q survived cleanup: html=%q text=%q", unwanted, prepared.ContentHTML, prepared.ContentText)
		}
	}
	if !strings.Contains(prepared.ContentHTML, `href="https://example.com/story"`) {
		t.Errorf("tracking query was not removed from body link: %q", prepared.ContentHTML)
	}
	if prepared.ContentText != "The article body has enough prose to explain what happened in this story. Read more from the publisher ." {
		t.Errorf("unexpected cleaned body text: %q", prepared.ContentText)
	}
}

func TestPrepareCleansPublisherTitleSuffix(t *testing.T) {
	article := model.ScrapedArticle{
		Title:              "Storm warning | Sri Lanka Latest News",
		URL:                "https://example.com/story",
		ContentText:        "Storm warning is expected across the island.",
		ContentHTML:        `<div id="content-body"><h1>Storm warning</h1><p>Storm warning is expected across the island.</p></div>`,
		ConfiguredLanguage: model.LangEn,
	}

	prepared, reason := Prepare(article, GateOptions{Disabled: true})
	if reason != "" {
		t.Fatalf("unexpected skip: %s", reason)
	}
	if prepared.Title != "Storm warning" {
		t.Fatalf("publisher suffix survived title cleanup: %q", prepared.Title)
	}
	if strings.Contains(prepared.ContentHTML, "<h1>") {
		t.Fatalf("lead title was not removed from the body: %q", prepared.ContentHTML)
	}
}

func TestCleanTitleStripsPublisherSuffixes(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{name: "pipe separator", input: "Storm warning | Sri Lanka Latest News", want: "Storm warning"},
		{name: "bare I separator", input: "Headline I Sri Lanka Latest News", want: "Headline"},
		{name: "video tag with I separator", input: "Headline! VIDEO I Sri Lanka Latest News", want: "Headline!"},
		{name: "photos tag with I separator", input: "Headline! PHOTOS I Sri Lanka Latest News", want: "Headline!"},
		{name: "video and photos tags", input: "Headline! VIDEO & PHOTOS I Sri Lanka Latest News", want: "Headline!"},
		{name: "non-breaking spaces", input: "Headline! \u00a0I Sri Lanka Latest News", want: "Headline!"},
		{name: "no separator tag", input: "Headline! Sri Lanka Latest News", want: "Headline!"},
		{name: "bbc sinhala service", input: "Headline - BBC News සිංහල", want: "Headline"},
		{name: "bbc tamil service", input: "Headline - BBC News தமிழ்", want: "Headline"},
		{name: "bbc bare brand", input: "Headline - BBC News", want: "Headline"},
		{name: "gagana brand", input: "Headline - ගගන", want: "Headline"},
		{name: "mawrata feed title", input: "රාන්ගේ ක්‍රිකට් අතුරු කමිටුවට එරෙහිව ප්‍රමෝද්‍ය මිලියන 75ක් වන්දි ඉල්ලා නඩු දමයි! I Sri Lanka Latest News", want: "රාන්ගේ ක්‍රිකට් අතුරු කමිටුවට එරෙහිව ප්‍රමෝද්‍ය මිලියන 75ක් වන්දි ඉල්ලා නඩු දමයි!"},
		{name: "bbc tamil feed title", input: "கைது செய்யப்பட்டது ஏன்? - BBC News தமிழ்", want: "கைது செய்யப்பட்டது ஏன்?"},
		{name: "ada suffix", input: "Headline || ADA Online", want: "Headline"},
		{name: "label mid title kept", input: "Sri Lanka Latest News polls open today", want: "Sri Lanka Latest News polls open today"},
		{name: "bare short brand kept", input: "I read Daily Mirror", want: "I read Daily Mirror"},
		{name: "no suffix", input: "Heavy rain across the island", want: "Heavy rain across the island"},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := CleanTitle(tt.input); got != tt.want {
				t.Errorf("CleanTitle(%q) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

// TestCleanHTMLDropsViewLabel removes a bare "View(s):" counter label that the
// publisher marks up as its own text node.
func TestCleanHTMLDropsViewLabel(t *testing.T) {
	raw := `<div id="content-body"><p>Real body sentence here.</p><p>View(s):</p><p>More body text.</p></div>`
	got := CleanHTML(raw, "")
	if strings.Contains(strings.ToLower(got), "view") {
		t.Fatalf("view label survived cleanup: %q", got)
	}
}

func TestCleanTextCleansFallbackBoilerplate(t *testing.T) {
	text := "The article body ends here.\nViews - 1234\nRead more\nThe post appeared first on Example News."
	if got := CleanText(text); got != "The article body ends here." {
		t.Fatalf("fallback text was not cleaned: %q", got)
	}
}

// TestCleanHTMLDropsTemplateViewCounter guards the order of cleanup: a node
// that only becomes a view counter after the template is removed must still go.
func TestCleanHTMLDropsTemplateViewCounter(t *testing.T) {
	raw := `<div id="content-body"><p>Real sentence about the incident.</p>` +
		`<p>{{hitsCtrl.values.hits}} views</p>` +
		`<p>Another real sentence that follows.</p></div>`
	got := CleanHTML(raw, "")
	if strings.Contains(got, "views") || strings.Contains(got, "{{") {
		t.Fatalf("template view counter survived cleanup: %q", got)
	}
	if !strings.Contains(got, "Real sentence") {
		t.Fatalf("body text was removed with the counter: %q", got)
	}
}

func TestPrepareCleansInlineFeedAttribution(t *testing.T) {
	article := model.ScrapedArticle{
		Title:              "Article title",
		URL:                "https://example.com/story",
		ContentHTML:        `<div id="content-body"><p>The article body ends here. The post appeared first on Example News.</p></div>`,
		ConfiguredLanguage: model.LangEn,
	}

	prepared, reason := Prepare(article, GateOptions{Disabled: true})
	if reason != "" {
		t.Fatalf("unexpected skip: %s", reason)
	}
	if prepared.ContentText != "The article body ends here." {
		t.Fatalf("inline attribution survived cleanup: %q", prepared.ContentText)
	}
}

func TestPrepareRelabelsWhenDetectionMismatches(t *testing.T) {
	article := model.ScrapedArticle{
		Title:              "ශ්‍රී ලංකා කාලගුණය",
		URL:                "https://example.com/story",
		ContentText:        "ශ්‍රී ලංකාවේ කාලගුණය අද වැසි සහිත වේ. කාලගුණ දෙපාර්තමේන්තුව පවසයි.",
		ContentHTML:        `<p>ශ්‍රී ලංකාවේ කාලගුණය අද වැසි සහිත වේ.</p>`,
		ConfiguredLanguage: model.LangEn,
	}

	prepared, reason := Prepare(article, GateOptions{Disabled: true})
	if reason != "" {
		t.Fatalf("unexpected skip: %s", reason)
	}
	if prepared.Language != model.LangSi || prepared.LanguageSource != LanguageSourceMismatch {
		t.Errorf("expected a Sinhala relabel, got %s/%s", prepared.Language, prepared.LanguageSource)
	}
}

func TestPrepareAppliesTheQualityGate(t *testing.T) {
	long := strings.Repeat("word ", 50) + "end."
	linkHeavy := `<p><a href="https://example.com/a">` + strings.Repeat("buy now ", 40) + `end.</a></p>`
	noTerminator := strings.Repeat("word ", 50)

	tests := []struct {
		name     string
		article  model.ScrapedArticle
		override *model.QualityGate
		want     string
	}{
		{
			name: "short body",
			article: model.ScrapedArticle{
				URL: "https://example.com/a", ContentText: "Too short.",
				ContentHTML: "<p>Too short.</p>", ConfiguredLanguage: model.LangEn,
			},
			want: "short_text",
		},
		{
			name: "link heavy",
			article: model.ScrapedArticle{
				URL: "https://example.com/b", ContentText: long,
				ContentHTML: linkHeavy, ConfiguredLanguage: model.LangEn,
			},
			want: "link_density",
		},
		{
			name: "no sentence",
			article: model.ScrapedArticle{
				URL: "https://example.com/c", ContentText: noTerminator,
				ContentHTML: "<p>" + noTerminator + "</p>", ConfiguredLanguage: model.LangEn,
			},
			want: "no_sentence",
		},
		{
			name: "source disables the gate",
			article: model.ScrapedArticle{
				URL: "https://example.com/d", ContentText: "Tiny.",
				ContentHTML: "<p>Tiny.</p>", ConfiguredLanguage: model.LangEn,
				QualityGate: &model.QualityGate{Disabled: true},
			},
			want: "",
		},
		{
			name: "source lowers the length floor",
			article: model.ScrapedArticle{
				URL: "https://example.com/e", ContentText: "A short but complete sentence.",
				ContentHTML: "<p>A short but complete sentence.</p>", ConfiguredLanguage: model.LangEn,
				QualityGate: &model.QualityGate{MinTextLength: 10},
			},
			want: "",
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if _, reason := Prepare(tt.article, DefaultGateOptions()); reason != tt.want {
				t.Errorf("Prepare() skip = %q, want %q", reason, tt.want)
			}
		})
	}
}

func TestProcessorCountsSkipReasons(t *testing.T) {
	processor := NewProcessor()

	good := model.ScrapedArticle{
		URL: "https://example.com/good", Title: "Good",
		ContentText:        strings.Repeat("sentence. ", 30),
		ContentHTML:        "<p>" + strings.Repeat("sentence. ", 30) + "</p>",
		ConfiguredLanguage: model.LangEn,
	}
	short := model.ScrapedArticle{
		URL: "https://example.com/short", Title: "Short",
		ContentText: "Short.", ContentHTML: "<p>Short.</p>", ConfiguredLanguage: model.LangEn,
	}

	accepted, skipped := processor.Prepare([]model.ScrapedArticle{good, short, short})

	if len(accepted) != 1 {
		t.Fatalf("expected one accepted article, got %d", len(accepted))
	}
	if skipped["short_text"] != 2 {
		t.Errorf("expected two short_text skips, got %+v", skipped)
	}
}

func TestPrepareKeepsVideoEmbeds(t *testing.T) {
	article := model.ScrapedArticle{
		Title:              "Video story",
		URL:                "https://example.com/story",
		ContentText:        "Short lead.",
		ContentHTML:        `<div id="content-body"><p>Short lead.</p><iframe src="https://www.youtube.com/embed/abc123" title="Clip one"></iframe></div>`,
		ConfiguredLanguage: model.LangEn,
	}

	prepared, reason := Prepare(article, GateOptions{Disabled: false})
	if reason != "" {
		t.Fatalf("video article was gated: %s", reason)
	}
	if prepared.ContentBlocks == nil {
		t.Fatal("expected content blocks")
	}
	blocks := *prepared.ContentBlocks
	if !strings.Contains(blocks, `"type":"embed"`) {
		t.Errorf("expected an embed block, got %s", blocks)
	}
	if !strings.Contains(blocks, "https://www.youtube.com/watch?v=abc123") {
		t.Errorf("expected the canonical watch URL, got %s", blocks)
	}
	if strings.Index(blocks, "Short lead") > strings.Index(blocks, "watch?v=abc123") {
		t.Errorf("expected the embed after the lead paragraph, got %s", blocks)
	}
	if strings.Contains(prepared.ContentText, "Video:") {
		t.Errorf("expected no marker text in the body, got %q", prepared.ContentText)
	}
}
