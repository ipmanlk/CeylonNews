package store

import (
	"context"
	"database/sql"
	"fmt"
)

// StaleContentRow is the body of one article whose structured blocks were
// produced by an older converter, or never produced at all.
type StaleContentRow struct {
	ID          int64
	URL         string
	ContentHTML string
	ContentText string
	Excerpt     *string
}

// ListStaleContent returns articles whose content_blocks_version is missing or
// older than currentVersion, in id order, starting after afterID.
func (s *ArticleStore) ListStaleContent(ctx context.Context, currentVersion, afterID int64, limit int) ([]StaleContentRow, error) {
	query := `SELECT id, url, content_html, content_text, excerpt
		FROM articles
		WHERE (content_blocks_version IS NULL OR content_blocks_version < ?) AND id > ?
		ORDER BY id LIMIT ?`

	rows, err := s.db.QueryContext(ctx, query, currentVersion, afterID, limit)
	if err != nil {
		return nil, fmt.Errorf("failed to list stale content: %w", err)
	}
	defer rows.Close()

	var stale []StaleContentRow
	for rows.Next() {
		var row StaleContentRow
		var contentHTML sql.NullString
		if err := rows.Scan(&row.ID, &row.URL, &contentHTML, &row.ContentText, &row.Excerpt); err != nil {
			return nil, fmt.Errorf("failed to scan stale content: %w", err)
		}
		row.ContentHTML = contentHTML.String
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

// DirtyTextRow is the stored projection of one article whose title, excerpt,
// body text or body HTML still carries scraper artifacts that a cleaning pass
// must rewrite.
type DirtyTextRow struct {
	ID          int64
	URL         string
	Title       string
	ContentHTML string
	ContentText string
	Excerpt     *string
}

// ListDirtyText returns articles whose stored projections still carry template
// artifacts, in id order, starting after afterID.
func (s *ArticleStore) ListDirtyText(ctx context.Context, afterID int64, limit int) ([]DirtyTextRow, error) {
	query := `SELECT id, url, title, COALESCE(content_html, ''), content_text, excerpt
		FROM articles
		WHERE id > ? AND (
			title LIKE '%{{%' OR title LIKE '%hitsCtrl%'
			OR excerpt LIKE '%{{%' OR excerpt LIKE '%hitsCtrl%'
			OR content_text LIKE '%{{%' OR content_text LIKE '%hitsCtrl%'
			OR content_html LIKE '%{{%' OR content_html LIKE '%hitsCtrl%'
		)
		ORDER BY id LIMIT ?`

	rows, err := s.db.QueryContext(ctx, query, afterID, limit)
	if err != nil {
		return nil, fmt.Errorf("failed to list dirty text: %w", err)
	}
	defer rows.Close()

	var dirty []DirtyTextRow
	for rows.Next() {
		var row DirtyTextRow
		if err := rows.Scan(&row.ID, &row.URL, &row.Title, &row.ContentHTML, &row.ContentText, &row.Excerpt); err != nil {
			return nil, fmt.Errorf("failed to scan dirty text: %w", err)
		}
		dirty = append(dirty, row)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("error iterating dirty text: %w", err)
	}
	return dirty, nil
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
