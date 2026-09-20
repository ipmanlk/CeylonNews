package scraper

import (
	"strings"
	"testing"

	"ipmanlk/cnapi/internal/model"
)

func TestAdaSourceTransformationRemovesPublisherArtifacts(t *testing.T) {
	cfg, err := LoadConfig("../../sources/ada.yaml")
	if err != nil {
		t.Fatalf("failed to load Ada config: %v", err)
	}
	if len(cfg.Languages) != 1 {
		t.Fatalf("expected one Ada language config, got %d", len(cfg.Languages))
	}

	article := &model.ScrapedArticle{
		Title:       "නාමල් යළි රිමාන්ඩ් || ADA Online",
		ContentText: "Views - {{hitsCtrl.values.hits}}",
		ContentHTML: `<div id="content-body"><p>Views - {{hitsCtrl.values.hits}}</p></div>`,
	}
	NewTransformationEngine(cfg.Languages[0].Transformation).Transform(article)

	if article.Title != "නාමල් යළි රිමාන්ඩ්" {
		t.Errorf("Ada title suffix survived transformation: %q", article.Title)
	}
	if strings.Contains(article.ContentText, "hitsCtrl") || strings.Contains(article.ContentHTML, "hitsCtrl") {
		t.Errorf("Ada hit counter survived transformation: text=%q html=%q", article.ContentText, article.ContentHTML)
	}
}

func TestMawrataSourceTransformationRemovesPublisherArtifacts(t *testing.T) {
	cfg, err := LoadConfig("../../sources/mawrata.yaml")
	if err != nil {
		t.Fatalf("failed to load Mawrata config: %v", err)
	}
	if len(cfg.Languages) != 2 {
		t.Fatalf("expected two Mawrata language configs, got %d", len(cfg.Languages))
	}

	tests := []struct {
		name  string
		input string
		want  string
	}{
		{name: "video tag", input: "Headline! VIDEO I Sri Lanka Latest News", want: "Headline!"},
		{name: "non-breaking space", input: "Headline! \u00a0I Sri Lanka Latest News", want: "Headline!"},
		{name: "video and photos tags", input: "Headline! VIDEO & PHOTOS I Sri Lanka Latest News", want: "Headline!"},
		{name: "photos tag", input: "Headline!\u00a0PHOTOS I Sri Lanka Latest News", want: "Headline!"},
		{name: "bare tagline", input: "Headline! Sri Lanka Latest News", want: "Headline!"},
		{name: "label mid title kept", input: "Headline about Sri Lanka Latest News polls", want: "Headline about Sri Lanka Latest News polls"},
	}
	for _, language := range cfg.Languages {
		t.Run(language.Language, func(t *testing.T) {
			engine := NewTransformationEngine(language.Transformation)
			for _, tt := range tests {
				t.Run(tt.name, func(t *testing.T) {
					article := &model.ScrapedArticle{Title: tt.input}
					engine.Transform(article)
					if article.Title != tt.want {
						t.Errorf("Transform(%q) = %q, want %q", tt.input, article.Title, tt.want)
					}
				})
			}
		})
	}
}

func TestGaganaSourceTransformationRemovesPublisherArtifacts(t *testing.T) {
	cfg, err := LoadConfig("../../sources/gagana.yaml")
	if err != nil {
		t.Fatalf("failed to load Gagana config: %v", err)
	}
	if len(cfg.Languages) != 1 {
		t.Fatalf("expected one Gagana language config, got %d", len(cfg.Languages))
	}

	tests := []struct {
		name  string
		input string
		want  string
	}{
		{name: "brand suffix", input: "Headline - \u0d9c\u0d9c\u0db1", want: "Headline"},
		{name: "no suffix", input: "Headline without suffix", want: "Headline without suffix"},
	}
	engine := NewTransformationEngine(cfg.Languages[0].Transformation)
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			article := &model.ScrapedArticle{Title: tt.input}
			engine.Transform(article)
			if article.Title != tt.want {
				t.Errorf("Transform(%q) = %q, want %q", tt.input, article.Title, tt.want)
			}
		})
	}
}

