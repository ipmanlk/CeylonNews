package fetcher

import (
	"testing"
	"time"
)

// TestParseRobotsHonoursDisallowedPath checks the basic deny rule and that a
// longer allow rule wins over a shorter disallow rule.
func TestParseRobotsHonoursDisallowedPath(t *testing.T) {
	body := []byte("User-agent: CeylonNewsBot\nDisallow: /private\nAllow: /private/public\nCrawl-delay: 2\n")
	file := ParseRobots(body, "CeylonNewsBot/1.0 (+https://example.com/about)")

	if file.Allowed("/private/secret") {
		t.Error("expected /private/secret to be disallowed")
	}
	if !file.Allowed("/private/public") {
		t.Error("expected the longer allow rule to win")
	}
	if !file.Allowed("/news/latest") {
		t.Error("expected an unlisted path to be allowed")
	}
	if file.CrawlDelay() != 2*time.Second {
		t.Errorf("expected a 2 second crawl delay, got %v", file.CrawlDelay())
	}
}

// TestParseRobotsFallsBackToWildcard checks that the wildcard group applies to
// a crawler with no specific group.
func TestParseRobotsFallsBackToWildcard(t *testing.T) {
	body := []byte("User-agent: *\nDisallow: /search\n")
	file := ParseRobots(body, "SomeOtherBot/2.0")

	if file.Allowed("/search?q=news") {
		t.Error("expected the wildcard disallow to apply")
	}
	if !file.Allowed("/news") {
		t.Error("expected an unlisted path to be allowed")
	}
}

// TestParseRobotsIgnoresOtherCrawlers checks that a specific other crawler's
// rules do not leak into our crawler's result.
func TestParseRobotsIgnoresOtherCrawlers(t *testing.T) {
	body := []byte("User-agent: Googlebot\nDisallow: /\n\nUser-agent: CeylonNewsBot\nDisallow: /admin\n")
	file := ParseRobots(body, "CeylonNewsBot/1.0")

	if !file.Allowed("/news") {
		t.Error("expected our crawler to be allowed /news")
	}
	if file.Allowed("/admin") {
		t.Error("expected our crawler to be disallowed /admin")
	}
}

// TestParseRobotsWildcardPattern checks the "*" and "$" pattern matching.
func TestParseRobotsWildcardPattern(t *testing.T) {
	body := []byte("User-agent: *\nDisallow: /*.pdf$\n")
	file := ParseRobots(body, "CeylonNewsBot/1.0")

	if file.Allowed("/docs/report.pdf") {
		t.Error("expected a .pdf path to be disallowed")
	}
	if !file.Allowed("/docs/report.pdf.html") {
		t.Error("expected the end anchor to reject a longer path")
	}
}

// TestParseRobotsEmptyBodyAllowsEverything checks the no-rules case.
func TestParseRobotsEmptyBodyAllowsEverything(t *testing.T) {
	file := ParseRobots(nil, "CeylonNewsBot/1.0")
	if !file.Allowed("/anything") {
		t.Error("expected an empty robots.txt to allow every path")
	}
}
