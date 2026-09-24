package store

import (
	"context"
	"errors"
	"strings"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/model"
)

func TestSearchStore_Search_rejectsQueriesShorterThanATrigram(t *testing.T) {
	db := setupTestDB(t)
	searchStore := NewSearchStore(db)

	for _, query := range []string{"a", "co", "ක", "කම"} {
		_, err := searchStore.Search(context.Background(), model.SearchFilter{Query: query, Limit: 10})
		if !errors.Is(err, model.ErrQueryTooShort) {
			t.Errorf("query %q: expected ErrQueryTooShort, got %v", query, err)
		}
	}

	// Three characters cannot match anything in an empty database, but the
	// length check itself must let the query through.
	if _, err := searchStore.Search(context.Background(), model.SearchFilter{Query: "col", Limit: 10}); err != nil {
		t.Errorf("expected a three-character query to be accepted, got %v", err)
	}
}

func TestSearchStore_Search_emptyQuery(t *testing.T) {
	db := setupTestDB(t)
	store := NewSearchStore(db)
	_, err := store.Search(context.Background(), model.SearchFilter{Query: ""})
	if err == nil {
		t.Error("expected error for empty query")
	}
}

func TestSearchStore_Search_singleWord(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	article := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Breaking News in Sri Lanka Today"
		a.ContentText = "This is very important breaking news content about the country."
		a.URL = "https://example.com/breaking-news"
	})

	id, err := articleStore.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	result, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query: "Breaking",
		Limit: 10,
	})
	if err != nil {
		t.Fatalf("Search() failed: %v", err)
	}

	if result.Total == 0 {
		t.Fatal("expected at least one result")
	}

	found := false
	for _, r := range result.Data {
		if r.ID == id {
			found = true
			break
		}
	}
	if !found {
		t.Error("expected created article in search results")
	}
}

func TestSearchStore_Search_multiWord(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	article := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Economic Growth and Development"
		a.ContentText = "The country is experiencing strong economic growth and rapid development in many sectors."
		a.URL = "https://example.com/economic-growth"
	})

	_, err := articleStore.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	// Search for two words present in the content (implicit AND with trigram)
	result, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query: "economic growth",
		Limit: 10,
	})
	if err != nil {
		t.Fatalf("Search() failed: %v", err)
	}

	if result.Total == 0 {
		t.Fatal("expected at least one result matching both words")
	}
}

func TestSearchStore_Search_noMatch(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Insert an article
	article := newTestArticle()
	_, err := articleStore.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	// Search for a nonsense word unlikely to appear in any content
	result, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query: "xyznonexistentword12345",
		Limit: 10,
	})
	if err != nil {
		t.Fatalf("Search() failed: %v", err)
	}

	if result.Total != 0 {
		t.Errorf("expected 0 results for nonsense query, got %d", result.Total)
	}
	if len(result.Data) != 0 {
		t.Errorf("expected empty data for nonsense query, got %d items", len(result.Data))
	}
}

func TestSearchStore_Search_languageFilter(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Insert an English article
	enArticle := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "English News Article"
		a.ContentText = "This is an English language news article for testing language filter."
		a.Language = model.LangEn
		a.URL = "https://example.com/en-article"
	})

	// Insert a Sinhala article
	siArticle := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "සිංහල පුවත් ලිපිය"
		a.ContentText = "මෙය සිංහල භාෂාවෙන් ලියන ලද පුවත් ලිපියකි."
		a.Language = model.LangSi
		a.SourceID = "Ada Derana"
		a.URL = "https://example.com/si-article"
	})

	_, err := articleStore.Create(context.Background(), enArticle)
	if err != nil {
		t.Fatalf("Create enArticle failed: %v", err)
	}
	_, err = articleStore.Create(context.Background(), siArticle)
	if err != nil {
		t.Fatalf("Create siArticle failed: %v", err)
	}

	// Search for a term present in both articles, filtered by Sinhala
	result, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query:     "පුවත්",
		Languages: []string{string(model.LangSi)},
		Limit:     10,
	})
	if err != nil {
		t.Fatalf("Search() failed: %v", err)
	}

	if result.Total == 0 {
		t.Fatal("expected at least one Sinhala result")
	}

	for _, r := range result.Data {
		if r.Language != model.LangSi {
			t.Errorf("expected language %s, got %s", model.LangSi, r.Language)
		}
	}
}

