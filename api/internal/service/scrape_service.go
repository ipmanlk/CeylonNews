// Package service orchestrates concurrent scraping across all configured
// sources using the scraper registry and split worker pools.
package service

import (
	"context"
	"errors"
	"log/slog"
	"sync"
	"time"

	"ipmanlk/cnapi/internal/fetchpolicy"
	"ipmanlk/cnapi/internal/model"
	"ipmanlk/cnapi/internal/scraper"
)

type ScrapeResult struct {
	Articles []model.ScrapedArticle
	// SourceID is the stable source identifier, used to key health rows and
	// adaptive backoff. SourceName is the display name, used in logs.
	SourceID     string
	SourceName   string
	Language     model.Language
	ArticleCount int
	Success      bool
	Error        error
	// Duration is how long the source language took to scrape.
	Duration time.Duration
	// DisabledReason records why a source was skipped, for example when
	// robots.txt disallowed its feed.
	DisabledReason string
}

// TaskFilter decides whether a source language is scraped in this run. It is
// used for adaptive backoff; a nil filter scrapes everything.
type TaskFilter func(sourceID string, language model.Language) (skip bool, reason string)

type ScrapeService struct {
	registry *scraper.Registry
}

func NewScrapeService(registry *scraper.Registry) *ScrapeService {
	return &ScrapeService{registry: registry}
}

type scrapeTask struct {
	scraper  scraper.Scraper
	language model.Language
}

// ScrapeAllConcurrent fans out scraping across all sources using separate HTTP
// and browser worker pools. Results are streamed on the returned channel, which
// is closed when all workers finish. Tasks the filter skips are not dispatched
// and produce no result.
func (s *ScrapeService) ScrapeAllConcurrent(ctx context.Context, httpWorkers, browserWorkers, batchSize int, filter TaskFilter) <-chan ScrapeResult {
	resultChan := make(chan ScrapeResult, httpWorkers+browserWorkers)

	var httpTasks []scrapeTask
	var browserTasks []scrapeTask

	scrapers := s.registry.GetScrapers()
	for _, sc := range scrapers {
		for _, lang := range sc.Languages() {
			if filter != nil {
				if skip, _ := filter(sc.ID(), lang); skip {
					continue
				}
			}
			task := scrapeTask{scraper: sc, language: lang}
			if sc.UsesBrowser(lang) {
				browserTasks = append(browserTasks, task)
			} else {
				httpTasks = append(httpTasks, task)
			}
		}
	}

	go func() {
		defer close(resultChan)

		var wg sync.WaitGroup

		httpCh := make(chan scrapeTask, len(httpTasks))
		for i := 0; i < httpWorkers; i++ {
			wg.Add(1)
			go s.worker(ctx, httpCh, resultChan, batchSize, &wg)
		}

		browserCh := make(chan scrapeTask, len(browserTasks))
		for i := 0; i < browserWorkers; i++ {
			wg.Add(1)
			go s.worker(ctx, browserCh, resultChan, batchSize, &wg)
		}

		for _, task := range httpTasks {
			select {
			case httpCh <- task:
			case <-ctx.Done():
				close(httpCh)
				close(browserCh)
				wg.Wait()
				return
			}
		}
		close(httpCh)

		for _, task := range browserTasks {
			select {
			case browserCh <- task:
			case <-ctx.Done():
				close(browserCh)
				wg.Wait()
				return
			}
		}
		close(browserCh)

		wg.Wait()
	}()

	return resultChan
}

func (s *ScrapeService) worker(ctx context.Context, tasks <-chan scrapeTask, results chan<- ScrapeResult, batchSize int, wg *sync.WaitGroup) {
	defer wg.Done()

	for task := range tasks {
		select {
		case <-ctx.Done():
			return
		default:
			start := time.Now()
			articles, err := task.scraper.Scrape(ctx, task.language)

			result := ScrapeResult{
				SourceID:   task.scraper.ID(),
				SourceName: task.scraper.Name(),
				Language:   task.language,
				Success:    err == nil,
				Error:      err,
				Duration:   time.Since(start),
			}
			if errors.Is(err, fetchpolicy.ErrRobotsDisallowed) {
				result.DisabledReason = "robots_disallowed"
			}

			if err != nil {
				slog.Warn("failed to scrape from source",
					"source", task.scraper.Name(),
					"language", task.language,
					"error", err,
				)
				result.ArticleCount = 0
				result.Articles = nil
				select {
				case results <- result:
				case <-ctx.Done():
					return
				}
				continue
			}

			slog.Info("successfully scraped articles",
				"source", task.scraper.Name(),
				"language", task.language,
				"count", len(articles),
			)

			if batchSize <= 0 || len(articles) <= batchSize {
				result.Articles = articles
				result.ArticleCount = len(articles)
				select {
				case results <- result:
				case <-ctx.Done():
					return
				}
			} else {
				for i := 0; i < len(articles); i += batchSize {
					end := i + batchSize
					if end > len(articles) {
						end = len(articles)
					}

					batchResult := ScrapeResult{
						SourceID:     task.scraper.ID(),
						SourceName:   task.scraper.Name(),
						Language:     task.language,
						Articles:     articles[i:end],
						ArticleCount: end - i,
						Success:      true,
						Duration:     time.Since(start),
					}

					select {
					case results <- batchResult:
					case <-ctx.Done():
						return
					}
				}
			}
		}
	}
}
