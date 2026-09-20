package content

import (
	"net/url"
	"regexp"
	"strings"

	"golang.org/x/net/html"
)

// metaPunctuationClass is the separator character set shared by the meta
// prefix token regex and the separator-run check, so the two cannot drift.
const metaPunctuationClass = `-–—:•·.,()|/`

var (
	templateExpression        = regexp.MustCompile(`(?is)\{\{[^{}]*\}\}`)
	templateWithViewCounter   = regexp.MustCompile(`(?is)\bviews?\s*[-:–—]?\s*\{\{[^{}]*\}\}\s*`)
	hitCounterExpression      = regexp.MustCompile(`(?i)\bhits(?:\s*ctrl|\s*\.\s*ctrl)\s*\.\s*(?:values|vaues)(?:\s*\.\s*[[:alnum:]_-]+)*`)
	feedAttributionExpression = regexp.MustCompile(`(?is)^the\s+post\b.+?\bappeared\s+first\s+on\b.+$`)
	feedAttributionInline     = regexp.MustCompile(`(?is)\bthe\s+post\b.+?\bappeared\s+first\s+on\b.+$`)
	titleSuffixExpression     = regexp.MustCompile(`(?i)\s*(?:(?:VIDEO|PHOTOS)(?:\s*&\s*(?:VIDEO|PHOTOS))?\s+)?(?:\s*(?:\|\||\||I|[-–—:])\s*(?:ada\s+online|bbc\s+news(?:\s+(?:සිංහල|தமிழ்|sinhala|tamil))?|daily\s+ft|daily\s+mirror|dasatha(?:\s+lanka)?\s+news|gagana|ගගන|hiru\s+news|lankadeepa\s+online|neth\s+news|news\.lk|sri\s+lanka\s+latest(?:\s+breaking)?\s+news(?:\s+and\s+headlines?)?|sri\s+lanka\s+news(?:\s+and\s+headlines?)?|the\s+island)|\s+sri\s+lanka\s+latest(?:\s+breaking)?\s+news(?:\s+and\s+headlines?)?|\s+sri\s+lanka\s+news(?:\s+and\s+headlines?)?)\s*$`)
	// parenCreditExpression matches text that is only a parenthesised credit,
	// such as a reporter byline or a photo credit standing alone in a
	// paragraph. Publishers never carry article prose in this shape.
	parenCreditExpression      = regexp.MustCompile(`^\([^)]{1,120}\)$`)
	clickBoilerplateExpression = regexp.MustCompile(`(?i)^(?:(?:click|tap)\s+(?:here|to\s+read(?:\s+more)?)(?:\s+to\s+continue)?|for\s+more\s+click\s+here|read\s+(?:more|more\s+here|full\s+(?:story|article))|continue\s+reading)[.!…]*$`)
	viewCounterExpression      = regexp.MustCompile(`(?i)^\s*(?:(?:[-–—:•·]\s*)?(?:views?|hits?)(?:\(s\))?\s*[-:–—]?\s*(?:\{\{[^{}]*\}\}|[0-9][0-9,\s]*)|(?:[-–—:•·]\s*)?(?:\{\{[^{}]*\}\}|[0-9][0-9,\s]*)\s+(?:views?|hits?)(?:\(s\))?|[-–—:•·]\s*(?:views?|hits?)(?:\(s\))?|(?:views?|hits?)(?:\(s\))?\s*[:–—]?)\s*$`)
	counterWordExpression      = regexp.MustCompile(`(?i)^(?:views?|hits?|comments?)(?:\(s\))?$`)
	// titleCounterExpression strips a trailing view, hit or comment counter a
	// publisher appended to a headline. A separating dash, colon, bar or
	// parenthesis is required so ordinary headline words never match.
	titleCounterExpression = regexp.MustCompile(`(?i)\s*(?:[-–—:|·]\s*|\(\s*)(?:[0-9][0-9,]*\s*)?(?:views?|hits?|comments?)(?:\(s\))?\s*\)?\s*$`)
	// metaPrefixToken matches one dateline or hit-counter token inside a meta
	// prefix glued to the first body words. Real words in any script match no
	// alternative and therefore end the prefix.
	metaPrefixToken = regexp.MustCompile(`(?i)^(?:\{\{[^{}]*\}\}|[0-9][0-9,]*|[` + metaPunctuationClass + `]+|\s+|(?:views?|hits?|comments?)(?:\(s\))?)`)
	// gluedDatelineExpression matches a letter-free dateline prefix such as
	// "- 20 09 2026 - 12:34 - .." sitting directly in front of the body.
	// Every digit group must be followed by separator punctuation, so a body
	// that starts with a bare clock time ("12:34 - ...") or a plain year is
	// left alone, and the letter-free classes can never run into prose.
	gluedDatelineExpression = regexp.MustCompile(`^[\s,.\-/()-]*(?:[0-9][0-9,]*[\s,.\-/()-]+)+[0-9]{1,2}:[0-9]{2}[\s,.\-/()-]*`)

	// maxMetaPrefixBytes bounds how far a glued meta prefix may run before
	// stripping is abandoned.
	maxMetaPrefixBytes = 256
)

