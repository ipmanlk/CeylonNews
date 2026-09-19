package model

import "time"

// ScrapedArticle is the raw article produced by a scraper, before storage.
type ScrapedArticle struct {
	SourceID string
	Title    string
	URL      string
	// CanonicalURL is an optional page-declared identity (a <link rel="canonical">
	// or og:url value). The store falls back to the cleaned raw URL when it is
	// empty.
	CanonicalURL string
	// ContentText is the plain-text projection of the article body. The ingest
	// pipeline normalises it before it reaches the store.
	ContentText string
	ContentHTML string
	// Excerpt is the short plain-text summary shown on cards. An empty value
	// means the ingest pipeline has not derived one yet.
	Excerpt string
	// ContentBlocks is the JSON array of structured body blocks and
	// ContentBlocksVersion is the converter version that produced it. A nil
	// version means the row still needs conversion.
	ContentBlocks        *string
	ContentBlocksVersion *int64
	ImageURL             *string
	ImageWidth           *int
	ImageHeight          *int
	// Language is the effective language used for filtering. ConfiguredLanguage
	// is what the source config declared, and LanguageSource records whether the
	// effective value came from config, from script detection, or from a
	// detection that disagreed with the config.
	Language           Language
	ConfiguredLanguage Language
	LanguageSource     string
	// Extractor names the extraction strategy that produced the body
	// (scope-selector, readability or heuristic).
	Extractor string
	// QualityGate overrides the default content-quality thresholds for this
	// source. A nil value uses the defaults with the gate enabled.
	QualityGate *QualityGate
	// PublishedAt is what the publisher claims, or nil when the feed and page
	// carried no parseable date. The ingest time is the product timestamp; this
	// is diagnostics only.
	PublishedAt *time.Time
}

// QualityGate configures the content-quality checks applied before an article
// is stored. Zero values fall back to the package defaults.
type QualityGate struct {
	// Disabled turns the gate off for a source that publishes unusual content.
	Disabled bool
	// MinTextLength is the shortest acceptable body in characters.
	MinTextLength int
	// MaxLinkDensity is the largest share of body text that may sit inside
	// links. A link farm is rejected.
	MaxLinkDensity float64
}

// Article is a stored article. The clean columns are the source of truth; the
// three time.Time fields at the end are the frozen v1 projection.
type Article struct {
	ID                   int64
	SourceID             string
	CanonicalURL         string
	URL                  string
	Title                string
	Excerpt              *string
	ContentText          string
	ContentHTML          string
	ContentBlocks        *string
	ContentBlocksVersion *int64
	ImageURL             *string
	ImageWidth           *int
	ImageHeight          *int
	Language             Language
	ConfiguredLanguage   string
	LanguageSource       string
	Extractor            *string
	IngestedAtMillis     int64
	PublishedAtMillis    *int64
	PublishedAtTrusted   bool
	UpdatedAtMillis      int64

	// Kept for the frozen v1 response shape while the old Android app is served.
	PublishedAt time.Time
	CreatedAt   time.Time
	UpdatedAt   time.Time
}

// ArticleFilter drives the v1 offset-paginated list and detail reads.
type ArticleFilter struct {
	Languages   []string   `json:"languages,omitempty"`
	SourceIDs   []string   `json:"source_ids,omitempty"`
	StartDate   *time.Time `json:"start_date,omitempty"`
	EndDate     *time.Time `json:"end_date,omitempty"`
	Limit       int        `json:"limit"`
	Offset      int        `json:"offset"`
	BeforeID    *int64     `json:"before_id,omitempty"`
	IncludeText bool       `json:"include_text,omitempty"`
}

// SearchFilter drives the v1 search reads.
type SearchFilter struct {
	Query     string     `json:"query"`
	Languages []string   `json:"languages,omitempty"`
	SourceIDs []string   `json:"source_ids,omitempty"`
	StartDate *time.Time `json:"start_date,omitempty"`
	EndDate   *time.Time `json:"end_date,omitempty"`
	Limit     int        `json:"limit"`
	Offset    int        `json:"offset"`
	BeforeID  *int64     `json:"before_id,omitempty"`
}

// SearchResult is a search hit. RelevanceScore and Snippet are filled by the
// search store; the v1 snippet carries <b> markers and the v2 snippet is plain
// text.
type SearchResult struct {
	Article
	RelevanceScore float64 `json:"relevance_score"`
	Snippet        string  `json:"snippet,omitempty"`
}

// Keyset is the inclusive cursor position for v2 keyset pagination: rows are
// strictly older than (IngestedAtMillis, ID) in the (ingested_at DESC, id DESC)
// order.
type Keyset struct {
	IngestedAtMillis int64
	ID               int64
}

// FeedQuery is the v2 feed request.
type FeedQuery struct {
	Language    string
	SourceIDs   []string
	SinceMillis *int64
	Cursor      *Keyset
	Limit       int
}

// RecentQuery is the v2 recent-articles request.
type RecentQuery struct {
	SourceID string
	Language string
	Cursor   *Keyset
	Limit    int
}

// RelatedQuery is the v2 related-articles request.
type RelatedQuery struct {
	ArticleID int64
	SourceID  string
	Language  string
	Limit     int
}

// SearchQueryV2 is the v2 search request.
type SearchQueryV2 struct {
	Query     string
	Language  string
	SourceIDs []string
	Cursor    *Keyset
	Limit     int
}

// SourceCoverage is one source's article count in one language.
type SourceCoverage struct {
	SourceID string
	Language string
	Count    int64
}
