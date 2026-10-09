package handler

import (
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"sort"
	"strconv"
	"time"

	"ipmanlk/cnapi/internal/api/cursor"
	"ipmanlk/cnapi/internal/api/dto"
	"ipmanlk/cnapi/internal/model"
	"ipmanlk/cnapi/internal/version"
	"ipmanlk/cnapi/pkg/httpx"
)

// V2ArticleStore is the narrow keyset read surface the v2 article handlers need.
type V2ArticleStore interface {
	ListFeed(ctx context.Context, query model.FeedQuery) ([]*model.Article, error)
	ListRecent(ctx context.Context, query model.RecentQuery) ([]*model.Article, error)
	ListRelated(ctx context.Context, query model.RelatedQuery) ([]*model.Article, error)
	GetByIDV2(ctx context.Context, id int64) (*model.Article, error)
}

// V2SearchStore is the v2 search read surface.
type V2SearchStore interface {
	SearchV2(ctx context.Context, query model.SearchQueryV2) ([]*model.SearchResult, error)
}

// SourceCoverageStore reports per-source, per-language article counts.
type SourceCoverageStore interface {
	ListSourceCoverage(ctx context.Context, language string) ([]model.SourceCoverage, error)
}

// SourceCatalog lists configured sources with their metadata.
type SourceCatalog interface {
	AllSources() []model.SourceMetadata
}

// DBPinger reports database reachability for the health endpoint.
type DBPinger interface {
	PingContext(ctx context.Context) error
}

// HealthReader reports per-source scrape health for the health endpoint.
type HealthReader interface {
	ListSourceHealth(ctx context.Context) ([]model.SourceHealth, error)
}

// V2Handler serves the /api/v2 endpoints.
type V2Handler struct {
	articles   V2ArticleStore
	search     V2SearchStore
	coverage   SourceCoverageStore
	resolver   SourceResolver
	catalog    SourceCatalog
	pinger     DBPinger
	health     HealthReader
	cursorCode cursor.Codec
}

// NewV2Handler wires the v2 handler dependencies. A health reader is optional
// so a deployment without scrape health still serves the endpoint.
func NewV2Handler(
	articles V2ArticleStore,
	search V2SearchStore,
	coverage SourceCoverageStore,
	resolver SourceResolver,
	catalog SourceCatalog,
	pinger DBPinger,
	health ...HealthReader,
) *V2Handler {
	handler := &V2Handler{
		articles:   articles,
		search:     search,
		coverage:   coverage,
		resolver:   resolver,
		catalog:    catalog,
		pinger:     pinger,
		cursorCode: cursor.New(),
	}
	if len(health) > 0 {
		handler.health = health[0]
	}
	return handler
}

func (h *V2Handler) problem(w http.ResponseWriter, r *http.Request, status int, code, detail string) {
	httpx.RespondProblem(w, r, status, code, detail)
}

func (h *V2Handler) respondParamError(w http.ResponseWriter, r *http.Request, err error) {
	var paramErr *dto.ParamError
	if errors.As(err, &paramErr) {
		h.problem(w, r, http.StatusBadRequest, paramErr.Code, paramErr.Detail)
		return
	}
	h.problem(w, r, http.StatusBadRequest, "invalid_parameter", err.Error())
}

// item maps a stored article to the shared v2 shape.
func (h *V2Handler) item(article *model.Article, includeExcerpt bool) dto.V2Item {
	name, ok := h.resolver.GetSourceNameByID(article.SourceID)
	if !ok {
		slog.Debug("source name not found in registry", "source_id", article.SourceID)
	}

	var excerpt *string
	if includeExcerpt && article.Excerpt != nil && *article.Excerpt != "" {
		excerpt = article.Excerpt
	}

	var image *dto.V2Image
	if article.ImageURL != nil && *article.ImageURL != "" {
		image = &dto.V2Image{URL: *article.ImageURL, Width: article.ImageWidth, Height: article.ImageHeight}
	}

	return dto.V2Item{
		ID:         strconv.FormatInt(article.ID, 10),
		Source:     dto.V2SourceRef{ID: article.SourceID, Name: name},
		Title:      article.Title,
		URL:        article.URL,
		Language:   string(article.Language),
		IngestedAt: dto.FormatMillis(article.IngestedAtMillis),
		Excerpt:    excerpt,
		Image:      image,
	}
}

