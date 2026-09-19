// Package content converts scraped article HTML into the structured block
// model the apps render, and derives the plain-text projections used for
// search, excerpts and language detection.
package content

import (
	"encoding/json"
	"net/url"
	"strconv"
	"strings"
	"unicode/utf8"

	"github.com/microcosm-cc/bluemonday"
	"golang.org/x/net/html"
)

// BlocksVersion is the converter revision stored with every converted body.
// Rows whose stored version is older are rewritten by the content re-run
// command.
const BlocksVersion int64 = 1

// Block type names in the API contract.
const (
	TypeParagraph = "paragraph"
	TypeHeading   = "heading"
	TypeImage     = "image"
	TypeList      = "list"
	TypeQuote     = "quote"
	TypeTable     = "table"
	TypeDivider   = "divider"
	TypeEmbed     = "embed"
)

// Mark names in the API contract.
const (
	MarkBold          = "bold"
	MarkItalic        = "italic"
	MarkUnderline     = "underline"
	MarkStrikethrough = "strikethrough"
	MarkCode          = "code"
	MarkSuperscript   = "superscript"
	MarkSubscript     = "subscript"
)

// Limits protect the clients and the database from pathological pages. A body
// larger than this is truncated rather than rejected.
const (
	maxBlocks        = 20000
	maxDepth         = 32
	maxSpansPerBlock = 2000
	maxSpanText      = 20000
)

// Span is a run of text sharing the same inline formatting.
type Span struct {
	Text  string   `json:"text"`
	Marks []string `json:"marks"`
	Href  string   `json:"href,omitempty"`
}

// Block is one node of the structured body. Its JSON shape depends on Type, so
// it marshals through the type-specific form in MarshalJSON.
type Block struct {
	Type     string
	Level    int
	Spans    []Span
	URL      string
	Alt      string
	Width    *int
	Height   *int
	Caption  []Span
	Href     string
	Ordered  *bool
	Items    [][]Block
	Blocks   []Block
	Header   [][]Span
	Rows     [][][]Span
	Provider string
	Title    string
}

// MarshalJSON writes the fields the block's type actually uses. Paragraph and
// heading always carry a spans array; an image carries a null href and caption
// when it has none; a table may carry a null header.
func (b Block) MarshalJSON() ([]byte, error) {
	switch b.Type {
	case TypeParagraph:
		return json.Marshal(struct {
			Type  string `json:"type"`
			Spans []Span `json:"spans"`
		}{b.Type, spansOrEmpty(b.Spans)})
	case TypeHeading:
		return json.Marshal(struct {
			Type  string `json:"type"`
			Level int    `json:"level"`
			Spans []Span `json:"spans"`
		}{b.Type, b.Level, spansOrEmpty(b.Spans)})
	case TypeImage:
		return json.Marshal(struct {
			Type    string  `json:"type"`
			URL     string  `json:"url"`
			Alt     string  `json:"alt"`
			Width   *int    `json:"width"`
			Height  *int    `json:"height"`
			Caption []Span  `json:"caption"`
			Href    *string `json:"href"`
		}{b.Type, b.URL, b.Alt, b.Width, b.Height, spansOrNull(b.Caption), hrefOrNull(b.Href)})
	case TypeList:
		ordered := false
		if b.Ordered != nil {
			ordered = *b.Ordered
		}
		return json.Marshal(struct {
			Type    string    `json:"type"`
			Ordered bool      `json:"ordered"`
			Items   [][]Block `json:"items"`
		}{b.Type, ordered, blocksOrEmpty(b.Items)})
	case TypeQuote:
		return json.Marshal(struct {
			Type   string  `json:"type"`
			Blocks []Block `json:"blocks"`
		}{b.Type, blockListOrEmpty(b.Blocks)})
	case TypeTable:
		return json.Marshal(struct {
			Type   string     `json:"type"`
			Header [][]Span   `json:"header"`
			Rows   [][][]Span `json:"rows"`
		}{b.Type, b.Header, b.Rows})
	case TypeEmbed:
		return json.Marshal(struct {
			Type     string `json:"type"`
			Provider string `json:"provider"`
			URL      string `json:"url"`
			Title    string `json:"title"`
		}{b.Type, b.Provider, b.URL, b.Title})
	default:
		return json.Marshal(struct {
			Type string `json:"type"`
		}{b.Type})
	}
}