var boilerplateTokens = []string{
	"advert",
	"banner",
	"breadcrumb",
	"comment",
	"cookie",
	"follow-us",
	"hit-count",
	"more-link",
	"newsletter",
	"outbrain",
	"popular",
	"print",
	"read-more",
	"recommend",
	"related",
	"share",
	"screen-reader",
	"social",
	"subscribe",
	"taboola",
	"trending",
	"view-count",
	"whatsapp",
}

// CleanTitle removes publisher labels appended to an article title, hit
// counters glued to the headline and template artifacts. The title is
// normalised first so separators hidden behind non-breaking spaces match the
// suffix expression.
func CleanTitle(title string) string {
	title = NormalizeText(title)
	title = cleanTemplateText(title)
	title = titleCounterExpression.ReplaceAllString(title, "")
	return NormalizeText(titleSuffixExpression.ReplaceAllString(title, ""))
}

// CleanHTML removes publisher widgets and template artifacts from an article
// fragment, removes a repeated lead title, and cleans links before storage.
func CleanHTML(rawHTML, title string) string {
	if strings.TrimSpace(rawHTML) == "" {
		return ""
	}

	doc, err := html.Parse(strings.NewReader(rawHTML))
	if err != nil {
		return Sanitize(cleanTemplateText(rawHTML))
	}

	root := findElementByID(doc, "content-body")
	if root == nil {
		root = findElement(doc, "body")
	}
	if root == nil {
		root = doc
	}

	cleanNode(root)
	removeDuplicateLeadTitle(root, title)
	stripLeadingMetaFromNode(root)

	var fragment strings.Builder
	for child := root.FirstChild; child != nil; child = child.NextSibling {
		if err := html.Render(&fragment, child); err != nil {
			return Sanitize(cleanTemplateText(rawHTML))
		}
	}

	safe := Sanitize(fragment.String())
	if strings.TrimSpace(safe) == "" {
		return ""
	}
	return `<div id="content-body">` + safe + `</div>`
}

// CleanText removes the same plain-text artifacts when no HTML projection is
// available.
func CleanText(text string) string {
	if text == "" {
		return ""
	}
	text = strings.ReplaceAll(text, "\r\n", "\n")
	text = strings.ReplaceAll(text, "\r", "\n")
	text = cleanTemplateText(text)
	text = stripLeadingMetaPrefix(text)
	text = feedAttributionInline.ReplaceAllString(text, "")

	lines := strings.Split(text, "\n")
	cleaned := make([]string, 0, len(lines))
	for _, line := range lines {
		line = NormalizeText(line)
		if line == "" || isStandaloneBoilerplate(line) {
			continue
		}
		cleaned = append(cleaned, line)
	}
	return NormalizeText(strings.Join(cleaned, " "))
}

func removeLeadingTitle(text, title string) string {
	text = NormalizeText(text)
	title = NormalizeText(title)
	if title == "" {
		return text
	}
	if text == title {
		return ""
	}
	if strings.HasPrefix(text, title+" "+title) {
		return strings.TrimSpace(strings.TrimPrefix(text, title+" "))
	}
	return text
}

// CleanLink removes fragments and known tracking query parameters while
// leaving mail, telephone, and other non-web links unchanged.
func CleanLink(raw string) string {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return ""
	}
	parsed, err := url.Parse(raw)
	if err != nil {
		return raw
	}
	if parsed.Scheme != "" && parsed.Scheme != "http" && parsed.Scheme != "https" {
		return raw
	}

	parsed.Fragment = ""
	values := parsed.Query()
	for key := range values {
		lower := strings.ToLower(key)
		if strings.HasPrefix(lower, "utm_") || isTrackingParameter(lower) {
			values.Del(key)
		}
	}
	parsed.RawQuery = values.Encode()
	return parsed.String()
}

