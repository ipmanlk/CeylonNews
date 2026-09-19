// Package canonical cleans article URLs into a stable identity so the same
// story seen through different tracking links is stored once. It never returns
// an empty string for a non-empty input.
package canonical

import (
	"net/url"
	"strings"

	"golang.org/x/net/html"
)

// trackingParams are query keys dropped before dedupe. utm_* is matched by
// prefix; the rest are exact names.
var trackingParams = map[string]struct{}{
	"fbclid": {},
	"gclid":  {},
	"igshid": {},
	"mc_cid": {},
	"mc_eid": {},
}

// URL returns the canonical form of raw: fragments and tracking parameters are
// removed, the scheme and host are lowercased to https, and duplicate slashes
// in the path are collapsed. An unparseable value is returned trimmed.
func URL(raw string) string {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return ""
	}

	parsed, err := url.Parse(trimmed)
	if err != nil || parsed.Host == "" {
		return trimmed
	}

	parsed.Scheme = "https"
	parsed.Host = strings.ToLower(parsed.Host)
	parsed.Fragment = ""
	parsed.RawFragment = ""
	parsed.RawQuery = stripTracking(parsed.Query())
	parsed.Path = collapseSlashes(parsed.Path)
	parsed.RawPath = ""

	return parsed.String()
}

// FromHTML prefers a page-declared canonical identity — a <link rel="canonical">
// or og:url value — and falls back to the cleaned raw URL. The hint is resolved
// against raw when it is relative.
func FromHTML(raw string, body []byte) string {
	href, ogURL := declaredIdentity(body)
	return FromValues(raw, href, ogURL)
}

// FromValues applies the canonicalisation policy to already-extracted hints. It
// is exposed so callers that hold a parsed document do not re-serialise it.
func FromValues(raw, canonicalHref, ogURL string) string {
	for _, hint := range []string{canonicalHref, ogURL} {
		hint = strings.TrimSpace(hint)
		if hint == "" {
			continue
		}
		resolved := hint
		if base, err := url.Parse(strings.TrimSpace(raw)); err == nil && base.Host != "" {
			if ref, err := url.Parse(hint); err == nil {
				resolved = base.ResolveReference(ref).String()
			}
		}
		if cleaned := URL(resolved); cleaned != "" {
			return cleaned
		}
	}
	return URL(raw)
}

// declaredIdentity scans HTML for the first canonical link or og:url meta tag.
func declaredIdentity(body []byte) (canonicalHref, ogURL string) {
	if len(body) == 0 {
		return "", ""
	}

	tokenizer := html.NewTokenizer(strings.NewReader(string(body)))
	for {
		switch tokenizer.Next() {
		case html.ErrorToken:
			return canonicalHref, ogURL
		case html.StartTagToken, html.SelfClosingTagToken:
			name, hasAttr := tokenizer.TagName()
			tag := string(name)
			if tag != "link" && tag != "meta" {
				continue
			}
			var rel, property, href, content string
			for hasAttr {
				var key, value []byte
				key, value, hasAttr = tokenizer.TagAttr()
				switch string(key) {
				case "rel":
					rel = string(value)
				case "property":
					property = string(value)
				case "href":
					href = string(value)
				case "content":
					content = string(value)
				}
			}
			if tag == "link" && canonicalHref == "" && strings.EqualFold(strings.TrimSpace(rel), "canonical") {
				canonicalHref = href
			}
			if tag == "meta" && ogURL == "" && strings.EqualFold(strings.TrimSpace(property), "og:url") {
				ogURL = content
			}
		}
	}
}

func stripTracking(values url.Values) string {
	for key := range values {
		lower := strings.ToLower(key)
		if strings.HasPrefix(lower, "utm_") {
			values.Del(key)
			continue
		}
		if _, found := trackingParams[lower]; found {
			values.Del(key)
		}
	}
	return values.Encode()
}

func collapseSlashes(path string) string {
	if !strings.Contains(path, "//") {
		return path
	}
	var builder strings.Builder
	builder.Grow(len(path))
	var previousSlash bool
	for _, r := range path {
		if r == '/' {
			if previousSlash {
				continue
			}
			previousSlash = true
		} else {
			previousSlash = false
		}
		builder.WriteRune(r)
	}
	return builder.String()
}
