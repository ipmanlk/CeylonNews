// Package store implements the database access layer for articles and search
// operations. The clean epoch-millisecond columns are the source of truth; the
// v1 reads project their frozen time.Time shape from them.
package store

import (
	"context"
	"database/sql"
	"fmt"
	"strings"
	"time"

	"ipmanlk/cnapi/internal/canonical"
	"ipmanlk/cnapi/internal/model"
)

// v1FullColumns are the frozen v1 fields projected from the clean columns.
const v1FullColumns = "id, source_id, canonical_url, title, url, content_text, content_html, image_url, language, " +
	"ingested_at, published_at_ms, updated_at"

const v1ListColumns = "id, source_id, canonical_url, title, url, image_url, language, " +
	"ingested_at, published_at_ms, updated_at"

// applyV1Projection derives the frozen v1 time fields: created_at is the ingest
// time and published_at falls back to it when the publisher gave nothing. It
// exists only while the old Android app is still served.
func applyV1Projection(article *model.Article) {
	article.CreatedAt = time.UnixMilli(article.IngestedAtMillis).UTC()
	article.UpdatedAt = time.UnixMilli(article.UpdatedAtMillis).UTC()
	if article.PublishedAtMillis != nil {
		article.PublishedAt = time.UnixMilli(*article.PublishedAtMillis).UTC()
	} else {
		article.PublishedAt = article.CreatedAt
	}
}

func scanV1Full(scanner rowScanner, article *model.Article) error {
	return scanner.Scan(
		&article.ID, &article.SourceID, &article.CanonicalURL, &article.Title, &article.URL,
		&article.ContentText, &article.ContentHTML, &article.ImageURL, &article.Language,
		&article.IngestedAtMillis, &article.PublishedAtMillis, &article.UpdatedAtMillis,
	)
}

func scanV1List(scanner rowScanner, article *model.Article) error {
	return scanner.Scan(
		&article.ID, &article.SourceID, &article.CanonicalURL, &article.Title, &article.URL,
		&article.ImageURL, &article.Language,
		&article.IngestedAtMillis, &article.PublishedAtMillis, &article.UpdatedAtMillis,
	)
}

type ArticleStore struct {
	db *sql.DB
}

func NewArticleStore(db *sql.DB) *ArticleStore {
	return &ArticleStore{db: db}
}

// insertColumns is the write-side column order shared by every insert.
const insertColumns = `source_id, canonical_url, url, title, excerpt, content_text, content_html,
	content_blocks, content_blocks_version, image_url, image_width, image_height,
	language, configured_language, language_source, extractor,
	ingested_at, published_at_ms, published_at_trusted, updated_at`

// hasTextArtifacts is the SQL predicate matching text that still carries
// scraper artifacts: template expressions, hit-counter objects and counter
// remnants. Identifiers cannot be bound as parameters, so the column argument
// must be a package-controlled literal; user input never reaches it. It is a
// cheap subset of what the cleaner removes; the re-run command's cleaning pass
// compares stored text against re-cleaned output for the exact answer.
func hasTextArtifacts(column string) string {
	return "(" + column + " LIKE '%{{%'" +
		" OR " + column + " LIKE '%hitsCtrl%'" +
		" OR " + column + " LIKE '%- ..%')"
}

// materialChange is the SQL predicate that decides whether an upsert really
// changed anything. It ignores a shorter incoming body and an absent image, so
// a worse re-scrape neither downgrades content nor churns updated_at. Stored
// text carrying scraper artifacts counts as changeable so a clean re-scrape
// can repair it.
var materialChange = `(
	(excluded.title <> '' AND excluded.title IS NOT articles.title)
	OR length(excluded.content_text) > length(articles.content_text)
	OR length(excluded.content_html) > length(articles.content_html)
	OR (excluded.image_url IS NOT NULL AND excluded.image_url IS NOT articles.image_url)
	OR excluded.language <> articles.language
	OR (articles.published_at_ms IS NULL AND excluded.published_at_ms IS NOT NULL)
	OR (` + hasTextArtifacts("articles.excerpt") + ` AND NOT ` + hasTextArtifacts("excluded.excerpt") + `)
	OR (` + hasTextArtifacts("articles.content_text") + ` AND NOT ` + hasTextArtifacts("excluded.content_text") + `)
	OR (` + hasTextArtifacts("articles.content_html") + ` AND NOT ` + hasTextArtifacts("excluded.content_html") + `)
)`