func spansOrEmpty(spans []Span) []Span {
	if spans == nil {
		return []Span{}
	}
	return spans
}

func spansOrNull(spans []Span) []Span {
	if len(spans) == 0 {
		return nil
	}
	return spans
}

func hrefOrNull(href string) *string {
	if href == "" {
		return nil
	}
	return &href
}

func blocksOrEmpty(items [][]Block) [][]Block {
	if items == nil {
		return [][]Block{}
	}
	return items
}

func blockListOrEmpty(items []Block) []Block {
	if items == nil {
		return []Block{}
	}
	return items
}

// sanitizer is the shared allow-list. It keeps the presentational and
// structural tags the article body uses and drops event handlers, scripts and
// any URL scheme other than http, https and mailto.
var sanitizer = buildSanitizer()

func buildSanitizer() *bluemonday.Policy {
	policy := bluemonday.NewPolicy()
	policy.AllowStandardURLs()
	policy.RequireNoFollowOnLinks(false)

	policy.AllowElements(
		"p", "br", "strong", "b", "em", "i", "u", "s", "del", "strike", "ins",
		"code", "pre", "sup", "sub", "mark", "small", "abbr", "cite", "time",
		"a", "img", "figure", "figcaption",
		"ul", "ol", "li",
		"blockquote",
		"table", "thead", "tbody", "tfoot", "tr", "th", "td", "caption",
		"hr", "h1", "h2", "h3", "h4", "h5", "h6",
		"div", "span", "section", "article", "main", "aside", "header", "footer",
		"iframe", "video", "source",
	)

	policy.AllowAttrs("href").OnElements("a")
	policy.AllowAttrs("src", "alt", "width", "height").OnElements("img")
	policy.AllowAttrs("src", "width", "height", "title").OnElements("iframe")
	policy.AllowAttrs("src", "poster").OnElements("video", "source")
	policy.AllowAttrs("colspan", "rowspan").OnElements("td", "th")
	policy.AllowAttrs("cite").OnElements("blockquote", "q")
	return policy
}

// Sanitize strips everything outside the body allow-list from raw HTML. The
// result is a fragment; a document wrapper is not added.
func Sanitize(rawHTML string) string {
	if strings.TrimSpace(rawHTML) == "" {
		return ""
	}
	return sanitizer.Sanitize(rawHTML)
}

// Convert sanitises raw article HTML and returns the structured body. The base
// URL resolves relative link and image targets. A parse failure returns a
// single error and no blocks.
func Convert(rawHTML, baseURL string) ([]Block, error) {
	safe := Sanitize(rawHTML)
	if strings.TrimSpace(safe) == "" {
		return []Block{}, nil
	}

	doc, err := html.Parse(strings.NewReader(safe))
	if err != nil {
		return nil, err
	}

	converter := &converter{baseURL: baseURL}
	body := findFirstElement(doc, "body")
	if body == nil {
		body = doc
	}
	blocks := converter.containerBlocks(childNodes(body), 0, nil, "")
	if blocks == nil {
		blocks = []Block{}
	}
	return blocks, nil
}

type converter struct {
	baseURL    string
	blockCount int
}

