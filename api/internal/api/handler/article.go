// Package handler implements the HTTP handlers for the Ceylon News API,
// translating requests into store calls and shaping responses.
package handler

import (
	"context"
	"log/slog"
	"net/http"
	"time"

	"ipmanlk/cnapi/internal/api/dto"
	"ipmanlk/cnapi/internal/model"
	"ipmanlk/cnapi/pkg/httpx"
)

type ArticleService interface {
	GetByIDWithFilter(ctx context.Context, id int64, filter model.ArticleFilter) (*model.Article, error)
	ListPaginated(ctx context.Context, filter model.ArticleFilter) (*model.Paginated[*model.Article], error)
}

// ArticleListResponse is the frozen v1 list item shape. The time fields are
// projected from the clean columns by the store. This shape only exists while
// the old Android app is still served; nothing new should depend on it.
type ArticleListResponse struct {
	ID          int64     `json:"id"`
	SourceID    string    `json:"source_id"`
	SourceName  string    `json:"source_name"`
	Title       string    `json:"title"`
	URL         string    `json:"url"`
	ImageURL    *string   `json:"image_url,omitempty"`
	Language    string    `json:"language"`
	PublishedAt time.Time `json:"published_at"`
	// CreatedAt is when the article entered the database. Scraped publication
	// dates are often wrong, so clients should use this for "how recent is
	// this?" and keep published_at only as the publisher's claim.
	CreatedAt time.Time `json:"created_at"`
}

type ArticleResponse struct {
	ID          int64     `json:"id"`
	SourceID    string    `json:"source_id"`
	SourceName  string    `json:"source_name"`
	Title       string    `json:"title"`
	URL         string    `json:"url"`
	ContentHTML string    `json:"content_html,omitempty"`
	ContentText *string   `json:"content_text,omitempty"`
	ImageURL    *string   `json:"image_url,omitempty"`
	Language    string    `json:"language"`
	PublishedAt time.Time `json:"published_at"`
	CreatedAt   time.Time `json:"created_at"`
}

type ArticleHandler struct {
	articleService ArticleService
	sourceResolver SourceResolver
}

func NewArticleHandler(articleService ArticleService, sourceResolver SourceResolver) *ArticleHandler {
	return &ArticleHandler{
		articleService: articleService,
		sourceResolver: sourceResolver,
	}
}

func (h *ArticleHandler) toArticleListResponse(article *model.Article) ArticleListResponse {
	sourceName, ok := h.sourceResolver.GetSourceNameByID(article.SourceID)
	if !ok {
		slog.Debug("source name not found in registry", "source_id", article.SourceID)
	}
	return ArticleListResponse{
		ID:          article.ID,
		SourceID:    article.SourceID,
		SourceName:  sourceName,
		Title:       article.Title,
		URL:         article.URL,
		ImageURL:    article.ImageURL,
		Language:    string(article.Language),
		PublishedAt: article.PublishedAt,
		CreatedAt:   article.CreatedAt,
	}
}

func (h *ArticleHandler) List(w http.ResponseWriter, r *http.Request) {
	pagination, err := dto.ParsePaginationRequest(r)
	if err != nil {
		httpx.RespondBadRequest(w, err.Error())
		return
	}

	filterParams, err := dto.ParseArticleFilterRequest(r)
	if err != nil {
		httpx.RespondBadRequest(w, err.Error())
		return
	}

	sourceIDs := filterParams.SourceIDs

	filter := model.ArticleFilter{
		Languages: filterParams.Languages,
		SourceIDs: sourceIDs,
		StartDate: filterParams.StartDate,
		EndDate:   filterParams.EndDate,
		Limit:     pagination.Limit,
		Offset:    pagination.Offset,
		BeforeID:  filterParams.BeforeID,
	}

	result, err := h.articleService.ListPaginated(r.Context(), filter)
	if err != nil {
		slog.Error("failed to list articles", "error", err)
		httpx.RespondInternalError(w, "failed to retrieve articles")
		return
	}

	response := model.TransformPaginated(result, h.toArticleListResponse)
	httpx.RespondPaginated(w, response)
}

func (h *ArticleHandler) GetByID(w http.ResponseWriter, r *http.Request) {
	id, err := httpx.ParsePathInt64(r, "id")
	if err != nil {
		httpx.RespondBadRequest(w, err.Error())
		return
	}

	includeText := r.URL.Query().Get("include_text") == "true"
	filter := model.ArticleFilter{IncludeText: includeText}

	article, err := h.articleService.GetByIDWithFilter(r.Context(), id, filter)
	if err != nil {
		slog.Error("failed to get article", "id", id, "error", err)
		httpx.RespondInternalError(w, "failed to retrieve article")
		return
	}

	if article == nil {
		httpx.RespondNotFound(w, "article not found")
		return
	}

	sourceName, ok := h.sourceResolver.GetSourceNameByID(article.SourceID)
	if !ok {
		slog.Debug("source name not found in registry", "source_id", article.SourceID)
	}
	response := ArticleResponse{
		ID:          article.ID,
		SourceID:    article.SourceID,
		SourceName:  sourceName,
		Title:       article.Title,
		URL:         article.URL,
		ContentHTML: article.ContentHTML,
		ImageURL:    article.ImageURL,
		Language:    string(article.Language),
		PublishedAt: article.PublishedAt,
		CreatedAt:   article.CreatedAt,
	}

	if includeText {
		response.ContentText = &article.ContentText
	}

	httpx.RespondJSON(w, http.StatusOK, response)
}
