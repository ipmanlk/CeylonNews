package fetcher

import (
	"bytes"
	"strings"

	"ipmanlk/cnapi/internal/content"

	"github.com/PuerkitoBio/goquery"
	"github.com/markusmobius/go-trafilatura"
	"golang.org/x/net/html"
)

// videoMarker records one video iframe replaced by a marker paragraph before
// extraction. The map key is the canonical playback URL, which survives
// trafilatura's URL handling while query strings may not.
type videoMarker struct {
	canonical string
	src       string
	title     string
	tag       string
}

// videoMarkerText prefixes the marker paragraph so restore can recognise it.
// Restore removes the whole paragraph, so readers never see it.
const videoMarkerText = "Video: "

// extractPreservingVideo runs trafilatura over page HTML after swapping video
// iframes for marker paragraphs, then restores the videos in the extracted
// document. Pages without videos extract exactly as before.
func extractPreservingVideo(pageHTML []byte, opts trafilatura.Options) (*trafilatura.ExtractResult, error) {
	doc, err := goquery.NewDocumentFromReader(bytes.NewReader(pageHTML))
	if err != nil {
		return trafilatura.Extract(bytes.NewReader(pageHTML), opts)
	}
	swaps := swapVideoIframes(doc)
	if len(swaps) == 0 {
		return trafilatura.Extract(bytes.NewReader(pageHTML), opts)
	}
	rendered, err := doc.Html()
	if err != nil {
		return trafilatura.Extract(bytes.NewReader(pageHTML), opts)
	}
	result, err := trafilatura.Extract(strings.NewReader(rendered), opts)
	if err != nil {
		return nil, err
	}
	restoreVideoIframes(result.ContentNode, swaps)
	return result, nil
}

// swapVideoIframes replaces recognised video iframes in doc with marker
// paragraphs that trafilatura preserves, keeping each video's position in the
// article. The marker is plain prose rather than a bare link so the extractor
// does not discard it as navigation. The marker is hoisted past transparent
// wrappers, such as the figures WordPress wraps embeds in, because
// trafilatura cleans those elements. Anything the provider registry does not
// recognise, such as advertisement and tracker iframes, is left for
// trafilatura to drop.
func swapVideoIframes(doc *goquery.Document) map[string]videoMarker {
	swaps := map[string]videoMarker{}
	handled := map[*html.Node]bool{}
	swapNode := func(src, title string, node *html.Node) bool {
		embed, ok := content.ParseVideoEmbed(src)
		if !ok {
			return false
		}
		title = strings.TrimSpace(title)
		if title == "" {
			title = src
		}
		swaps[embed.URL] = videoMarker{canonical: embed.URL, src: src, title: title, tag: node.Data}

		paragraph := &html.Node{Type: html.ElementNode, Data: "p"}
		paragraph.AppendChild(&html.Node{Type: html.TextNode, Data: videoMarkerText + title + " " + src})

		anchorNode := hoistPastWrappers(node)
		if anchorNode.Parent == nil {
			delete(swaps, embed.URL)
			return false
		}
		anchorNode.Parent.InsertBefore(paragraph, anchorNode)
		node.Parent.RemoveChild(node)
		return true
	}
	doc.Find("iframe[src]").Each(func(_ int, s *goquery.Selection) {
		src, _ := s.Attr("src")
		swapNode(src, s.AttrOr("title", ""), s.Get(0))
	})
	doc.Find("video[src], video source[src]").Each(func(_ int, s *goquery.Selection) {
		src, _ := s.Attr("src")
		node := s.Get(0)
		if node.Data == "source" {
			node = node.Parent
			if node == nil || node.Data != "video" {
				return
			}
		}
		if handled[node] {
			return
		}
		if swapNode(src, "", node) {
			handled[node] = true
		}
	})
	return swaps
}