// containerBlocks walks a list of sibling nodes and returns the block-level
// result. Runs of inline nodes are flushed as paragraphs when a block element
// appears.
func (c *converter) containerBlocks(nodes []*html.Node, depth int, marks []string, href string) []Block {
	if depth > maxDepth {
		return nil
	}

	var out []Block
	var pending []Span

	flush := func() {
		if spans := finalizeSpans(pending); len(spans) > 0 {
			out = c.add(out, Block{Type: TypeParagraph, Spans: spans})
		}
		pending = nil
	}

	for _, node := range nodes {
		switch node.Type {
		case html.TextNode:
			if strings.TrimSpace(node.Data) == "" {
				continue
			}
			pending = appendSpan(pending, Span{Text: node.Data, Marks: cloneMarks(marks), Href: href})
		case html.ElementNode:
			switch {
			case node.Data == "br":
				pending = appendSpan(pending, Span{Text: " ", Marks: cloneMarks(marks), Href: href})
			case node.Data == "img":
				flush()
				if block, ok := c.imageBlock(node, href); ok {
					out = c.add(out, block)
				}
			case node.Data == "figure":
				flush()
				if block, ok := c.figureBlock(node, depth, marks, href); ok {
					out = c.add(out, block)
				}
			case node.Data == "table":
				flush()
				if block, ok := c.tableBlock(node, depth); ok {
					out = c.add(out, block)
				}
			case node.Data == "iframe":
				flush()
				if block, ok := embedBlock(node); ok {
					out = c.add(out, block)
				}
			case node.Data == "video":
				flush()
				if block, ok := videoBlock(node); ok {
					out = c.add(out, block)
				}
			case node.Data == "hr":
				flush()
				out = c.add(out, Block{Type: TypeDivider})
			case node.Data == "ul" || node.Data == "ol":
				flush()
				if block, ok := c.listBlock(node, depth, marks, href); ok {
					out = c.add(out, block)
				}
			case node.Data == "blockquote":
				flush()
				inner := c.containerBlocks(childNodes(node), depth+1, marks, href)
				out = c.add(out, Block{Type: TypeQuote, Blocks: inner})
			case node.Data == "p":
				flush()
				for _, block := range c.containerBlocks(childNodes(node), depth+1, marks, href) {
					out = c.add(out, block)
				}
			case isHeading(node.Data):
				flush()
				level, _ := strconv.Atoi(node.Data[1:])
				spans := finalizeSpans(c.inlineSpans(childNodes(node), depth+1, marks, href))
				if len(spans) > 0 {
					out = c.add(out, Block{Type: TypeHeading, Level: level, Spans: spans})
				}
			case isInline(node.Data):
				for _, span := range c.inlineSpans(childNodes(node), depth+1, addMark(marks, markFor(node.Data)), hrefFor(node.Data, c.baseURL, href, node)) {
					pending = appendSpan(pending, span)
				}
			default:
				flush()
				for _, block := range c.containerBlocks(childNodes(node), depth+1, marks, href) {
					out = c.add(out, block)
				}
			}
		}
	}
	flush()
	return out
}

// inlineSpans walks an inline subtree and returns its spans with the current
// formatting and link context applied.
func (c *converter) inlineSpans(nodes []*html.Node, depth int, marks []string, href string) []Span {
	if depth > maxDepth {
		return nil
	}

	var spans []Span
	for _, node := range nodes {
		switch node.Type {
		case html.TextNode:
			if node.Data == "" {
				continue
			}
			spans = appendSpan(spans, Span{Text: node.Data, Marks: cloneMarks(marks), Href: href})
		case html.ElementNode:
			switch {
			case node.Data == "br":
				spans = appendSpan(spans, Span{Text: " ", Marks: cloneMarks(marks), Href: href})
			case node.Data == "img":
				// Inline images are emitted as their own block; the containing
				// paragraph keeps the surrounding text.
			default:
				nextMarks := addMark(marks, markFor(node.Data))
				nextHref := hrefFor(node.Data, c.baseURL, href, node)
				spans = append(spans, c.inlineSpans(childNodes(node), depth+1, nextMarks, nextHref)...)
			}
		}
	}
	return spans
}

