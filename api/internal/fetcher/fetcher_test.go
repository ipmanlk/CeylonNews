package fetcher

import (
	"bytes"
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/mmcdole/gofeed"
)

func TestFetcher_FetchHTML(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, "<html><body><h1>Hello</h1></body></html>")
	}))
	defer ts.Close()

	client := testClient(5 * time.Second)
	f := NewFetcher(client, nil)
	ctx := context.Background()

	body, err := f.FetchHTML(ctx, ts.URL, false)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Contains(body, []byte("<h1>Hello</h1>")) {
		t.Error("expected HTML content in response")
	}
}

func TestFetcher_FetchHTML_non200(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusNotFound)
		fmt.Fprint(w, "not found")
	}))
	defer ts.Close()

	client := testClient(5 * time.Second)
	f := NewFetcher(client, nil)
	ctx := context.Background()

	_, err := f.FetchHTML(ctx, ts.URL, false)
	if err == nil {
		t.Error("expected error for non-200 response")
	}
}

func TestFetcher_FetchHTML_emptyResponse(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
		// Write nothing — empty body
	}))
	defer ts.Close()

	client := testClient(5 * time.Second)
	f := NewFetcher(client, nil)
	ctx := context.Background()

	_, err := f.FetchHTML(ctx, ts.URL, false)
	if err == nil {
		t.Error("expected error for empty response body")
	}
}

func TestFetcher_FetchHTMLDoc(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, `<html><body><div id="content">Hello World</div></body></html>`)
	}))
	defer ts.Close()

	client := testClient(5 * time.Second)
	f := NewFetcher(client, nil)
	ctx := context.Background()

	doc, err := f.FetchHTMLDoc(ctx, ts.URL, false)
	if err != nil {
		t.Fatal(err)
	}

	text := doc.Find("#content").Text()
	if text != "Hello World" {
		t.Errorf("expected 'Hello World', got '%s'", text)
	}
}

func TestFetcher_ExtractLinks(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, `<!DOCTYPE html><html><body>
			<a href="https://example.com/link1">Link 1</a>
			<a href="https://example.com/link2">Link 2</a>
			<a href="https://example.com/link3">Link 3</a>
		</body></html>`)
	}))
	defer ts.Close()

	client := testClient(5 * time.Second)
	f := NewFetcher(client, nil)
	ctx := context.Background()

	doc, err := f.FetchHTMLDoc(ctx, ts.URL, false)
	if err != nil {
		t.Fatal(err)
	}

	links := f.ExtractLinks(doc, "a[href]")
	if len(links) != 3 {
		t.Errorf("expected 3 links, got %d", len(links))
	}

	expected := map[string]bool{
		"https://example.com/link1": false,
		"https://example.com/link2": false,
		"https://example.com/link3": false,
	}

	for _, link := range links {
		if _, ok := expected[link]; ok {
			expected[link] = true
		} else {
			t.Errorf("unexpected link: %s", link)
		}
	}

	for link, found := range expected {
		if !found {
			t.Errorf("expected link not found: %s", link)
		}
	}
}

func TestFetcher_ExtractLinks_emptySelector(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, `<html><body><a href="https://example.com/link">Link</a></body></html>`)
	}))
	defer ts.Close()

	client := testClient(5 * time.Second)
	f := NewFetcher(client, nil)
	ctx := context.Background()

	doc, err := f.FetchHTMLDoc(ctx, ts.URL, false)
	if err != nil {
		t.Fatal(err)
	}

	// Attempt to extract with a selector that doesn't match anything
	links := f.ExtractLinks(doc, ".nonexistent")
	if len(links) != 0 {
		t.Errorf("expected 0 links for non-matching selector, got %d", len(links))
	}
}