func isTrackingParameter(key string) bool {
	switch key {
	case "fbclid", "gclid", "igshid", "mc_cid", "mc_eid":
		return true
	default:
		return false
	}
}

func cleanNode(node *html.Node) {
	for child := node.FirstChild; child != nil; {
		next := child.NextSibling
		if child.Type == html.ElementNode && isBoilerplateElement(child) {
			node.RemoveChild(child)
			child = next
			continue
		}

		switch child.Type {
		case html.TextNode:
			child.Data = cleanTemplateText(child.Data)
			child.Data = feedAttributionInline.ReplaceAllString(child.Data, "")
			// Template removal can leave a bare counter ("views") behind, so
			// the check runs after cleaning, not before.
			if viewCounterExpression.MatchString(NormalizeText(child.Data)) {
				node.RemoveChild(child)
				child = next
				continue
			}
			if strings.TrimSpace(child.Data) == "" {
				node.RemoveChild(child)
			}
		case html.ElementNode:
			cleanNode(child)
			if child.Data == "a" {
				if href := attrValue(child, "href"); href != "" {
					setAttr(child, "href", CleanLink(href))
				}
			}
			if isBoilerplateElement(child) {
				node.RemoveChild(child)
			}
		}
		child = next
	}
}

func cleanTemplateText(text string) string {
	text = templateWithViewCounter.ReplaceAllString(text, "")
	text = hitCounterExpression.ReplaceAllString(text, "")
	return templateExpression.ReplaceAllString(text, "")
}

// stripLeadingMetaPrefix removes a dateline or hit-counter prefix glued to the
// first words of a body, such as
// "- 20 09 2026 - 12:34 - {{hitsCtrl.values.hits}} views - ..".
//
// The prefix is only stripped when it contains a template expression or a
// counter word that sits ahead of a later separator run, so a body that merely
// starts with a date, a time or a number is left untouched.
func stripLeadingMetaPrefix(text string) string {
	trimmed := strings.TrimLeft(text, " \t\r\n")
	offset := len(text) - len(trimmed)

	cut := 0
	// A letter-free dateline ("- 20 09 2026 - 12:34 - ..") strips directly;
	// it cannot reach past the punctuation into prose.
	if loc := gluedDatelineExpression.FindStringIndex(trimmed); loc != nil {
		cut = loc[1]
	}
	if walkCut := metaPrefixWalkEnd(trimmed); walkCut > cut {
		cut = walkCut
	}
	if cut == 0 {
		return text
	}
	return text[offset+cut:]
}

// metaPrefixWalkEnd walks letter-free meta tokens from the start of the text
// and reports how far a glued counter prefix extends. The prefix only counts
// when it contains a template expression or a counter word that sits ahead of
// a later separator run, so a body that merely starts with a number is left
// untouched.
func metaPrefixWalkEnd(trimmed string) int {
	consumed := 0
	counterEnd := -1
	lastSeparatorEnd := -1

	for consumed < len(trimmed) && consumed < maxMetaPrefixBytes {
		loc := metaPrefixToken.FindStringIndex(trimmed[consumed:])
		if loc == nil {
			break
		}
		end := consumed + loc[1]
		token := trimmed[consumed:end]
		switch {
		case strings.HasPrefix(token, "{{") || counterWordExpression.MatchString(token):
			counterEnd = end
		case isMetaSeparatorRun(token):
			lastSeparatorEnd = end
		}
		consumed = end
	}

	if counterEnd < 0 || lastSeparatorEnd <= counterEnd {
		return 0
	}
	return consumed
}

// stripLeadingMetaFromNode applies the glued meta prefix strip to the first
// non-empty text node in document order, so a dateline or hit counter that
// survived extraction cannot lead the stored body. The node is removed when
// nothing but the meta prefix remains.
func stripLeadingMetaFromNode(root *html.Node) {
	node := firstTextNode(root)
	if node == nil {
		return
	}
	stripped := stripLeadingMetaPrefix(node.Data)
	if strings.TrimSpace(stripped) == "" {
		if node.Parent != nil {
			node.Parent.RemoveChild(node)
		}
		return
	}
	node.Data = stripped
}

func firstTextNode(node *html.Node) *html.Node {
	if node.Type == html.TextNode && strings.TrimSpace(node.Data) != "" {
		return node
	}
	for child := node.FirstChild; child != nil; child = child.NextSibling {
		if found := firstTextNode(child); found != nil {
			return found
		}
	}
	return nil
}