func TestSearchStore_Search_sourceFilter(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Insert articles from source A with a distinctive term
	articleA := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Source A Specific Report"
		a.ContentText = "This exclusive report from Source A contains unique content for testing."
		a.SourceID = "SourceA"
		a.URL = "https://example.com/source-a-1"
	})
	_, err := articleStore.Create(context.Background(), articleA)
	if err != nil {
		t.Fatalf("Create articleA failed: %v", err)
	}

	// Insert second article from source A
	articleA2 := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Source A Another Report"
		a.ContentText = "Another exclusive report from Source A with more unique content."
		a.SourceID = "SourceA"
		a.URL = "https://example.com/source-a-2"
	})
	_, err = articleStore.Create(context.Background(), articleA2)
	if err != nil {
		t.Fatalf("Create articleA2 failed: %v", err)
	}

	// Insert article from source B
	articleB := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Source B Different Report"
		a.ContentText = "This report from Source B has completely different content."
		a.SourceID = "SourceB"
		a.URL = "https://example.com/source-b-1"
	})
	_, err = articleStore.Create(context.Background(), articleB)
	if err != nil {
		t.Fatalf("Create articleB failed: %v", err)
	}

	// Search across all, filter by SourceA
	result, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query:     "report",
		SourceIDs: []string{"SourceA"},
		Limit:     10,
	})
	if err != nil {
		t.Fatalf("Search() failed: %v", err)
	}

	if result.Total != 2 {
		t.Errorf("expected 2 results from SourceA, got %d", result.Total)
	}

	for _, r := range result.Data {
		if r.SourceID != "SourceA" {
			t.Errorf("expected source SourceA, got %s", r.SourceID)
		}
	}
}

func TestSearchStore_Search_dateRange(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Article published 3 days ago
	oldArticle := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Old Article About Weather"
		a.ContentText = "This old article discusses weather patterns from last week."
		a.PublishedAt = timePtr(time.Now().Add(-72 * time.Hour))
		a.URL = "https://example.com/old-weather"
	})

	// Article published today
	newArticle := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Today Breaking Weather Update"
		a.ContentText = "This is today breaking weather update with latest forecast."
		a.PublishedAt = timePtr(time.Now())
		a.URL = "https://example.com/today-weather"
	})

	_, err := articleStore.Create(context.Background(), oldArticle)
	if err != nil {
		t.Fatalf("Create oldArticle failed: %v", err)
	}
	_, err = articleStore.Create(context.Background(), newArticle)
	if err != nil {
		t.Fatalf("Create newArticle failed: %v", err)
	}

	// Filter by last 24 hours
	startDate := time.Now().Add(-24 * time.Hour)
	endDate := time.Now().Add(1 * time.Hour)

	result, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query:     "weather",
		StartDate: &startDate,
		EndDate:   &endDate,
		Limit:     10,
	})
	if err != nil {
		t.Fatalf("Search() failed: %v", err)
	}

	if result.Total != 1 {
		t.Errorf("expected 1 article in date range, got %d", result.Total)
	}

	if len(result.Data) > 0 && result.Data[0].Title != "Today Breaking Weather Update" {
		t.Errorf("expected today's article, got %s", result.Data[0].Title)
	}
}

func TestSearchStore_Search_pagination(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Insert 10 articles with a common term
	articles := newTestArticles(10, func(i int, a *model.ScrapedArticle) {
		a.Title = "Searchable Article"
		// Ensure each URL is truly unique
		a.URL = a.URL + "-paginate-" + string(rune('0'+i))
	})

	ids, err := articleStore.BulkCreate(context.Background(), articles)
	if err != nil {
		t.Fatalf("BulkCreate() failed: %v", err)
	}
	if len(ids) != 10 {
		t.Fatalf("expected 10 IDs, got %d", len(ids))
	}

	// Get first page (limit=5, offset=0)
	page1, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query:  "Searchable",
		Limit:  5,
		Offset: 0,
	})
	if err != nil {
		t.Fatalf("Search page1 failed: %v", err)
	}

	if page1.Total != 10 {
		t.Errorf("expected total 10, got %d", page1.Total)
	}
	if len(page1.Data) != 5 {
		t.Errorf("expected 5 results on page 1, got %d", len(page1.Data))
	}

	// Get second page (limit=5, offset=5)
	page2, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query:  "Searchable",
		Limit:  5,
		Offset: 5,
	})
	if err != nil {
		t.Fatalf("Search page2 failed: %v", err)
	}

	if len(page2.Data) != 5 {
		t.Errorf("expected 5 results on page 2, got %d", len(page2.Data))
	}

	// Ensure pages don't overlap by checking IDs
	page1IDs := make(map[int64]struct{}, len(page1.Data))
	for _, r := range page1.Data {
		page1IDs[r.ID] = struct{}{}
	}
	for _, r := range page2.Data {
		if _, exists := page1IDs[r.ID]; exists {
			t.Errorf("article ID %d appears on both pages", r.ID)
		}
	}
}

