// Package httpx bundles HTTP utility helpers — JSON response encoding,
// query-parameter parsing, and pagination — shared by the API layer.
package httpx

import (
	"fmt"
	"net/http"
	"strconv"
	"strings"
	"time"
)

func ParseQueryInt(r *http.Request, key string, defaultValue int) (int, error) {
	value := r.URL.Query().Get(key)
	if value == "" {
		return defaultValue, nil
	}

	intValue, err := strconv.Atoi(value)
	if err != nil {
		return 0, fmt.Errorf("invalid %s: must be an integer", key)
	}

	return intValue, nil
}

func ParseQueryString(r *http.Request, key string, defaultValue string) string {
	value := r.URL.Query().Get(key)
	if value == "" {
		return defaultValue
	}
	return value
}

// ParseQueryInt64Ptr returns nil when the parameter is absent, so callers can
// distinguish "no cursor" from a zero value.
func ParseQueryInt64Ptr(r *http.Request, key string) (*int64, error) {
	value := r.URL.Query().Get(key)
	if value == "" {
		return nil, nil
	}

	parsed, err := strconv.ParseInt(value, 10, 64)
	if err != nil {
		return nil, fmt.Errorf("invalid %s: must be an integer", key)
	}

	return &parsed, nil
}

func ParseQueryStrings(r *http.Request, key string) []string {
	values := r.URL.Query()[key]
	if len(values) == 0 {
		return nil
	}
	return values
}

func ParseQueryTime(r *http.Request, key string) (*time.Time, error) {
	value := r.URL.Query().Get(key)
	if value == "" {
		return nil, nil
	}

	t, err := time.Parse(time.RFC3339, value)
	if err != nil {
		return nil, fmt.Errorf("invalid %s: must be in RFC3339 format (e.g., 2006-01-02T15:04:05Z)", key)
	}

	return &t, nil
}

func ParsePathInt64(r *http.Request, key string) (int64, error) {
	value := r.PathValue(key)
	if value == "" {
		return 0, fmt.Errorf("missing path parameter: %s", key)
	}

	intValue, err := strconv.ParseInt(value, 10, 64)
	if err != nil {
		return 0, fmt.Errorf("invalid %s: must be an integer", key)
	}

	return intValue, nil
}

func ParseQueryStringsFromCSV(r *http.Request, key string) []string {
	value := r.URL.Query().Get(key)
	if value == "" {
		return nil
	}

	parts := strings.Split(value, ",")
	result := make([]string, 0, len(parts))
	for _, part := range parts {
		trimmed := strings.TrimSpace(part)
		if trimmed != "" {
			result = append(result, trimmed)
		}
	}

	if len(result) == 0 {
		return nil
	}

	return result
}
