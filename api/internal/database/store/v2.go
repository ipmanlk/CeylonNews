package store

import (
	"context"
	"database/sql"
	"fmt"
	"strings"

	"ipmanlk/cnapi/internal/model"
)

// v2SummaryColumns are the fields a feed, recent or related item needs. The
// body is deliberately excluded so list responses stay small.
const v2SummaryColumns = `id, source_id, canonical_url, url, title, excerpt,
	image_url, image_width, image_height, language,
	ingested_at, published_at_ms, published_at_trusted`

// v2DetailColumns add the body and provenance fields the detail endpoint needs.
const v2DetailColumns = v2SummaryColumns + `, content_text, content_html,
	content_blocks, content_blocks_version, configured_language, language_source,
	extractor, updated_at`

type rowScanner interface {
	Scan(dest ...any) error
}

func scanV2Summary(scanner rowScanner, article *model.Article) error {
	return scanner.Scan(
		&article.ID, &article.SourceID, &article.CanonicalURL, &article.URL, &article.Title,
		&article.Excerpt, &article.ImageURL, &article.ImageWidth, &article.ImageHeight,
		&article.Language, &article.IngestedAtMillis, &article.PublishedAtMillis,
		&article.PublishedAtTrusted,
	)
}

func scanV2Detail(scanner rowScanner, article *model.Article) error {
	return scanner.Scan(
		&article.ID, &article.SourceID, &article.CanonicalURL, &article.URL, &article.Title,
		&article.Excerpt, &article.ImageURL, &article.ImageWidth, &article.ImageHeight,
		&article.Language, &article.IngestedAtMillis, &article.PublishedAtMillis,
		&article.PublishedAtTrusted, &article.ContentText, &article.ContentHTML,
		&article.ContentBlocks, &article.ContentBlocksVersion, &article.ConfiguredLanguage,
		&article.LanguageSource, &article.Extractor, &article.UpdatedAtMillis,
	)
}

// v2Conditions builds the shared v2 filter clauses. The cursor is exclusive in
// the (ingested_at DESC, id DESC) order, so a batch sharing one millisecond is
// paged by id without skips or repeats.
func v2Conditions(language string, sourceIDs []string, sinceMillis *int64, cursor *model.Keyset, alias string) filterConditions {
	var fc filterConditions

	if alias != "" {
		alias += "."
	}

	if language != "" {
		fc.clauses = append(fc.clauses, alias+"language = ?")
		fc.args = append(fc.args, language)
	}

	if len(sourceIDs) > 0 {
		placeholders := make([]string, len(sourceIDs))
		for i, source := range sourceIDs {
			placeholders[i] = "?"
			fc.args = append(fc.args, source)
		}
		fc.clauses = append(fc.clauses, fmt.Sprintf("%ssource_id IN (%s)", alias, strings.Join(placeholders, ", ")))
	}

	if sinceMillis != nil {
		fc.clauses = append(fc.clauses, alias+"ingested_at >= ?")
		fc.args = append(fc.args, *sinceMillis)
	}

	if cursor != nil {
		fc.clauses = append(fc.clauses,
			fmt.Sprintf("(%singested_at < ? OR (%singested_at = ? AND %sid < ?))", alias, alias, alias))
		fc.args = append(fc.args, cursor.IngestedAtMillis, cursor.IngestedAtMillis, cursor.ID)
	}

	return fc
}

// ListFeed returns up to Limit feed rows in keyset order plus one extra row so
// the caller can tell whether another page exists.
func (s *ArticleStore) ListFeed(ctx context.Context, query model.FeedQuery) ([]*model.Article, error) {
	fc := v2Conditions(query.Language, query.SourceIDs, query.SinceMillis, query.Cursor, "")

	sqlText := `SELECT ` + v2SummaryColumns + ` FROM articles`
	if len(fc.clauses) > 0 {
		sqlText += " WHERE " + strings.Join(fc.clauses, " AND ")
	}
	sqlText += " ORDER BY ingested_at DESC, id DESC LIMIT ?"
	fc.args = append(fc.args, query.Limit+1)

	return s.queryV2Summaries(ctx, sqlText, fc.args)
}

// ListRecent returns up to Limit recent rows plus one extra, optionally scoped
// to a single source.
func (s *ArticleStore) ListRecent(ctx context.Context, query model.RecentQuery) ([]*model.Article, error) {
	var sourceIDs []string
	if query.SourceID != "" {
		sourceIDs = []string{query.SourceID}
	}
	fc := v2Conditions(query.Language, sourceIDs, nil, query.Cursor, "")

	sqlText := `SELECT ` + v2SummaryColumns + ` FROM articles`
	if len(fc.clauses) > 0 {
		sqlText += " WHERE " + strings.Join(fc.clauses, " AND ")
	}
	sqlText += " ORDER BY ingested_at DESC, id DESC LIMIT ?"
	fc.args = append(fc.args, query.Limit+1)

	return s.queryV2Summaries(ctx, sqlText, fc.args)
}