func TestSearchStore_Search_countConsistency(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	articles := newTestArticles(7, func(i int, a *model.ScrapedArticle) {
		a.Title = "Countable Article"
		a.URL = a.URL + "-count-" + string(rune('0'+i))
	})

	_, err := articleStore.BulkCreate(context.Background(), articles)
	if err != nil {
		t.Fatalf("BulkCreate() failed: %v", err)
	}

	// CountSearchResults should match the total from Search
	filter := model.SearchFilter{
		Query: "Countable",
		Limit: 3,
	}

	count, err := searchStore.CountSearchResults(context.Background(), filter)
	if err != nil {
		t.Fatalf("CountSearchResults() failed: %v", err)
	}

	result, err := searchStore.Search(context.Background(), filter)
	if err != nil {
		t.Fatalf("Search() failed: %v", err)
	}

	if count != result.Total {
		t.Errorf("CountSearchResults() = %d, Search().Total = %d", count, result.Total)
	}
}

func TestSearchStore_Search_rankOrdering(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Article A: the term appears in the shorter title field, which carries more
	// weight, and many times in the body.
	articleA := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Financial"
		a.ContentText = "Financial Financial Financial Financial Financial Financial Financial Financial Financial Financial"
		a.URL = "https://example.com/financial-report"
	})

	// Article B: match term appears only once in content (not in title)
	articleB := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "General News Update"
		a.ContentText = "Today general news update about various topics including Financial markets."
		a.URL = "https://example.com/general-news"
	})

	idA, err := articleStore.Create(context.Background(), articleA)
	if err != nil {
		t.Fatalf("Create articleA failed: %v", err)
	}

	idB, err := articleStore.Create(context.Background(), articleB)
	if err != nil {
		t.Fatalf("Create articleB failed: %v", err)
	}

	result, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query: "Financial",
		Limit: 10,
	})
	if err != nil {
		t.Fatalf("Search() failed: %v", err)
	}

	if result.Total < 2 {
		t.Fatalf("expected at least 2 results, got %d", result.Total)
	}

	// Results are ordered by rank descending, and the better match (article A)
	// scores higher than article B.
	ranks := map[int64]float64{}
	for index, item := range result.Data {
		ranks[item.ID] = item.RelevanceScore
		if index > 0 && result.Data[index-1].RelevanceScore < item.RelevanceScore {
			t.Errorf("results are not ordered by relevance at index %d", index)
		}
	}
	if ranks[idA] <= ranks[idB] {
		t.Errorf("article A (relevance=%f) should rank higher than article B (relevance=%f)", ranks[idA], ranks[idB])
	}
}

func TestSearchStore_Search_snippetPresent(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	article := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Detailed Analysis of Market Trends"
		a.ContentText = "This article provides a comprehensive detailed analysis of current market trends and economic indicators that affect global trade and investment decisions."
		a.URL = "https://example.com/market-analysis"
	})

	_, err := articleStore.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	result, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query: "detailed analysis",
		Limit: 10,
	})
	if err != nil {
		t.Fatalf("Search() failed: %v", err)
	}

	if result.Total == 0 {
		t.Fatal("expected at least one result")
	}

	for _, r := range result.Data {
		if r.Snippet == "" {
			t.Errorf("article %d has empty snippet", r.ID)
		}
	}
}

func TestSearchStore_Search_specialChars(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	article := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "C++ Programming Guide 2024 Edition"
		a.ContentText = "Learn C++ programming with our comprehensive guide and tutorials."
		a.URL = "https://example.com/cpp-guide"
	})

	_, err := articleStore.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	// Search queries containing punctuation are matched literally: every
	// term is a double-quoted FTS5 string, so characters like + - ^ : are
	// part of the term instead of query syntax. A query that finds the
	// article asserts the match, not just the absence of a syntax error.
	tests := []struct {
		name  string
		query string
		want  int
	}{
		{"plus sign literal", "C++", 1},
		{"hyphen literal", "quick-witted", 0},
		{"numbers only", "2024 Edition", 1},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			result, err := searchStore.Search(context.Background(), model.SearchFilter{
				Query: tt.query,
				Limit: 10,
			})
			if err != nil {
				t.Errorf("Search() with query %q failed: %v", tt.query, err)
			}
			if tt.want == 1 && result.Total < 1 {
				t.Errorf("expected a literal match for %q, got %d results", tt.query, result.Total)
			}
		})
	}
}