// guardedUpdate keeps the better of the existing and incoming fields and only
// bumps updated_at when materialChange is true. Text fields additionally
// prefer the incoming value when the stored one carries scraper artifacts,
// so dirty rows converge to clean without a manual database reset.
var guardedUpdate = `
	ON CONFLICT(canonical_url) DO UPDATE SET
		source_id = excluded.source_id,
		url = excluded.url,
		title = COALESCE(NULLIF(excluded.title, ''), articles.title),
		excerpt = CASE WHEN length(excluded.excerpt) > length(articles.excerpt)
			OR (` + hasTextArtifacts("articles.excerpt") + ` AND NOT ` + hasTextArtifacts("excluded.excerpt") + `)
			THEN excluded.excerpt ELSE articles.excerpt END,
		content_text = CASE WHEN length(excluded.content_text) > length(articles.content_text)
			OR (` + hasTextArtifacts("articles.content_text") + ` AND NOT ` + hasTextArtifacts("excluded.content_text") + `)
			THEN excluded.content_text ELSE articles.content_text END,
		content_html = CASE WHEN length(excluded.content_html) > length(articles.content_html)
			OR (` + hasTextArtifacts("articles.content_html") + ` AND NOT ` + hasTextArtifacts("excluded.content_html") + `)
			THEN excluded.content_html ELSE articles.content_html END,
		content_blocks = COALESCE(excluded.content_blocks, articles.content_blocks),
		content_blocks_version = COALESCE(excluded.content_blocks_version, articles.content_blocks_version),
		image_url = COALESCE(excluded.image_url, articles.image_url),
		image_width = COALESCE(excluded.image_width, articles.image_width),
		image_height = COALESCE(excluded.image_height, articles.image_height),
		language = excluded.language,
		configured_language = excluded.configured_language,
		language_source = excluded.language_source,
		extractor = COALESCE(excluded.extractor, articles.extractor),
		published_at_ms = COALESCE(excluded.published_at_ms, articles.published_at_ms),
		published_at_trusted = CASE WHEN excluded.published_at_trusted > articles.published_at_trusted
			THEN excluded.published_at_trusted ELSE articles.published_at_trusted END,
		updated_at = CASE WHEN ` + materialChange + ` THEN excluded.updated_at ELSE articles.updated_at END`

// writeArgs is the prepared-value set for one article insert.
type writeArgs struct {
	sourceID             string
	canonicalURL         string
	url                  string
	title                string
	excerpt              *string
	contentText          string
	contentHTML          *string
	contentBlocks        *string
	contentBlocksVersion *int64
	imageURL             *string
	imageWidth           *int
	imageHeight          *int
	language             string
	configuredLanguage   string
	languageSource       string
	extractor            *string
	ingestedAt           int64
	publishedAtMS        *int64
	publishedAtTrusted   bool
	updatedAt            int64
}

func newWriteArgs(sa model.ScrapedArticle, ingestedAt int64) writeArgs {
	canonicalURL := canonical.URL(sa.CanonicalURL)
	if canonicalURL == "" {
		canonicalURL = canonical.URL(sa.URL)
	}

	var contentHTML *string
	if sa.ContentHTML != "" {
		contentHTML = &sa.ContentHTML
	}

	var excerpt *string
	if sa.Excerpt != "" {
		excerpt = &sa.Excerpt
	}

	var extractor *string
	if sa.Extractor != "" {
		extractor = &sa.Extractor
	}

	language := string(sa.Language)
	configured := string(sa.ConfiguredLanguage)
	if configured == "" {
		configured = language
	}
	if configured == "" {
		configured = string(model.LangEn)
	}

	languageSource := sa.LanguageSource
	if languageSource == "" {
		languageSource = "config"
	}

	return writeArgs{
		sourceID:             sa.SourceID,
		canonicalURL:         canonicalURL,
		url:                  sa.URL,
		title:                sa.Title,
		excerpt:              excerpt,
		contentText:          sa.ContentText,
		contentHTML:          contentHTML,
		contentBlocks:        sa.ContentBlocks,
		contentBlocksVersion: sa.ContentBlocksVersion,
		imageURL:             sa.ImageURL,
		imageWidth:           sa.ImageWidth,
		imageHeight:          sa.ImageHeight,
		language:             language,
		configuredLanguage:   configured,
		languageSource:       languageSource,
		extractor:            extractor,
		ingestedAt:           ingestedAt,
		publishedAtMS:        publishedAtMillis(sa.PublishedAt),
		publishedAtTrusted:   publishedAtTrusted(sa.PublishedAt, ingestedAt),
		updatedAt:            ingestedAt,
	}
}