// ListRelated returns up to Limit articles from the same source, excluding the
// article itself. It reads one extra row so the envelope can report has_more.
func (s *ArticleStore) ListRelated(ctx context.Context, query model.RelatedQuery) ([]*model.Article, error) {
	fc := v2Conditions(query.Language, nil, nil, nil, "")
	fc.clauses = append(fc.clauses, "source_id = ?", "id <> ?")
	fc.args = append(fc.args, query.SourceID, query.ArticleID)

	sqlText := `SELECT ` + v2SummaryColumns + ` FROM articles WHERE ` +
		strings.Join(fc.clauses, " AND ") + ` ORDER BY ingested_at DESC, id DESC LIMIT ?`
	fc.args = append(fc.args, query.Limit+1)

	return s.queryV2Summaries(ctx, sqlText, fc.args)
}

// GetByIDV2 reads the clean representation used by the v2 detail endpoint.
func (s *ArticleStore) GetByIDV2(ctx context.Context, id int64) (*model.Article, error) {
	query := `SELECT ` + v2DetailColumns + ` FROM articles WHERE id = ?`

	article := &model.Article{}
	err := scanV2Detail(s.db.QueryRowContext(ctx, query, id), article)
	if err != nil {
		if err == sql.ErrNoRows {
			return nil, nil
		}
		return nil, fmt.Errorf("failed to get article by id: %w", err)
	}
	return article, nil
}

func (s *ArticleStore) queryV2Summaries(ctx context.Context, query string, args []any) ([]*model.Article, error) {
	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, fmt.Errorf("failed to query articles: %w", err)
	}
	defer rows.Close()

	var articles []*model.Article
	for rows.Next() {
		article := &model.Article{}
		if err := scanV2Summary(rows, article); err != nil {
			return nil, fmt.Errorf("failed to scan article: %w", err)
		}
		articles = append(articles, article)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("error iterating rows: %w", err)
	}
	return articles, nil
}

// SearchV2 returns up to Limit search hits in keyset order plus one extra row.
// Relevance is the negated bm25 score (higher is more relevant) and the snippet
// is plain text.
func (s *SearchStore) SearchV2(ctx context.Context, query model.SearchQueryV2) ([]*model.SearchResult, error) {
	escaped := escapeFTSQuery(query.Query)

	fc := v2Conditions(query.Language, query.SourceIDs, nil, query.Cursor, "a")
	conditions := []string{"articles_fts MATCH ?"}
	args := []any{escaped}
	args = append(args, fc.args...)
	conditions = append(conditions, fc.clauses...)

	sqlText := `
		SELECT a.id, a.source_id, a.canonical_url, a.url, a.title, a.excerpt,
		       a.image_url, a.image_width, a.image_height, a.language,
		       a.ingested_at, a.published_at_ms, a.published_at_trusted,
		       -bm25(articles_fts, 3.0, 1.0, 1.0) AS rank,
		       snippet(articles_fts, 2, '', '', '…', 24) AS snippet
		FROM articles a
		JOIN articles_fts ON a.id = articles_fts.rowid
		WHERE ` + strings.Join(conditions, " AND ") + `
		ORDER BY a.ingested_at DESC, a.id DESC
		LIMIT ?`
	args = append(args, query.Limit+1)

	rows, err := s.db.QueryContext(ctx, sqlText, args...)
	if err != nil {
		return nil, fmt.Errorf("%w: %v", model.ErrMalformedQuery, err)
	}
	defer rows.Close()

	var results []*model.SearchResult
	for rows.Next() {
		result := &model.SearchResult{}
		if err := rows.Scan(
			&result.ID, &result.SourceID, &result.CanonicalURL, &result.URL, &result.Title,
			&result.Excerpt, &result.ImageURL, &result.ImageWidth, &result.ImageHeight,
			&result.Language, &result.IngestedAtMillis, &result.PublishedAtMillis,
			&result.PublishedAtTrusted, &result.RelevanceScore, &result.Snippet,
		); err != nil {
			return nil, fmt.Errorf("failed to scan search result: %w", err)
		}
		results = append(results, result)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("error iterating search rows: %w", err)
	}
	return results, nil
}

// ListSourceCoverage returns how many articles each source has per language,
// optionally restricted to one language. It backs the v2 sources endpoint.
func (s *SearchStore) ListSourceCoverage(ctx context.Context, language string) ([]model.SourceCoverage, error) {
	query := `SELECT source_id, language, COUNT(*) FROM articles`
	args := []any{}
	if language != "" {
		query += ` WHERE language = ?`
		args = append(args, language)
	}
	query += ` GROUP BY source_id, language ORDER BY source_id, language`

	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, fmt.Errorf("failed to list source coverage: %w", err)
	}
	defer rows.Close()

	coverage := []model.SourceCoverage{}
	for rows.Next() {
		var entry model.SourceCoverage
		if err := rows.Scan(&entry.SourceID, &entry.Language, &entry.Count); err != nil {
			return nil, fmt.Errorf("failed to scan source coverage: %w", err)
		}
		coverage = append(coverage, entry)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("error iterating source coverage: %w", err)
	}
	return coverage, nil
}