func TestDailyFTSourceTransformationRemovesDateStamp(t *testing.T) {
	cfg, err := LoadConfig("../../sources/daily-ft.yaml")
	if err != nil {
		t.Fatalf("failed to load Daily FT config: %v", err)
	}
	if len(cfg.Languages) != 1 {
		t.Fatalf("expected one Daily FT language config, got %d", len(cfg.Languages))
	}

	tests := []struct {
		name  string
		input string
		want  string
	}{
		{name: "date stamp", input: "Saturday Sep 19, 2026 Friday, 18 September 2026 00:04 - - The Cabinet decided.", want: "The Cabinet decided."},
		{name: "dates in prose kept", input: "The meeting on Friday, 18 September 2026 ended at 00:04.", want: "The meeting on Friday, 18 September 2026 ended at 00:04."},
	}
	engine := NewTransformationEngine(cfg.Languages[0].Transformation)
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			article := &model.ScrapedArticle{ContentText: tt.input, ContentHTML: "<p>" + tt.input + "</p>"}
			engine.Transform(article)
			if article.ContentText != tt.want {
				t.Errorf("Transform(%q) = %q, want %q", tt.input, article.ContentText, tt.want)
			}
		})
	}
}

func TestSourceBodyPrefixesPreserveHTMLWrappers(t *testing.T) {
	tests := []struct {
		name     string
		file     string
		body     string
		text     string
		want     string
		wantText string
	}{
		{
			name:     "lankadeepa",
			file:     "../../sources/lankadeepa.yaml",
			body:     `<div id="content-body"><p>(කොළඹ) Story text.</p></div>`,
			text:     "(කොළඹ) Story text.",
			want:     `<div id="content-body"><p>Story text.</p></div>`,
			wantText: "Story text.",
		},
		{
			name:     "lankapuvath",
			file:     "../../sources/lankapuvath.yaml",
			body:     `<p>(LANKAPUVATH | COLOMBO) – Story text.</p>`,
			text:     "(LANKAPUVATH | COLOMBO) – Story text.",
			want:     `<p>Story text.</p>`,
			wantText: "Story text.",
		},
		{
			name:     "nethnews",
			file:     "../../sources/nethnews.yaml",
			body:     `<div id="content-body"><p>Published Story text.</p></div>`,
			text:     "Published Story text.",
			want:     `<div id="content-body"><p>Story text.</p></div>`,
			wantText: "Story text.",
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			cfg, err := LoadConfig(tt.file)
			if err != nil {
				t.Fatalf("failed to load source config: %v", err)
			}
			article := &model.ScrapedArticle{ContentHTML: tt.body, ContentText: tt.text}
			NewTransformationEngine(cfg.Languages[0].Transformation).Transform(article)
			if article.ContentHTML != tt.want {
				t.Errorf("HTML prefix cleanup changed the wrapper: got %q, want %q", article.ContentHTML, tt.want)
			}
			if article.ContentText != tt.wantText {
				t.Errorf("text prefix cleanup = %q, want %q", article.ContentText, tt.wantText)
			}
		})
	}
}

func TestTransformationEngine_applyStringReplace(t *testing.T) {
	tests := []struct {
		name          string
		input         string
		old           string
		new           string
		caseSensitive bool
		want          string
	}{
		{name: "simple replace", input: "abc def abc", old: "abc", new: "XYZ", caseSensitive: true, want: "XYZ def XYZ"},
		{name: "case insensitive", input: "ABC def abc", old: "abc", new: "XYZ", caseSensitive: false, want: "XYZ def XYZ"},
		{name: "no match", input: "hello world", old: "xyz", new: "---", caseSensitive: true, want: "hello world"},
		{name: "empty old case sensitive", input: "hello", old: "", new: "x", caseSensitive: true, want: "xhxexlxlxox"}, // Go's strings.ReplaceAll inserts between each char
		{name: "empty old case insensitive", input: "hello", old: "", new: "x", caseSensitive: false, want: "hello"},    // replaceAllCaseInsensitive guards against empty old
		{name: "empty new", input: "remove-me-abc", old: "-me-", new: "", caseSensitive: true, want: "removeabc"},
	}
	engine := &TransformationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := engine.applyStringReplace(tt.input, tt.old, tt.new, tt.caseSensitive)
			if got != tt.want {
				t.Errorf("applyStringReplace(%q, %q, %q, %v) = %q, want %q", tt.input, tt.old, tt.new, tt.caseSensitive, got, tt.want)
			}
		})
	}
}

