// Package scraper loads and validates source YAML configurations and provides
// the Scraper interface and Registry. Sub-packages handle extraction, validation,
// and transformation of scraped articles.
package scraper

import (
	"context"
	"fmt"
	"net/url"

	"ipmanlk/cnapi/internal/model"
)

type Scraper interface {
	// ID returns the unique source identifier (e.g. "bbc", "daily-mirror").
	ID() string

	// Name returns the human-readable source display name (e.g. "BBC", "Daily Mirror").
	Name() string

	// Languages returns the language codes this scraper can produce articles for.
	Languages() []model.Language

	// Scrape fetches and extracts articles for the given language.
	Scrape(ctx context.Context, language model.Language) ([]model.ScrapedArticle, error)

	// UsesBrowser reports whether scraping this language requires the headless
	// browser (used to fan tasks into the right worker pool).
	UsesBrowser(language model.Language) bool
}

type Registry struct {
	scrapers []Scraper
	idToName map[string]string
	metadata []model.SourceMetadata
}

// NewRegistry loads every source config from sourcesPath and returns a Registry
// of scrapers, each sharing the given page fetcher.
func NewRegistry(f PageFetcher, sourcesPath string) (*Registry, error) {
	configs, err := LoadConfigs(sourcesPath)
	if err != nil {
		return nil, fmt.Errorf("failed to load source configs: %w", err)
	}

	scrapers := make([]Scraper, 0, len(configs))
	idToName := make(map[string]string, len(configs))
	metadata := make([]model.SourceMetadata, 0, len(configs))
	for _, cfg := range configs {
		scrapers = append(scrapers, NewSource(cfg, f))
		idToName[cfg.ID] = cfg.Name
		metadata = append(metadata, model.SourceMetadata{
			ID:        cfg.ID,
			Name:      cfg.Name,
			Homepage:  homepageFor(cfg),
			Languages: configuredLanguages(cfg),
		})
	}

	return &Registry{scrapers: scrapers, idToName: idToName, metadata: metadata}, nil
}

// GetScrapers returns all registered scrapers.
func (r *Registry) GetScrapers() []Scraper {
	return r.scrapers
}

// GetSourceNameByID returns the display name for a source ID.
func (r *Registry) GetSourceNameByID(id string) (string, bool) {
	name, exists := r.idToName[id]
	return name, exists
}

// AllSources returns the configured identity of every source.
func (r *Registry) AllSources() []model.SourceMetadata {
	return r.metadata
}

// configuredLanguages lists the languages a source is configured for.
func configuredLanguages(cfg Config) []string {
	languages := make([]string, 0, len(cfg.Languages))
	for _, lang := range cfg.Languages {
		if lang.Language != "" {
			languages = append(languages, lang.Language)
		}
	}
	return languages
}

// homepageFor returns the configured homepage, falling back to the origin of
// the first discovery URL so every source has a stable link.
func homepageFor(cfg Config) string {
	if cfg.Homepage != "" {
		return cfg.Homepage
	}
	for _, lang := range cfg.Languages {
		if lang.Discovery.URL == "" {
			continue
		}
		if parsed, err := url.Parse(lang.Discovery.URL); err == nil && parsed.Host != "" {
			return parsed.Scheme + "://" + parsed.Host
		}
	}
	return ""
}