func TestSearchStore_GetRecentArticles(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Insert 5 articles with different timestamps
	articles := newTestArticles(5, func(i int, a *model.ScrapedArticle) {
		// Stagger publish times
		a.PublishedAt = timePtr(time.Now().Add(-time.Duration(i) * time.Hour))
		a.URL = a.URL + "-recent-" + string(rune('0'+i))
	})

	_, err := articleStore.BulkCreate(context.Background(), articles)
	if err != nil {
		t.Fatalf("BulkCreate() failed: %v", err)
	}

	t.Run("all articles without filters", func(t *testing.T) {
		result, err := searchStore.GetRecentArticles(context.Background(), nil, nil, 10)
		if err != nil {
			t.Fatalf("GetRecentArticles() failed: %v", err)
		}

		if len(result) != 5 {
			t.Errorf("expected 5 articles, got %d", len(result))
		}

		// Verify descending order by ID
		for i := 1; i < len(result); i++ {
			if result[i].ID >= result[i-1].ID {
				t.Errorf("articles not in descending ID order: result[%d].ID=%d <= result[%d].ID=%d",
					i-1, result[i-1].ID, i, result[i].ID)
			}
		}
	})

	t.Run("limit works", func(t *testing.T) {
		result, err := searchStore.GetRecentArticles(context.Background(), nil, nil, 3)
		if err != nil {
			t.Fatalf("GetRecentArticles() failed: %v", err)
		}

		if len(result) != 3 {
			t.Errorf("expected 3 articles, got %d", len(result))
		}
	})

	t.Run("language filter works", func(t *testing.T) {
		// Insert a Sinhala article
		siArticle := newTestArticle(func(a *model.ScrapedArticle) {
			a.Title = "සිංහල ලිපිය"
			a.Language = model.LangSi
			a.SourceID = "Ada Derana"
			a.URL = "https://example.com/si-recent"
		})
		_, err := articleStore.Create(context.Background(), siArticle)
		if err != nil {
			t.Fatalf("Create siArticle failed: %v", err)
		}

		result, err := searchStore.GetRecentArticles(context.Background(), []string{"si"}, nil, 10)
		if err != nil {
			t.Fatalf("GetRecentArticles() with language filter failed: %v", err)
		}

		if len(result) == 0 {
			t.Fatal("expected at least one Sinhala article")
		}
		for _, r := range result {
			if r.Language != "si" {
				t.Errorf("expected language 'si', got %s", r.Language)
			}
		}
	})
}

func TestSearchStore_GetAvailableSources(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Insert articles from 3 different sources
	sources := []string{"SourceOne", "SourceTwo", "SourceThree"}
	for i, src := range sources {
		article := newTestArticle(func(a *model.ScrapedArticle) {
			a.SourceID = src
			a.URL = a.URL + "-src-" + string(rune('0'+i))
		})
		_, err := articleStore.Create(context.Background(), article)
		if err != nil {
			t.Fatalf("Create article for source %s failed: %v", src, err)
		}
	}

	result, err := searchStore.GetAvailableSources(context.Background())
	if err != nil {
		t.Fatalf("GetAvailableSources() failed: %v", err)
	}

	if len(result) != 3 {
		t.Errorf("expected 3 distinct sources, got %d: %v", len(result), result)
	}

	// Verify all sources are present
	sourceSet := make(map[string]bool, len(result))
	for _, s := range result {
		sourceSet[s] = true
	}
	for _, src := range sources {
		if !sourceSet[src] {
			t.Errorf("source %s not found in results", src)
		}
	}
}

