package content

import (
	"encoding/json"
	"strings"
	"testing"
)

// TestImageBlockMarshalsExplicitNulls locks the contract's nullable image
// fields: absent dimensions, caption and link are null rather than omitted.
func TestImageBlockMarshalsExplicitNulls(t *testing.T) {
	blocks, err := Convert(`<p>Lead</p><img src="https://example.com/a.jpg">`, fixtureBase)
	if err != nil {
		t.Fatalf("Convert failed: %v", err)
	}

	rendered := marshalBlocks(t, blocks)

	for _, want := range []string{`"href":null`, `"caption":null`, `"width":null`, `"height":null`, `"url":"https://example.com/a.jpg"`} {
		if !strings.Contains(rendered, want) {
			t.Errorf("expected %s in %s", want, rendered)
		}
	}
}

func TestParagraphBlockMarshalsSpansArray(t *testing.T) {
	blocks, err := Convert(`<p>Hello</p>`, fixtureBase)
	if err != nil {
		t.Fatalf("Convert failed: %v", err)
	}

	rendered := marshalBlocks(t, blocks)
	if !strings.Contains(rendered, `"spans":[{`) {
		t.Errorf("expected a spans array, got %s", rendered)
	}
	if strings.Contains(rendered, `"spans":null`) {
		t.Errorf("spans must never be null: %s", rendered)
	}
	if strings.Contains(rendered, `"level"`) {
		t.Errorf("paragraphs must not carry a heading level: %s", rendered)
	}
}

func TestDividerBlockMarshalsOnlyType(t *testing.T) {
	blocks, err := Convert(`<p>text</p><hr>`, fixtureBase)
	if err != nil {
		t.Fatalf("Convert failed: %v", err)
	}

	rendered := marshalBlocks(t, blocks)
	if !strings.Contains(rendered, `{"type":"divider"}`) {
		t.Errorf("unexpected divider shape: %s", rendered)
	}
}

func marshalBlocks(t *testing.T, blocks []Block) string {
	t.Helper()
	encoded, err := json.Marshal(blocks)
	if err != nil {
		t.Fatalf("failed to marshal blocks: %v", err)
	}
	return string(encoded)
}