func TestTransformationEngine_applyRegexReplace(t *testing.T) {
	tests := []struct {
		name          string
		input         string
		pattern       string
		replacement   string
		caseSensitive bool
		want          string
	}{
		{name: "simple regex", input: "abc123def", pattern: `[0-9]+`, replacement: "X", caseSensitive: true, want: "abcXdef"},
		{name: "invalid regex", input: "hello", pattern: `[invalid`, replacement: "X", caseSensitive: true, want: "hello"},
		{name: "capturing groups", input: "hello world", pattern: `(\w+) (\w+)`, replacement: "$2 $1", caseSensitive: true, want: "world hello"},
		{name: "case insensitive", input: "ABC def", pattern: "abc", replacement: "XYZ", caseSensitive: false, want: "XYZ def"},
		{name: "no match", input: "hello world", pattern: "xyz", replacement: "---", caseSensitive: true, want: "hello world"},
	}
	engine := &TransformationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := engine.applyRegexReplace(tt.input, tt.pattern, tt.replacement, tt.caseSensitive)
			if got != tt.want {
				t.Errorf("applyRegexReplace(%q, %q, %q, %v) = %q, want %q", tt.input, tt.pattern, tt.replacement, tt.caseSensitive, got, tt.want)
			}
		})
	}
}

