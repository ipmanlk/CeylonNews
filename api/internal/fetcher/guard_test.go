package fetcher

import (
	"context"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

// testClient builds a client that may reach the loopback servers the tests
// start. Production clients refuse non-public addresses.
func testClient(timeout time.Duration) *HTTPClient {
	return NewHTTPClientWithOptions(HTTPClientOptions{
		Timeout:               timeout,
		AllowPrivateAddresses: true,
	})
}

func TestCheckPublicHostRefusesNonPublicAddresses(t *testing.T) {
	refused := []string{
		"127.0.0.1",
		"::1",
		"10.0.0.1",
		"192.168.1.1",
		"172.16.0.1",
		"169.254.169.254",
		"0.0.0.0",
	}
	for _, host := range refused {
		if err := checkPublicHost(context.Background(), host); err == nil {
			t.Errorf("expected %s to be refused", host)
		}
	}

	if err := checkPublicHost(context.Background(), "8.8.8.8"); err != nil {
		t.Errorf("expected a public address to be allowed: %v", err)
	}
}

func TestResolvePublicHostReturnsTheCheckedAddress(t *testing.T) {
	addresses, err := resolvePublicHost(context.Background(), "8.8.8.8")
	if err != nil {
		t.Fatalf("expected a public literal to resolve: %v", err)
	}
	if len(addresses) != 1 || addresses[0].String() != "8.8.8.8" {
		t.Fatalf("expected the literal address, got %v", addresses)
	}

	if _, err := resolvePublicHost(context.Background(), "127.0.0.1"); err == nil {
		t.Fatal("expected a loopback literal to be refused")
	}
}

func TestCheckPublicURLRefusesNonHttpScheme(t *testing.T) {
	if err := checkPublicURL(context.Background(), "file:///etc/passwd", false); err == nil {
		t.Fatal("expected a non-http scheme to be refused")
	}
	if err := checkPublicURL(context.Background(), "https://example.com/story", false); err != nil {
		t.Fatalf("expected an https url to be allowed: %v", err)
	}
}

func TestHTTPClientRefusesLoopbackByDefault(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/html")
		_, _ = w.Write([]byte("<html><body>secret</body></html>"))
	}))
	defer server.Close()

	client := NewHTTPClientWithOptions(HTTPClientOptions{
		Timeout: 2 * time.Second,
		Retry:   RetryPolicy{MaxAttempts: 1},
	})

	if _, err := client.FetchHTML(context.Background(), server.URL); err == nil {
		t.Fatal("expected a loopback fetch to be refused")
	}
}
