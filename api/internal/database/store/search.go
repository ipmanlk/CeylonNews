package store

import (
	"context"
	"database/sql"
	"fmt"
	"strings"
	"unicode/utf8"

	"ipmanlk/cnapi/internal/model"
)

type SearchStore struct {
	db *sql.DB
}

func NewSearchStore(db *sql.DB) *SearchStore {
	return &SearchStore{db: db}
}

func (s *SearchStore) Search(ctx context.Context, filter model.SearchFilter) (*model.Paginated[*model.SearchResult], error) {
	if filter.Query == "" {
		return nil, model.ErrEmptyQuery
	}

	// The trigram tokenizer matches on characters, not bytes, so a short
	// Sinhala or Tamil query would otherwise slip past a byte-length check.
	if utf8.RuneCountInString(filter.Query) < model.MinSearchQueryLength {
		return nil, model.ErrQueryTooShort
	}

	// A query made only of boolean keywords carries no searchable terms;
	// treat it as empty.
	escapedQuery := escapeFTSQuery(filter.Query)
	if escapedQuery == "" {
		return nil, model.ErrEmptyQuery
	}

	total, err := s.CountSearchResults(ctx, filter)
	if err != nil {
		return nil, err
	}

	// One extra row tells us whether another page exists without relying on
	// offset arithmetic against a table that is still being written to.
	fetchFilter := filter
	if filter.Limit > 0 {
		fetchFilter.Limit = filter.Limit + 1
	}

	query, args := s.buildSearchQuery(fetchFilter)

	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, fmt.Errorf("%w: %v", model.ErrMalformedQuery, err)
	}
	defer rows.Close()

	var results []*model.SearchResult
	for rows.Next() {
		result := &model.SearchResult{}
		err := rows.Scan(
			&result.ID,
			&result.SourceID,
			&result.CanonicalURL,
			&result.Title,
			&result.URL,
			&result.ImageURL,
			&result.Language,
			&result.IngestedAtMillis,
			&result.PublishedAtMillis,
			&result.UpdatedAtMillis,
			&result.RelevanceScore,
			&result.Snippet,
		)
		if err != nil {
			return nil, fmt.Errorf("failed to scan search result: %w", err)
		}
		applyV1Projection(&result.Article)
		results = append(results, result)
	}

	if err = rows.Err(); err != nil {
		return nil, fmt.Errorf("error iterating search rows: %w", err)
	}

	hasNext := false
	if filter.Limit > 0 && len(results) > filter.Limit {
		hasNext = true
		results = results[:filter.Limit]
	}

	page := 1
	if filter.Limit > 0 {
		page = filter.Offset/filter.Limit + 1
	}

	paginated := model.NewPaginated(results, total, page, filter.Limit)
	paginated.HasNext = hasNext

	return paginated, nil
}

func (s *SearchStore) CountSearchResults(ctx context.Context, filter model.SearchFilter) (int64, error) {
	query, args := s.buildSearchCountQuery(filter)

	var count int64
	err := s.db.QueryRowContext(ctx, query, args...).Scan(&count)
	if err != nil {
		return 0, fmt.Errorf("%w: %v", model.ErrMalformedQuery, err)
	}

	return count, nil
}

// GetAvailableSources returns source IDs that have at least one article
// in the database. This reflects what has been scraped, not what is configured.
func (s *SearchStore) GetAvailableSources(ctx context.Context) ([]string, error) {
	query := `SELECT DISTINCT source_id FROM articles ORDER BY source_id`

	rows, err := s.db.QueryContext(ctx, query)
	if err != nil {
		return nil, fmt.Errorf("failed to get available sources: %w", err)
	}
	defer rows.Close()

	// Initialize to an empty slice so JSON marshals as [] rather than null.
	sources := []string{}
	for rows.Next() {
		var source string
		err := rows.Scan(&source)
		if err != nil {
			return nil, fmt.Errorf("failed to scan source: %w", err)
		}
		sources = append(sources, source)
	}

	if err = rows.Err(); err != nil {
		return nil, fmt.Errorf("error iterating source rows: %w", err)
	}

	return sources, nil
}

// GetAvailableLanguages returns language codes that have at least one article
// in the database.
func (s *SearchStore) GetAvailableLanguages(ctx context.Context) ([]string, error) {
	query := `SELECT DISTINCT language FROM articles ORDER BY language`

	rows, err := s.db.QueryContext(ctx, query)
	if err != nil {
		return nil, fmt.Errorf("failed to get available languages: %w", err)
	}
	defer rows.Close()

	// Initialize to an empty slice so JSON marshals as [] rather than null.
	languages := []string{}
	for rows.Next() {
		var language string
		err := rows.Scan(&language)
		if err != nil {
			return nil, fmt.Errorf("failed to scan language: %w", err)
		}
		languages = append(languages, language)
	}

	if err = rows.Err(); err != nil {
		return nil, fmt.Errorf("error iterating language rows: %w", err)
	}

	return languages, nil
}

// GetSourcesByLanguage returns source IDs with at least one article in the
// given language. Callers must populate SourceInfo.Name separately.
func (s *SearchStore) GetSourcesByLanguage(ctx context.Context, language string) ([]model.SourceInfo, error) {
	query := `SELECT DISTINCT source_id FROM articles WHERE language = ? ORDER BY source_id`

	rows, err := s.db.QueryContext(ctx, query, language)
	if err != nil {
		return nil, fmt.Errorf("failed to get sources by language: %w", err)
	}
	defer rows.Close()

	// Initialize to an empty slice so JSON marshals as [] rather than null.
	sources := []model.SourceInfo{}
	for rows.Next() {
		var sourceID string
		err := rows.Scan(&sourceID)
		if err != nil {
			return nil, fmt.Errorf("failed to scan source: %w", err)
		}
		sources = append(sources, model.SourceInfo{ID: sourceID})
	}

	if err = rows.Err(); err != nil {
		return nil, fmt.Errorf("error iterating source rows: %w", err)
	}

	return sources, nil
}

