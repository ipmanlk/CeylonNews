package fetcher

import (
	"context"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

// robotsCacheTTL is how long a host's robots.txt is trusted before it is
// fetched again.
const robotsCacheTTL = 24 * time.Hour

// RobotsFile is a parsed robots.txt reduced to the rules and crawl delay that
// apply to one crawler.
type RobotsFile struct {
	rules      []robotsRule
	crawlDelay time.Duration
}

type robotsRule struct {
	allow   bool
	pattern string
}

type robotsGroup struct {
	agents     []string
	rules      []robotsRule
	crawlDelay time.Duration
}

// Allowed reports whether a path may be fetched under the parsed rules. An
// empty rule set allows everything, matching the robots.txt convention.
func (f *RobotsFile) Allowed(path string) bool {
	if path == "" {
		path = "/"
	}
	if len(f.rules) == 0 {
		return true
	}

	bestLength := -1
	allowed := true
	for _, rule := range f.rules {
		if !matchRobotsPattern(rule.pattern, path) {
			continue
		}
		if len(rule.pattern) > bestLength || (len(rule.pattern) == bestLength && rule.allow) {
			bestLength = len(rule.pattern)
			allowed = rule.allow
		}
	}
	return allowed
}

// CrawlDelay returns the delay that applies to this crawler, or zero.
func (f *RobotsFile) CrawlDelay() time.Duration { return f.crawlDelay }

// ParseRobots parses a robots.txt body and keeps the rules that apply to the
// given user agent. An agent matches when its token is a prefix of the
// crawler's product token; the most specific match wins, with "*" as fallback.
func ParseRobots(body []byte, userAgent string) *RobotsFile {
	groups := parseRobotsGroups(string(body))

	token := robotsProductToken(userAgent)
	selected := ""
	for _, group := range groups {
		for _, agent := range group.agents {
			if agent == "*" {
				if selected == "" {
					selected = "*"
				}
				continue
			}
			if strings.HasPrefix(token, agent) && len(agent) > len(selected) {
				selected = agent
			}
		}
	}
	if selected == "" {
		return &RobotsFile{}
	}

	file := &RobotsFile{}
	for _, group := range groups {
		if !containsAgent(group.agents, selected) {
			continue
		}
		file.rules = append(file.rules, group.rules...)
		if file.crawlDelay == 0 {
			file.crawlDelay = group.crawlDelay
		}
	}
	return file
}

func parseRobotsGroups(body string) []robotsGroup {
	var groups []robotsGroup
	var current *robotsGroup
	sawRule := false

	for _, rawLine := range strings.Split(body, "\n") {
		line := rawLine
		if idx := strings.IndexByte(line, '#'); idx >= 0 {
			line = line[:idx]
		}
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}

		field, value, found := strings.Cut(line, ":")
		if !found {
			continue
		}
		field = strings.ToLower(strings.TrimSpace(field))
		value = strings.TrimSpace(value)

		switch field {
		case "user-agent":
			if current == nil || sawRule {
				groups = append(groups, robotsGroup{})
				current = &groups[len(groups)-1]
			}
			if value != "" {
				current.agents = append(current.agents, strings.ToLower(value))
			}
			sawRule = false
		case "allow", "disallow":
			if current == nil {
				groups = append(groups, robotsGroup{})
				current = &groups[len(groups)-1]
			}
			if value != "" {
				current.rules = append(current.rules, robotsRule{allow: field == "allow", pattern: value})
			}
			sawRule = true
		case "crawl-delay":
			if current == nil {
				groups = append(groups, robotsGroup{})
				current = &groups[len(groups)-1]
			}
			if seconds, err := strconv.ParseFloat(value, 64); err == nil && seconds > 0 {
				current.crawlDelay = time.Duration(seconds * float64(time.Second))
			}
			sawRule = true
		}
	}

	return groups
}

// robotsProductToken extracts the product token from a user agent such as
// "CeylonNewsBot/1.0 (+https://example.com)".
func robotsProductToken(userAgent string) string {
	token := userAgent
	if idx := strings.IndexAny(token, "/ \t"); idx >= 0 {
		token = token[:idx]
	}
	return strings.ToLower(token)
}

func containsAgent(agents []string, agent string) bool {
	for _, candidate := range agents {
		if candidate == agent {
			return true
		}
	}
	return false
}

