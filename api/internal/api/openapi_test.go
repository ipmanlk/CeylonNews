package api

import (
	"os"
	"path/filepath"
	"testing"

	"gopkg.in/yaml.v3"
)

// TestOpenAPIDocumentsEveryV2Route is a drift guard: a v2 route cannot ship
// without a matching path in the checked-in contract.
func TestOpenAPIDocumentsEveryV2Route(t *testing.T) {
	path := filepath.Join("..", "..", "docs", "openapi-v2.yaml")
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("failed to read OpenAPI document: %v", err)
	}

	var document struct {
		OpenAPI string         `yaml:"openapi"`
		Paths   map[string]any `yaml:"paths"`
	}
	if err := yaml.Unmarshal(raw, &document); err != nil {
		t.Fatalf("failed to parse OpenAPI document: %v", err)
	}
	if document.OpenAPI == "" {
		t.Fatal("OpenAPI document is missing its version")
	}

	expected := []string{
		"/api/v2/articles",
		"/api/v2/articles/recent",
		"/api/v2/articles/{id}",
		"/api/v2/articles/{id}/related",
		"/api/v2/search",
		"/api/v2/sources",
		"/api/v2/health",
	}
	for _, route := range expected {
		if _, ok := document.Paths[route]; !ok {
			t.Errorf("OpenAPI document is missing %s", route)
		}
	}
}
