package fetcher

import (
	"net/url"
	"path"
	"strconv"
	"strings"

	"github.com/PuerkitoBio/goquery"
)

// CleanContentHTML turns extracted article HTML into a clean fragment. It keeps
// only the article body, drops the metadata head trafilatura adds, removes
// tracking pixels and the hero image when it repeats as the first body image,
// resolves image sources against the article URL, and marks the remaining
// images lazy. The fragment is wrapped in a single body container; width and
// height attributes survive so clients can reserve space before the image
// loads.
func CleanContentHTML(contentHTML, baseURL string, imageURL *string) string {
	if strings.TrimSpace(contentHTML) == "" {
		return ""
	}

	doc, err := goquery.NewDocumentFromReader(strings.NewReader(contentHTML))
	if err != nil {
		return contentHTML
	}

	root := doc.Find("#content-body").First()
	if root.Length() == 0 {
		root = doc.Find("body").First()
	}
	if root.Length() == 0 {
		return contentHTML
	}

	images := root.Find("img")

	// Tracking pixels hide behind 1-2px dimensions or inline sizing.
	images.Each(func(i int, s *goquery.Selection) {
		if isTrackingPixel(s) {
			s.Remove()
		}
	})

	// The hero image repeats as the first body image when the thumbnail was
	// taken from the article's lead image. Publishers such as the BBC serve
	// one photo through several size recipes, so the comparison matches the
	// file identity rather than the full path.
	if imageURL != nil {
		hero := imageIdentity(baseURL, *imageURL)
		first := root.Find("img").First()
		if hero != "" && first.Length() > 0 && imageIdentity(baseURL, first.AttrOr("src", "")) == hero {
			first.Remove()
		}
	}

	images = root.Find("img")
	images.Each(func(i int, s *goquery.Selection) {
		if resolved := resolveAgainst(baseURL, s.AttrOr("src", "")); resolved != "" {
			s.SetAttr("src", resolved)
		}
		s.SetAttr("loading", "lazy")
		s.SetAttr("decoding", "async")
	})

	inner, err := root.Html()
	if err != nil {
		return contentHTML
	}
	return `<div id="content-body">` + inner + `</div>`
}

func isTrackingPixel(s *goquery.Selection) bool {
	for _, attr := range []string{"width", "height"} {
		if v, err := strconv.Atoi(strings.TrimSpace(s.AttrOr(attr, ""))); err == nil && v > 0 && v <= 2 {
			return true
		}
	}
	style := strings.ReplaceAll(s.AttrOr("style", ""), " ", "")
	if strings.Contains(style, "width:1px") || strings.Contains(style, "height:1px") {
		return true
	}
	return false
}

// urlPath extracts the path component of an image URL, tolerating relative
// sources and unparseable values.
func urlPath(raw string) string {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return ""
	}
	if parsed, err := url.Parse(raw); err == nil {
		return parsed.Path
	}
	return raw
}

// imageIdentity reduces an image URL to the file it points at: the base name
// with query and format suffixes removed, lowercased. One photo repackaged
// through different size recipes ("news/1200/x.jpg" vs "ace/ws/640/x.jpg.webp")
// then compares equal, so the hero dedup catches it.
func imageIdentity(baseURL, raw string) string {
	base := strings.ToLower(path.Base(urlPath(resolveAgainst(baseURL, raw))))
	for {
		ext := path.Ext(base)
		switch ext {
		case ".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif":
			base = strings.TrimSuffix(base, ext)
		default:
			return base
		}
	}
}

// resolveAgainst makes a relative URL absolute against the article URL, keeping
// non-http(s) values untouched so callers can decide what to do with them.
func resolveAgainst(baseURL, raw string) string {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return ""
	}
	if strings.HasPrefix(raw, "data:") || strings.HasPrefix(raw, "//") {
		return raw
	}
	parsed, err := url.Parse(raw)
	if err != nil || parsed.IsAbs() {
		return raw
	}
	base, err := url.Parse(baseURL)
	if err != nil {
		return raw
	}
	return base.ResolveReference(parsed).String()
}
