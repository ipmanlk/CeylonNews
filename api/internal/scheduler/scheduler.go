// Package scheduler periodically triggers scraping, fanning work to HTTP and
// browser worker pools, and storing results through the article store. It
// jitters its wake-up, backs off failing sources, and persists per-source
// health after every attempt.
package scheduler

import (
	"context"
	"fmt"
	"log/slog"
	"math/rand"
	"sort"
	"sync"
	"sync/atomic"
	"time"

	"ipmanlk/cnapi/internal/fetchstats"
	"ipmanlk/cnapi/internal/model"
	"ipmanlk/cnapi/internal/service"
)

type ScrapeService interface {
	ScrapeAllConcurrent(ctx context.Context, httpWorkers int, browserWorkers int, batchSize int, filter service.TaskFilter) <-chan service.ScrapeResult
}

type ArticleService interface {
	BulkUpsertStats(ctx context.Context, articles []model.ScrapedArticle) (model.UpsertStats, error)
}

// HealthStore persists and reads per-source scrape health. A nil store turns
// health reporting and adaptive backoff off.
type HealthStore interface {
	GetSourceHealth(ctx context.Context, sourceID, language string) (*model.SourceHealth, error)
	UpsertSourceHealth(ctx context.Context, health model.SourceHealth) error
	ListSourceHealth(ctx context.Context) ([]model.SourceHealth, error)
}

// Pruner removes articles that have aged out of the retention window.
type Pruner interface {
	PruneOlderThan(ctx context.Context, cutoff time.Time) (int64, error)
}

// Preparer derives the stored body fields and applies the content-quality gate
// before articles reach the store.
type Preparer interface {
	Prepare(articles []model.ScrapedArticle) ([]model.ScrapedArticle, map[string]int)
}

// Defaults for the scheduling policy.
const (
	DefaultBackoffBase     = 15 * time.Minute
	DefaultBackoffMax      = 6 * time.Hour
	DefaultCoverageMinimum = 6
)

// Options configures a Scheduler.
type Options struct {
	Interval       time.Duration
	HTTPWorkers    int
	BrowserWorkers int
	// RetentionDays of 0 or less disables pruning.
	RetentionDays int
	// Jitter spreads each wake-up by plus or minus this amount. Zero disables it.
	Jitter time.Duration
	// BackoffBase and BackoffMax bound the adaptive backoff for a failing source.
	BackoffBase time.Duration
	BackoffMax  time.Duration
	// CoverageMinimum is the number of healthy sources each language should
	// have. A run below it is reported and pauses the next run.
	CoverageMinimum int
	Health          HealthStore
	Stats           *fetchstats.Counters
}

type Scheduler struct {
	scrapeService  ScrapeService
	articleService ArticleService
	pruner         Pruner
	preparer       Preparer
	health         HealthStore
	stats          *fetchstats.Counters
	interval       time.Duration
	httpWorkers    int
	browserWorkers int
	retentionDays  int
	jitter         time.Duration
	backoffBase    time.Duration
	backoffMax     time.Duration
	coverageMin    int
	stopCh         chan struct{}
	doneCh         chan struct{}
	// stopCtx is cancelled on Stop so an in-flight scrape job unwinds promptly
	// instead of holding the database open past shutdown.
	stopCtx     context.Context
	stopCancel  context.CancelFunc
	scrapeWG    sync.WaitGroup
	running     bool
	mu          sync.RWMutex
	nextRun     time.Time
	pausedUntil time.Time
	scraping    atomic.Bool
}

