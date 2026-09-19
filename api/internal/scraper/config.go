package scraper

import (
	"fmt"
	"os"
	"regexp"
	"strings"
	"time"

	"ipmanlk/cnapi/internal/model"

	"gopkg.in/yaml.v3"
)

// Kebab-case validation regex: starts with letter, followed by letters/numbers/hyphens
// No consecutive hyphens, no leading/trailing hyphens
var kebabCaseRegex = regexp.MustCompile(`^[a-z][a-z0-9]*(-[a-z0-9]+)*$`)

var knownURLRuleTypes = map[string]bool{
	"filter_prefix":       true,
	"filter_not_prefix":   true,
	"filter_contains":     true,
	"filter_not_contains": true,
	"filter_regex":        true,
	"prepend":             true,
	"append":              true,
	"regex_replace":       true,
	"normalize":           true,
}

var knownValidationRuleTypes = map[string]bool{
	"contains":     true,
	"not_contains": true,
	"regex":        true,
	"equals":       true,
	"not_equals":   true,
	"min_length":   true,
	"max_length":   true,
}

var knownValidationFields = map[string]bool{
	"title": true,
	"body":  true,
	"any":   true,
}

var knownNormalizeOps = map[string]bool{
	"trim":                    true,
	"collapse_spaces":         true,
	"collapse_newlines":       true,
	"remove_empty_paragraphs": true,
	"decode_html_entities":    true,
}

// ValidateSourceID checks if the source ID follows kebab-case format
func ValidateSourceID(id string) error {
	if id == "" {
		return fmt.Errorf("source id is required")
	}

	if !kebabCaseRegex.MatchString(id) {
		return fmt.Errorf("source id %q must be kebab-case: lowercase letters, numbers, and single hyphens only; must start with a letter", id)
	}

	return nil
}

// URLRule represents a single URL transformation rule
// Fields used per rule type:
//
//	Value     - filter_prefix, filter_not_prefix, filter_contains, filter_not_contains,
//	            filter_regex, prepend, append
//	Pattern   - regex_replace
//	Replacement - regex_replace
type URLRule struct {
	Type        string `yaml:"type"`
	Value       string `yaml:"value"`
	Pattern     string `yaml:"pattern"`
	Replacement string `yaml:"replacement"`
	Condition   string `yaml:"condition"`
}

// HTMLDiscoveryConfig holds HTML-specific discovery settings
type HTMLDiscoveryConfig struct {
	LinkSelectors []string  `yaml:"link_selectors"`
	URLRules      []URLRule `yaml:"url_rules"`
}

// DiscoveryConfig defines how to discover article URLs
type DiscoveryConfig struct {
	Type    string              `yaml:"type"`
	URL     string              `yaml:"url"`
	Browser bool                `yaml:"browser"`
	HTML    HTMLDiscoveryConfig `yaml:"html"`
}

// ExtractionConfig defines how to extract article content
type ExtractionConfig struct {
	Browser bool          `yaml:"browser"`
	Content ContentConfig `yaml:"content"`
}

// ValidationRule defines a single validation check
type ValidationRule struct {
	Field         string `yaml:"field"`
	Type          string `yaml:"type"`
	Value         string `yaml:"value"`
	Pattern       string `yaml:"pattern"`
	CaseSensitive bool   `yaml:"case_sensitive"`
}

// ValidationConfig holds all validation rules
type ValidationConfig struct {
	Skip    []ValidationRule `yaml:"skip"`
	Require []ValidationRule `yaml:"require"`
}

// ReplaceRule defines a text replacement operation
type ReplaceRule struct {
	Field         string `yaml:"field"`
	Pattern       string `yaml:"pattern"`
	Replacement   string `yaml:"replacement"`
	Regex         bool   `yaml:"regex"`
	CaseSensitive bool   `yaml:"case_sensitive"`
}

// NormalizeConfig defines normalization operations per field
type NormalizeConfig struct {
	Title []string `yaml:"title"`
	Body  []string `yaml:"body"`
}

// TransformationConfig holds all transformation rules
type TransformationConfig struct {
	Replace   []ReplaceRule   `yaml:"replace"`
	Normalize NormalizeConfig `yaml:"normalize"`
}

