package scheduler

import (
	"context"
	"errors"
	"sync"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/fetchstats"
	"ipmanlk/cnapi/internal/model"
	"ipmanlk/cnapi/internal/service"
)

// fakeTask is one source language the fake scrape service can produce. id is
// the stable identifier the filter is called with and the name is the display
// name; they differ so a regression to keying health by name is caught.
type fakeTask struct {
	id       string
	name     string
	language model.Language
	success  bool
	err      error
	articles []model.ScrapedArticle
}

// fakeScrapeService applies the scheduler's filter and streams results.
type fakeScrapeService struct {
	tasks   []fakeTask
	mu      sync.Mutex
	skipped map[string]string
}

func newFakeScrapeService(tasks ...fakeTask) *fakeScrapeService {
	return &fakeScrapeService{tasks: tasks, skipped: map[string]string{}}
}

func (f *fakeScrapeService) ScrapeAllConcurrent(_ context.Context, _, _, _ int, filter service.TaskFilter) <-chan service.ScrapeResult {
	results := make(chan service.ScrapeResult, len(f.tasks)+1)
	go func() {
		defer close(results)
		for _, task := range f.tasks {
			if filter != nil {
				if skip, reason := filter(task.id, task.language); skip {
					f.mu.Lock()
					f.skipped[task.id] = reason
					f.mu.Unlock()
					continue
				}
			}
			results <- service.ScrapeResult{
				SourceID:     task.id,
				SourceName:   task.name,
				Language:     task.language,
				Success:      task.success,
				Error:        task.err,
				Articles:     task.articles,
				ArticleCount: len(task.articles),
				Duration:     5 * time.Millisecond,
			}
		}
	}()
	return results
}

func (f *fakeScrapeService) skippedSources() map[string]string {
	f.mu.Lock()
	defer f.mu.Unlock()

	copied := map[string]string{}
	for key, value := range f.skipped {
		copied[key] = value
	}
	return copied
}

func (f *fakeScrapeService) resetSkips() {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.skipped = map[string]string{}
}

// fakeArticleService records article writes.
type fakeArticleService struct{}

func (f *fakeArticleService) BulkUpsertStats(_ context.Context, articles []model.ScrapedArticle) (model.UpsertStats, error) {
	return model.UpsertStats{Inserted: len(articles)}, nil
}

// fakeHealthStore is an in-memory HealthStore.
type fakeHealthStore struct {
	mu   sync.Mutex
	rows map[string]model.SourceHealth
}

func newFakeHealthStore() *fakeHealthStore {
	return &fakeHealthStore{rows: map[string]model.SourceHealth{}}
}

func (f *fakeHealthStore) GetSourceHealth(_ context.Context, sourceID, language string) (*model.SourceHealth, error) {
	f.mu.Lock()
	defer f.mu.Unlock()

	row, ok := f.rows[healthKey(sourceID, language)]
	if !ok {
		return nil, nil
	}
	return &row, nil
}

func (f *fakeHealthStore) UpsertSourceHealth(_ context.Context, health model.SourceHealth) error {
	f.mu.Lock()
	defer f.mu.Unlock()

	f.rows[healthKey(health.SourceID, health.Language)] = health
	return nil
}

func (f *fakeHealthStore) ListSourceHealth(_ context.Context) ([]model.SourceHealth, error) {
	f.mu.Lock()
	defer f.mu.Unlock()

	rows := make([]model.SourceHealth, 0, len(f.rows))
	for _, row := range f.rows {
		rows = append(rows, row)
	}
	return rows, nil
}

func (f *fakeHealthStore) set(health model.SourceHealth) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.rows[healthKey(health.SourceID, health.Language)] = health
}

func (f *fakeHealthStore) get(sourceID, language string) model.SourceHealth {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.rows[healthKey(sourceID, language)]
}

