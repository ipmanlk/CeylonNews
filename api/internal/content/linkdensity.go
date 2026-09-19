package content

import (
	"bytes"

	"golang.org/x/net/html"
)

// textWalker streams visible text from an HTML fragment and reports whether
// each run sits inside an anchor.
type textWalker struct{}

func newTextWalker() *textWalker { return &textWalker{} }

func (w *textWalker) walk(raw []byte, visit func(text string, inLink bool)) {
	tokenizer := html.NewTokenizer(bytes.NewReader(raw))
	linkDepth := 0

	for {
		switch tokenizer.Next() {
		case html.ErrorToken:
			return
		case html.StartTagToken:
			name, _ := tokenizer.TagName()
			if string(name) == "a" {
				linkDepth++
			}
		case html.EndTagToken:
			name, _ := tokenizer.TagName()
			if string(name) == "a" && linkDepth > 0 {
				linkDepth--
			}
		case html.TextToken:
			visit(string(tokenizer.Text()), linkDepth > 0)
		}
	}
}