// LanguageConfig defines a complete pipeline for one language
type LanguageConfig struct {
	Language       string               `yaml:"language"`
	MaxItems       int                  `yaml:"max_items"`
	Discovery      DiscoveryConfig      `yaml:"discovery"`
	Extraction     ExtractionConfig     `yaml:"extraction"`
	Validation     ValidationConfig     `yaml:"validation"`
	Transformation TransformationConfig `yaml:"transformation"`
}

// Config is the root configuration structure
type Config struct {
	ID        string           `yaml:"id"`
	Name      string           `yaml:"name"`
	Homepage  string           `yaml:"homepage"`
	Robots    RobotsConfig     `yaml:"robots"`
	Languages []LanguageConfig `yaml:"languages"`
}

// RobotsConfig controls how the crawler treats robots.txt for one source. The
// disabled flag is for a source whose owner has granted explicit permission to
// crawl; the delay overrides whatever robots.txt asks for.
type RobotsConfig struct {
	Disabled   bool   `yaml:"disabled"`
	CrawlDelay string `yaml:"crawl_delay"`
}

// CrawlDelay parses the configured crawl delay, returning zero when unset.
func (c Config) CrawlDelay() time.Duration {
	if c.Robots.CrawlDelay == "" {
		return 0
	}
	delay, err := time.ParseDuration(c.Robots.CrawlDelay)
	if err != nil {
		return 0
	}
	return delay
}

// Validate checks the discovery configuration.
func (d *DiscoveryConfig) Validate() error {
	var errs []string

	if d.Type != "rss" && d.Type != "html" {
		errs = append(errs, fmt.Sprintf("discovery.type must be 'rss' or 'html', got %q", d.Type))
	}

	if d.URL == "" {
		errs = append(errs, "discovery.url is required")
	}

	if d.Type == "html" && len(d.HTML.LinkSelectors) == 0 {
		errs = append(errs, "html.link_selectors is required when discovery.type is 'html'")
	}

	for ri, rule := range d.HTML.URLRules {
		if !knownURLRuleTypes[rule.Type] {
			errs = append(errs, fmt.Sprintf("html.url_rules[%d]: unknown url rule type %q", ri, rule.Type))
		}
		if rule.Type == "filter_regex" && rule.Value != "" {
			if _, err := regexp.Compile(rule.Value); err != nil {
				errs = append(errs, fmt.Sprintf("html.url_rules[%d]: invalid regex pattern %q: %v", ri, rule.Value, err))
			}
		}
		if rule.Type == "regex_replace" && rule.Pattern != "" {
			if _, err := regexp.Compile(rule.Pattern); err != nil {
				errs = append(errs, fmt.Sprintf("html.url_rules[%d]: invalid regex pattern %q: %v", ri, rule.Pattern, err))
			}
		}
	}

	if len(errs) == 0 {
		return nil
	}
	return fmt.Errorf("%s", strings.Join(errs, "\n"))
}

// Validate checks the validation configuration.
func (v *ValidationConfig) Validate() error {
	var errs []string

	for _, vl := range []struct {
		rules []ValidationRule
		name  string
	}{
		{v.Skip, "validation.skip"},
		{v.Require, "validation.require"},
	} {
		for vi, rule := range vl.rules {
			rulePrefix := fmt.Sprintf("%s[%d]", vl.name, vi)
			if !knownValidationRuleTypes[rule.Type] {
				errs = append(errs, fmt.Sprintf("%s: unknown validation rule type %q", rulePrefix, rule.Type))
			}
			if rule.Field != "" && !knownValidationFields[rule.Field] {
				errs = append(errs, fmt.Sprintf("%s: unknown validation field %q", rulePrefix, rule.Field))
			}
			if rule.Type == "regex" && rule.Pattern != "" {
				if _, err := regexp.Compile(rule.Pattern); err != nil {
					errs = append(errs, fmt.Sprintf("%s: invalid regex pattern %q: %v", rulePrefix, rule.Pattern, err))
				}
			}
		}
	}

	if len(errs) == 0 {
		return nil
	}
	return fmt.Errorf("%s", strings.Join(errs, "\n"))
}