// TestSchedulerBacksOffFailingSourceAndRecovers checks that a repeatedly failing
// source is skipped while its backoff is active and picked up again once the
// backoff has elapsed.
func TestSchedulerBacksOffFailingSourceAndRecovers(t *testing.T) {
	health := newFakeHealthStore()
	health.set(model.SourceHealth{
		SourceID:            "bbc",
		Language:            "en",
		LastAttemptMillis:   time.Now().UTC().UnixMilli(),
		ConsecutiveFailures: 3,
	})

	articles := []model.ScrapedArticle{{SourceID: "bbc", Title: "Story", URL: "https://example.com/1", ContentText: "body"}}
	scraper := newFakeScrapeService(
		fakeTask{id: "bbc", name: "BBC", language: model.LangEn, success: true, articles: articles},
		fakeTask{id: "cnn", name: "CNN", language: model.LangEn, success: true, articles: articles},
	)

	sched := New(scraper, &fakeArticleService{}, nil, nil, Options{
		Interval:        time.Hour,
		HTTPWorkers:     1,
		BrowserWorkers:  1,
		BackoffBase:     15 * time.Minute,
		BackoffMax:      6 * time.Hour,
		CoverageMinimum: 0,
		Health:          health,
		Stats:           fetchstats.New(),
	})

	sched.scrapeAndStoreAll(context.Background())

	if _, skipped := scraper.skippedSources()["bbc"]; !skipped {
		t.Fatal("expected the backing-off source to be skipped")
	}
	if got := health.get("bbc", "en").ConsecutiveFailures; got != 3 {
		t.Fatalf("expected the backing-off source's health to be untouched, got %d failures", got)
	}
	if got := health.get("cnn", "en").ConsecutiveFailures; got != 0 {
		t.Fatalf("expected the healthy source to record no failures, got %d", got)
	}

	// Time passes beyond the capped backoff, so the source is tried again and
	// recovers.
	health.set(model.SourceHealth{
		SourceID:            "bbc",
		Language:            "en",
		LastAttemptMillis:   time.Now().Add(-10 * time.Hour).UTC().UnixMilli(),
		ConsecutiveFailures: 3,
	})
	scraper.resetSkips()
	sched.scrapeAndStoreAll(context.Background())

	if _, skipped := scraper.skippedSources()["bbc"]; skipped {
		t.Fatal("expected the source to be retried once its backoff elapsed")
	}
	recovered := health.get("bbc", "en")
	if recovered.ConsecutiveFailures != 0 {
		t.Fatalf("expected a successful attempt to reset the failure count, got %d", recovered.ConsecutiveFailures)
	}
	if recovered.LastSuccessMillis == nil {
		t.Fatal("expected a success timestamp after recovery")
	}
}

// TestSchedulerRecordsFailureHealth checks that a failed source keeps its error
// and gains a failure.
func TestSchedulerRecordsFailureHealth(t *testing.T) {
	health := newFakeHealthStore()
	scraper := newFakeScrapeService(fakeTask{
		id:       "bbc",
		name:     "BBC",
		language: model.LangEn,
		success:  false,
		err:      errors.New("connection refused"),
	})

	sched := New(scraper, &fakeArticleService{}, nil, nil, Options{
		Interval:        time.Hour,
		HTTPWorkers:     1,
		BrowserWorkers:  1,
		CoverageMinimum: 0,
		Health:          health,
	})

	sched.scrapeAndStoreAll(context.Background())

	row := health.get("bbc", "en")
	if row.ConsecutiveFailures != 1 {
		t.Fatalf("expected 1 failure, got %d", row.ConsecutiveFailures)
	}
	if row.LastError != "connection refused" {
		t.Fatalf("expected the error to be stored, got %q", row.LastError)
	}
	if row.LastAttemptMillis == 0 {
		t.Fatal("expected an attempt timestamp")
	}
}

// TestSchedulerPausesAfterLowCoverage checks that a language with enough
// sources but too few healthy ones pauses the next run.
func TestSchedulerPausesAfterLowCoverage(t *testing.T) {
	sched := New(newFakeScrapeService(), &fakeArticleService{}, nil, nil, Options{
		Interval:        time.Hour,
		HTTPWorkers:     1,
		BrowserWorkers:  1,
		CoverageMinimum: 2,
	})

	accumulators := map[string]*sourceAccumulator{
		healthKey("bbc", "en"):  {sourceID: "bbc", language: "en", success: true},
		healthKey("cnn", "en"):  {sourceID: "cnn", language: "en", success: false},
		healthKey("hiru", "en"): {sourceID: "hiru", language: "en", success: false},
	}
	order := []string{healthKey("bbc", "en"), healthKey("cnn", "en"), healthKey("hiru", "en")}

	sched.reportCoverage(accumulators, order)

	sched.mu.RLock()
	paused := sched.pausedUntil
	sched.mu.RUnlock()
	if paused.IsZero() {
		t.Fatal("expected a coverage shortfall to pause the next run")
	}
}

// TestSchedulerDoesNotPauseWhenLanguageHasFewerSources checks that a language
// with fewer sources than the minimum does not pause, because the minimum is
// unreachable by configuration rather than by failure.
func TestSchedulerDoesNotPauseWhenLanguageHasFewerSources(t *testing.T) {
	sched := New(newFakeScrapeService(), &fakeArticleService{}, nil, nil, Options{
		Interval:        time.Hour,
		HTTPWorkers:     1,
		BrowserWorkers:  1,
		CoverageMinimum: 6,
	})

	accumulators := map[string]*sourceAccumulator{
		healthKey("bbc", "ta"):  {sourceID: "bbc", language: "ta", success: true},
		healthKey("hiru", "ta"): {sourceID: "hiru", language: "ta", success: true},
	}
	order := []string{healthKey("bbc", "ta"), healthKey("hiru", "ta")}

	sched.reportCoverage(accumulators, order)

	sched.mu.RLock()
	paused := sched.pausedUntil
	sched.mu.RUnlock()
	if !paused.IsZero() {
		t.Fatal("did not expect a pause when fewer sources than the minimum are configured")
	}
}