// listEnvelope slices the extra row and builds the next cursor from the last
// returned item's keyset.
func (h *V2Handler) listEnvelope(articles []*model.Article, pageSize int, includeExcerpt bool) dto.V2ListEnvelope {
	hasMore := len(articles) > pageSize
	if hasMore {
		articles = articles[:pageSize]
	}

	items := make([]dto.V2Item, 0, len(articles))
	for _, article := range articles {
		items = append(items, h.item(article, includeExcerpt))
	}

	var next *string
	if hasMore && len(articles) > 0 {
		last := articles[len(articles)-1]
		encoded := h.cursorCode.Encode(model.Keyset{IngestedAtMillis: last.IngestedAtMillis, ID: last.ID})
		next = &encoded
	}

	return dto.V2ListEnvelope{
		Items:       items,
		NextCursor:  next,
		HasMore:     next != nil,
		GeneratedAt: time.Now().UTC().Format(time.RFC3339),
	}
}

func (h *V2Handler) decodeCursor(raw string) (*model.Keyset, error) {
	if raw == "" {
		return nil, nil
	}
	keyset, err := h.cursorCode.Decode(raw)
	if err != nil {
		return nil, err
	}
	return &keyset, nil
}

// List serves GET /api/v2/articles.
func (h *V2Handler) List(w http.ResponseWriter, r *http.Request) {
	params, err := dto.ParseV2FeedParams(r)
	if err != nil {
		h.respondParamError(w, r, err)
		return
	}

	keyset, err := h.decodeCursor(params.Cursor)
	if err != nil {
		h.problem(w, r, http.StatusBadRequest, "invalid_cursor", "cursor is invalid or expired")
		return
	}

	var sinceMillis *int64
	if params.Since != nil {
		millis := params.Since.UTC().UnixMilli()
		sinceMillis = &millis
	}

	articles, err := h.articles.ListFeed(r.Context(), model.FeedQuery{
		Language:    params.Language,
		SourceIDs:   params.SourceIDs,
		SinceMillis: sinceMillis,
		Cursor:      keyset,
		Limit:       params.PageSize,
	})
	if err != nil {
		slog.Error("failed to list v2 feed", "error", err)
		h.problem(w, r, http.StatusInternalServerError, "internal_error", "failed to retrieve articles")
		return
	}

	httpx.RespondJSON(w, http.StatusOK, h.listEnvelope(articles, params.PageSize, params.IncludeExcerpt))
}

// Get serves GET /api/v2/articles/{id}.
func (h *V2Handler) Get(w http.ResponseWriter, r *http.Request) {
	id, err := httpx.ParsePathInt64(r, "id")
	if err != nil {
		h.problem(w, r, http.StatusBadRequest, "invalid_id", "article id must be an integer")
		return
	}

	params, err := dto.ParseV2DetailParams(r)
	if err != nil {
		h.respondParamError(w, r, err)
		return
	}

	article, err := h.articles.GetByIDV2(r.Context(), id)
	if err != nil {
		slog.Error("failed to get v2 article", "id", id, "error", err)
		h.problem(w, r, http.StatusInternalServerError, "internal_error", "failed to retrieve article")
		return
	}
	if article == nil {
		h.problem(w, r, http.StatusNotFound, "article_not_found", "article not found")
		return
	}

	detail := dto.V2Detail{
		V2Item:      h.item(article, true),
		Content:     contentOf(article),
		ContentText: nil,
	}
	if params.IncludeContentText {
		text := article.ContentText
		detail.ContentText = &text
	}

	httpx.RespondJSON(w, http.StatusOK, detail)
}

// Related serves GET /api/v2/articles/{id}/related.
func (h *V2Handler) Related(w http.ResponseWriter, r *http.Request) {
	id, err := httpx.ParsePathInt64(r, "id")
	if err != nil {
		h.problem(w, r, http.StatusBadRequest, "invalid_id", "article id must be an integer")
		return
	}

	params, err := dto.ParseV2RelatedParams(r)
	if err != nil {
		h.respondParamError(w, r, err)
		return
	}

	article, err := h.articles.GetByIDV2(r.Context(), id)
	if err != nil {
		slog.Error("failed to get v2 article for related", "id", id, "error", err)
		h.problem(w, r, http.StatusInternalServerError, "internal_error", "failed to retrieve article")
		return
	}
	if article == nil {
		h.problem(w, r, http.StatusNotFound, "article_not_found", "article not found")
		return
	}

	related, err := h.articles.ListRelated(r.Context(), model.RelatedQuery{
		ArticleID: article.ID,
		SourceID:  article.SourceID,
		Language:  params.Language,
		Limit:     params.Limit,
	})
	if err != nil {
		slog.Error("failed to list related articles", "id", id, "error", err)
		h.problem(w, r, http.StatusInternalServerError, "internal_error", "failed to retrieve related articles")
		return
	}

	httpx.RespondJSON(w, http.StatusOK, h.listEnvelope(related, params.Limit, true))
}

