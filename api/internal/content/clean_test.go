package content

import (
	"strings"
	"testing"

	"ipmanlk/cnapi/internal/model"
)

func TestCleanTitleStripsCounterJunk(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{
			name:  "template hit counter after dash",
			input: "Govt denies claims - {{hitsCtrl.values.hits}} views",
			want:  "Govt denies claims",
		},
		{
			name:  "numeric view counter after dash",
			input: "Govt denies claims - 1,234 views",
			want:  "Govt denies claims",
		},
		{
			name:  "numeric view counter in parentheses",
			input: "Govt denies claims (123 views)",
			want:  "Govt denies claims",
		},
		{
			name:  "hit counter after bar",
			input: "Govt denies claims | 45 hits",
			want:  "Govt denies claims",
		},
		{
			name:  "ordinary words survive",
			input: "The Views of the Valley",
			want:  "The Views of the Valley",
		},
		{
			name:  "counter without separator survives",
			input: "Top 10 Views",
			want:  "Top 10 Views",
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := CleanTitle(tt.input); got != tt.want {
				t.Errorf("CleanTitle(%q) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

func TestCleanTextStripsGluedMetaPrefix(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{
			name:  "ada dateline with template counter",
			input: "- 20 09 2026 - 12:34 - {{hitsCtrl.values.hits}} views - .. මහවැලි ගංගාවේ ඉහළ ධාරා",
			want:  "මහවැලි ගංගාවේ ඉහළ ධාරා",
		},
		{
			name:  "ada dateline followed by reporter initials",
			input: "- 16 09 2026 - 07:44 - {{hitsCtrl.values.hits}} views - ටී.කේ.ජී. කපිල හිටපු ජනපති",
			want:  "ටී.කේ.ජී. කපිල හිටපු ජනපති",
		},
		{
			name:  "remnant after per-source template replace",
			input: "- 20 09 2026 - 12:34 -  views - .. මහවැලි ගංගාවේ",
			want:  "මහවැලි ගංගාවේ",
		},
		{
			name:  "dateline without counter word",
			input: "- 20 09 2026 - 12:34 මහවැලි ගංගාවේ",
			want:  "මහවැලි ගංගාවේ",
		},
		{
			name:  "plain year with dash survives",
			input: "1945 - the war ended in Europe.",
			want:  "1945 - the war ended in Europe.",
		},
		{
			name:  "bare time with dash survives",
			input: "12:34 - the room was already full.",
			want:  "12:34 - the room was already full.",
		},
		{
			name:  "counter followed by prose survives",
			input: "12:34 - views of the city were mixed.",
			want:  "12:34 - views of the city were mixed.",
		},
		{
			name:  "parenthesised date survives",
			input: "(20) දින අලුයම සිට ඇදහැලෙන අධික වර්ෂාව",
			want:  "(20) දින අලුයම සිට ඇදහැලෙන අධික වර්ෂාව",
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := CleanText(tt.input); got != tt.want {
				t.Errorf("CleanText(%q) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

func TestCleanTextDropsStandaloneCounterLines(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{
			name:  "template counter on its own line",
			input: "- {{hitsCtrl.values.hits}} views\nමහවැලිය පිටාර ගලයි",
			want:  "මහවැලිය පිටාර ගලයි",
		},
		{
			name:  "numeric counter on its own line",
			input: "12 views\nමහවැලිය පිටාර ගලයි",
			want:  "මහවැලිය පිටාර ගලයි",
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := CleanText(tt.input); got != tt.want {
				t.Errorf("CleanText(%q) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

func TestCleanTextDropsStandaloneCreditLines(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{
			name:  "reporter byline paragraph",
			input: "(අංජුල මහික වීරරත්න)\nඅග්රාමාත්ය කාර්යාලයීය සුබසාධක සංගමය ලේ දන් දෙයි.",
			want:  "අග්රාමාත්ය කාර්යාලයීය සුබසාධක සංගමය ලේ දන් දෙයි.",
		},
		{
			name:  "photo credit paragraph",
			input: "(ඡායාරූප – ලංකාදීප)\nමෙහි සිදුවීම විස්තර කරන කතාව මෙන්න.",
			want:  "මෙහි සිදුවීම විස්තර කරන කතාව මෙන්න.",
		},
		{
			name:  "parenthetical opening prose survives",
			input: "(20) දින අලුයම සිට ඇදහැලෙන අධික වර්ෂාව",
			want:  "(20) දින අලුයම සිට ඇදහැලෙන අධික වර්ෂාව",
		},
		{
			name:  "inline parentheses survive",
			input: "මහවැලි ගඟ (ඉහළ ධාරා) අවට ගංවතුර අවධානමක්.",
			want:  "මහවැලි ගඟ (ඉහළ ධාරා) අවට ගංවතුර අවධානමක්.",
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := CleanText(tt.input); got != tt.want {
				t.Errorf("CleanText(%q) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

func TestCleanHTMLDropsBylineParagraphAfterImage(t *testing.T) {
	raw := `<div id="content-body">` +
		`<p><img src="https://example.com/lead.jpg"/></p>` +
		`<p>(අංජුල මහික වීරරත්න)</p>` +
		`<p>අග්රාමාත්ය කාර්යාලයීය සුබසාධක සංගමය සංවිධානය කරන ලද ලේ දන්දීමේ කඳවුර අද ආරම්භ විය. බොහෝ දෙනෙක් එක් වූහ.</p></div>`

	cleaned := CleanHTML(raw, "title")
	if strings.Contains(cleaned, "අංජුල") {
		t.Errorf("byline paragraph survived: %s", cleaned)
	}
	text := NormalizeText(VisibleText(cleaned))
	if !strings.HasPrefix(text, "අග්රාමාත්ය කාර්යාලයීය") {
		t.Errorf("visible text = %q, want the body prose", text)
	}
}

func TestCleanHTMLRemovesCounterWidget(t *testing.T) {
	raw := `<p><span class="sr-time">- 20 09 2026 - 12:34</span>` +
		`<span class="sr-views">- {{hitsCtrl.values.hits}} views</span>` +
		` මහවැලි ගංගාවේ ඉහළ ධාරා</p>`

	cleaned := CleanHTML(raw, "title")
	for _, banned := range []string{"{{", "hitsCtrl", "views - .."} {
		if strings.Contains(cleaned, banned) {
			t.Errorf("CleanHTML output contains %q: %s", banned, cleaned)
		}
	}
	text := NormalizeText(VisibleText(cleaned))
	if text != "මහවැලි ගංගාවේ ඉහළ ධාරා" {
		t.Errorf("visible text = %q, want the body prose only", text)
	}
}

func TestPrepareStripsGluedMetaFromHTMLDerivedText(t *testing.T) {
	// A source with no prune config: the dateline and counter spans survive
	// extraction and the counter span is dropped by the boilerplate check,
	// leaving the dateline glued to the prose.
	article := model.ScrapedArticle{
		Title: "මහවැලිය පිටාර ගලයි",
		URL:   "https://example.com/story",
		ContentHTML: `<div id="content-body"><p>` +
			`<span class="sr-time">- 20 09 2026 - 12:34</span> ` +
			`<span class="sr-views">- {{hitsCtrl.values.hits}} views</span> ` +
			`මහවැලි ගංගාවේ ඉහළ ධාරා ප්රදේශයට අධික වර්ෂාපතනය හේතුවෙන් ගංවතුර අවධානමක් පවතී. ` +
			`ප්රදේශවාසීන්ට අවශ්ය අනතුරු ඇඟවීම් නිකුත් කර ඇත.</p></div>`,
		ConfiguredLanguage: model.LangSi,
	}

	prepared, reason := Prepare(article, GateOptions{Disabled: true})
	if reason != "" {
		t.Fatalf("unexpected skip: %s", reason)
	}
	if strings.Contains(prepared.ContentText, "12:34") {
		t.Errorf("content text keeps the glued dateline: %q", prepared.ContentText)
	}
	if !strings.HasPrefix(prepared.ContentText, "මහවැලි ගංගාවේ") {
		t.Errorf("content text = %q, want the body prose", prepared.ContentText)
	}
	if strings.Contains(prepared.Excerpt, "{{") {
		t.Errorf("excerpt contains a template expression: %q", prepared.Excerpt)
	}
}