func New(scrapeService ScrapeService, articleService ArticleService, pruner Pruner, preparer Preparer, opts Options) *Scheduler {
	backoffBase := opts.BackoffBase
	if backoffBase <= 0 {
		backoffBase = DefaultBackoffBase
	}
	backoffMax := opts.BackoffMax
	if backoffMax <= 0 {
		backoffMax = DefaultBackoffMax
	}
	coverageMin := opts.CoverageMinimum
	if coverageMin < 0 {
		coverageMin = DefaultCoverageMinimum
	}

	return &Scheduler{
		scrapeService:  scrapeService,
		articleService: articleService,
		pruner:         pruner,
		preparer:       preparer,
		health:         opts.Health,
		stats:          opts.Stats,
		interval:       opts.Interval,
		httpWorkers:    opts.HTTPWorkers,
		browserWorkers: opts.BrowserWorkers,
		retentionDays:  opts.RetentionDays,
		jitter:         opts.Jitter,
		backoffBase:    backoffBase,
		backoffMax:     backoffMax,
		coverageMin:    coverageMin,
		running:        false,
	}
}

func (s *Scheduler) Start(ctx context.Context) error {
	s.mu.Lock()
	if s.running {
		s.mu.Unlock()
		return fmt.Errorf("scheduler is already running")
	}

	slog.Info("starting scheduler", "interval", s.interval)

	s.stopCh = make(chan struct{})
	s.doneCh = make(chan struct{})
	s.stopCtx, s.stopCancel = context.WithCancel(context.Background())
	s.running = true
	s.nextRun = time.Now().Add(s.nextInterval())
	s.mu.Unlock()

	go s.run(ctx)

	slog.Info("scheduler started successfully", "next_run", s.getNextRunTime())

	s.startScrapeJob()

	return nil
}

// startScrapeJob launches a scrape job against the scheduler's own context.
// The WaitGroup counter is incremented synchronously so Stop can never race it.
func (s *Scheduler) startScrapeJob() {
	s.scrapeWG.Add(1)
	go func() {
		defer s.scrapeWG.Done()
		s.scrapeAndStoreAll(s.stopCtx)
	}()
}

// run wakes on a jittered interval. A run that fell below the coverage minimum
// pauses the next tick once, then tries again.
func (s *Scheduler) run(ctx context.Context) {
	defer close(s.doneCh)

	timer := time.NewTimer(s.nextInterval())
	defer timer.Stop()

	for {
		select {
		case <-timer.C:
			s.mu.Lock()
			paused := s.pausedUntil.After(time.Now())
			s.pausedUntil = time.Time{}
			s.nextRun = time.Now().Add(s.nextInterval())
			s.mu.Unlock()

			if paused {
				slog.Warn("skipping scheduled scrape to pause after low coverage", "next_run", s.getNextRunTime())
			} else {
				s.scrapeAndStoreAll(s.stopCtx)
			}
			timer.Reset(s.nextInterval())
		case <-s.stopCh:
			return
		case <-ctx.Done():
			return
		}
	}
}

func (s *Scheduler) Stop() error {
	s.mu.Lock()
	if !s.running {
		s.mu.Unlock()
		return nil
	}
	s.mu.Unlock()

	slog.Info("stopping scheduler")

	// Cancel first so any scrape in flight unwinds quickly, then wait for the
	// run loop and all scrape jobs to finish before returning.
	s.stopCancel()
	close(s.stopCh)
	<-s.doneCh
	s.scrapeWG.Wait()

	s.mu.Lock()
	s.running = false
	s.mu.Unlock()

	slog.Info("scheduler stopped")

	return nil
}

// nextInterval returns the configured interval adjusted by jitter.
func (s *Scheduler) nextInterval() time.Duration {
	if s.jitter <= 0 {
		return s.interval
	}
	delta := time.Duration(rand.Int63n(int64(2*s.jitter+1))) - s.jitter
	next := s.interval + delta
	if next < time.Second {
		next = time.Second
	}
	return next
}

// sourceAccumulator gathers one source language's results over a run.
type sourceAccumulator struct {
	sourceID       string
	language       string
	success        bool
	err            error
	disabledReason string
	discovered     int
	inserted       int
	updated        int
	skipped        int
	skippedReasons map[string]int
	imageMissing   int
	durationSum    time.Duration
	attempts       int
}

func (a *sourceAccumulator) meanDurationMillis() int64 {
	if a.attempts == 0 {
		return 0
	}
	return a.durationSum.Milliseconds() / int64(a.attempts)
}

