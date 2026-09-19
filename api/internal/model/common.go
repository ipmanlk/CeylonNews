// Package model defines the domain types shared across the Ceylon News API:
// articles, languages, pagination, and search infrastructure.
package model

import "errors"

// Language is an ISO 639-1 code for a supported article language (en, si, ta).
type Language string

const (
	LangEn Language = "en"
	LangSi Language = "si"
	LangTa Language = "ta"
)

// IsValidLanguage checks if a language code is one of the supported values.
func IsValidLanguage(lang string) bool {
	return lang == "en" || lang == "si" || lang == "ta"
}

// Search-specific sentinel errors that handlers check against.
var (
	ErrEmptyQuery     = errors.New("search query is required")
	ErrQueryTooShort  = errors.New("search query must be at least 3 characters")
	ErrMalformedQuery = errors.New("search query is malformed")
)

// MinSearchQueryLength is the shortest query the FTS5 trigram index can match.
// Fewer than three characters cannot form a single trigram, so the search would
// always come back empty.
const MinSearchQueryLength = 3

// SourceInfo carries a source ID and its display name. The Name field is
// populated by the source resolver (registry), not by the store layer.
type SourceInfo struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

// SourceMetadata is the configured identity of a news source, independent of
// whether it currently has articles.
type SourceMetadata struct {
	ID        string
	Name      string
	Homepage  string
	Languages []string
}