func (w writeArgs) values() []any {
	return []any{
		w.sourceID,
		w.canonicalURL,
		w.url,
		w.title,
		w.excerpt,
		w.contentText,
		w.contentHTML,
		w.contentBlocks,
		w.contentBlocksVersion,
		w.imageURL,
		w.imageWidth,
		w.imageHeight,
		w.language,
		w.configuredLanguage,
		w.languageSource,
		w.extractor,
		w.ingestedAt,
		w.publishedAtMS,
		w.publishedAtTrusted,
		w.updatedAt,
	}
}

var insertPlaceholders = strings.TrimSuffix(strings.Repeat("?, ", len(writeArgs{}.values())), ", ")

func publishedAtMillis(publishedAt *time.Time) *int64 {
	if publishedAt == nil {
		return nil
	}
	millis := publishedAt.UTC().UnixMilli()
	return &millis
}

// publishedAtTrusted marks a publisher date usable when it is missing nothing:
// within seven days before ingest and not more than a day in the future.
func publishedAtTrusted(publishedAt *time.Time, ingestedAt int64) bool {
	if publishedAt == nil {
		return false
	}
	delta := publishedAt.UTC().UnixMilli() - ingestedAt
	return delta >= -7*24*60*60*1000 && delta <= 24*60*60*1000
}

func (s *ArticleStore) Create(ctx context.Context, scrapedArticle model.ScrapedArticle) (int64, error) {
	args := newWriteArgs(scrapedArticle, time.Now().UTC().UnixMilli())

	query := `INSERT INTO articles (` + insertColumns + `) VALUES (` + insertPlaceholders + `) RETURNING id`

	var id int64
	if err := s.db.QueryRowContext(ctx, query, args.values()...).Scan(&id); err != nil {
		return 0, fmt.Errorf("failed to create article: %w", err)
	}
	return id, nil
}

func (s *ArticleStore) Upsert(ctx context.Context, scrapedArticle model.ScrapedArticle) (int64, error) {
	args := newWriteArgs(scrapedArticle, time.Now().UTC().UnixMilli())

	query := `INSERT INTO articles (` + insertColumns + `) VALUES (` + insertPlaceholders + `)` +
		guardedUpdate + ` RETURNING id`

	var id int64
	if err := s.db.QueryRowContext(ctx, query, args.values()...).Scan(&id); err != nil {
		return 0, fmt.Errorf("failed to upsert article: %w", err)
	}
	return id, nil
}

// BulkCreate inserts every article in one transaction with a shared ingest
// timestamp. A duplicate canonical URL rolls the whole batch back.
func (s *ArticleStore) BulkCreate(ctx context.Context, scrapedArticles []model.ScrapedArticle) ([]int64, error) {
	if len(scrapedArticles) == 0 {
		return []int64{}, nil
	}

	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, fmt.Errorf("failed to begin transaction: %w", err)
	}
	defer tx.Rollback()

	query := `INSERT INTO articles (` + insertColumns + `) VALUES (` + insertPlaceholders + `) RETURNING id`

	stmt, err := tx.PrepareContext(ctx, query)
	if err != nil {
		return nil, fmt.Errorf("failed to prepare statement: %w", err)
	}
	defer stmt.Close()

	ingestedAt := time.Now().UTC().UnixMilli()
	ids := make([]int64, 0, len(scrapedArticles))

	for _, sa := range scrapedArticles {
		args := newWriteArgs(sa, ingestedAt)
		var id int64
		if err := stmt.QueryRowContext(ctx, args.values()...).Scan(&id); err != nil {
			return nil, fmt.Errorf("failed to insert article: %w", err)
		}
		ids = append(ids, id)
	}

	if err := tx.Commit(); err != nil {
		return nil, fmt.Errorf("failed to commit transaction: %w", err)
	}
	return ids, nil
}