func (s *Scheduler) scrapeAndStoreAll(ctx context.Context) {
	if !s.scraping.CompareAndSwap(false, true) {
		slog.Warn("scrape already in progress, skipping")
		return
	}
	defer s.scraping.Store(false)

	startTime := time.Now()
	slog.Info("starting scheduled scrape job")

	jobCtx, cancel := context.WithTimeout(ctx, 30*time.Minute)
	defer cancel()

	previous := s.loadHealth(jobCtx)
	filter := s.backoffFilter(previous, startTime)

	resultChan := s.scrapeService.ScrapeAllConcurrent(jobCtx, s.httpWorkers, s.browserWorkers, 100, filter)

	accumulators := map[string]*sourceAccumulator{}
	var order []string
	totalScraped := 0
	totalStored := 0
	successCount := 0
	failureCount := 0
	skippedByReason := map[string]int{}

	for result := range resultChan {
		key := healthKey(result.SourceID, string(result.Language))
		acc, ok := accumulators[key]
		if !ok {
			acc = &sourceAccumulator{
				sourceID:       result.SourceID,
				language:       string(result.Language),
				skippedReasons: map[string]int{},
			}
			accumulators[key] = acc
			order = append(order, key)
		}
		acc.attempts++
		acc.durationSum += result.Duration
		acc.discovered += result.ArticleCount

		if !result.Success {
			failureCount++
			acc.err = result.Error
			acc.disabledReason = result.DisabledReason
			continue
		}

		successCount++
		acc.success = true

		if len(result.Articles) == 0 {
			continue
		}

		totalScraped += len(result.Articles)

		articles := result.Articles
		if s.preparer != nil {
			var skipped map[string]int
			articles, skipped = s.preparer.Prepare(result.Articles)
			for reason, count := range skipped {
				acc.skippedReasons[reason] += count
				skippedByReason[reason] += count
			}
			acc.skipped += totalSkipped(skipped)
		}

		for i := range articles {
			if articles[i].ImageURL == nil {
				acc.imageMissing++
			}
		}

		if len(articles) == 0 {
			continue
		}

		stats, err := s.articleService.BulkUpsertStats(jobCtx, articles)
		if err != nil {
			slog.Error("failed to store articles batch",
				"error", err,
				"source", result.SourceName,
				"language", result.Language,
				"article_count", len(articles),
			)
			acc.err = err
			acc.success = false
			continue
		}

		totalStored += stats.Inserted + stats.Updated
		acc.inserted += stats.Inserted
		acc.updated += stats.Updated

		slog.Debug("stored articles batch",
			"source", result.SourceName,
			"language", result.Language,
			"scraped", len(result.Articles),
			"inserted", stats.Inserted,
			"updated", stats.Updated,
		)
	}

	s.persistHealth(jobCtx, accumulators, order, previous)

	s.pruneOldArticles(jobCtx)

	totalDuration := time.Since(startTime)
	slowest := s.slowestSources(accumulators, order)
	statsSnapshot := fetchstats.Snapshot{}
	if s.stats != nil {
		statsSnapshot = s.stats.Snapshot()
	}

	if totalScraped == 0 {
		slog.Warn("no articles scraped",
			"duration", totalDuration,
			"successful_sources", successCount,
			"failed_sources", failureCount,
		)
	} else {
		slog.Info("scrape and store job completed successfully",
			"total_scraped", totalScraped,
			"stored_count", totalStored,
			"skipped_count", totalSkipped(skippedByReason),
			"skipped_by_reason", skippedByReason,
			"successful_sources", successCount,
			"failed_sources", failureCount,
			"total_duration", totalDuration.Round(time.Second),
			"slowest_sources", slowest,
			"http_requests", statsSnapshot.Requests,
			"feed_not_modified", statsSnapshot.NotModified,
			"robots_blocked", statsSnapshot.RobotsBlocked,
			"response_bytes", statsSnapshot.BytesIn,
			"next_run", s.getNextRunTime(),
		)
	}

	s.reportCoverage(accumulators, order)
}

