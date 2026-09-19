package dto

import (
	"net/http"
	"strings"
	"time"

	"ipmanlk/cnapi/internal/model"
	"ipmanlk/cnapi/pkg/httpx"
)

// SearchFilterRequest represents search filtering parameters from HTTP request
type SearchFilterRequest struct {
	Query     string
	Languages []string
	SourceIDs []string
	StartDate *time.Time
	EndDate   *time.Time
	BeforeID  *int64
}

func (f *SearchFilterRequest) Validate() error {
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

// ParseSearchFilterRequest parses and validates search filter parameters from HTTP request
func ParseSearchFilterRequest(r *http.Request) (*SearchFilterRequest, error) {
	query := strings.TrimSpace(httpx.ParseQueryString(r, "query", ""))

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

	req := &SearchFilterRequest{
		Query:     query,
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