func TestSearchStore_GetAvailableLanguages(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Insert articles in en, si, ta
	type langTest struct {
		lang model.Language
		id   string
	}
	langs := []langTest{
		{model.LangEn, "en-art"},
		{model.LangSi, "si-art"},
		{model.LangTa, "ta-art"},
	}

	for _, lt := range langs {
		article := newTestArticle(func(a *model.ScrapedArticle) {
			a.Language = lt.lang
			a.URL = "https://example.com/" + lt.id
		})
		_, err := articleStore.Create(context.Background(), article)
		if err != nil {
			t.Fatalf("Create article for language %s failed: %v", lt.lang, err)
		}
	}

	result, err := searchStore.GetAvailableLanguages(context.Background())
	if err != nil {
		t.Fatalf("GetAvailableLanguages() failed: %v", err)
	}

	if len(result) != 3 {
		t.Errorf("expected 3 distinct languages, got %d: %v", len(result), result)
	}

	// Verify all languages are present
	langSet := make(map[string]bool, len(result))
	for _, l := range result {
		langSet[l] = true
	}
	expectedLangs := []string{"en", "si", "ta"}
	for _, lang := range expectedLangs {
		if !langSet[lang] {
			t.Errorf("language %s not found in results", lang)
		}
	}
}

func TestSearchStore_FTS_trigger_sync(t *testing.T) {
	db := setupTestDB(t)

	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Step 1: Insert an article and verify it's searchable
	article := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "FTS Trigger Test Article"
		a.ContentText = "This is the original content for FTS trigger synchronization testing."
		a.URL = "https://example.com/fts-test"
	})

	id, err := articleStore.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	// Search for original content
	result, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query: "original",
		Limit: 10,
	})
	if err != nil {
		t.Fatalf("Search() after insert failed: %v", err)
	}
	if result.Total == 0 {
		t.Fatal("article should be searchable immediately after insert")
	}
	foundInserted := false
	for _, r := range result.Data {
		if r.ID == id {
			foundInserted = true
			break
		}
	}
	if !foundInserted {
		t.Fatal("inserted article not found in search results")
	}

	// Step 2: Update the article's title and content
	stored, err := articleStore.GetByID(context.Background(), id)
	if err != nil {
		t.Fatalf("GetByID() failed: %v", err)
	}
	if stored == nil {
		t.Fatal("GetByID() returned nil")
	}

	// Modify fields that affect FTS index
	stored.Title = "FTS Trigger Updated Title"
	stored.ContentText = "This is the updated content after FTS trigger synchronization."
	if err := articleStore.Update(context.Background(), stored); err != nil {
		t.Fatalf("Update() failed: %v", err)
	}

	// Search for updated content - should find it
	result, err = searchStore.Search(context.Background(), model.SearchFilter{
		Query: "updated",
		Limit: 10,
	})
	if err != nil {
		t.Fatalf("Search() after update failed: %v", err)
	}

	foundUpdated := false
	for _, r := range result.Data {
		if r.ID == id && strings.Contains(r.Title, "Updated") {
			foundUpdated = true
			break
		}
	}
	if !foundUpdated {
		t.Error("updated article not found in search results for new content")
	}

	// Verify the old title is no longer findable (or at least the new title is found)
	hasOldTitle := false
	for _, r := range result.Data {
		if r.ID == id && strings.Contains(r.Title, "Test Article") {
			hasOldTitle = true
			break
		}
	}
	if hasOldTitle {
		t.Log("note: old title still appears in results (trigram may still match)")
	}

	// Step 3: Delete the article and verify it's not searchable
	if err := articleStore.Delete(context.Background(), id); err != nil {
		t.Fatalf("Delete() failed: %v", err)
	}

	result, err = searchStore.Search(context.Background(), model.SearchFilter{
		Query: "original",
		Limit: 10,
	})
	if err != nil {
		t.Fatalf("Search() after delete failed: %v", err)
	}

	for _, r := range result.Data {
		if r.ID == id {
			t.Error("deleted article should not appear in search results")
		}
	}
}

