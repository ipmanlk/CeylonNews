package content

import (
	"encoding/json"
	"log/slog"
	"strings"

	"ipmanlk/cnapi/internal/model"
)

// Default quality-gate thresholds. The gate is on unless a source disables it.
const (
	DefaultMinTextLength  = 200
	DefaultMaxLinkDensity = 0.5
	// EmbedTextCredit is the body-text equivalent one embedded video counts
	// for at the quality gate. A video carries the information weight the
	// length gate proxies for, so a short video article reads as content
	// rather than boilerplate.
	EmbedTextCredit = 200
)

// GateOptions configures the content-quality gate.
type GateOptions struct {
	Disabled       bool
	MinTextLength  int
	MaxLinkDensity float64
}

// DefaultGateOptions returns the gate settings used when a source configures
// none.
func DefaultGateOptions() GateOptions {
	return GateOptions{
		MinTextLength:  DefaultMinTextLength,
		MaxLinkDensity: DefaultMaxLinkDensity,
	}
}

// gateOptionsFor merges a source's overrides over the defaults.
func gateOptionsFor(defaults GateOptions, override *model.QualityGate) GateOptions {
	if override == nil {
		return defaults
	}
	if override.Disabled {
		return GateOptions{Disabled: true}
	}
	options := defaults
	if override.MinTextLength > 0 {
		options.MinTextLength = override.MinTextLength
	}
	if override.MaxLinkDensity > 0 {
		options.MaxLinkDensity = override.MaxLinkDensity
	}
	return options
}

// Prepare derives every field the store needs from a scraped article: the
// normalised body text, the excerpt, the structured blocks, the effective
// language and its provenance. It returns a non-empty skip reason when the
// article fails the quality gate, in which case the caller should drop it.
func Prepare(article model.ScrapedArticle, defaults GateOptions) (model.ScrapedArticle, string) {
	article.Title = CleanTitle(article.Title)
	article.ContentHTML = CleanHTML(article.ContentHTML, article.Title)
	if article.ContentHTML != "" {
		article.ContentText = NormalizeText(VisibleText(article.ContentHTML))
	} else {
		article.ContentText = CleanText(article.ContentText)
	}
	// Datelines and hit counters can survive extraction glued to the first
	// body words; the same strip runs here for text derived from HTML.
	article.ContentText = stripLeadingMetaPrefix(article.ContentText)
	article.ContentText = removeLeadingTitle(article.ContentText, article.Title)

	configured := article.ConfiguredLanguage
	if configured == "" {
		configured = article.Language
	}
	if configured == "" {
		configured = model.LangEn
	}

	detection := DetectLanguage(article.Title, article.ContentText, string(configured))
	article.Language = model.Language(detection.Language)
	article.ConfiguredLanguage = configured
	article.LanguageSource = detection.Source

	article.Excerpt = Excerpt(article.ContentText, ExcerptLength)

	embeds := 0
	if blocks, err := Convert(article.ContentHTML, article.URL); err == nil {
		article.ContentBlocks = encodeBlocks(blocks)
		version := BlocksVersion
		article.ContentBlocksVersion = &version
		embeds = countEmbeds(blocks)
	}

	// The stored HTML is sanitised even on the feed-only fallback, where it
	// arrives straight from the publisher's feed.
	if article.ContentHTML != "" {
		article.ContentHTML = Sanitize(article.ContentHTML)
	}
	if reason := evaluateGate(article, defaults, embeds); reason != "" {
		return article, reason
	}
	return article, ""
}

// CleanStoredArticle re-runs the title and body cleanup over a stored
// article's projections and returns the fields that should be written back.
// The content-rerun command uses it to repair rows stored before a cleanup
// improvement, so the operation must be idempotent on already-clean rows.
func CleanStoredArticle(title, contentHTML, contentText string) (cleanTitle, cleanHTML, cleanText string) {
	cleanTitle = CleanTitle(title)
	cleanHTML = CleanHTML(contentHTML, cleanTitle)
	if strings.TrimSpace(cleanHTML) != "" {
		cleanText = NormalizeText(VisibleText(cleanHTML))
	} else {
		cleanText = CleanText(contentText)
	}
	cleanText = stripLeadingMetaPrefix(cleanText)
	cleanText = removeLeadingTitle(cleanText, cleanTitle)
	return cleanTitle, cleanHTML, cleanText
}

func countEmbeds(blocks []Block) int {
	count := 0
	for _, block := range blocks {
		if block.Type == TypeEmbed {
			count++
		}
	}
	return count
}

func evaluateGate(article model.ScrapedArticle, defaults GateOptions, embeds int) string {
	options := gateOptionsFor(defaults, article.QualityGate)
	if options.Disabled {
		return ""
	}
	if len([]rune(article.ContentText))+embeds*EmbedTextCredit < options.MinTextLength {
		return "short_text"
	}
	if LinkDensity(article.ContentHTML) > options.MaxLinkDensity {
		return "link_density"
	}
	if !HasSentenceTerminator(article.ContentText) {
		return "no_sentence"
	}
	return ""
}

// encodeBlocks renders blocks as the JSON stored in the content_blocks column.
// An empty body is stored as an empty array rather than NULL so the API can
// return a real array.
func encodeBlocks(blocks []Block) *string {
	if blocks == nil {
		blocks = []Block{}
	}
	encoded, err := json.Marshal(blocks)
	if err != nil {
		return nil
	}
	value := string(encoded)
	return &value
}

// Processor owns the ingest pipeline for a batch of scraped articles. It is the
// seam the scheduler depends on, so a fake can stand in for tests.
type Processor struct {
	Gate GateOptions
}

// NewProcessor creates a processor with the default gate thresholds.
func NewProcessor() *Processor {
	return &Processor{Gate: DefaultGateOptions()}
}

// Prepare derives the stored fields for every article and splits the batch into
// the articles that pass the quality gate and a count of the ones that did not,
// keyed by reason. An article whose script disagrees with its source config is
// logged so a wrong source language can be fixed.
func (p *Processor) Prepare(articles []model.ScrapedArticle) ([]model.ScrapedArticle, map[string]int) {
	accepted := make([]model.ScrapedArticle, 0, len(articles))
	skipped := map[string]int{}

	for _, article := range articles {
		prepared, reason := Prepare(article, p.Gate)
		if reason != "" {
			skipped[reason]++
			continue
		}
		if prepared.LanguageSource == LanguageSourceMismatch {
			slog.Warn("article language disagrees with source config",
				"source", prepared.SourceID,
				"configured_language", prepared.ConfiguredLanguage,
				"detected_language", prepared.Language,
				"url", prepared.URL,
			)
		}
		accepted = append(accepted, prepared)
	}
	return accepted, skipped
}