// listBlock converts an ordered or unordered list. Each item may contain
// paragraphs, images and nested lists.
func (c *converter) listBlock(node *html.Node, depth int, marks []string, href string) (Block, bool) {
	if depth > maxDepth {
		return Block{}, false
	}

	ordered := node.Data == "ol"
	items := make([][]Block, 0)
	for child := node.FirstChild; child != nil; child = child.NextSibling {
		if child.Type != html.ElementNode || child.Data != "li" {
			continue
		}
		item := c.containerBlocks(childNodes(child), depth+1, marks, href)
		if len(item) == 0 {
			continue
		}
		items = append(items, item)
	}
	if len(items) == 0 {
		return Block{}, false
	}
	return Block{Type: TypeList, Ordered: &ordered, Items: items}, true
}

// tableBlock converts a table's header and body rows into spans per cell.
func (c *converter) tableBlock(node *html.Node, depth int) (Block, bool) {
	if depth > maxDepth {
		return Block{}, false
	}

	var header [][]Span
	rows := make([][][]Span, 0)

	if thead := findFirstElement(node, "thead"); thead != nil {
		for row := thead.FirstChild; row != nil; row = row.NextSibling {
			if row.Type != html.ElementNode || row.Data != "tr" {
				continue
			}
			if len(header) == 0 {
				header = c.cells(row)
			}
			break
		}
	}

	for _, row := range collectElements(node, "tr") {
		if isInsideElement(row, "thead") {
			continue
		}
		cells := c.cells(row)
		if len(cells) > 0 {
			rows = append(rows, cells)
		}
	}

	if len(header) == 0 && len(rows) > 0 && rowHasHeaderCells(node) {
		header = rows[0]
		rows = rows[1:]
	}

	if len(header) == 0 && len(rows) == 0 {
		return Block{}, false
	}
	return Block{Type: TypeTable, Header: header, Rows: rows}, true
}

func (c *converter) cells(row *html.Node) [][]Span {
	cells := make([][]Span, 0)
	for cell := row.FirstChild; cell != nil; cell = cell.NextSibling {
		if cell.Type != html.ElementNode || (cell.Data != "td" && cell.Data != "th") {
			continue
		}
		spans := finalizeSpans(c.inlineSpans(childNodes(cell), 0, nil, ""))
		cells = append(cells, spans)
	}
	return cells
}

// figureBlock turns a figure into an image block with its figcaption as the
// caption.
func (c *converter) figureBlock(node *html.Node, depth int, marks []string, href string) (Block, bool) {
	if depth > maxDepth {
		return Block{}, false
	}

	img := findFirstElement(node, "img")
	if img == nil {
		return Block{}, false
	}
	block, ok := c.imageBlock(img, href)
	if !ok {
		return Block{}, false
	}

	if caption := findFirstElement(node, "figcaption"); caption != nil {
		block.Caption = finalizeSpans(c.inlineSpans(childNodes(caption), depth+1, marks, href))
	}
	return block, true
}

// imageBlock builds an image block from an img element. A wrapping anchor
// becomes the block's href. Images with a non-http(s) source are dropped.
func (c *converter) imageBlock(node *html.Node, inheritedHref string) (Block, bool) {
	src := resolveImageURL(c.baseURL, attr(node, "src"))
	if src == "" {
		return Block{}, false
	}

	block := Block{Type: TypeImage, URL: src, Alt: attr(node, "alt")}
	block.Width = positiveInt(attr(node, "width"))
	block.Height = positiveInt(attr(node, "height"))
	if href := resolveLink(c.baseURL, inheritedHref); href != "" {
		block.Href = href
	}
	return block, true
}

// embedBlock recognises a video iframe and returns an embed block. Anything
// else, such as advertisement iframes, is dropped.
func embedBlock(node *html.Node) (Block, bool) {
	src := strings.TrimSpace(attr(node, "src"))
	embed, ok := ParseVideoEmbed(src)
	if !ok {
		return Block{}, false
	}
	return Block{Type: TypeEmbed, Provider: string(embed.Provider), URL: embed.URL, Title: attr(node, "title")}, true
}