// loadHealth reads the previous health rows into a lookup keyed by source and
// language.
func (s *Scheduler) loadHealth(ctx context.Context) map[string]*model.SourceHealth {
	previous := map[string]*model.SourceHealth{}
	if s.health == nil {
		return previous
	}

	rows, err := s.health.ListSourceHealth(ctx)
	if err != nil {
		slog.Warn("failed to read source health", "error", err)
		return previous
	}
	for i := range rows {
		row := rows[i]
		previous[healthKey(row.SourceID, row.Language)] = &row
	}
	return previous
}

// backoffFilter builds the task filter and logs every source it holds back so
// a backed-off source is never skipped silently.
func (s *Scheduler) backoffFilter(previous map[string]*model.SourceHealth, now time.Time) service.TaskFilter {
	if s.health == nil {
		return nil
	}

	skips := map[string]string{}
	for key, health := range previous {
		if health.ConsecutiveFailures == 0 {
			continue
		}
		until := backoffUntil(health, s.backoffBase, s.backoffMax)
		if now.Before(until) {
			reason := fmt.Sprintf("backing off until %s after %d consecutive failures",
				until.UTC().Format(time.RFC3339), health.ConsecutiveFailures)
			skips[key] = reason
			slog.Warn("skipping source during backoff",
				"source_id", health.SourceID,
				"language", health.Language,
				"consecutive_failures", health.ConsecutiveFailures,
				"backoff_until", until.UTC().Format(time.RFC3339),
			)
		}
	}

	return func(sourceID string, language model.Language) (bool, string) {
		reason, found := skips[healthKey(sourceID, string(language))]
		return found, reason
	}
}

// backoffUntil returns the earliest time a failing source may be tried again.
// The delay doubles with each consecutive failure and is capped.
func backoffUntil(health *model.SourceHealth, base, max time.Duration) time.Time {
	delay := base
	for failure := 1; failure < health.ConsecutiveFailures; failure++ {
		delay *= 2
		if delay >= max {
			delay = max
			break
		}
	}
	if delay > max {
		delay = max
	}
	return time.UnixMilli(health.LastAttemptMillis).Add(delay)
}

// persistHealth writes one row per attempted source language and logs a
// per-source line.
func (s *Scheduler) persistHealth(ctx context.Context, accumulators map[string]*sourceAccumulator, order []string, previous map[string]*model.SourceHealth) {
	if s.health == nil {
		return
	}

	now := time.Now().UTC().UnixMilli()
	for _, key := range order {
		acc := accumulators[key]
		health := model.SourceHealth{
			SourceID:           acc.sourceID,
			Language:           acc.language,
			LastAttemptMillis:  now,
			Discovered:         acc.discovered,
			Inserted:           acc.inserted,
			Updated:            acc.updated,
			Skipped:            acc.skipped,
			SkippedByReason:    acc.skippedReasons,
			MeanDurationMillis: acc.meanDurationMillis(),
			ImageMissing:       acc.imageMissing,
			UpdatedAtMillis:    now,
		}

		if prev, ok := previous[key]; ok {
			health.LastSuccessMillis = prev.LastSuccessMillis
		}

		if acc.success {
			health.LastSuccessMillis = &now
			health.ConsecutiveFailures = 0
		} else {
			failures := 1
			if prev, ok := previous[key]; ok {
				failures = prev.ConsecutiveFailures + 1
			}
			health.ConsecutiveFailures = failures
			health.DisabledReason = acc.disabledReason
			if acc.err != nil {
				health.LastError = acc.err.Error()
			}
		}

		if err := s.health.UpsertSourceHealth(ctx, health); err != nil {
			slog.Error("failed to write source health", "source_id", acc.sourceID, "language", acc.language, "error", err)
		}

		attributes := []any{
			"source_id", acc.sourceID,
			"language", acc.language,
			"duration_ms", acc.meanDurationMillis(),
			"discovered", acc.discovered,
			"inserted", acc.inserted,
			"updated", acc.updated,
			"skipped", acc.skipped,
			"image_missing", acc.imageMissing,
			"consecutive_failures", health.ConsecutiveFailures,
		}
		if acc.err != nil {
			attributes = append(attributes, "error", acc.err)
			slog.Warn("source scrape finished with errors", attributes...)
			continue
		}
		slog.Info("source scrape finished", attributes...)
	}
}

