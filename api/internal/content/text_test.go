package content

import (
	"strings"
	"testing"
)

func TestNormalizeTextDecodesAndCollapses(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{"entities", "Fish &amp; chips &lt;today&gt;", "Fish & chips <today>"},
		{"whitespace", "  a \n\t b\u00a0c  ", "a b c"},
		{"zero width noise", "Sri\u200bLanka\ufeff", "SriLanka"},
		{"joiner kept for sinhala ligatures", "ප\u0dca\u200dර ශ\u0dca\u200dරී", "ප\u0dca\u200dර ශ\u0dca\u200dරී"},
		{"non-joiner kept", "ක\u0dca\u200cෂ", "ක\u0dca\u200cෂ"},
		{"empty", "   ", ""},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := NormalizeText(tt.input); got != tt.want {
				t.Errorf("NormalizeText(%q) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

func TestExcerptCutsOnBoundary(t *testing.T) {
	tests := []struct {
		name  string
		input string
		limit int
		want  string
	}{
		{
			name:  "short text is returned whole",
			input: "A short line.",
			limit: 200,
			want:  "A short line.",
		},
		{
			name:  "sentence boundary is preferred",
			input: "First sentence here. Second sentence follows.",
			limit: 25,
			want:  "First sentence here.",
		},
		{
			name:  "word boundary when no sentence fits",
			input: "one two three four five six",
			limit: 14,
			want:  "one two three",
		},
		{
			name:  "no boundary falls back to the hard limit",
			input: "abcdefghijklmnopqrstuvwxyz",
			limit: 10,
			want:  "abcdefghij",
		},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := Excerpt(tt.input, tt.limit); got != tt.want {
				t.Errorf("Excerpt(%q, %d) = %q, want %q", tt.input, tt.limit, got, tt.want)
			}
		})
	}
}

func TestExcerptNeverReturnsMarkupOrEmpty(t *testing.T) {
	if got := Excerpt("", 200); got != "" {
		t.Errorf("expected empty excerpt, got %q", got)
	}
	long := "word word word word word"
	got := Excerpt(long, 4)
	if got == "" {
		t.Error("expected a non-empty excerpt")
	}
	if len([]rune(got)) > 4 {
		t.Errorf("excerpt exceeded the limit: %q", got)
	}
}

func TestExcerptHardCutStaysInsideACluster(t *testing.T) {
	// A conjunct with no joiner repeats every three runes, so the hard cut at
	// 200 lands between a consonant and its virama. The cut must back up to
	// the cluster boundary instead of leaving a dangling mark.
	body := strings.Repeat("ක\u0dcaෂ", 250)

	got := Excerpt(body, 200)

	if got == "" {
		t.Fatal("expected a non-empty excerpt")
	}
	if !strings.HasPrefix(body, got) {
		t.Errorf("excerpt is not a prefix of the body: %q", got)
	}
	runes := []rune(got)
	if last := runes[len(runes)-1]; joinsPreviousCluster(last) {
		t.Errorf("excerpt ends on a mark that continues the previous cluster: %q", got)
	}
}

func TestClusterCutBacksUpToClusterBoundaries(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{"plain text keeps its last rune", "අයිතිය", "අයිතිය"},
		{"dangling virama is dropped", "ක\u0dca", "ක"},
		{"joiner only cluster keeps the base", "ප\u0dca\u200d", "ප"},
		{"full conjunct with joiner is kept", "ප\u0dca\u200dර", "ප\u0dca\u200dර"},
		{"vowel sign is dropped", "කා", "ක"},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := string(clusterCut([]rune(tt.input))); got != tt.want {
				t.Errorf("clusterCut(%q) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

func TestDetectLanguageReadsTheDominantScript(t *testing.T) {
	const sinhala = "ශ්‍රී ලංකාවේ කාලගුණය අද වැසි සහිත වේ. කාලගුණ දෙපාර්තමේන්තුව පවසයි."
	const tamil = "இலங்கையில் இன்று மழை பெய்யும். வானிலை திணைக்களம் தெரிவித்துள்ளது."
	const english = "Heavy rain is expected across the island today, the department said."

	tests := []struct {
		name         string
		title        string
		body         string
		configured   string
		wantLanguage string
		wantSource   string
	}{
		{"sinhala matches config", sinhala, sinhala, "si", "si", LanguageSourceDetected},
		{"english matches config", english, english, "en", "en", LanguageSourceDetected},
		{"sinhala mislabelled english", sinhala, sinhala, "en", "si", LanguageSourceMismatch},
		{"english mislabelled sinhala", english, english, "si", "en", LanguageSourceMismatch},
		{"tamil mislabelled english", tamil, tamil, "en", "ta", LanguageSourceMismatch},
		{"empty sample keeps config", "", "", "si", "si", LanguageSourceConfig},
		{"mixed scripts keep config", "", "ශ த", "en", "en", LanguageSourceConfig},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := DetectLanguage(tt.title, tt.body, tt.configured)
			if got.Language != tt.wantLanguage || got.Source != tt.wantSource {
				t.Errorf("DetectLanguage() = %+v, want language=%s source=%s", got, tt.wantLanguage, tt.wantSource)
			}
		})
	}
}

func TestHasSentenceTerminator(t *testing.T) {
	if !HasSentenceTerminator("This is prose.") {
		t.Error("expected a period to count as a terminator")
	}
	if HasSentenceTerminator("no terminator here") {
		t.Error("expected no terminator")
	}
}

func TestLinkDensity(t *testing.T) {
	prose := `<p>This is a long sentence with many words and almost no anchors inside it at all.</p>`
	linkFarm := `<p><a href="https://example.com/a">buy now</a> <a href="https://example.com/b">click here</a></p>`

	if density := LinkDensity(prose); density > 0.1 {
		t.Errorf("expected a low link density, got %f", density)
	}
	if density := LinkDensity(linkFarm); density < 0.9 {
		t.Errorf("expected a high link density, got %f", density)
	}
	if density := LinkDensity(""); density != 1 {
		t.Errorf("expected empty input to score 1, got %f", density)
	}
}