// videoBlock recognises a direct media file in a video element and returns an
// embed block for the inline player. Every source child is tried in order, so
// a fallback file still plays when the first source is not video.
func videoBlock(node *html.Node) (Block, bool) {
	if block, ok := directEmbed(attr(node, "src")); ok {
		return block, true
	}
	for child := node.FirstChild; child != nil; child = child.NextSibling {
		if child.Type == html.ElementNode && child.Data == "source" {
			if block, ok := directEmbed(attr(child, "src")); ok {
				return block, true
			}
		}
	}
	return Block{}, false
}

// directEmbed returns an embed block when raw points at a media file the app
// plays inline.
func directEmbed(raw string) (Block, bool) {
	embed, ok := ParseVideoEmbed(strings.TrimSpace(raw))
	if !ok || !embed.Direct() {
		return Block{}, false
	}
	return Block{Type: TypeEmbed, URL: embed.URL}, true
}

// add appends a block while enforcing the total block cap.
func (c *converter) add(blocks []Block, block Block) []Block {
	if c.blockCount >= maxBlocks {
		return blocks
	}
	c.blockCount++
	return append(blocks, block)
}

// appendSpan adds a span while enforcing the per-block span and text caps.
func appendSpan(spans []Span, span Span) []Span {
	if len(spans) >= maxSpansPerBlock {
		return spans
	}
	if utf8.RuneCountInString(span.Text) > maxSpanText {
		runes := []rune(span.Text)
		span.Text = string(runes[:maxSpanText])
	}
	return append(spans, span)
}

// finalizeSpans collapses whitespace, drops empty runs and trims the paragraph
// edges.
func finalizeSpans(spans []Span) []Span {
	out := make([]Span, 0, len(spans))
	for _, span := range spans {
		span.Text = collapseWhitespace(span.Text)
		if span.Text == "" {
			continue
		}
		if span.Marks == nil {
			span.Marks = []string{}
		}
		out = append(out, span)
	}
	if len(out) == 0 {
		return nil
	}
	out[0].Text = strings.TrimLeft(out[0].Text, " ")
	last := len(out) - 1
	out[last].Text = strings.TrimRight(out[last].Text, " ")
	if out[0].Text == "" {
		out = out[1:]
	}
	if len(out) == 0 {
		return nil
	}
	if out[len(out)-1].Text == "" {
		out = out[:len(out)-1]
	}
	return out
}

// collapseWhitespace turns every run of unicode whitespace into a single
// space.
func collapseWhitespace(s string) string {
	if s == "" {
		return ""
	}
	var builder strings.Builder
	builder.Grow(len(s))
	space := false
	for _, r := range s {
		if r == ' ' || r == '\t' || r == '\n' || r == '\r' || r == '\f' || r == '\v' || r == '\u00a0' {
			if !space {
				builder.WriteByte(' ')
				space = true
			}
			continue
		}
		builder.WriteRune(r)
		space = false
	}
	return builder.String()
}

func isHeading(tag string) bool {
	return len(tag) == 2 && tag[0] == 'h' && tag[1] >= '1' && tag[1] <= '6'
}

// inlineTags are the elements whose content stays inline with the surrounding
// text rather than starting a new block.
var inlineTags = map[string]bool{
	"a": true, "span": true, "strong": true, "b": true, "em": true, "i": true,
	"u": true, "s": true, "del": true, "strike": true, "ins": true, "code": true,
	"pre": true, "sup": true, "sub": true, "mark": true, "small": true,
	"abbr": true, "cite": true, "time": true, "q": true,
}

func isInline(tag string) bool {
	return inlineTags[tag]
}

// markFor maps a tag to the inline mark it adds, or an empty string.
func markFor(tag string) string {
	switch tag {
	case "strong", "b":
		return MarkBold
	case "em", "i":
		return MarkItalic
	case "u":
		return MarkUnderline
	case "s", "del", "strike":
		return MarkStrikethrough
	case "code", "pre":
		return MarkCode
	case "sup":
		return MarkSuperscript
	case "sub":
		return MarkSubscript
	default:
		return ""
	}
}

