package dto

import (
	"encoding/json"
	"net/http"
	"strconv"
	"strings"
	"time"

	"ipmanlk/cnapi/internal/model"
	"ipmanlk/cnapi/pkg/httpx"
)

const (
	// MinPageSize, MaxPageSize and DefaultPageSize bound the v2 page_size.
	MinPageSize     = 1
	MaxPageSize     = 100
	DefaultPageSize = 20
	// MaxSourceIDs is the largest CSV a v2 filter accepts.
	MaxSourceIDs = 30
	// MinSearchQueryLength and MaxSearchQueryLength bound the v2 search term.
	MinSearchQueryLength = 3
	MaxSearchQueryLength = 200
	// MinRelatedLimit, MaxRelatedLimit and DefaultRelatedLimit bound /related.
	MinRelatedLimit     = 1
	MaxRelatedLimit     = 10
	DefaultRelatedLimit = 6
)

// ParamError carries a stable machine-readable code for RFC 9457 problems.
type ParamError struct {
	Code   string
	Detail string
}

func (e *ParamError) Error() string { return e.Detail }

func invalidParam(code, detail string) error {
	return &ParamError{Code: code, Detail: detail}
}

// V2ListBase is the parameter set shared by the v2 list endpoints.
type V2ListBase struct {
	PageSize  int
	Cursor    string
	Language  string
	SourceIDs []string
}

// V2FeedParams adds the feed-only parameters.
type V2FeedParams struct {
	V2ListBase
	Since          *time.Time
	IncludeExcerpt bool
}

// V2RecentParams adds the recent-only source filter.
type V2RecentParams struct {
	V2ListBase
	SourceID string
}

// V2SearchParams is the v2 search request.
type V2SearchParams struct {
	V2ListBase
	Query string
}

// V2RelatedParams is the v2 related-articles request.
type V2RelatedParams struct {
	Limit    int
	Language string
}

// V2DetailParams is the v2 detail request.
type V2DetailParams struct {
	IncludeContentText bool
}

func parsePageSize(r *http.Request) (int, error) {
	raw := strings.TrimSpace(r.URL.Query().Get("page_size"))
	if raw == "" {
		return DefaultPageSize, nil
	}
	value, err := strconv.Atoi(raw)
	if err != nil {
		return 0, invalidParam("invalid_page_size", "page_size must be an integer")
	}
	if value < MinPageSize || value > MaxPageSize {
		return 0, invalidParam("invalid_page_size", "page_size must be between 1 and 100")
	}
	return value, nil
}

func parseLanguage(r *http.Request) (string, error) {
	language := strings.TrimSpace(r.URL.Query().Get("language"))
	if language == "" {
		return "", nil
	}
	if !model.IsValidLanguage(language) {
		return "", invalidParam("invalid_language", "language must be one of: en, si, ta")
	}
	return language, nil
}

func parseSourceIDs(r *http.Request) ([]string, error) {
	raw := strings.TrimSpace(r.URL.Query().Get("source_ids"))
	if raw == "" {
		return nil, nil
	}
	seen := map[string]struct{}{}
	sources := make([]string, 0)
	for _, part := range strings.Split(raw, ",") {
		part = strings.TrimSpace(part)
		if part == "" {
			continue
		}
		if _, found := seen[part]; found {
			continue
		}
		seen[part] = struct{}{}
		sources = append(sources, part)
	}
	if len(sources) > MaxSourceIDs {
		return nil, invalidParam("too_many_sources", "source_ids accepts at most 30 ids")
	}
	return sources, nil
}

func parseListBase(r *http.Request) (V2ListBase, error) {
	pageSize, err := parsePageSize(r)
	if err != nil {
		return V2ListBase{}, err
	}
	language, err := parseLanguage(r)
	if err != nil {
		return V2ListBase{}, err
	}
	sourceIDs, err := parseSourceIDs(r)
	if err != nil {
		return V2ListBase{}, err
	}
	return V2ListBase{
		PageSize:  pageSize,
		Cursor:    strings.TrimSpace(r.URL.Query().Get("cursor")),
		Language:  language,
		SourceIDs: sourceIDs,
	}, nil
}

// ParseV2FeedParams parses and validates GET /api/v2/articles.
func ParseV2FeedParams(r *http.Request) (*V2FeedParams, error) {
	base, err := parseListBase(r)
	if err != nil {
		return nil, err
	}

	since, err := httpx.ParseQueryTime(r, "since")
	if err != nil {
		return nil, invalidParam("invalid_since", "since must be an RFC 3339 timestamp")
	}

	includeExcerpt := true
	if raw := strings.TrimSpace(r.URL.Query().Get("include_excerpt")); raw != "" {
		includeExcerpt, err = strconv.ParseBool(raw)
		if err != nil {
			return nil, invalidParam("invalid_include_excerpt", "include_excerpt must be true or false")
		}
	}

	return &V2FeedParams{V2ListBase: base, Since: since, IncludeExcerpt: includeExcerpt}, nil
}

// ParseV2RecentParams parses and validates GET /api/v2/articles/recent.
func ParseV2RecentParams(r *http.Request) (*V2RecentParams, error) {
	base, err := parseListBase(r)
	if err != nil {
		return nil, err
	}
	return &V2RecentParams{
		V2ListBase: base,
		SourceID:   strings.TrimSpace(r.URL.Query().Get("source_id")),
	}, nil
}