// Recent serves GET /api/v2/articles/recent.
func (h *V2Handler) Recent(w http.ResponseWriter, r *http.Request) {
	params, err := dto.ParseV2RecentParams(r)
	if err != nil {
		h.respondParamError(w, r, err)
		return
	}

	keyset, err := h.decodeCursor(params.Cursor)
	if err != nil {
		h.problem(w, r, http.StatusBadRequest, "invalid_cursor", "cursor is invalid or expired")
		return
	}

	articles, err := h.articles.ListRecent(r.Context(), model.RecentQuery{
		SourceID: params.SourceID,
		Language: params.Language,
		Cursor:   keyset,
		Limit:    params.PageSize,
	})
	if err != nil {
		slog.Error("failed to list recent articles", "error", err)
		h.problem(w, r, http.StatusInternalServerError, "internal_error", "failed to retrieve articles")
		return
	}

	httpx.RespondJSON(w, http.StatusOK, h.listEnvelope(articles, params.PageSize, true))
}

// Search serves GET /api/v2/search.
func (h *V2Handler) Search(w http.ResponseWriter, r *http.Request) {
	params, err := dto.ParseV2SearchParams(r)
	if err != nil {
		var paramErr *dto.ParamError
		if errors.As(err, &paramErr) {
			status := http.StatusBadRequest
			if paramErr.Code == "invalid_query" {
				status = http.StatusUnprocessableEntity
			}
			h.problem(w, r, status, paramErr.Code, paramErr.Detail)
			return
		}
		h.respondParamError(w, r, err)
		return
	}

	keyset, err := h.decodeCursor(params.Cursor)
	if err != nil {
		h.problem(w, r, http.StatusBadRequest, "invalid_cursor", "cursor is invalid or expired")
		return
	}

	results, err := h.search.SearchV2(r.Context(), model.SearchQueryV2{
		Query:     params.Query,
		Language:  params.Language,
		SourceIDs: params.SourceIDs,
		Cursor:    keyset,
		Limit:     params.PageSize,
	})
	if err != nil {
		if errors.Is(err, model.ErrMalformedQuery) {
			slog.Debug("rejecting malformed v2 search query", "error", err)
			h.problem(w, r, http.StatusBadRequest, "invalid_query", "search query is malformed")
			return
		}
		slog.Error("failed to search v2 articles", "error", err)
		h.problem(w, r, http.StatusInternalServerError, "internal_error", "failed to search articles")
		return
	}

	httpx.RespondJSON(w, http.StatusOK, h.searchEnvelope(results, params.PageSize))
}

func (h *V2Handler) searchEnvelope(results []*model.SearchResult, pageSize int) dto.V2SearchEnvelope {
	hasMore := len(results) > pageSize
	if hasMore {
		results = results[:pageSize]
	}

	items := make([]dto.V2SearchItem, 0, len(results))
	for _, result := range results {
		items = append(items, dto.V2SearchItem{
			V2Item:    h.item(&result.Article, true),
			Relevance: result.RelevanceScore,
			Snippet:   result.Snippet,
		})
	}

	var next *string
	if hasMore && len(results) > 0 {
		last := results[len(results)-1]
		encoded := h.cursorCode.Encode(model.Keyset{IngestedAtMillis: last.IngestedAtMillis, ID: last.ID})
		next = &encoded
	}

	return dto.V2SearchEnvelope{
		Items:       items,
		NextCursor:  next,
		HasMore:     next != nil,
		GeneratedAt: time.Now().UTC().Format(time.RFC3339),
	}
}