// Validate checks the transformation configuration.
func (t *TransformationConfig) Validate() error {
	var errs []string

	for ri, rule := range t.Replace {
		if rule.Regex && rule.Pattern != "" {
			if _, err := regexp.Compile(rule.Pattern); err != nil {
				errs = append(errs, fmt.Sprintf("transformation.replace[%d]: invalid regex pattern %q: %v", ri, rule.Pattern, err))
			}
		}
	}

	for _, field := range []struct {
		ops  []string
		name string
	}{
		{t.Normalize.Title, "normalize.title"},
		{t.Normalize.Body, "normalize.body"},
	} {
		for oi, op := range field.ops {
			if !knownNormalizeOps[op] {
				errs = append(errs, fmt.Sprintf("%s[%d]: unknown normalize operation %q", field.name, oi, op))
			}
		}
	}

	if len(errs) == 0 {
		return nil
	}
	return fmt.Errorf("%s", strings.Join(errs, "\n"))
}

// Validate checks the language configuration.
func (l *LanguageConfig) Validate() error {
	var errs []string

	// Language code validation
	if l.Language == "" {
		errs = append(errs, "language is required")
	} else if !model.IsValidLanguage(l.Language) {
		errs = append(errs, fmt.Sprintf("language %q must be one of: en, si, ta", l.Language))
	}

	// Max items validation
	if l.MaxItems <= 0 {
		errs = append(errs, "max_items must be > 0")
	}

	// Delegate to sub-config validators
	if err := l.Discovery.Validate(); err != nil {
		errs = append(errs, err.Error())
	}

	if err := l.Validation.Validate(); err != nil {
		errs = append(errs, err.Error())
	}

	if err := l.Transformation.Validate(); err != nil {
		errs = append(errs, err.Error())
	}

	if len(errs) == 0 {
		return nil
	}
	return fmt.Errorf("%s", strings.Join(errs, "\n"))
}

// Validate checks if the configuration is valid and returns all errors at once.
func (c *Config) Validate() error {
	var errs []string

	if err := ValidateSourceID(c.ID); err != nil {
		errs = append(errs, err.Error())
	}

	if c.Name == "" {
		errs = append(errs, "source name is required")
	}

	if c.Robots.CrawlDelay != "" {
		if _, err := time.ParseDuration(c.Robots.CrawlDelay); err != nil {
			errs = append(errs, fmt.Sprintf("robots.crawl_delay %q is not a duration: %v", c.Robots.CrawlDelay, err))
		}
	}

	if len(c.Languages) == 0 {
		errs = append(errs, "at least one language configuration is required")
	} else {
		seenLangs := make(map[string]int)
		for li, lang := range c.Languages {
			langPrefix := fmt.Sprintf("languages[%d]", li)

			// Duplicate language detection (cross-language state, must stay in Config)
			if lang.Language != "" {
				if prevIdx, exists := seenLangs[lang.Language]; exists {
					errs = append(errs, fmt.Sprintf("%s: duplicate language %q (also at languages[%d])", langPrefix, lang.Language, prevIdx))
				}
				seenLangs[lang.Language] = li
			}

			// Delegate language-level validation
			if err := lang.Validate(); err != nil {
				for _, line := range strings.Split(err.Error(), "\n") {
					if line != "" {
						if lang.Language != "" {
							errs = append(errs, fmt.Sprintf("%s/%s: %s", langPrefix, lang.Language, line))
						} else {
							errs = append(errs, fmt.Sprintf("%s: %s", langPrefix, line))
						}
					}
				}
			}
		}
	}

	if len(errs) == 0 {
		return nil
	}
	return fmt.Errorf("config validation failed:\n  - %s", strings.Join(errs, "\n  - "))
}

// LoadConfig loads a Config from YAML file and validates it
func LoadConfig(path string) (*Config, error) {
	f, err := os.Open(path)
	if err != nil {
		return nil, fmt.Errorf("failed to open config file: %w", err)
	}
	defer f.Close()

	var cfg Config
	decoder := yaml.NewDecoder(f)
	if err := decoder.Decode(&cfg); err != nil {
		return nil, fmt.Errorf("failed to decode config: %w", err)
	}

	// Validate the configuration
	if err := cfg.Validate(); err != nil {
		return nil, err
	}

	return &cfg, nil
}
