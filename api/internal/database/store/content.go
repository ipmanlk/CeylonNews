package store

import (
	"context"
	"database/sql"
	"fmt"
)

// ProjectionRow is the stored text projection of one article, shared by the
// conversion walk and the cleaning pass.
type ProjectionRow struct {
	ID          int64
	URL         string
	Title       string
	ContentHTML string
	ContentText string
	Excerpt     *string
}

// ListStaleContent returns articles whose content_blocks_version is missing or
// older than currentVersion, in id order, starting after afterID.
func (s *ArticleStore) ListStaleContent(ctx context.Context, currentVersion, afterID int64, limit int) ([]ProjectionRow, error) {
	query := `SELECT id, url, title, COALESCE(content_html, ''), content_text, excerpt
		FROM articles
		WHERE (content_blocks_version IS NULL OR content_blocks_version < ?) AND id > ?
		ORDER BY id LIMIT ?`

	rows, err := s.db.QueryContext(ctx, query, currentVersion, afterID, limit)
	if err != nil {
		return nil, fmt.Errorf("failed to list stale content: %w", err)
	}
	defer rows.Close()

	var stale []ProjectionRow
	for rows.Next() {
		var row ProjectionRow
		if err := rows.Scan(&row.ID, &row.URL, &row.Title, &row.ContentHTML, &row.ContentText, &row.Excerpt); err != nil {
			return nil, fmt.Errorf("failed to scan stale content: %w", err)
		}
		stale = append(stale, row)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("error iterating stale content: %w", err)
	}
	return stale, nil
}

// UpdateContentProjection rewrites the derived body fields for one article.
// The write is idempotent: running it twice with the same converter output
// leaves the same row.
func (s *ArticleStore) UpdateContentProjection(ctx context.Context, id int64, contentText, excerpt, blocks string, version int64) error {
	query := `UPDATE articles
		SET content_text = ?, excerpt = ?, content_blocks = ?, content_blocks_version = ?
		WHERE id = ?`

	var excerptValue any
	if excerpt != "" {
		excerptValue = excerpt
	}
	var blocksValue any
	if blocks != "" {
		blocksValue = blocks
	}

	if _, err := s.db.ExecContext(ctx, query, contentText, excerptValue, blocksValue, version, id); err != nil {
		return fmt.Errorf("failed to update content projection: %w", err)
	}
	return nil
}

// ListTextProjections returns every article's text projections in id order,
// starting after afterID. The cleaning pass compares each row against
// re-cleaned output, so the store leaves the dirty definition to the caller
// instead of duplicating it in SQL.
func (s *ArticleStore) ListTextProjections(ctx context.Context, afterID int64, limit int) ([]ProjectionRow, error) {
	query := `SELECT id, url, title, COALESCE(content_html, ''), content_text, excerpt
		FROM articles
		WHERE id > ?
		ORDER BY id LIMIT ?`

	rows, err := s.db.QueryContext(ctx, query, afterID, limit)
	if err != nil {
		return nil, fmt.Errorf("failed to list text projections: %w", err)
	}
	defer rows.Close()

	var projections []ProjectionRow
	for rows.Next() {
		var row ProjectionRow
		if err := rows.Scan(&row.ID, &row.URL, &row.Title, &row.ContentHTML, &row.ContentText, &row.Excerpt); err != nil {
			return nil, fmt.Errorf("failed to scan text projection: %w", err)
		}
		projections = append(projections, row)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("error iterating text projections: %w", err)
	}
	return projections, nil
}

// UpdateCleanedProjection rewrites every text projection of one article after
// a cleaning pass. The write is idempotent: running it twice with the same
// cleaned output leaves the same row.
func (s *ArticleStore) UpdateCleanedProjection(ctx context.Context, id int64, title, contentHTML, contentText, excerpt, blocks string, version int64) error {
	query := `UPDATE articles
		SET title = ?, content_html = ?, content_text = ?, excerpt = ?, content_blocks = ?, content_blocks_version = ?
		WHERE id = ?`

	var excerptValue any
	if excerpt != "" {
		excerptValue = excerpt
	}
	var blocksValue any
	if blocks != "" {
		blocksValue = blocks
	}

	if _, err := s.db.ExecContext(ctx, query, title, contentHTML, contentText, excerptValue, blocksValue, version, id); err != nil {
		return fmt.Errorf("failed to update cleaned projection: %w", err)
	}
	return nil
}

// CountStaleContent reports how many articles still need conversion.
func (s *ArticleStore) CountStaleContent(ctx context.Context, currentVersion int64) (int64, error) {
	var count int64
	query := `SELECT COUNT(*) FROM articles WHERE content_blocks_version IS NULL OR content_blocks_version < ?`
	if err := s.db.QueryRowContext(ctx, query, currentVersion).Scan(&count); err != nil {
		return 0, fmt.Errorf("failed to count stale content: %w", err)
	}
	return count, nil
}

// maxStaleContentID reads the highest id that still needs conversion, so the
// re-run command can report a resumable watermark.
func (s *ArticleStore) maxStaleContentID(ctx context.Context, currentVersion int64) (int64, error) {
	var id sql.NullInt64
	query := `SELECT MAX(id) FROM articles WHERE content_blocks_version IS NULL OR content_blocks_version < ?`
	if err := s.db.QueryRowContext(ctx, query, currentVersion).Scan(&id); err != nil {
		return 0, fmt.Errorf("failed to read stale content watermark: %w", err)
	}
	return id.Int64, nil
}

// StaleContentWatermark is exported for the re-run command's progress log.
func (s *ArticleStore) StaleContentWatermark(ctx context.Context, currentVersion int64) (int64, error) {
	return s.maxStaleContentID(ctx, currentVersion)
}
