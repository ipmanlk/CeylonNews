package canonical

import "testing"

func TestURL(t *testing.T) {
	tests := []struct {
		name string
		raw  string
		want string
	}{
		{
			name: "strips fragment",
			raw:  "https://example.com/story#section",
			want: "https://example.com/story",
		},
		{
			name: "strips utm parameters",
			raw:  "https://example.com/story?utm_source=fb&utm_medium=social&id=7",
			want: "https://example.com/story?id=7",
		},
		{
			name: "strips click identifiers",
			raw:  "https://example.com/story?fbclid=abc&gclid=def&igshid=ghi&mc_cid=1&mc_eid=2&keep=1",
			want: "https://example.com/story?keep=1",
		},
		{
			name: "upgrades scheme and lowercases host",
			raw:  "HTTP://Example.COM/Story",
			want: "https://example.com/Story",
		},
		{
			name: "collapses duplicate slashes",
			raw:  "https://example.com//news///story",
			want: "https://example.com/news/story",
		},
		{
			name: "collapses slashes and strips tracking together",
			raw:  "https://example.com//news///story?utm_campaign=x",
			want: "https://example.com/news/story",
		},
		{
			name: "keeps an unparseable value",
			raw:  "not a url",
			want: "not a url",
		},
		{
			name: "empty stays empty",
			raw:  "   ",
			want: "",
		},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			if got := URL(test.raw); got != test.want {
				t.Fatalf("URL(%q) = %q, want %q", test.raw, got, test.want)
			}
		})
	}
}

func TestFromHTMLPrefersDeclaredIdentity(t *testing.T) {
	raw := "https://example.com/story?utm_source=newsletter"
	body := []byte(`<html><head>
		<link rel="canonical" href="https://example.com/clean-story">
		<meta property="og:url" content="https://example.com/og-story">
	</head><body></body></html>`)

	if got := FromHTML(raw, body); got != "https://example.com/clean-story" {
		t.Fatalf("FromHTML() = %q, want the canonical link", got)
	}
}

func TestFromHTMLFallsBackToOGURLThenRaw(t *testing.T) {
	raw := "https://example.com/story?utm_source=newsletter"

	ogOnly := []byte(`<meta property="og:url" content="https://example.com/og-story">`)
	if got := FromHTML(raw, ogOnly); got != "https://example.com/og-story" {
		t.Fatalf("FromHTML() = %q, want the og:url", got)
	}

	if got := FromHTML(raw, nil); got != "https://example.com/story" {
		t.Fatalf("FromHTML() = %q, want the cleaned raw URL", got)
	}
}

func TestFromValuesResolvesRelativeHints(t *testing.T) {
	got := FromValues("https://example.com/news/story", "/canonical/story", "")
	if got != "https://example.com/canonical/story" {
		t.Fatalf("FromValues() = %q, want the resolved relative hint", got)
	}
}

func TestURLAlwaysHasAValueForAValidURL(t *testing.T) {
	for _, raw := range []string{
		"https://example.com/a",
		"http://example.com/a//b",
		"https://example.com/a?utm_source=x",
	} {
		if got := URL(raw); got == "" {
			t.Errorf("URL(%q) returned empty", raw)
		}
	}
}