func TestSearchStore_Search_sinhala(t *testing.T) {
	db := setupTestDB(t)
	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Realistic Sinhala news content
	sinhalaContent := `ශ්‍රී ලංකා ක්‍රිකට් කණ්ඩායම ලෝක කුසලාන තරඟාවලියේ අවසන් පූර්ව වටයට සුදුසුකම් ලැබීය. 
    ශ්‍රී ලංකා කණ්ඩායම ඊයේ පැවති තරඟයෙන් ලකුණු 78ක ජයක් වාර්තා කළේය. 
    තරඟයේ වීරයා ලෙස කුසල් මෙන්ඩිස් සම්මාන ලැබීය.`

	article := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "ශ්‍රී ලංකා ක්‍රිකට් කණ්ඩායම අවසන් පූර්ව වටයට"
		a.ContentText = sinhalaContent
		a.Language = model.LangSi
		a.SourceID = "sinhala-source"
		a.URL = "https://example.com/sinhala-cricket"
	})

	_, err := articleStore.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	t.Run("single word", func(t *testing.T) {
		result, err := searchStore.Search(context.Background(), model.SearchFilter{
			Query: "ක්‍රිකට්",
			Limit: 10,
		})
		if err != nil {
			t.Fatalf("Search() failed: %v", err)
		}
		if result.Total == 0 {
			t.Error("expected results for Sinhala word 'ක්‍රිකට්' (cricket)")
		}
	})

	t.Run("multi word phrase", func(t *testing.T) {
		result, err := searchStore.Search(context.Background(), model.SearchFilter{
			Query: "ශ්‍රී ලංකා ක්‍රිකට්",
			Limit: 10,
		})
		if err != nil {
			t.Fatalf("Search() failed: %v", err)
		}
		if result.Total == 0 {
			t.Error("expected results for Sinhala phrase 'ශ්‍රී ලංකා ක්‍රිකට්' (Sri Lanka cricket)")
		}
	})

	t.Run("partial word match via trigram", func(t *testing.T) {
		// Trigram should match substrings within words without exact word boundaries
		result, err := searchStore.Search(context.Background(), model.SearchFilter{
			Query: "ලංකා",
			Limit: 10,
		})
		if err != nil {
			t.Fatalf("Search() failed: %v", err)
		}
		if result.Total == 0 {
			t.Error("expected trigram to match 'ලංකා' within 'ශ්‍රී ලංකා'")
		}
	})
}

func TestSearchStore_Search_tamil(t *testing.T) {
	db := setupTestDB(t)
	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Realistic Tamil news content about politics
	tamilContent := `இலங்கையில் பொருளாதார நெருக்கடி தொடர்பில் பாராளுமன்றத்தில் இன்று விவாதம் இடம்பெற்றது.
    எதிர்க்கட்சித் தலைவர் சஜித் பிரேமதாசா அரசாங்கத்தின் கொள்கைகளை கடுமையாக விமர்சித்தார்.
    பிரதமர் ஹரினி அமரசூரியா பொருளாதார மீட்சிக்கான புதிய திட்டங்களை அறிவித்தார்.`

	article := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "இலங்கை பாராளுமன்றத்தில் பொருளாதார விவாதம்"
		a.ContentText = tamilContent
		a.Language = model.LangTa
		a.SourceID = "tamil-source"
		a.URL = "https://example.com/tamil-politics"
	})

	_, err := articleStore.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	t.Run("single word", func(t *testing.T) {
		result, err := searchStore.Search(context.Background(), model.SearchFilter{
			Query: "பொருளாதார",
			Limit: 10,
		})
		if err != nil {
			t.Fatalf("Search() failed: %v", err)
		}
		if result.Total == 0 {
			t.Error("expected results for Tamil word 'பொருளாதார' (economy)")
		}
	})

	t.Run("multi word phrase", func(t *testing.T) {
		result, err := searchStore.Search(context.Background(), model.SearchFilter{
			Query: "பொருளாதார நெருக்கடி",
			Limit: 10,
		})
		if err != nil {
			t.Fatalf("Search() failed: %v", err)
		}
		if result.Total == 0 {
			t.Error("expected results for Tamil phrase 'பொருளாதார நெருக்கடி' (economic crisis)")
		}
	})

	t.Run("partial match via trigram", func(t *testing.T) {
		// Trigram should find 'லங்கை' as a substring within longer words
		result, err := searchStore.Search(context.Background(), model.SearchFilter{
			Query: "லங்கை",
			Limit: 10,
		})
		if err != nil {
			t.Fatalf("Search() failed: %v", err)
		}
		if result.Total == 0 {
			t.Error("expected trigram match for 'லங்கை' within content")
		}
	})
}

