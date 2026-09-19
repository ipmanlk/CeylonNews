package store

import (
	"context"
	"database/sql"
	"encoding/json"
	"fmt"
	"time"

	"ipmanlk/cnapi/internal/model"
)

// ScrapeStore persists the state the crawler carries between runs: feed
// validators for conditional requests and per-source health.
type ScrapeStore struct {
	db *sql.DB
}

// NewScrapeStore builds a store over db.
func NewScrapeStore(db *sql.DB) *ScrapeStore {
	return &ScrapeStore{db: db}
}

// GetFeedState reads the stored validators for a feed URL. It returns nil when
// the feed has never been fetched.
func (s *ScrapeStore) GetFeedState(ctx context.Context, url string) (*model.FeedState, error) {
	row := s.db.QueryRowContext(ctx,
		`SELECT url, etag, last_modified, updated_at_ms FROM feed_state WHERE url = ?`, url)

	state := &model.FeedState{}
	if err := row.Scan(&state.URL, &state.ETag, &state.LastModified, &state.UpdatedAtMillis); err != nil {
		if err == sql.ErrNoRows {
			return nil, nil
		}
		return nil, fmt.Errorf("failed to read feed state: %w", err)
	}
	return state, nil
}

// UpsertFeedState replaces the validators for a feed URL.
func (s *ScrapeStore) UpsertFeedState(ctx context.Context, state model.FeedState) error {
	query := `
		INSERT INTO feed_state (url, etag, last_modified, updated_at_ms)
		VALUES (?, ?, ?, ?)
		ON CONFLICT(url) DO UPDATE SET
			etag = excluded.etag,
			last_modified = excluded.last_modified,
			updated_at_ms = excluded.updated_at_ms`

	if _, err := s.db.ExecContext(ctx, query, state.URL, state.ETag, state.LastModified, state.UpdatedAtMillis); err != nil {
		return fmt.Errorf("failed to write feed state: %w", err)
	}
	return nil
}

// GetSourceHealth reads one source language's stored health. It returns nil
// when the source has never been attempted.
func (s *ScrapeStore) GetSourceHealth(ctx context.Context, sourceID, language string) (*model.SourceHealth, error) {
	rows, err := s.querySourceHealth(ctx, `WHERE source_id = ? AND language = ?`, sourceID, language)
	if err != nil {
		return nil, err
	}
	if len(rows) == 0 {
		return nil, nil
	}
	return &rows[0], nil
}

// UpsertSourceHealth replaces the stored health for one source language.
func (s *ScrapeStore) UpsertSourceHealth(ctx context.Context, health model.SourceHealth) error {
	skipped, err := json.Marshal(nonNilReasons(health.SkippedByReason))
	if err != nil {
		return fmt.Errorf("failed to encode skip reasons: %w", err)
	}

	query := `
		INSERT INTO source_health (
			source_id, language, last_attempt_ms, last_success_ms, consecutive_failures,
			discovered, inserted, updated, skipped, skipped_by_reason, mean_duration_ms,
			last_error, disabled_reason, image_missing, updated_at_ms
		) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
		ON CONFLICT(source_id, language) DO UPDATE SET
			last_attempt_ms = excluded.last_attempt_ms,
			last_success_ms = excluded.last_success_ms,
			consecutive_failures = excluded.consecutive_failures,
			discovered = excluded.discovered,
			inserted = excluded.inserted,
			updated = excluded.updated,
			skipped = excluded.skipped,
			skipped_by_reason = excluded.skipped_by_reason,
			mean_duration_ms = excluded.mean_duration_ms,
			last_error = excluded.last_error,
			disabled_reason = excluded.disabled_reason,
			image_missing = excluded.image_missing,
			updated_at_ms = excluded.updated_at_ms`

	updatedAt := health.UpdatedAtMillis
	if updatedAt == 0 {
		updatedAt = time.Now().UTC().UnixMilli()
	}

	if _, err := s.db.ExecContext(ctx, query,
		health.SourceID,
		health.Language,
		health.LastAttemptMillis,
		health.LastSuccessMillis,
		health.ConsecutiveFailures,
		health.Discovered,
		health.Inserted,
		health.Updated,
		health.Skipped,
		string(skipped),
		health.MeanDurationMillis,
		health.LastError,
		health.DisabledReason,
		health.ImageMissing,
		updatedAt,
	); err != nil {
		return fmt.Errorf("failed to write source health: %w", err)
	}
	return nil
}

// ListSourceHealth returns every stored source language row, ordered by source
// and language.
func (s *ScrapeStore) ListSourceHealth(ctx context.Context) ([]model.SourceHealth, error) {
	return s.querySourceHealth(ctx, `ORDER BY source_id, language`)
}

func (s *ScrapeStore) querySourceHealth(ctx context.Context, suffix string, args ...any) ([]model.SourceHealth, error) {
	query := `
		SELECT source_id, language, last_attempt_ms, last_success_ms, consecutive_failures,
		       discovered, inserted, updated, skipped, skipped_by_reason, mean_duration_ms,
		       last_error, disabled_reason, image_missing, updated_at_ms
		FROM source_health ` + suffix

	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, fmt.Errorf("failed to query source health: %w", err)
	}
	defer rows.Close()

	var results []model.SourceHealth
	for rows.Next() {
		var health model.SourceHealth
		var reasons string
		if err := rows.Scan(
			&health.SourceID,
			&health.Language,
			&health.LastAttemptMillis,
			&health.LastSuccessMillis,
			&health.ConsecutiveFailures,
			&health.Discovered,
			&health.Inserted,
			&health.Updated,
			&health.Skipped,
			&reasons,
			&health.MeanDurationMillis,
			&health.LastError,
			&health.DisabledReason,
			&health.ImageMissing,
			&health.UpdatedAtMillis,
		); err != nil {
			return nil, fmt.Errorf("failed to scan source health: %w", err)
		}
		health.SkippedByReason = decodeReasons(reasons)
		results = append(results, health)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("error iterating source health: %w", err)
	}
	return results, nil
}

func nonNilReasons(reasons map[string]int) map[string]int {
	if reasons == nil {
		return map[string]int{}
	}
	return reasons
}

func decodeReasons(raw string) map[string]int {
	reasons := map[string]int{}
	if raw == "" {
		return reasons
	}
	_ = json.Unmarshal([]byte(raw), &reasons)
	return reasons
}