// BulkUpsert inserts or guarded-updates every article in one transaction. Rows
// in a batch share an ingest timestamp; the cursor's id tiebreak still pages
// them exactly once.
func (s *ArticleStore) BulkUpsert(ctx context.Context, scrapedArticles []model.ScrapedArticle) ([]int64, error) {
	if len(scrapedArticles) == 0 {
		return []int64{}, nil
	}

	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, fmt.Errorf("failed to begin transaction: %w", err)
	}
	defer tx.Rollback()

	query := `INSERT INTO articles (` + insertColumns + `) VALUES (` + insertPlaceholders + `)` +
		guardedUpdate + ` RETURNING id`

	stmt, err := tx.PrepareContext(ctx, query)
	if err != nil {
		return nil, fmt.Errorf("failed to prepare statement: %w", err)
	}
	defer stmt.Close()

	ingestedAt := time.Now().UTC().UnixMilli()
	ids := make([]int64, 0, len(scrapedArticles))

	for _, sa := range scrapedArticles {
		args := newWriteArgs(sa, ingestedAt)
		var id int64
		if err := stmt.QueryRowContext(ctx, args.values()...).Scan(&id); err != nil {
			return nil, fmt.Errorf("failed to upsert article: %w", err)
		}
		ids = append(ids, id)
	}

	if err := tx.Commit(); err != nil {
		return nil, fmt.Errorf("failed to commit transaction: %w", err)
	}
	return ids, nil
}

// BulkUpsertStats inserts or guarded-updates every article in one transaction
// and reports how many rows were new. A row counts as updated when its
// canonical URL already existed, which is what the run summary and source
// health report.
func (s *ArticleStore) BulkUpsertStats(ctx context.Context, scrapedArticles []model.ScrapedArticle) (model.UpsertStats, error) {
	if len(scrapedArticles) == 0 {
		return model.UpsertStats{}, nil
	}

	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return model.UpsertStats{}, fmt.Errorf("failed to begin transaction: %w", err)
	}
	defer tx.Rollback()

	query := `INSERT INTO articles (` + insertColumns + `) VALUES (` + insertPlaceholders + `)` +
		guardedUpdate

	stmt, err := tx.PrepareContext(ctx, query)
	if err != nil {
		return model.UpsertStats{}, fmt.Errorf("failed to prepare statement: %w", err)
	}
	defer stmt.Close()

	existing, err := tx.PrepareContext(ctx, `SELECT 1 FROM articles WHERE canonical_url = ?`)
	if err != nil {
		return model.UpsertStats{}, fmt.Errorf("failed to prepare existence check: %w", err)
	}
	defer existing.Close()

	ingestedAt := time.Now().UTC().UnixMilli()
	var stats model.UpsertStats

	for _, sa := range scrapedArticles {
		args := newWriteArgs(sa, ingestedAt)

		var found int
		switch err := existing.QueryRowContext(ctx, args.canonicalURL).Scan(&found); {
		case err == sql.ErrNoRows:
			stats.Inserted++
		case err != nil:
			return model.UpsertStats{}, fmt.Errorf("failed to check article existence: %w", err)
		default:
			stats.Updated++
		}

		if _, err := stmt.ExecContext(ctx, args.values()...); err != nil {
			return model.UpsertStats{}, fmt.Errorf("failed to upsert article: %w", err)
		}
	}

	if err := tx.Commit(); err != nil {
		return model.UpsertStats{}, fmt.Errorf("failed to commit transaction: %w", err)
	}
	return stats, nil
}

// GetByID reads the frozen v1 shape for one article.
func (s *ArticleStore) GetByID(ctx context.Context, id int64) (*model.Article, error) {
	query := `SELECT ` + v1FullColumns + ` FROM articles WHERE id = ?`

	article := &model.Article{}
	err := scanV1Full(s.db.QueryRowContext(ctx, query, id), article)
	if err != nil {
		if err == sql.ErrNoRows {
			return nil, nil
		}
		return nil, fmt.Errorf("failed to get article by id: %w", err)
	}
	applyV1Projection(article)
	return article, nil
}