func TestSearchStore_Search_crossLanguageIsolation(t *testing.T) {
	db := setupTestDB(t)
	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	// Sinhala article
	siArticle := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "පාසල් විභාග ප්‍රතිඵල නිකුත් කෙරේ"
		a.ContentText = "අධ්‍යාපන අමාත්‍යාංශය විසින් පාසල් විභාග ප්‍රතිඵල නිකුත් කර ඇත."
		a.Language = model.LangSi
		a.SourceID = "sinhala-edu"
		a.URL = "https://example.com/si-exam"
	})

	// Tamil article
	taArticle := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "தேர்வு முடிவுகள் வெளியீடு"
		a.ContentText = "கல்வி அமைச்சு பாடசாலை பரீட்சை முடிவுகளை வெளியிட்டுள்ளது."
		a.Language = model.LangTa
		a.SourceID = "tamil-edu"
		a.URL = "https://example.com/ta-exam"
	})

	// English article
	enArticle := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "School Exam Results Released"
		a.ContentText = "The Ministry of Education has released the school examination results today."
		a.Language = model.LangEn
		a.SourceID = "english-edu"
		a.URL = "https://example.com/en-exam"
	})

	_, err := articleStore.Create(context.Background(), siArticle)
	if err != nil {
		t.Fatalf("Create siArticle failed: %v", err)
	}
	_, err = articleStore.Create(context.Background(), taArticle)
	if err != nil {
		t.Fatalf("Create taArticle failed: %v", err)
	}
	_, err = articleStore.Create(context.Background(), enArticle)
	if err != nil {
		t.Fatalf("Create enArticle failed: %v", err)
	}

	t.Run("si query only returns si articles", func(t *testing.T) {
		result, err := searchStore.Search(context.Background(), model.SearchFilter{
			Query:     "ප්‍රතිඵල",
			Languages: []string{"si"},
			Limit:     10,
		})
		if err != nil {
			t.Fatalf("Search() failed: %v", err)
		}
		for _, r := range result.Data {
			if r.Language != "si" {
				t.Errorf("expected language si, got %s for article %d", r.Language, r.ID)
			}
		}
	})

	t.Run("ta query only returns ta articles", func(t *testing.T) {
		result, err := searchStore.Search(context.Background(), model.SearchFilter{
			Query:     "முடிவுகள்",
			Languages: []string{"ta"},
			Limit:     10,
		})
		if err != nil {
			t.Fatalf("Search() failed: %v", err)
		}
		for _, r := range result.Data {
			if r.Language != "ta" {
				t.Errorf("expected language ta, got %s for article %d", r.Language, r.ID)
			}
		}
	})

	t.Run("en query only returns en articles", func(t *testing.T) {
		result, err := searchStore.Search(context.Background(), model.SearchFilter{
			Query:     "examination",
			Languages: []string{"en"},
			Limit:     10,
		})
		if err != nil {
			t.Fatalf("Search() failed: %v", err)
		}
		for _, r := range result.Data {
			if r.Language != "en" {
				t.Errorf("expected language en, got %s for article %d", r.Language, r.ID)
			}
		}
	})
}

func TestSearchStore_Search_trigramSubstringMatch(t *testing.T) {
	// The trigram tokenizer should match substrings within words,
	// not just whole words. This is critical for Sinhala/Tamil where
	// compound words are common and users may type partial words.
	db := setupTestDB(t)
	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	article := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Understanding Trigram Matching"
		a.ContentText = "This article demonstrates trigram substring matching behavior in the full text search engine."
		a.URL = "https://example.com/trigram-test"
	})

	_, err := articleStore.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	t.Run("substring within word", func(t *testing.T) {
		// "stand" should match "Understanding" via trigram
		result, err := searchStore.Search(context.Background(), model.SearchFilter{
			Query: "stand",
			Limit: 10,
		})
		if err != nil {
			t.Fatalf("Search() failed: %v", err)
		}
		if result.Total == 0 {
			t.Error("expected trigram to match 'stand' within 'Understanding'")
		}
	})

	t.Run("prefix match via last-token wildcard", func(t *testing.T) {
		// "demonstrat" should match "demonstrates" because the last token
		// gets a trailing * in escapeFTSQuery
		result, err := searchStore.Search(context.Background(), model.SearchFilter{
			Query: "demonstrat",
			Limit: 10,
		})
		if err != nil {
			t.Fatalf("Search() failed: %v", err)
		}
		if result.Total == 0 {
			t.Error("expected prefix match for 'demonstrat' -> 'demonstrates'")
		}
	})
}