func TestTransformationEngine_applyNormalization_trim(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{name: "leading spaces", input: "  hello", want: "hello"},
		{name: "trailing spaces", input: "hello  ", want: "hello"},
		{name: "leading/trailing newlines", input: "\nhello\n", want: "hello"},
		{name: "leading/trailing tabs", input: "\thello\t", want: "hello"},
		{name: "no-op", input: "hello", want: "hello"},
	}
	engine := &TransformationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := engine.applyNormalization(tt.input, []string{"trim"})
			if got != tt.want {
				t.Errorf("applyNormalization(%q, [trim]) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

func TestTransformationEngine_applyNormalization_collapseSpaces(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{name: "multiple spaces", input: "hello    world", want: "hello world"},
		{name: "mixed whitespace", input: "hello   \t  world", want: "hello \t world"},
		{name: "no-op", input: "hello world", want: "hello world"},
		{name: "single space unchanged", input: "hello world", want: "hello world"},
	}
	engine := &TransformationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := engine.applyNormalization(tt.input, []string{"collapse_spaces"})
			if got != tt.want {
				t.Errorf("applyNormalization(%q, [collapse_spaces]) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

func TestTransformationEngine_applyNormalization_collapseNewlines(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{name: "3+ newlines", input: "a\n\n\n\nb", want: "a\n\nb"},
		{name: "2 newlines unchanged", input: "a\n\nb", want: "a\n\nb"},
		{name: "1 newline unchanged", input: "a\nb", want: "a\nb"},
		{name: "no newlines", input: "ab", want: "ab"},
	}
	engine := &TransformationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := engine.applyNormalization(tt.input, []string{"collapse_newlines"})
			if got != tt.want {
				t.Errorf("applyNormalization(%q, [collapse_newlines]) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

func TestTransformationEngine_applyNormalization_removeEmptyParagraphs(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{name: "empty p", input: "<p></p>", want: ""},
		{name: "p with space", input: "<p> </p>", want: ""},
		{name: "p with newline", input: "<p>\n</p>", want: ""},
		{name: "nested empty p", input: "<div><p></p></div>", want: "<div></div>"},
		{name: "valid p preserved", input: "<p>content</p>", want: "<p>content</p>"},
		{name: "multiple empty paragraphs", input: "<p></p><p></p>", want: ""},
	}
	engine := &TransformationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := engine.applyNormalization(tt.input, []string{"remove_empty_paragraphs"})
			if got != tt.want {
				t.Errorf("applyNormalization(%q, [remove_empty_paragraphs]) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

func TestTransformationEngine_applyNormalization_decodeHTMLEntities(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{name: "named entities", input: "AT&amp;T &amp; Co", want: "AT&T & Co"},
		{name: "numeric entities", input: "&#65;&#66;&#67;", want: "ABC"},
		{name: "hex entities", input: "&#x41;&#x42;&#x43;", want: "ABC"},
		{name: "no entities", input: "hello", want: "hello"},
		{name: "mixed entities", input: "&lt;div&gt;", want: "<div>"},
	}
	engine := &TransformationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := engine.applyNormalization(tt.input, []string{"decode_html_entities"})
			if got != tt.want {
				t.Errorf("applyNormalization(%q, [decode_html_entities]) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

func TestTransformationEngine_Transform(t *testing.T) {
	tests := []struct {
		name    string
		config  TransformationConfig
		article *model.ScrapedArticle
		want    *model.ScrapedArticle
	}{
		{
			name: "body replace and normalize",
			config: TransformationConfig{
				Replace: []ReplaceRule{
					{Field: "body", Pattern: "bad", Replacement: "good", CaseSensitive: true},
				},
				Normalize: NormalizeConfig{
					Title: []string{"trim"},
					Body:  []string{"trim", "collapse_spaces"},
				},
			},
			article: &model.ScrapedArticle{
				Title:       "  my title  ",
				ContentText: "bad   text   bad",
				ContentHTML: "<p>bad   html</p>",
			},
			want: &model.ScrapedArticle{
				Title:       "my title",
				ContentText: "good text good",
				ContentHTML: "<p>good html</p>",
			},
		},
		{
			name:   "no rules no change",
			config: TransformationConfig{},
			article: &model.ScrapedArticle{
				Title:       "title",
				ContentText: "body text",
				ContentHTML: "<p>html</p>",
			},
			want: &model.ScrapedArticle{
				Title:       "title",
				ContentText: "body text",
				ContentHTML: "<p>html</p>",
			},
		},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			engine := NewTransformationEngine(tt.config)
			engine.Transform(tt.article)
			if tt.article.Title != tt.want.Title {
				t.Errorf("Title = %q, want %q", tt.article.Title, tt.want.Title)
			}
			if tt.article.ContentText != tt.want.ContentText {
				t.Errorf("ContentText = %q, want %q", tt.article.ContentText, tt.want.ContentText)
			}
			if tt.article.ContentHTML != tt.want.ContentHTML {
				t.Errorf("ContentHTML = %q, want %q", tt.article.ContentHTML, tt.want.ContentHTML)
			}
		})
	}
}

func TestTransformationEngine_Transform_fieldTitle(t *testing.T) {
	tests := []struct {
		name    string
		config  TransformationConfig
		article *model.ScrapedArticle
		want    *model.ScrapedArticle
	}{
		{
			name: "title only replaced",
			config: TransformationConfig{
				Replace: []ReplaceRule{
					{Field: "title", Pattern: "old", Replacement: "new", CaseSensitive: true},
				},
			},
			article: &model.ScrapedArticle{
				Title:       "old title",
				ContentText: "old body",
				ContentHTML: "old html",
			},
			want: &model.ScrapedArticle{
				Title:       "new title",
				ContentText: "old body",
				ContentHTML: "old html",
			},
		},
		{
			name: "regex replace on title",
			config: TransformationConfig{
				Replace: []ReplaceRule{
					{Field: "title", Pattern: `(\d{4})-(\d{2})-(\d{2})`, Replacement: "$3/$2/$1", Regex: true},
				},
			},
			article: &model.ScrapedArticle{
				Title:       "News 2024-01-15 update",
				ContentText: "body text",
			},
			want: &model.ScrapedArticle{
				Title:       "News 15/01/2024 update",
				ContentText: "body text",
			},
		},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			engine := NewTransformationEngine(tt.config)
			engine.Transform(tt.article)
			if tt.article.Title != tt.want.Title {
				t.Errorf("Title = %q, want %q", tt.article.Title, tt.want.Title)
			}
			if tt.article.ContentText != tt.want.ContentText {
				t.Errorf("ContentText = %q, want %q", tt.article.ContentText, tt.want.ContentText)
			}
			if tt.article.ContentHTML != tt.want.ContentHTML {
				t.Errorf("ContentHTML = %q, want %q", tt.article.ContentHTML, tt.want.ContentHTML)
			}
		})
	}
}

func TestMawrataSourceTransformationRemovesBodyTagline(t *testing.T) {
	cfg, err := LoadConfig("../../sources/mawrata.yaml")
	if err != nil {
		t.Fatalf("failed to load Mawrata config: %v", err)
	}
	var engine *TransformationEngine
	for _, language := range cfg.Languages {
		if language.Language == "si" {
			engine = NewTransformationEngine(language.Transformation)
		}
	}
	if engine == nil {
		t.Fatal("Mawrata si language config missing")
	}

	tests := []struct {
		name  string
		input string
		want  string
	}{
		{
			name:  "tagline between paragraphs",
			input: "පළමු ඡේදය අවසන්.Sri Lanka Latest News දෙවැනි ඡේදය ආරම්භය.",
			want:  "පළමු ඡේදය අවසන්. දෙවැනි ඡේදය ආරම්භය.",
		},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			article := &model.ScrapedArticle{
				ContentText: tt.input,
				ContentHTML: "<p>" + tt.input + "</p>",
			}
			engine.Transform(article)
			if article.ContentText != tt.want {
				t.Errorf("Transform(%q) = %q, want %q", tt.input, article.ContentText, tt.want)
			}
		})
	}
}

func TestDailyMirrorSourceTransformationRemovesDateline(t *testing.T) {
	cfg, err := LoadConfig("../../sources/dailymirror.yaml")
	if err != nil {
		t.Fatalf("failed to load Daily Mirror config: %v", err)
	}
	if len(cfg.Languages) != 1 {
		t.Fatalf("expected one Daily Mirror language config, got %d", len(cfg.Languages))
	}
	engine := NewTransformationEngine(cfg.Languages[0].Transformation)

	tests := []struct {
		name  string
		input string
		want  string
	}{
		{name: "city dateline", input: "Colombo, Sep 18 (Daily Mirror) - Sri Lankan team has won the match.", want: "Sri Lankan team has won the match."},
		{name: "abbreviated dateline", input: "SEP.18 (Mirror Sports) - Sri Lanka and India reached the semi-finals.", want: "Sri Lanka and India reached the semi-finals."},
		{name: "bbc credit", input: "BBC - England continued their impressive T20 form.", want: "England continued their impressive T20 form."},
		{name: "dateline inside html", input: "<p>Colombo, Sep 18 (Daily Mirror) - Sri Lankan team has won.</p>", want: "<p>Sri Lankan team has won.</p>"},
		{name: "plain body kept", input: "Colombo is the capital of Sri Lanka.", want: "Colombo is the capital of Sri Lanka."},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			article := &model.ScrapedArticle{ContentText: tt.input, ContentHTML: tt.input}
			engine.Transform(article)
			if article.ContentText != tt.want {
				t.Errorf("Transform(%q) = %q, want %q", tt.input, article.ContentText, tt.want)
			}
		})
	}
}

func TestDivainaSourceTransformationRemovesByline(t *testing.T) {
	cfg, err := LoadConfig("../../sources/divaina.yaml")
	if err != nil {
		t.Fatalf("failed to load Divaina config: %v", err)
	}
	if len(cfg.Languages) != 1 {
		t.Fatalf("expected one Divaina language config, got %d", len(cfg.Languages))
	}
	engine := NewTransformationEngine(cfg.Languages[0].Transformation)

	tests := []struct {
		name  string
		input string
		want  string
	}{
		{name: "leading byline", input: "(Author Name) The body text follows here.", want: "The body text follows here."},
		{name: "byline inside html", input: "<p>(Author Name) The body text follows here.</p>", want: "<p>The body text follows here.</p>"},
		{name: "plain body kept", input: "The body text follows here.", want: "The body text follows here."},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			article := &model.ScrapedArticle{ContentText: tt.input, ContentHTML: tt.input}
			engine.Transform(article)
			if article.ContentText != tt.want {
				t.Errorf("Transform(%q) = %q, want %q", tt.input, article.ContentText, tt.want)
			}
		})
	}
}