// slowestSources names the slowest source languages for the run summary.
func (s *Scheduler) slowestSources(accumulators map[string]*sourceAccumulator, order []string) []string {
	sorted := make([]*sourceAccumulator, 0, len(order))
	for _, key := range order {
		sorted = append(sorted, accumulators[key])
	}
	sort.Slice(sorted, func(i, j int) bool {
		return sorted[i].meanDurationMillis() > sorted[j].meanDurationMillis()
	})

	const limit = 3
	names := make([]string, 0, limit)
	for i := 0; i < len(sorted) && i < limit; i++ {
		if sorted[i].attempts == 0 {
			continue
		}
		names = append(names, fmt.Sprintf("%s/%s:%dms", sorted[i].sourceID, sorted[i].language, sorted[i].meanDurationMillis()))
	}
	return names
}

// reportCoverage warns when any language has fewer healthy sources than the
// minimum and schedules a one-run pause so the pipeline does not keep hammering
// a broken set of sources.
func (s *Scheduler) reportCoverage(accumulators map[string]*sourceAccumulator, order []string) {
	if s.coverageMin <= 0 {
		return
	}

	healthy := map[string]int{}
	attempted := map[string]int{}
	for _, key := range order {
		acc := accumulators[key]
		attempted[acc.language]++
		if acc.success {
			healthy[acc.language]++
		}
	}

	below := false
	for language, total := range attempted {
		if total == 0 {
			continue
		}
		// A language with fewer configured sources than the minimum can never
		// reach it, so the check only applies where enough sources exist.
		if total < s.coverageMin {
			continue
		}
		if healthy[language] < s.coverageMin {
			below = true
			slog.Error("source coverage below minimum",
				"language", language,
				"healthy_sources", healthy[language],
				"minimum", s.coverageMin,
			)
		}
	}

	if below {
		s.mu.Lock()
		s.pausedUntil = time.Now().Add(s.interval)
		s.mu.Unlock()
		slog.Warn("pausing the next scheduled run after low coverage")
	}
}

func totalSkipped(byReason map[string]int) int {
	total := 0
	for _, count := range byReason {
		total += count
	}
	return total
}

func healthKey(sourceID, language string) string {
	return sourceID + "\x00" + language
}

// pruneOldArticles runs once per scrape job. Deleting through the indexed
// ingested_at column keeps the cost constant as the table grows, and the FTS
// delete trigger keeps search results in step.
func (s *Scheduler) pruneOldArticles(ctx context.Context) {
	if s.pruner == nil || s.retentionDays <= 0 {
		return
	}

	cutoff := time.Now().AddDate(0, 0, -s.retentionDays)
	deleted, err := s.pruner.PruneOlderThan(ctx, cutoff)
	if err != nil {
		slog.Error("failed to prune old articles", "error", err)
		return
	}

	if deleted > 0 {
		slog.Info("pruned old articles",
			"deleted", deleted,
			"retention_days", s.retentionDays,
			"cutoff", cutoff.Format(time.RFC3339),
		)
	}
}

func (s *Scheduler) IsRunning() bool {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.running
}

func (s *Scheduler) getNextRunTime() string {
	s.mu.RLock()
	defer s.mu.RUnlock()
	if !s.running {
		return "scheduler not running"
	}
	return s.nextRun.Format(time.RFC3339)
}

// GetNextRunTime returns the next scheduled run time, or the zero value if
// the scheduler is not running.
func (s *Scheduler) GetNextRunTime() time.Time {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.nextRun
}

// RunNow triggers a scrape job immediately. Jobs always run against the
// scheduler's own context so Stop can reliably interrupt them.
func (s *Scheduler) RunNow() {
	s.mu.RLock()
	if !s.running {
		s.mu.RUnlock()
		return
	}
	s.mu.RUnlock()

	slog.Info("manual scrape job triggered")
	s.startScrapeJob()
}