func TestSearchStore_Search_advancedFTS5Syntax(t *testing.T) {
	// looksLikeFTS5Query should pass through queries that use
	// explicit FTS5 operators (AND, OR, NOT, NEAR, colons, parens)
	db := setupTestDB(t)
	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	article1 := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Apple iPhone Release"
		a.ContentText = "Apple announced the new iPhone with advanced camera features and longer battery life."
		a.URL = "https://example.com/apple-1"
	})
	article2 := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Samsung Galaxy Update"
		a.ContentText = "Samsung released a major update for Galaxy phones with improved security patches."
		a.URL = "https://example.com/samsung-2"
	})

	_, err := articleStore.Create(context.Background(), article1)
	if err != nil {
		t.Fatalf("Create article1 failed: %v", err)
	}
	_, err = articleStore.Create(context.Background(), article2)
	if err != nil {
		t.Fatalf("Create article2 failed: %v", err)
	}

	t.Run("explicit OR syntax", func(t *testing.T) {
		result, err := searchStore.Search(context.Background(), model.SearchFilter{
			Query: "Apple OR Samsung",
			Limit: 10,
		})
		if err != nil {
			t.Fatalf("Search() with OR failed: %v", err)
		}
		if result.Total < 2 {
			t.Errorf("expected at least 2 results for 'Apple OR Samsung', got %d", result.Total)
		}
	})
}

func TestSearchStore_Search_relevanceScorePositive(t *testing.T) {
	// The stored rank is the negated full-text score, so a relevance score is
	// never negative.
	db := setupTestDB(t)
	articleStore := NewArticleStore(db)
	searchStore := NewSearchStore(db)

	article := newTestArticle(func(a *model.ScrapedArticle) {
		a.Title = "Breaking News Today"
		a.ContentText = "This is breaking news content that should be searchable by the full text engine."
		a.URL = "https://example.com/relevance-test"
	})

	_, err := articleStore.Create(context.Background(), article)
	if err != nil {
		t.Fatalf("Create() failed: %v", err)
	}

	result, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query: "breaking",
		Limit: 10,
	})
	if err != nil {
		t.Fatalf("Search() failed: %v", err)
	}

	if result.Total == 0 {
		t.Fatal("expected at least one result")
	}

	// Every result's relevance score is non-negative.
	for _, r := range result.Data {
		if r.RelevanceScore < 0 {
			t.Errorf("relevance score should be non-negative, got %f for article %d", r.RelevanceScore, r.ID)
		}
	}
}

func TestSearchStore_Search_punctuationOnlyQueryIsLiteral(t *testing.T) {
	// A query made only of punctuation is a literal search now that every
	// term is quoted; it runs without a syntax error and finds nothing.
	db := setupTestDB(t)
	searchStore := NewSearchStore(db)

	result, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query: "+++ ^^^ ---",
		Limit: 10,
	})
	if err != nil {
		t.Fatalf("expected a clean literal search, got error: %v", err)
	}
	if result.Total != 0 {
		t.Errorf("expected no results for a punctuation-only query, got %d", result.Total)
	}
}

func TestSearchStore_Search_operatorOnlyQueryIsRejected(t *testing.T) {
	// A query made only of boolean keywords has no searchable terms; the
	// store reports the clean required-query error instead of an FTS5
	// syntax error.
	db := setupTestDB(t)
	searchStore := NewSearchStore(db)

	_, err := searchStore.Search(context.Background(), model.SearchFilter{
		Query: "AND OR NOT",
		Limit: 10,
	})
	if err == nil {
		t.Fatal("expected an error for an operator-only query, got nil")
	}
	if !strings.Contains(err.Error(), "search query is required") {
		t.Errorf("expected the clean required-query error, got: %v", err)
	}
}

func TestEscapeFTSQuery(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{"empty", "", ""},
		{"single term is quoted and prefixed", "cricket", `"cricket" *`},
		{"reserved characters stay in the term", "කොළඹ: මිල ගණන", `"කොළඹ:" "මිල" "ගණන" *`},
		{"embedded quotes are doubled", `say "hello" now`, `"say" """hello""" "now" *`},
		{"uppercase operators pass through", "Apple OR Samsung", `"Apple" OR "Samsung" *`},
		{"lowercase operators are terms", "apple or samsung", `"apple" "or" "samsung" *`},
		{"leading operator collapses", "OR apple", `"apple" *`},
		{"trailing operator collapses", "apple OR", `"apple" *`},
		{"repeated operators collapse", "apple AND AND samsung", `"apple" AND "samsung" *`},
		{"operator only query is empty", "AND OR NOT", ""},
		{"hyphen stays literal", "quick-witted", `"quick-witted" *`},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := escapeFTSQuery(tt.input); got != tt.want {
				t.Errorf("escapeFTSQuery(%q) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}