// Sources serves GET /api/v2/sources.
func (h *V2Handler) Sources(w http.ResponseWriter, r *http.Request) {
	language, err := parseV2LanguageQuery(r)
	if err != nil {
		h.respondParamError(w, r, err)
		return
	}

	coverage, err := h.coverage.ListSourceCoverage(r.Context(), "")
	if err != nil {
		slog.Error("failed to list source coverage", "error", err)
		h.problem(w, r, http.StatusInternalServerError, "internal_error", "failed to retrieve sources")
		return
	}

	catalog := map[string]dto.V2Source{}
	for _, source := range h.catalog.AllSources() {
		catalog[source.ID] = dto.V2Source{
			ID:        source.ID,
			Name:      source.Name,
			Languages: []string{},
			Homepage:  source.Homepage,
		}
	}

	seen := map[string]int{}
	items := []dto.V2Source{}
	for _, entry := range coverage {
		index, found := seen[entry.SourceID]
		if !found {
			source, ok := catalog[entry.SourceID]
			if !ok {
				source = dto.V2Source{ID: entry.SourceID, Languages: []string{}}
			}
			items = append(items, source)
			index = len(items) - 1
			seen[entry.SourceID] = index
		}
		items[index].Languages = append(items[index].Languages, entry.Language)
	}
	sort.Slice(items, func(i, j int) bool { return items[i].ID < items[j].ID })
	if language != "" {
		filtered := make([]dto.V2Source, 0, len(items))
		for _, source := range items {
			for _, coveredLanguage := range source.Languages {
				if coveredLanguage == language {
					filtered = append(filtered, source)
					break
				}
			}
		}
		items = filtered
	}

	httpx.RespondJSON(w, http.StatusOK, dto.V2SourcesEnvelope{
		Items:       items,
		GeneratedAt: time.Now().UTC().Format(time.RFC3339),
	})
}

// Health serves GET /api/v2/health.
func (h *V2Handler) Health(w http.ResponseWriter, r *http.Request) {
	payload := dto.V2Health{
		Status:  "ok",
		Version: version.Number,
		GitSHA:  version.SHA,
		DB:      "ok",
	}
	status := http.StatusOK

	ctx, cancel := context.WithTimeout(r.Context(), 2*time.Second)
	defer cancel()
	if err := h.pinger.PingContext(ctx); err != nil {
		slog.Error("health check database ping failed", "error", err)
		payload.Status = "degraded"
		payload.DB = "error"
		status = http.StatusServiceUnavailable
	}

	h.fillSourceHealth(r.Context(), &payload)

	httpx.RespondJSON(w, status, payload)
}

// fillSourceHealth adds the run timestamp and the healthy/total source counts.
// A source counts as unhealthy when any of its languages is backing off.
func (h *V2Handler) fillSourceHealth(ctx context.Context, payload *dto.V2Health) {
	if h.health == nil || h.catalog == nil {
		return
	}

	rows, err := h.health.ListSourceHealth(ctx)
	if err != nil {
		slog.Warn("failed to read source health for the health endpoint", "error", err)
		return
	}

	total := len(h.catalog.AllSources())
	known := make(map[string]bool, total)
	for _, source := range h.catalog.AllSources() {
		known[source.ID] = true
	}

	unhealthy := map[string]bool{}
	var lastAttempt int64
	for _, row := range rows {
		if row.LastAttemptMillis > lastAttempt {
			lastAttempt = row.LastAttemptMillis
		}
		// Health is keyed by source ID. Rows written under an old key, or for
		// a source that no longer exists, must not skew the healthy count.
		if row.ConsecutiveFailures > 0 && known[row.SourceID] {
			unhealthy[row.SourceID] = true
		}
	}

	healthy := total - len(unhealthy)
	if healthy < 0 {
		healthy = 0
	}
	payload.SourcesTotal = &total
	payload.SourcesHealthy = &healthy

	if lastAttempt > 0 {
		formatted := time.UnixMilli(lastAttempt).UTC().Format(time.RFC3339)
		payload.LastRun = &formatted
	}
}

func contentOf(article *model.Article) dto.V2Content {
	version := int64(0)
	if article.ContentBlocksVersion != nil {
		version = *article.ContentBlocksVersion
	}

	blocks := json.RawMessage("[]")
	if article.ContentBlocks != nil && json.Valid([]byte(*article.ContentBlocks)) {
		blocks = json.RawMessage(*article.ContentBlocks)
	}

	return dto.V2Content{Version: version, Blocks: blocks}
}

// parseV2LanguageQuery validates the single language parameter used by sources.
func parseV2LanguageQuery(r *http.Request) (string, error) {
	language := r.URL.Query().Get("language")
	if language == "" {
		return "", nil
	}
	if !model.IsValidLanguage(language) {
		return "", &dto.ParamError{Code: "invalid_language", Detail: "language must be one of: en, si, ta"}
	}
	return language, nil
}
