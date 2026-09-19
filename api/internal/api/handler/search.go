package handler

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"time"

	"ipmanlk/cnapi/internal/api/dto"
	"ipmanlk/cnapi/internal/model"
	"ipmanlk/cnapi/pkg/httpx"
)

// SearchStore is the narrow slice of the search store that SearchHandler needs.
// It is satisfied by *store.SearchStore.
type SearchStore interface {
	Search(ctx context.Context, filter model.SearchFilter) (*model.Paginated[*model.SearchResult], error)
	GetAvailableSources(ctx context.Context) ([]string, error)
	GetAvailableLanguages(ctx context.Context) ([]string, error)
	GetSourcesByLanguage(ctx context.Context, language string) ([]model.SourceInfo, error)
	GetRecentArticles(ctx context.Context, languages []string, sourceIDs []string, limit int) ([]*model.Article, error)
}

type SearchResultResponse struct {
	ID             int64     `json:"id"`
	SourceID       string    `json:"source_id"`
	SourceName     string    `json:"source_name"`
	Title          string    `json:"title"`
	URL            string    `json:"url"`
	ImageURL       *string   `json:"image_url,omitempty"`
	Language       string    `json:"language"`
	PublishedAt    time.Time `json:"published_at"`
	CreatedAt      time.Time `json:"created_at"`
	RelevanceScore float64   `json:"relevance_score"`
	Snippet        string    `json:"snippet,omitempty"`
}

type SearchHandler struct {
	searchStore    SearchStore
	sourceResolver SourceResolver
}

func NewSearchHandler(searchStore SearchStore, sourceResolver SourceResolver) *SearchHandler {
	return &SearchHandler{
		searchStore:    searchStore,
		sourceResolver: sourceResolver,
	}
}

func (h *SearchHandler) toSearchResultResponse(result *model.SearchResult) SearchResultResponse {
	sourceName, ok := h.sourceResolver.GetSourceNameByID(result.SourceID)
	if !ok {
		slog.Debug("source name not found in registry", "source_id", result.SourceID)
	}
	return SearchResultResponse{
		ID:             result.ID,
		SourceID:       result.SourceID,
		SourceName:     sourceName,
		Title:          result.Title,
		URL:            result.URL,
		ImageURL:       result.ImageURL,
		Language:       string(result.Language),
		PublishedAt:    result.PublishedAt,
		CreatedAt:      result.CreatedAt,
		RelevanceScore: result.RelevanceScore,
		Snippet:        result.Snippet,
	}
}

func (h *SearchHandler) Search(w http.ResponseWriter, r *http.Request) {
	pagination, err := dto.ParsePaginationRequest(r)
	if err != nil {
		httpx.RespondBadRequest(w, err.Error())
		return
	}

	searchParams, err := dto.ParseSearchFilterRequest(r)
	if err != nil {
		httpx.RespondBadRequest(w, err.Error())
		return
	}

	sourceIDs := searchParams.SourceIDs

	filter := model.SearchFilter{
		Query:     searchParams.Query,
		Languages: searchParams.Languages,
		SourceIDs: sourceIDs,
		StartDate: searchParams.StartDate,
		EndDate:   searchParams.EndDate,
		Limit:     pagination.Limit,
		Offset:    pagination.Offset,
		BeforeID:  searchParams.BeforeID,
	}

	paginatedResult, err := h.searchStore.Search(r.Context(), filter)
	if err != nil {
		switch {
		case errors.Is(err, model.ErrEmptyQuery):
			httpx.RespondBadRequest(w, err.Error())
		case errors.Is(err, model.ErrQueryTooShort):
			httpx.RespondBadRequest(w, err.Error())
		case errors.Is(err, model.ErrMalformedQuery):
			// The wrapped driver error may quote internal SQL details; keep the
			// client-visible message generic and log the specifics instead.
			slog.Debug("rejecting malformed search query", "error", err)
			httpx.RespondBadRequest(w, model.ErrMalformedQuery.Error())
		default:
			slog.Error("failed to search articles", "query", searchParams.Query, "error", err)
			httpx.RespondInternalError(w, "failed to search articles")
		}
		return
	}

	response := model.TransformPaginated(paginatedResult, h.toSearchResultResponse)
	httpx.RespondPaginated(w, response)
}

func (h *SearchHandler) GetAvailableSources(w http.ResponseWriter, r *http.Request) {
	sources, err := h.searchStore.GetAvailableSources(r.Context())
	if err != nil {
		slog.Error("failed to get available sources", "error", err)
		httpx.RespondInternalError(w, "failed to retrieve sources")
		return
	}

	httpx.RespondJSON(w, http.StatusOK, map[string]any{
		"sources": sources,
	})
}

func (h *SearchHandler) GetAvailableLanguages(w http.ResponseWriter, r *http.Request) {
	languages, err := h.searchStore.GetAvailableLanguages(r.Context())
	if err != nil {
		slog.Error("failed to get available languages", "error", err)
		httpx.RespondInternalError(w, "failed to retrieve languages")
		return
	}

	httpx.RespondJSON(w, http.StatusOK, map[string]any{
		"languages": languages,
	})
}

func (h *SearchHandler) GetSourcesByLanguage(w http.ResponseWriter, r *http.Request) {
	language := httpx.ParseQueryString(r, "language", "")
	if language == "" {
		httpx.RespondBadRequest(w, "query parameter 'language' is required")
		return
	}

	sources, err := h.searchStore.GetSourcesByLanguage(r.Context(), language)
	if err != nil {
		slog.Error("failed to get sources by language", "language", language, "error", err)
		httpx.RespondInternalError(w, "failed to retrieve sources")
		return
	}

	// Fill in each source's name from the registry.
	for i := range sources {
		if name, ok := h.sourceResolver.GetSourceNameByID(sources[i].ID); ok {
			sources[i].Name = name
		}
	}

	httpx.RespondJSON(w, http.StatusOK, map[string]any{
		"language": language,
		"sources":  sources,
	})
}

func (h *SearchHandler) GetRecentArticles(w http.ResponseWriter, r *http.Request) {
	languages := httpx.ParseQueryStringsFromCSV(r, "languages")
	sourceIDs := httpx.ParseQueryStrings(r, "source_ids")

	// Reuse the shared pagination rules (default 20, bounded 1..100) so an
	// unbounded limit=0 can't dump the whole table in one response.
	pagination, err := dto.ParsePaginationRequest(r)
	if err != nil {
		httpx.RespondBadRequest(w, err.Error())
		return
	}

	articles, err := h.searchStore.GetRecentArticles(r.Context(), languages, sourceIDs, pagination.Limit)
	if err != nil {
		slog.Error("failed to get recent articles", "error", err)
		httpx.RespondInternalError(w, "failed to retrieve recent articles")
		return
	}

	searchResponses := make([]SearchResultResponse, len(articles))
	for i, article := range articles {
		searchResponses[i] = h.toSearchResultResponse(&model.SearchResult{Article: *article})
	}

	httpx.RespondJSON(w, http.StatusOK, map[string]any{
		"articles": searchResponses,
		"count":    len(searchResponses),
	})
}
