// Package dto defines HTTP request parsing and validation types for
// pagination, filtering, and search parameters.
package dto

import (
	"errors"
	"net/http"
	"time"

	"ipmanlk/cnapi/internal/model"
	"ipmanlk/cnapi/pkg/httpx"
)

var (
	ErrInvalidLanguage  = errors.New("language must be one of: en, si, ta")
	ErrInvalidDateRange = errors.New("start_date must be before end_date")
	ErrInvalidCursor    = errors.New("before_id must be a positive integer")
)

// ArticleFilterRequest represents article filtering parameters from HTTP request
type ArticleFilterRequest struct {
	Languages []string
	SourceIDs []string
	StartDate *time.Time
	EndDate   *time.Time
	// BeforeID is an exclusive cursor: only articles older than this id are
	// returned, which keeps paging stable while the scraper inserts new rows.
	BeforeID *int64
}

func (f *ArticleFilterRequest) Validate() error {
	for _, lang := range f.Languages {
		if !model.IsValidLanguage(lang) {
			return ErrInvalidLanguage
		}
	}

	if f.StartDate != nil && f.EndDate != nil {
		if f.StartDate.After(*f.EndDate) {
			return ErrInvalidDateRange
		}
	}

	if f.BeforeID != nil && *f.BeforeID < 1 {
		return ErrInvalidCursor
	}

	return nil
}

// ParseArticleFilterRequest parses and validates article filter parameters from HTTP request
func ParseArticleFilterRequest(r *http.Request) (*ArticleFilterRequest, error) {
	startDate, err := httpx.ParseQueryTime(r, "start_date")
	if err != nil {
		return nil, err
	}

	endDate, err := httpx.ParseQueryTime(r, "end_date")
	if err != nil {
		return nil, err
	}

	beforeID, err := httpx.ParseQueryInt64Ptr(r, "before_id")
	if err != nil {
		return nil, err
	}

	req := &ArticleFilterRequest{
		Languages: httpx.ParseQueryStringsFromCSV(r, "languages"),
		SourceIDs: httpx.ParseQueryStrings(r, "source_ids"),
		StartDate: startDate,
		EndDate:   endDate,
		BeforeID:  beforeID,
	}

	if err := req.Validate(); err != nil {
		return nil, err
	}

	return req, nil
}