// GetByIDWithFilter reads the frozen v1 shape, optionally omitting the body.
func (s *ArticleStore) GetByIDWithFilter(ctx context.Context, id int64, filter model.ArticleFilter) (*model.Article, error) {
	selectFields := "id, source_id, canonical_url, title, url"
	if filter.IncludeText {
		selectFields += ", content_text"
	} else {
		selectFields += ", '' as content_text"
	}
	selectFields += ", content_html, image_url, language, ingested_at, published_at_ms, updated_at"

	query := `SELECT ` + selectFields + ` FROM articles WHERE id = ?`

	article := &model.Article{}
	err := scanV1Full(s.db.QueryRowContext(ctx, query, id), article)
	if err != nil {
		if err == sql.ErrNoRows {
			return nil, nil
		}
		return nil, fmt.Errorf("failed to get article by id: %w", err)
	}
	applyV1Projection(article)
	return article, nil
}

// GetByURL looks an article up by its canonical identity. The input is
// canonicalised first, so callers can pass the raw scraped URL.
func (s *ArticleStore) GetByURL(ctx context.Context, url string) (*model.Article, error) {
	query := `SELECT ` + v1FullColumns + ` FROM articles WHERE canonical_url = ?`

	article := &model.Article{}
	err := scanV1Full(s.db.QueryRowContext(ctx, query, canonical.URL(url)), article)
	if err != nil {
		if err == sql.ErrNoRows {
			return nil, nil
		}
		return nil, fmt.Errorf("failed to get article by url: %w", err)
	}
	applyV1Projection(article)
	return article, nil
}

func (s *ArticleStore) List(ctx context.Context, filter model.ArticleFilter) ([]*model.Article, error) {
	query, args := s.buildListQuery(filter)

	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, fmt.Errorf("failed to query articles: %w", err)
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
		return nil, fmt.Errorf("error iterating rows: %w", err)
	}
	return articles, nil
}

func (s *ArticleStore) Count(ctx context.Context, filter model.ArticleFilter) (int64, error) {
	query, args := s.buildCountQuery(filter)

	var count int64
	if err := s.db.QueryRowContext(ctx, query, args...).Scan(&count); err != nil {
		return 0, fmt.Errorf("failed to count articles: %w", err)
	}
	return count, nil
}

func (s *ArticleStore) ListPaginated(ctx context.Context, filter model.ArticleFilter) (*model.Paginated[*model.Article], error) {
	total, err := s.Count(ctx, filter)
	if err != nil {
		return nil, err
	}

	// Ask for one extra row so has_next reflects whether another page really
	// exists, instead of assuming offset+limit lines up with the data.
	fetchFilter := filter
	if filter.Limit > 0 {
		fetchFilter.Limit = filter.Limit + 1
	}

	articles, err := s.List(ctx, fetchFilter)
	if err != nil {
		return nil, err
	}

	hasNext := false
	if filter.Limit > 0 && len(articles) > filter.Limit {
		hasNext = true
		articles = articles[:filter.Limit]
	}

	page := 1
	if filter.Limit > 0 {
		page = filter.Offset/filter.Limit + 1
	}

	result := model.NewPaginated(articles, total, page, filter.Limit)
	result.HasNext = hasNext
	return result, nil
}

func (s *ArticleStore) Update(ctx context.Context, article *model.Article) error {
	query := `
		UPDATE articles
		SET source_id = ?, title = ?, url = ?, content_text = ?, content_html = ?,
		    image_url = ?, language = ?, configured_language = ?, updated_at = ?
		WHERE id = ?
	`

	configured := article.ConfiguredLanguage
	if configured == "" {
		configured = string(article.Language)
	}

	result, err := s.db.ExecContext(ctx, query,
		article.SourceID,
		article.Title,
		article.URL,
		article.ContentText,
		article.ContentHTML,
		article.ImageURL,
		string(article.Language),
		configured,
		time.Now().UTC().UnixMilli(),
		article.ID,
	)
	if err != nil {
		return fmt.Errorf("failed to update article: %w", err)
	}

	rowsAffected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("failed to get rows affected: %w", err)
	}
	if rowsAffected == 0 {
		return fmt.Errorf("article with id %d not found", article.ID)
	}
	return nil
}

func (s *ArticleStore) Delete(ctx context.Context, id int64) error {
	result, err := s.db.ExecContext(ctx, `DELETE FROM articles WHERE id = ?`, id)
	if err != nil {
		return fmt.Errorf("failed to delete article: %w", err)
	}

	rowsAffected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("failed to get rows affected: %w", err)
	}
	if rowsAffected == 0 {
		return fmt.Errorf("article with id %d not found", id)
	}
	return nil
}

