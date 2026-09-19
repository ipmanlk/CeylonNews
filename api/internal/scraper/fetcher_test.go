package scraper_test

import (
	"ipmanlk/cnapi/internal/fetcher"
	"ipmanlk/cnapi/internal/scraper"
)

// Compile-time check: Fetcher satisfies PageFetcher.
var _ scraper.PageFetcher = (*fetcher.Fetcher)(nil)