// ParseV2SearchParams parses and validates GET /api/v2/search.
func ParseV2SearchParams(r *http.Request) (*V2SearchParams, error) {
	base, err := parseListBase(r)
	if err != nil {
		return nil, err
	}

	query := strings.TrimSpace(r.URL.Query().Get("q"))
	if query == "" {
		return nil, invalidParam("missing_query", "q is required")
	}
	if length := len([]rune(query)); length < MinSearchQueryLength || length > MaxSearchQueryLength {
		return nil, invalidParam("invalid_query", "q must be between 3 and 200 characters")
	}

	return &V2SearchParams{V2ListBase: base, Query: query}, nil
}

// ParseV2RelatedParams parses and validates GET /api/v2/articles/{id}/related.
func ParseV2RelatedParams(r *http.Request) (*V2RelatedParams, error) {
	limit := DefaultRelatedLimit
	if raw := strings.TrimSpace(r.URL.Query().Get("limit")); raw != "" {
		value, err := strconv.Atoi(raw)
		if err != nil {
			return nil, invalidParam("invalid_limit", "limit must be an integer")
		}
		if value < MinRelatedLimit || value > MaxRelatedLimit {
			return nil, invalidParam("invalid_limit", "limit must be between 1 and 10")
		}
		limit = value
	}

	language, err := parseLanguage(r)
	if err != nil {
		return nil, err
	}
	return &V2RelatedParams{Limit: limit, Language: language}, nil
}

// ParseV2DetailParams parses and validates GET /api/v2/articles/{id}.
func ParseV2DetailParams(r *http.Request) (*V2DetailParams, error) {
	includeText := false
	if raw := strings.TrimSpace(r.URL.Query().Get("include_content_text")); raw != "" {
		value, err := strconv.ParseBool(raw)
		if err != nil {
			return nil, invalidParam("invalid_include_content_text", "include_content_text must be true or false")
		}
		includeText = value
	}
	return &V2DetailParams{IncludeContentText: includeText}, nil
}

// V2SourceRef is the nested source object of a v2 item.
type V2SourceRef struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

// V2Image is the nested image object. Width and height are null when unknown.
type V2Image struct {
	URL    string `json:"url"`
	Width  *int   `json:"width"`
	Height *int   `json:"height"`
}

// V2Item is the shared item shape. Nullable fields are emitted explicitly.
type V2Item struct {
	ID         string      `json:"id"`
	Source     V2SourceRef `json:"source"`
	Title      string      `json:"title"`
	URL        string      `json:"url"`
	Language   string      `json:"language"`
	IngestedAt string      `json:"ingested_at"`
	Excerpt    *string     `json:"excerpt"`
	Image      *V2Image    `json:"image"`
}

// V2SearchItem adds the search-only fields.
type V2SearchItem struct {
	V2Item
	Relevance float64 `json:"relevance"`
	Snippet   string  `json:"snippet"`
}

// V2ListEnvelope is the list response envelope.
type V2ListEnvelope struct {
	Items       []V2Item `json:"items"`
	NextCursor  *string  `json:"next_cursor"`
	HasMore     bool     `json:"has_more"`
	GeneratedAt string   `json:"generated_at"`
}

// V2SearchEnvelope is the search response envelope.
type V2SearchEnvelope struct {
	Items       []V2SearchItem `json:"items"`
	NextCursor  *string        `json:"next_cursor"`
	HasMore     bool           `json:"has_more"`
	GeneratedAt string         `json:"generated_at"`
}

// V2Content is the structured body of a detail response. Blocks is a JSON array
// (an empty array until the converter populates content_blocks).
type V2Content struct {
	Version int64           `json:"version"`
	Blocks  json.RawMessage `json:"blocks"`
}

// V2Detail is a v2 item plus its content.
type V2Detail struct {
	V2Item
	Content     V2Content `json:"content"`
	ContentText *string   `json:"content_text"`
}

// V2Source is one entry of the sources endpoint.
type V2Source struct {
	ID        string   `json:"id"`
	Name      string   `json:"name"`
	Languages []string `json:"languages"`
	Homepage  string   `json:"homepage"`
}

// V2SourcesEnvelope is the sources response.
type V2SourcesEnvelope struct {
	Items       []V2Source `json:"items"`
	GeneratedAt string     `json:"generated_at"`
}

// V2Health is the operational health response.
type V2Health struct {
	Status  string `json:"status"`
	Version string `json:"version"`
	GitSHA  string `json:"git_sha"`
	DB      string `json:"db"`
	// LastRun is the most recent scrape attempt across all sources, or null
	// when no run has been recorded.
	LastRun *string `json:"last_run,omitempty"`
	// SourcesHealthy and SourcesTotal describe how many configured sources are
	// currently healthy. They are omitted when no health store is wired.
	SourcesHealthy *int `json:"sources_healthy,omitempty"`
	SourcesTotal   *int `json:"sources_total,omitempty"`
}

// FormatMillis renders epoch milliseconds as RFC 3339 UTC.
func FormatMillis(millis int64) string {
	return time.UnixMilli(millis).UTC().Format(time.RFC3339)
}
