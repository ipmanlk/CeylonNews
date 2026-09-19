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
// extraction. The map key is the video ID, which survives trafilatura's URL
// handling while query strings may not.
type videoMarker struct {
	src   string
	title string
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
	doc.Find("iframe[src]").Each(func(_ int, s *goquery.Selection) {
		src, _ := s.Attr("src")
		id, ok := content.YouTubeVideoID(src)
		if !ok {
			return
		}
		title := strings.TrimSpace(s.AttrOr("title", ""))
		if title == "" {
			title = src
		}
		swaps[id] = videoMarker{src: src, title: title}

		paragraph := &html.Node{Type: html.ElementNode, Data: "p"}
		paragraph.AppendChild(&html.Node{Type: html.TextNode, Data: videoMarkerText + title + " " + src})

		node := s.Get(0)
		anchorNode := hoistPastWrappers(node)
		if anchorNode.Parent == nil {
			delete(swaps, id)
			return
		}
		anchorNode.Parent.InsertBefore(paragraph, anchorNode)
		node.Parent.RemoveChild(node)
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
	for id, marker := range swaps {
		if restored[id] {
			continue
		}
		if !strings.Contains(text, id) || !strings.Contains(text, marker.title) {
			continue
		}
		if len(hrefs) > 0 && !hrefMatches(hrefs, id) {
			continue
		}
		iframe := &html.Node{
			Type: html.ElementNode,
			Data: "iframe",
			Attr: []html.Attribute{
				{Key: "src", Val: marker.src},
				{Key: "title", Val: marker.title},
			},
		}
		parent.InsertBefore(iframe, paragraph)
		parent.RemoveChild(paragraph)
		restored[id] = true
		return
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

func hrefMatches(hrefs []string, id string) bool {
	for _, href := range hrefs {
		if videoID, ok := content.YouTubeVideoID(href); ok && videoID == id {
			return true
		}
	}
	return false
}
