package scraper

import "testing"

func sliceEqual(a, b []string) bool {
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if a[i] != b[i] {
			return false
		}
	}
	return true
}

func TestFilterByPrefix(t *testing.T) {
	tests := []struct {
		name   string
		urls   []string
		prefix string
		want   []string
	}{
		{name: "keeps matching", urls: []string{"/news/a", "/sport/b", "/news/c"}, prefix: "/news/", want: []string{"/news/a", "/news/c"}},
		{name: "no match", urls: []string{"/sport/a", "/sport/b"}, prefix: "/news/", want: nil},
		{name: "empty prefix", urls: []string{"/a", "/b"}, prefix: "", want: []string{"/a", "/b"}},
		{name: "empty urls", urls: nil, prefix: "/news/", want: nil},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := filterByPrefix(tt.urls, tt.prefix)
			if !sliceEqual(got, tt.want) {
				t.Errorf("filterByPrefix(%v, %q) = %v, want %v", tt.urls, tt.prefix, got, tt.want)
			}
		})
	}
}

func TestFilterNotByPrefix(t *testing.T) {
	tests := []struct {
		name   string
		urls   []string
		prefix string
		want   []string
	}{
		{name: "drops matching", urls: []string{"/news/a", "/sport/b", "/news/c"}, prefix: "/news/", want: []string{"/sport/b"}},
		{name: "all matching", urls: []string{"/news/a", "/news/b"}, prefix: "/news/", want: nil},
		{name: "no matching", urls: []string{"/sport/a", "/sport/b"}, prefix: "/news/", want: []string{"/sport/a", "/sport/b"}},
		{name: "empty prefix", urls: []string{"/a", "/b"}, prefix: "", want: []string{"/a", "/b"}},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := filterNotByPrefix(tt.urls, tt.prefix)
			if !sliceEqual(got, tt.want) {
				t.Errorf("filterNotByPrefix(%v, %q) = %v, want %v", tt.urls, tt.prefix, got, tt.want)
			}
		})
	}
}

func TestFilterByContains(t *testing.T) {
	tests := []struct {
		name  string
		urls  []string
		value string
		want  []string
	}{
		{name: "keeps matching", urls: []string{"/news/2024", "/sport/2024", "/news/2023"}, value: "/news/", want: []string{"/news/2024", "/news/2023"}},
		{name: "no match", urls: []string{"/sport/a", "/sport/b"}, value: "/news/", want: nil},
		{name: "empty value", urls: []string{"/a", "/b"}, value: "", want: []string{"/a", "/b"}},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := filterByContains(tt.urls, tt.value)
			if !sliceEqual(got, tt.want) {
				t.Errorf("filterByContains(%v, %q) = %v, want %v", tt.urls, tt.value, got, tt.want)
			}
		})
	}
}

func TestFilterNotByContains(t *testing.T) {
	tests := []struct {
		name  string
		urls  []string
		value string
		want  []string
	}{
		{name: "drops matching", urls: []string{"/news/a", "/sport/b"}, value: "/news/", want: []string{"/sport/b"}},
		{name: "all matching", urls: []string{"/news/a", "/news/b"}, value: "/news/", want: nil},
		{name: "none matching", urls: []string{"/sport/a", "/sport/b"}, value: "/news/", want: []string{"/sport/a", "/sport/b"}},
		{name: "empty value", urls: []string{"/a", "/b"}, value: "", want: []string{"/a", "/b"}},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := filterNotByContains(tt.urls, tt.value)
			if !sliceEqual(got, tt.want) {
				t.Errorf("filterNotByContains(%v, %q) = %v, want %v", tt.urls, tt.value, got, tt.want)
			}
		})
	}
}

func TestFilterByRegex(t *testing.T) {
	tests := []struct {
		name    string
		urls    []string
		pattern string
		want    []string
	}{
		{name: "keeps matching", urls: []string{"article-123", "article-456", "page-789"}, pattern: `article-\d+`, want: []string{"article-123", "article-456"}},
		{name: "no match", urls: []string{"page-123", "page-456"}, pattern: `article-\d+`, want: nil},
		{name: "invalid pattern", urls: []string{"test"}, pattern: `[invalid`, want: []string{"test"}},
		{name: "empty pattern", urls: []string{"test"}, pattern: "", want: []string{"test"}},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := filterByRegex(tt.urls, tt.pattern)
			if !sliceEqual(got, tt.want) {
				t.Errorf("filterByRegex(%v, %q) = %v, want %v", tt.urls, tt.pattern, got, tt.want)
			}
		})
	}
}

