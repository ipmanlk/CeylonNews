package content

import (
	"bytes"
	"net/url"
	"strconv"
	"strings"

	"github.com/PuerkitoBio/goquery"
)

// ExtractImage chooses the article's lead image and its dimensions. It reads
// the Open Graph tags first, then the RSS enclosure or extractor image passed
// as fallback, then the first image in the body. Dimensions come from
// og:image:width/height or from the matching image's width and height
// attributes. A URL with no dimensions is still returned.
func ExtractImage(pageHTML []byte, contentHTML, baseURL string, fallbackURL *string) (string, *int, *int) {
	ogURL, ogWidth, ogHeight := openGraphImage(pageHTML, baseURL)

	chosen := ""
	if fallbackURL != nil {
		chosen = resolveImageURL(baseURL, *fallbackURL)
	}
	if chosen == "" {
		chosen = ogURL
	}
	if chosen == "" {
		chosen = firstContentImage(contentHTML, baseURL)
	}
	if chosen == "" {
		return "", nil, nil
	}

	if ogURL != "" && sameResource(chosen, ogURL) && (ogWidth != nil || ogHeight != nil) {
		return chosen, ogWidth, ogHeight
	}
	if width, height := findDimensions(pageHTML, chosen, baseURL); width != nil || height != nil {
		return chosen, width, height
	}
	if width, height := findDimensions([]byte(contentHTML), chosen, baseURL); width != nil || height != nil {
		return chosen, width, height
	}
	return chosen, nil, nil
}

func openGraphImage(pageHTML []byte, baseURL string) (string, *int, *int) {
	if len(pageHTML) == 0 {
		return "", nil, nil
	}
	doc, err := goquery.NewDocumentFromReader(bytes.NewReader(pageHTML))
	if err != nil {
		return "", nil, nil
	}

	imageURL := resolveImageURL(baseURL, strings.TrimSpace(doc.Find(`meta[property="og:image"]`).First().AttrOr("content", "")))
	width := parseMetaDimension(doc.Find(`meta[property="og:image:width"]`).First().AttrOr("content", ""))
	height := parseMetaDimension(doc.Find(`meta[property="og:image:height"]`).First().AttrOr("content", ""))
	return imageURL, width, height
}

func firstContentImage(contentHTML, baseURL string) string {
	if strings.TrimSpace(contentHTML) == "" {
		return ""
	}
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(contentHTML))
	if err != nil {
		return ""
	}
	var found string
	doc.Find("img").EachWithBreak(func(_ int, selection *goquery.Selection) bool {
		if candidate := resolveImageURL(baseURL, selection.AttrOr("src", "")); candidate != "" {
			found = candidate
			return false
		}
		return true
	})
	return found
}

// findDimensions matches the chosen image against the document's img elements
// by path and reads its width and height attributes.
func findDimensions(pageHTML []byte, chosen, baseURL string) (*int, *int) {
	if len(pageHTML) == 0 {
		return nil, nil
	}
	doc, err := goquery.NewDocumentFromReader(bytes.NewReader(pageHTML))
	if err != nil {
		return nil, nil
	}

	var width, height *int
	doc.Find("img").EachWithBreak(func(_ int, selection *goquery.Selection) bool {
		src := resolveImageURL(baseURL, selection.AttrOr("src", ""))
		if !sameResource(src, chosen) {
			return true
		}
		width = parseMetaDimension(selection.AttrOr("width", ""))
		height = parseMetaDimension(selection.AttrOr("height", ""))
		return false
	})
	return width, height
}

func parseMetaDimension(raw string) *int {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return nil
	}
	// Attribute values such as "1200px" carry a unit; the digits are the size.
	digits := strings.Builder{}
	for _, r := range raw {
		if r >= '0' && r <= '9' {
			digits.WriteRune(r)
			continue
		}
		break
	}
	value, err := strconv.Atoi(digits.String())
	if err != nil || value <= 0 {
		return nil
	}
	return &value
}

// sameResource compares two URLs by path, ignoring the query string, so an
// og:image and a width-tagged img pointing at the same file match.
func sameResource(first, second string) bool {
	if first == "" || second == "" {
		return false
	}
	firstURL, firstErr := url.Parse(first)
	secondURL, secondErr := url.Parse(second)
	if firstErr != nil || secondErr != nil {
		return first == second
	}
	return firstURL.Path == secondURL.Path
}