// hrefFor returns the link target a tag establishes, keeping an inherited link
// when the tag is not an anchor. Anchor links must resolve to a supported
// scheme.
func hrefFor(tag, baseURL, inherited string, node *html.Node) string {
	if tag != "a" {
		return inherited
	}
	if href := resolveLink(baseURL, attr(node, "href")); href != "" {
		return href
	}
	return inherited
}

// addMark appends a mark without duplicating it or using an empty mark.
func addMark(marks []string, mark string) []string {
	if mark == "" {
		return marks
	}
	for _, existing := range marks {
		if existing == mark {
			return marks
		}
	}
	next := make([]string, len(marks), len(marks)+1)
	copy(next, marks)
	return append(next, mark)
}

func cloneMarks(marks []string) []string {
	if len(marks) == 0 {
		return []string{}
	}
	clone := make([]string, len(marks))
	copy(clone, marks)
	return clone
}

// resolveLink resolves a link target against the article URL and keeps only the
// schemes the apps can open.
func resolveLink(baseURL, raw string) string {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return ""
	}
	resolved := raw
	if base, err := url.Parse(baseURL); err == nil {
		if reference, err := url.Parse(raw); err == nil {
			resolved = base.ResolveReference(reference).String()
		}
	}
	parsed, err := url.Parse(resolved)
	if err != nil {
		return ""
	}
	resolved = CleanLink(resolved)
	switch strings.ToLower(parsed.Scheme) {
	case "http", "https", "mailto":
		return resolved
	default:
		return ""
	}
}

// resolveImageURL resolves an image source and keeps only http(s) targets.
func resolveImageURL(baseURL, raw string) string {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return ""
	}
	if strings.HasPrefix(strings.ToLower(raw), "data:image/") {
		return raw
	}
	resolved := raw
	if base, err := url.Parse(baseURL); err == nil {
		if reference, err := url.Parse(raw); err == nil {
			resolved = base.ResolveReference(reference).String()
		}
	}
	parsed, err := url.Parse(resolved)
	if err != nil {
		return ""
	}
	switch strings.ToLower(parsed.Scheme) {
	case "http", "https":
		return resolved
	default:
		return ""
	}
}

func positiveInt(raw string) *int {
	value, err := strconv.Atoi(strings.TrimSpace(raw))
	if err != nil || value <= 0 {
		return nil
	}
	return &value
}

func attr(node *html.Node, name string) string {
	for _, attribute := range node.Attr {
		if strings.EqualFold(attribute.Key, name) {
			return attribute.Val
		}
	}
	return ""
}

// childNodes collects an element's direct children into a slice.
func childNodes(node *html.Node) []*html.Node {
	var children []*html.Node
	for child := node.FirstChild; child != nil; child = child.NextSibling {
		children = append(children, child)
	}
	return children
}

func findFirstElement(node *html.Node, tag string) *html.Node {
	if node.Type == html.ElementNode && node.Data == tag {
		return node
	}
	for child := node.FirstChild; child != nil; child = child.NextSibling {
		if found := findFirstElement(child, tag); found != nil {
			return found
		}
	}
	return nil
}

// collectElements returns every descendant (and the node itself) with the given
// tag, in document order.
func collectElements(node *html.Node, tag string) []*html.Node {
	var found []*html.Node
	if node.Type == html.ElementNode && node.Data == tag {
		found = append(found, node)
	}
	for child := node.FirstChild; child != nil; child = child.NextSibling {
		found = append(found, collectElements(child, tag)...)
	}
	return found
}

func isInsideElement(node *html.Node, tag string) bool {
	for parent := node.Parent; parent != nil; parent = parent.Parent {
		if parent.Type == html.ElementNode && parent.Data == tag {
			return true
		}
	}
	return false
}

func rowHasHeaderCells(table *html.Node) bool {
	for row := table.FirstChild; row != nil; row = row.NextSibling {
		if row.Type != html.ElementNode || row.Data != "tr" {
			continue
		}
		for cell := row.FirstChild; cell != nil; cell = cell.NextSibling {
			if cell.Type == html.ElementNode && cell.Data == "th" {
				return true
			}
		}
		return false
	}
	return false
}