// matchRobotsPattern matches a robots.txt path pattern. A pattern matches the
// start of the path, "*" stands for any run of characters, and a trailing "$"
// anchors the match to the end of the path.
func matchRobotsPattern(pattern, path string) bool {
	anchored := strings.HasSuffix(pattern, "$")
	if anchored {
		pattern = strings.TrimSuffix(pattern, "$")
	}
	if !strings.HasPrefix(pattern, "/") && !strings.HasPrefix(pattern, "*") {
		// Relative patterns are unusual but are matched from the path start.
		pattern = "/" + pattern
	}
	return matchRobotsFrom(pattern, path, anchored)
}

func matchRobotsFrom(pattern, path string, anchored bool) bool {
	for len(pattern) > 0 {
		if pattern[0] != '*' {
			if len(path) == 0 || path[0] != pattern[0] {
				return false
			}
			pattern = pattern[1:]
			path = path[1:]
			continue
		}

		for len(pattern) > 0 && pattern[0] == '*' {
			pattern = pattern[1:]
		}
		if len(pattern) == 0 {
			// A trailing wildcard matches any remaining suffix.
			return true
		}
		for i := 0; i <= len(path); i++ {
			if matchRobotsFrom(pattern, path[i:], anchored) {
				return true
			}
		}
		return false
	}

	if anchored {
		return len(path) == 0
	}
	return true
}

// RobotsCache fetches and caches robots.txt per host so a crawl checks it at
// most once a day per host.
type RobotsCache struct {
	client  *HTTPClient
	ttl     time.Duration
	mu      sync.Mutex
	entries map[string]robotsEntry
}

// robotsFailureTTL is how long a failed robots.txt fetch is remembered before
// it is retried. Re-fetching it for every article on the host would multiply
// the load on a host that is already failing.
const robotsFailureTTL = time.Minute

type robotsEntry struct {
	file      *RobotsFile
	err       error
	expiresAt time.Time
}

// NewRobotsCache builds a cache over the given client.
func NewRobotsCache(client *HTTPClient, ttl time.Duration) *RobotsCache {
	if ttl <= 0 {
		ttl = robotsCacheTTL
	}
	return &RobotsCache{
		client:  client,
		ttl:     ttl,
		entries: map[string]robotsEntry{},
	}
}

// Allowed reports whether targetURL may be fetched. A robots.txt that cannot
// be retrieved is treated as allowing the request, which is the common
// convention; the error is returned so the caller can log it.
func (c *RobotsCache) Allowed(ctx context.Context, targetURL string, ignore bool) (bool, time.Duration, error) {
	if ignore || c == nil {
		return true, 0, nil
	}

	parsed, err := url.Parse(targetURL)
	if err != nil || parsed.Host == "" {
		return true, 0, nil
	}

	file, err := c.fileFor(ctx, parsed)
	if err != nil {
		return true, 0, err
	}
	return file.Allowed(parsed.Path), file.CrawlDelay(), nil
}

func (c *RobotsCache) fileFor(ctx context.Context, target *url.URL) (*RobotsFile, error) {
	host := target.Host

	c.mu.Lock()
	if entry, ok := c.entries[host]; ok && time.Now().Before(entry.expiresAt) {
		c.mu.Unlock()
		if entry.err != nil {
			return &RobotsFile{}, entry.err
		}
		return entry.file, nil
	}
	c.mu.Unlock()

	robotsURL := target.Scheme + "://" + host + "/robots.txt"
	body, status, err := c.client.fetchBytesDirect(ctx, robotsURL, "text/plain,text/*;q=0.8,*/*;q=0.5")
	if err != nil {
		// A failure (a network problem or a retryable status) is remembered
		// briefly so one bad host cannot trigger a fresh robots.txt request
		// for every article in the same run.
		c.storeFailure(host, err)
		return &RobotsFile{}, err
	}

	file := &RobotsFile{}
	if status >= 200 && status < 300 {
		file = ParseRobots(body, c.client.userAgent)
	}

	c.mu.Lock()
	c.entries[host] = robotsEntry{file: file, expiresAt: time.Now().Add(c.ttl)}
	c.mu.Unlock()

	return file, nil
}

func (c *RobotsCache) storeFailure(host string, err error) {
	c.mu.Lock()
	c.entries[host] = robotsEntry{
		file:      &RobotsFile{},
		err:       err,
		expiresAt: time.Now().Add(robotsFailureTTL),
	}
	c.mu.Unlock()
}