// isMetaSeparatorRun reports whether a token is made up entirely of
// punctuation and whitespace, ignoring pure whitespace so a counter word
// followed only by spaces still counts as trailing rather than enclosed.
func isMetaSeparatorRun(token string) bool {
	if strings.TrimSpace(token) == "" {
		return false
	}
	for _, r := range token {
		switch {
		case r >= '0' && r <= '9':
			return false
		case isMetaPunctuation(r) || r == ' ' || r == '\t' || r == '\r' || r == '\n':
		default:
			return false
		}
	}
	return true
}

func isMetaPunctuation(r rune) bool {
	return strings.ContainsRune(metaPunctuationClass, r)
}

func isBoilerplateElement(node *html.Node) bool {
	if node.Type != html.ElementNode {
		return false
	}

	switch node.Data {
	case "script", "style", "noscript", "template", "nav", "footer", "aside", "form":
		return true
	}

	identity := strings.ToLower(attrValue(node, "id") + " " + attrValue(node, "class"))
	for _, token := range boilerplateTokens {
		if strings.Contains(identity, token) {
			return true
		}
	}

	return isStandaloneBoilerplate(nodeText(node))
}

func isStandaloneBoilerplate(text string) bool {
	text = NormalizeText(text)
	if feedAttributionExpression.MatchString(text) {
		return true
	}
	if clickBoilerplateExpression.MatchString(text) {
		return true
	}
	if viewCounterExpression.MatchString(text) {
		return true
	}
	if parenCreditExpression.MatchString(text) {
		return true
	}
	switch strings.ToLower(text) {
	case "..", "...", "…", "- ..", "views", "views -", "views:", "share", "share this article", "click here", "click here to read more", "read more":
		return true
	default:
		return false
	}
}

func removeDuplicateLeadTitle(root *html.Node, title string) {
	wanted := NormalizeText(title)
	if wanted == "" {
		return
	}
	if duplicate := findLeadTitle(root, wanted); duplicate != nil && duplicate.Parent != nil {
		duplicate.Parent.RemoveChild(duplicate)
	}
}

func findLeadTitle(node *html.Node, wanted string) *html.Node {
	for child := node.FirstChild; child != nil; child = child.NextSibling {
		if child.Type != html.ElementNode {
			continue
		}
		if child.Data == "img" {
			continue
		}
		if isContainerElement(child.Data) {
			if found := findLeadTitle(child, wanted); found != nil {
				return found
			}
			continue
		}
		if !isBlockElement(child.Data) {
			continue
		}
		text := NormalizeText(nodeText(child))
		if text == "" {
			continue
		}
		if text == wanted {
			return child
		}
		return nil
	}
	return nil
}

func isContainerElement(tag string) bool {
	switch tag {
	case "body", "div", "section", "article", "main":
		return true
	default:
		return false
	}
}

func isBlockElement(tag string) bool {
	switch tag {
	case "p", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "li", "pre":
		return true
	default:
		return false
	}
}

func findElementByID(node *html.Node, id string) *html.Node {
	if node.Type == html.ElementNode && attrValue(node, "id") == id {
		return node
	}
	for child := node.FirstChild; child != nil; child = child.NextSibling {
		if found := findElementByID(child, id); found != nil {
			return found
		}
	}
	return nil
}

func findElement(node *html.Node, name string) *html.Node {
	if node.Type == html.ElementNode && node.Data == name {
		return node
	}
	for child := node.FirstChild; child != nil; child = child.NextSibling {
		if found := findElement(child, name); found != nil {
			return found
		}
	}
	return nil
}

func attrValue(node *html.Node, key string) string {
	for _, attr := range node.Attr {
		if attr.Key == key {
			return attr.Val
		}
	}
	return ""
}

func setAttr(node *html.Node, key, value string) {
	for index := range node.Attr {
		if node.Attr[index].Key == key {
			node.Attr[index].Val = value
			return
		}
	}
	node.Attr = append(node.Attr, html.Attribute{Key: key, Val: value})
}

func nodeText(node *html.Node) string {
	if node.Type == html.TextNode {
		return node.Data
	}
	var builder strings.Builder
	for child := node.FirstChild; child != nil; child = child.NextSibling {
		builder.WriteString(nodeText(child))
		builder.WriteByte(' ')
	}
	return builder.String()
}