// hoistPastWrappers walks up from node past wrapper elements that carry no
// content of their own, so the marker lands beside the wrapper instead of
// inside an element trafilatura cleans. It stops at semantic containers and
// at any wrapper holding sibling content, keeping the marker adjacent to the
// video's original position.
func hoistPastWrappers(node *html.Node) *html.Node {
	target := node
	for parent := target.Parent; parent != nil; parent = target.Parent {
		if !isTransparentWrapper(parent, target) {
			break
		}
		target = parent
	}
	return target
}

func isTransparentWrapper(parent, target *html.Node) bool {
	if parent.Type != html.ElementNode {
		return false
	}
	switch parent.Data {
	case "figure", "div", "section":
	default:
		return false
	}
	for child := parent.FirstChild; child != nil; child = child.NextSibling {
		if child == target {
			continue
		}
		if child.Type == html.TextNode && strings.TrimSpace(child.Data) == "" {
			continue
		}
		if child.Type == html.CommentNode {
			continue
		}
		// A caption stays with its figure; only the marker moves out, so the
		// video keeps its position without losing the caption.
		if child.Type == html.ElementNode && child.Data == "figcaption" {
			continue
		}
		return false
	}
	return true
}

// restoreVideoIframes converts marker paragraphs back to video iframes in an
// extracted readable document. A paragraph only converts when its text names
// a swapped video, so genuine article prose is never touched. Each video
// converts once; later duplicates stay as text.
func restoreVideoIframes(root *html.Node, swaps map[string]videoMarker) {
	if root == nil || len(swaps) == 0 {
		return
	}
	restored := map[string]bool{}
	var walk func(node *html.Node)
	walk = func(node *html.Node) {
		for child := node.FirstChild; child != nil; {
			next := child.NextSibling
			if child.Type == html.ElementNode && child.Data == "p" {
				restoreMarkerParagraph(node, child, swaps, restored)
			}
			walk(child)
			child = next
		}
	}
	walk(root)
}

func restoreMarkerParagraph(parent, paragraph *html.Node, swaps map[string]videoMarker, restored map[string]bool) {
	text, hrefs := paragraphSignature(paragraph)
	if !strings.HasPrefix(text, videoMarkerText) {
		return
	}
	for canonical, marker := range swaps {
		if restored[canonical] {
			continue
		}
		if !strings.Contains(text, marker.src) || !strings.Contains(text, marker.title) {
			continue
		}
		if len(hrefs) > 0 && !hrefMatches(hrefs, canonical) {
			continue
		}
		restored[canonical] = true
		parent.InsertBefore(videoNode(marker), paragraph)
		parent.RemoveChild(paragraph)
		return
	}
}

// videoNode rebuilds the swapped element: provider iframes return as
// iframes, direct files as video elements for the block converter.
func videoNode(marker videoMarker) *html.Node {
	if marker.tag == "video" {
		return &html.Node{
			Type: html.ElementNode,
			Data: "video",
			Attr: []html.Attribute{{Key: "src", Val: marker.src}},
		}
	}
	return &html.Node{
		Type: html.ElementNode,
		Data: "iframe",
		Attr: []html.Attribute{
			{Key: "src", Val: marker.src},
			{Key: "title", Val: marker.title},
		},
	}
}

// paragraphSignature returns a paragraph's visible text with any link targets
// collected separately, so restore still recognises a marker the extractor
// partly linkified.
func paragraphSignature(paragraph *html.Node) (string, []string) {
	var text strings.Builder
	var hrefs []string
	var walk func(node *html.Node)
	walk = func(node *html.Node) {
		for child := node.FirstChild; child != nil; child = child.NextSibling {
			switch child.Type {
			case html.TextNode:
				text.WriteString(child.Data)
			case html.ElementNode:
				if child.Data == "a" {
					for _, attr := range child.Attr {
						if attr.Key == "href" {
							hrefs = append(hrefs, attr.Val)
						}
					}
				}
				walk(child)
			}
		}
	}
	walk(paragraph)
	return strings.TrimSpace(text.String()), hrefs
}

func hrefMatches(hrefs []string, canonical string) bool {
	for _, href := range hrefs {
		if embed, ok := content.ParseVideoEmbed(href); ok && embed.URL == canonical {
			return true
		}
	}
	return false
}