func TestFetcher_deduplicateRSSItems(t *testing.T) {
	t.Run("deduplicates by link", func(t *testing.T) {
		items := []*gofeed.Item{
			{Title: "Item 1", Link: "https://example.com/1"},
			{Title: "Item 2", Link: "https://example.com/1"}, // duplicate link
			{Title: "Item 3", Link: "https://example.com/2"},
		}

		result := deduplicateRSSItems(items, 0, "https://example.com/feed")
		if len(result) != 2 {
			t.Errorf("expected 2 items after dedup, got %d", len(result))
		}
	})

	t.Run("respects maxItems limit", func(t *testing.T) {
		items := []*gofeed.Item{
			{Title: "Item 1", Link: "https://example.com/1"},
			{Title: "Item 2", Link: "https://example.com/2"},
			{Title: "Item 3", Link: "https://example.com/3"},
			{Title: "Item 4", Link: "https://example.com/4"},
		}

		result := deduplicateRSSItems(items, 2, "https://example.com/feed")
		if len(result) != 2 {
			t.Errorf("expected 2 items with maxItems=2, got %d", len(result))
		}
	})

	t.Run("skips item with empty link", func(t *testing.T) {
		items := []*gofeed.Item{
			{Title: "Item 1", Link: ""},
			{Title: "Item 2", Link: "https://example.com/2"},
		}

		result := deduplicateRSSItems(items, 0, "https://example.com/feed")
		if len(result) != 1 {
			t.Errorf("expected 1 item after skipping empty link, got %d", len(result))
		}
		if len(result) > 0 && result[0].Title != "Item 2" {
			t.Errorf("expected Item 2 to remain, got %s", result[0].Title)
		}
	})

	t.Run("handles empty input", func(t *testing.T) {
		result := deduplicateRSSItems(nil, 0, "https://example.com/feed")
		if len(result) != 0 {
			t.Errorf("expected 0 items for nil input, got %d", len(result))
		}

		result = deduplicateRSSItems([]*gofeed.Item{}, 0, "https://example.com/feed")
		if len(result) != 0 {
			t.Errorf("expected 0 items for empty input, got %d", len(result))
		}
	})
}

func TestFetcher_ExtractArticle(t *testing.T) {
	const articleHTML = `<!DOCTYPE html><html><head><title>Test Article</title></head>
<body><article><h1>Test Article Title</h1>
<p>This is the first paragraph of the article body.</p>
<p>This is the second paragraph with more content.</p></article></body></html>`

	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, articleHTML)
	}))
	defer ts.Close()

	client := testClient(5 * time.Second)
	f := NewFetcher(client, nil)
	ctx := context.Background()

	article, err := f.ExtractArticle(ctx, ts.URL, "TestSource", false)
	if err != nil {
		t.Fatal(err)
	}

	if article.URL != ts.URL {
		t.Errorf("expected URL %q, got %q", ts.URL, article.URL)
	}
	if article.SourceID != "TestSource" {
		t.Errorf("expected SourceID 'TestSource', got %q", article.SourceID)
	}
	if article.Title == "" {
		t.Error("expected non-empty Title")
	}
	if article.ContentText == "" {
		t.Error("expected non-empty ContentText")
	}
	if !bytes.Contains([]byte(article.ContentText), []byte("first paragraph")) {
		t.Error("expected 'first paragraph' in ContentText")
	}
	if !bytes.Contains([]byte(article.ContentText), []byte("second paragraph")) {
		t.Error("expected 'second paragraph' in ContentText")
	}
}

func TestFetcher_FetchHTML_cancelledContext(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// Sleep briefly to allow context cancellation to take effect
		time.Sleep(100 * time.Millisecond)
		fmt.Fprint(w, "hello")
	}))
	defer ts.Close()

	client := testClient(5 * time.Second)
	f := NewFetcher(client, nil)

	ctx, cancel := context.WithCancel(context.Background())
	cancel() // Cancel immediately

	_, err := f.FetchHTML(ctx, ts.URL, false)
	if err == nil {
		t.Error("expected error for cancelled context")
	}
}

func TestFetcher_FetchHTMLDoc_emptyBody(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
		fmt.Fprint(w, "")
	}))
	defer ts.Close()

	client := testClient(5 * time.Second)
	f := NewFetcher(client, nil)
	ctx := context.Background()

	_, err := f.FetchHTMLDoc(ctx, ts.URL, false)
	if err == nil {
		t.Error("expected error for empty body")
	}
}

func TestFetcher_BrowserFetchWithoutClientFails(t *testing.T) {
	fetcher := NewFetcher(testClient(5*time.Second), nil)
	ctx := context.Background()

	if _, err := fetcher.FetchHTML(ctx, "https://example.com/story", true); err == nil {
		t.Error("expected an error for a browser fetch without a browser client")
	}
	if _, err := fetcher.FetchHTMLDoc(ctx, "https://example.com/story", true); err == nil {
		t.Error("expected an error for a browser document fetch without a browser client")
	}
}

func TestFetcher_FetchRSSWithBrowserWithoutClientFails(t *testing.T) {
	fetcher := NewFetcher(testClient(5*time.Second), nil)
	ctx := context.Background()

	if _, _, err := fetcher.FetchRSSWithBrowser(ctx, "https://example.com/feed", 5); err == nil {
		t.Error("expected an error for a browser feed fetch without a browser client")
	}
}
