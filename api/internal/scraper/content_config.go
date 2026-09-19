package scraper

// ContentConfig defines field-specific extraction selectors.
type ContentConfig struct {
	ScopeSelector string            `yaml:"scope_selector"`
	TitleSelector string            `yaml:"title_selector"`
	PruneSelector string            `yaml:"prune_selector"`
	Gate          ContentGateConfig `yaml:"gate"`
}

// ContentGateConfig tunes the content-quality gate for one source. An empty
// section uses the defaults with the gate enabled.
type ContentGateConfig struct {
	Disabled       bool    `yaml:"disabled"`
	MinTextLength  int     `yaml:"min_text_length"`
	MaxLinkDensity float64 `yaml:"max_link_density"`
}

// HasAny reports whether the gate section set any value.
func (g ContentGateConfig) HasAny() bool {
	return g.Disabled || g.MinTextLength > 0 || g.MaxLinkDensity > 0
}

// HasSelectors reports whether any extraction selector is configured.
func (c ContentConfig) HasSelectors() bool {
	return c.ScopeSelector != "" || c.TitleSelector != "" || c.PruneSelector != ""
}