func TestPrependToURLs(t *testing.T) {
	tests := []struct {
		name      string
		urls      []string
		prefix    string
		condition string
		want      []string
	}{
		{name: "if_relative", urls: []string{"/news/a", "https://example.com/page"}, prefix: "https://base.com", condition: "if_relative", want: []string{"https://base.com/news/a", "https://example.com/page"}},
		{name: "if_protocol_relative", urls: []string{"//cdn.example.com/img.jpg", "/news/a"}, prefix: "https:", condition: "if_protocol_relative", want: []string{"https://cdn.example.com/img.jpg", "/news/a"}},
		{name: "always", urls: []string{"/news/a", "https://example.com/page"}, prefix: "https://base.com", condition: "always", want: []string{"https://base.com/news/a", "https://base.comhttps://example.com/page"}},
		{name: "empty condition defaults to always", urls: []string{"/news/a"}, prefix: "https://base.com", condition: "", want: []string{"https://base.com/news/a"}},
		{name: "empty prefix", urls: []string{"/news/a"}, prefix: "", condition: "always", want: []string{"/news/a"}},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := prependToURLs(tt.urls, tt.prefix, tt.condition)
			if !sliceEqual(got, tt.want) {
				t.Errorf("prependToURLs(%v, %q, %q) = %v, want %v", tt.urls, tt.prefix, tt.condition, got, tt.want)
			}
		})
	}
}

func TestAppendToURLs(t *testing.T) {
	tests := []struct {
		name   string
		urls   []string
		suffix string
		want   []string
	}{
		{name: "basic", urls: []string{"/news/a", "/news/b"}, suffix: "?page=1", want: []string{"/news/a?page=1", "/news/b?page=1"}},
		{name: "empty suffix", urls: []string{"/news/a"}, suffix: "", want: []string{"/news/a"}},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := appendToURLs(tt.urls, tt.suffix)
			if !sliceEqual(got, tt.want) {
				t.Errorf("appendToURLs(%v, %q) = %v, want %v", tt.urls, tt.suffix, got, tt.want)
			}
		})
	}
}

func TestRegexReplaceURLs(t *testing.T) {
	tests := []struct {
		name        string
		urls        []string
		pattern     string
		replacement string
		want        []string
	}{
		{name: "basic", urls: []string{"article-123", "article-456"}, pattern: `article-(\d+)`, replacement: "post-$1", want: []string{"post-123", "post-456"}},
		{name: "no match", urls: []string{"page-123"}, pattern: `article-\d+`, replacement: "post", want: []string{"page-123"}},
		{name: "invalid pattern", urls: []string{"test"}, pattern: `[invalid`, replacement: "x", want: []string{"test"}},
		{name: "empty pattern", urls: []string{"test"}, pattern: "", replacement: "x", want: []string{"test"}},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := regexReplaceURLs(tt.urls, tt.pattern, tt.replacement)
			if !sliceEqual(got, tt.want) {
				t.Errorf("regexReplaceURLs(%v, %q, %q) = %v, want %v", tt.urls, tt.pattern, tt.replacement, got, tt.want)
			}
		})
	}
}

func TestNormalizeURLs(t *testing.T) {
	tests := []struct {
		name string
		urls []string
		want []string
	}{
		{name: "trailing slash removed", urls: []string{"/news/a/", "/news/b/"}, want: []string{"/news/a", "/news/b"}},
		{name: "HTTP uppercase fixed", urls: []string{"HTTP://example.com/Page"}, want: []string{"http://example.com/Page"}},
		{name: "HTTPS uppercase fixed", urls: []string{"HTTPS://example.com/Page"}, want: []string{"https://example.com/Page"}},
		{name: "no-op", urls: []string{"/news/a", "http://example.com/page"}, want: []string{"/news/a", "http://example.com/page"}},
		{name: "trailing slash with uppercase protocol", urls: []string{"HTTP://example.com/page/"}, want: []string{"http://example.com/page"}},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := normalizeURLs(tt.urls)
			if !sliceEqual(got, tt.want) {
				t.Errorf("normalizeURLs(%v) = %v, want %v", tt.urls, got, tt.want)
			}
		})
	}
}

func TestApplyURLRules_ordering(t *testing.T) {
	// Filters must be applied before transforms regardless of rule order.
	// If a transform (prepend) ran first, filter_prefix would see different URLs.
	urls := []string{"/news/a", "/news/b"}
	rules := []URLRule{
		{Type: "prepend", Value: "/base", Condition: "always"},
		{Type: "filter_prefix", Value: "/news/"},
	}
	// Expected: filter runs first (keeps /news/a, /news/b), then prepend runs
	want := []string{"/base/news/a", "/base/news/b"}

	got := ApplyURLRules(urls, rules)
	if !sliceEqual(got, want) {
		t.Errorf("ApplyURLRules(%v, %v) = %v, want %v", urls, rules, got, want)
	}
}

func TestApplyURLRules_empty(t *testing.T) {
	tests := []struct {
		name  string
		urls  []string
		rules []URLRule
		want  []string
	}{
		{name: "nil rules", urls: []string{"/news/a", "/news/b"}, rules: nil, want: []string{"/news/a", "/news/b"}},
		{name: "empty rules", urls: []string{"/news/a", "/news/b"}, rules: []URLRule{}, want: []string{"/news/a", "/news/b"}},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := ApplyURLRules(tt.urls, tt.rules)
			if !sliceEqual(got, tt.want) {
				t.Errorf("ApplyURLRules(%v, %v) = %v, want %v", tt.urls, tt.rules, got, tt.want)
			}
		})
	}
}