func (s *ArticleStore) ExistsByURL(ctx context.Context, url string) (bool, error) {
	query := `SELECT 1 FROM articles WHERE canonical_url = ? LIMIT 1`

	var exists int
	err := s.db.QueryRowContext(ctx, query, canonical.URL(url)).Scan(&exists)
	if err != nil {
		if err == sql.ErrNoRows {
			return false, nil
		}
		return false, fmt.Errorf("failed to check article existence: %w", err)
	}
	return true, nil
}

// PruneOlderThan deletes articles ingested before the cutoff and returns how
// many rows were removed. The FTS index is kept in sync by the delete trigger
// on articles, so no separate FTS maintenance is needed.
func (s *ArticleStore) PruneOlderThan(ctx context.Context, cutoff time.Time) (int64, error) {
	result, err := s.db.ExecContext(ctx, `DELETE FROM articles WHERE ingested_at < ?`, cutoff.UTC().UnixMilli())
	if err != nil {
		return 0, fmt.Errorf("failed to prune articles: %w", err)
	}

	deleted, err := result.RowsAffected()
	if err != nil {
		return 0, fmt.Errorf("failed to count pruned articles: %w", err)
	}
	return deleted, nil
}

func (s *ArticleStore) buildListQuery(filter model.ArticleFilter) (string, []interface{}) {
	fc := buildFilterConditions(filter.Languages, filter.SourceIDs, filter.StartDate, filter.EndDate, "")

	if filter.BeforeID != nil {
		fc.clauses = append(fc.clauses, "id < ?")
		fc.args = append(fc.args, *filter.BeforeID)
	}

	query := `SELECT ` + v1ListColumns + ` FROM articles`

	if len(fc.clauses) > 0 {
		query += " WHERE " + strings.Join(fc.clauses, " AND ")
	}

	query += " ORDER BY id DESC"

	if filter.Limit > 0 {
		query += " LIMIT ?"
		fc.args = append(fc.args, filter.Limit)
	}
	if filter.Offset > 0 {
		query += " OFFSET ?"
		fc.args = append(fc.args, filter.Offset)
	}
	return query, fc.args
}

func (s *ArticleStore) buildCountQuery(filter model.ArticleFilter) (string, []interface{}) {
	fc := buildFilterConditions(filter.Languages, filter.SourceIDs, filter.StartDate, filter.EndDate, "")

	query := `SELECT COUNT(*) FROM articles`
	if len(fc.clauses) > 0 {
		query += " WHERE " + strings.Join(fc.clauses, " AND ")
	}
	return query, fc.args
}

type filterConditions struct {
	clauses []string
	args    []interface{}
}

// buildFilterConditions builds the v1 filtering clauses. The v1 date range
// filters the frozen published_at expression, so "publisher date, else when we
// scraped it" keeps its old meaning.
func buildFilterConditions(languages, sourceIDs []string, startDate, endDate *time.Time, tableAlias string) filterConditions {
	var fc filterConditions

	if tableAlias != "" {
		tableAlias += "."
	}

	if len(languages) > 0 {
		placeholders := make([]string, len(languages))
		for i, lang := range languages {
			placeholders[i] = "?"
			fc.args = append(fc.args, lang)
		}
		fc.clauses = append(fc.clauses, fmt.Sprintf("%slanguage IN (%s)", tableAlias, strings.Join(placeholders, ", ")))
	}

	if len(sourceIDs) > 0 {
		placeholders := make([]string, len(sourceIDs))
		for i, source := range sourceIDs {
			placeholders[i] = "?"
			fc.args = append(fc.args, source)
		}
		fc.clauses = append(fc.clauses, fmt.Sprintf("%ssource_id IN (%s)", tableAlias, strings.Join(placeholders, ", ")))
	}

	publishedExpression := fmt.Sprintf("COALESCE(%spublished_at_ms, %singested_at)", tableAlias, tableAlias)
	if startDate != nil {
		fc.clauses = append(fc.clauses, publishedExpression+" >= ?")
		fc.args = append(fc.args, startDate.UTC().UnixMilli())
	}
	if endDate != nil {
		fc.clauses = append(fc.clauses, publishedExpression+" <= ?")
		fc.args = append(fc.args, endDate.UTC().UnixMilli())
	}

	return fc
}