func (s *SearchStore) buildSearchQuery(filter model.SearchFilter) (string, []interface{}) {
	escapedQuery := escapeFTSQuery(filter.Query)

	fc := buildFilterConditions(filter.Languages, filter.SourceIDs, filter.StartDate, filter.EndDate, "a")

	conditions := []string{"articles_fts MATCH ?"}
	args := []interface{}{escapedQuery}
	args = append(args, fc.args...)
	conditions = append(conditions, fc.clauses...)

	if filter.BeforeID != nil {
		conditions = append(conditions, "a.id < ?")
		args = append(args, *filter.BeforeID)
	}

	selectFields := "a.id, a.source_id, a.canonical_url, a.title, a.url, a.image_url, a.language, a.ingested_at, a.published_at_ms, a.updated_at, -articles_fts.rank AS rank, snippet(articles_fts, 2, '<b>', '</b>', '...', 64) AS snippet"

	query := `
		SELECT ` + selectFields + `
		FROM articles a
		JOIN articles_fts ON a.id = articles_fts.rowid
	`

	if len(conditions) > 0 {
		query += " WHERE " + strings.Join(conditions, " AND ")
	}

	query += " ORDER BY rank DESC, a.id DESC"

	if filter.Limit > 0 {
		query += " LIMIT ?"
		args = append(args, filter.Limit)
	}

	if filter.Offset > 0 {
		query += " OFFSET ?"
		args = append(args, filter.Offset)
	}

	return query, args
}

func (s *SearchStore) buildSearchCountQuery(filter model.SearchFilter) (string, []interface{}) {
	escapedQuery := escapeFTSQuery(filter.Query)

	fc := buildFilterConditions(filter.Languages, filter.SourceIDs, filter.StartDate, filter.EndDate, "a")

	conditions := []string{"articles_fts MATCH ?"}
	args := []interface{}{escapedQuery}
	args = append(args, fc.args...)
	conditions = append(conditions, fc.clauses...)

	query := `
		SELECT COUNT(*)
		FROM articles a
		JOIN articles_fts ON a.id = articles_fts.rowid
	`

	if len(conditions) > 0 {
		query += " WHERE " + strings.Join(conditions, " AND ")
	}

	return query, args
}

// escapeFTSQuery turns a user query into an FTS5 expression. Every term is
// wrapped in a double-quoted FTS5 string — embedded double quotes doubled —
// so reserved characters such as colons, parens, hyphens and stars stay part
// of the term instead of changing the query's meaning, which is how the FTS5
// grammar expects arbitrary strings to be written. The uppercase boolean
// keywords AND, OR and NOT pass through as operators, since FTS5 reserves
// them case-sensitively; a dangling or repeated operator collapses to the
// implicit AND around it. The last term gets a prefix star outside its
// quotes, so a partial word still matches.
func escapeFTSQuery(query string) string {
	if query == "" {
		return ""
	}

	isOperator := func(field string) bool {
		return field == "AND" || field == "OR" || field == "NOT"
	}

	fields := strings.Fields(query)
	terms := make([]string, 0, len(fields))
	lastWasTerm := false
	for _, field := range fields {
		if isOperator(field) {
			if lastWasTerm {
				terms = append(terms, field)
				lastWasTerm = false
			}
			continue
		}
		terms = append(terms, `"`+strings.ReplaceAll(field, `"`, `""`)+`"`)
		lastWasTerm = true
	}
	if !lastWasTerm {
		// The expression ends on an operator with no term after it; drop
		// operators until a term closes the expression.
		for len(terms) > 0 && isOperator(terms[len(terms)-1]) {
			terms = terms[:len(terms)-1]
		}
	}
	if len(terms) == 0 {
		return ""
	}

	terms[len(terms)-1] += " *"
	return strings.Join(terms, " ")
}

func (s *SearchStore) GetRecentArticles(ctx context.Context, languages []string, sourceIDs []string, limit int) ([]*model.Article, error) {
	fc := buildFilterConditions(languages, sourceIDs, nil, nil, "")

	selectFields := "id, source_id, canonical_url, title, url, image_url, language, ingested_at, published_at_ms, updated_at"

	query := `
		SELECT ` + selectFields + `
		FROM articles
	`

	if len(fc.clauses) > 0 {
		query += " WHERE " + strings.Join(fc.clauses, " AND ")
	}

	query += " ORDER BY id DESC"

	if limit > 0 {
		query += " LIMIT ?"
		fc.args = append(fc.args, limit)
	}

	rows, err := s.db.QueryContext(ctx, query, fc.args...)
	if err != nil {
		return nil, fmt.Errorf("failed to get recent articles: %w", err)
	}
	defer rows.Close()

	var articles []*model.Article
	for rows.Next() {
		article := &model.Article{}
		if err := scanV1List(rows, article); err != nil {
			return nil, fmt.Errorf("failed to scan article: %w", err)
		}
		applyV1Projection(article)
		articles = append(articles, article)
	}

	if err = rows.Err(); err != nil {
		return nil, fmt.Errorf("error iterating article rows: %w", err)
	}

	return articles, nil
}
