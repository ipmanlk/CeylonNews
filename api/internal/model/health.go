package model

// FeedState remembers the validators a feed handed out, so the next discovery
// pass can ask whether the feed changed instead of downloading it again.
type FeedState struct {
	URL             string
	ETag            string
	LastModified    string
	UpdatedAtMillis int64
}

// SourceHealth is the stored outcome of one source language's most recent
// scrape. A row is written after every attempt, successful or not, so an
// operator can see which sources are failing and why.
type SourceHealth struct {
	SourceID            string
	Language            string
	LastAttemptMillis   int64
	LastSuccessMillis   *int64
	ConsecutiveFailures int
	Discovered          int
	Inserted            int
	Updated             int
	Skipped             int
	SkippedByReason     map[string]int
	MeanDurationMillis  int64
	LastError           string
	// DisabledReason records why a source was not scraped, for example when
	// robots.txt disallowed it. Empty means the source was eligible.
	DisabledReason  string
	ImageMissing    int
	UpdatedAtMillis int64
}

// UpsertStats counts what one article write really did: how many rows were new
// and how many replaced an existing row.
type UpsertStats struct {
	Inserted int
	Updated  int
}
