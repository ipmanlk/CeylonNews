package scraper

import (
	"log/slog"
	"regexp"
	"strings"
)

// ApplyURLRules executes the URL transformation pipeline.
// Filters are always applied before transforms, regardless of rule order.
func ApplyURLRules(urls []string, rules []URLRule) []string {
	result := urls

	// Separate filtering and transformation rules
	var filterRules, transformRules []URLRule
	for _, rule := range rules {
		if isFilterRule(rule.Type) {
			filterRules = append(filterRules, rule)
		} else {
			transformRules = append(transformRules, rule)
		}
	}

	// Apply filtering rules first
	for _, rule := range filterRules {
		result = applyFilterRule(result, rule)
	}

	// Apply transformation rules
	for _, rule := range transformRules {
		result = applyTransformRule(result, rule)
	}

	return result
}

func isFilterRule(ruleType string) bool {
	return strings.HasPrefix(ruleType, "filter_")
}

func applyFilterRule(urls []string, rule URLRule) []string {
	switch rule.Type {
	case "filter_prefix":
		return filterByPrefix(urls, rule.Value)
	case "filter_not_prefix":
		return filterNotByPrefix(urls, rule.Value)
	case "filter_contains":
		return filterByContains(urls, rule.Value)
	case "filter_not_contains":
		return filterNotByContains(urls, rule.Value)
	case "filter_regex":
		return filterByRegex(urls, rule.Value)
	default:
		return urls
	}
}

func applyTransformRule(urls []string, rule URLRule) []string {
	switch rule.Type {
	case "prepend":
		return prependToURLs(urls, rule.Value, rule.Condition)
	case "append":
		return appendToURLs(urls, rule.Value)
	case "regex_replace":
		return regexReplaceURLs(urls, rule.Pattern, rule.Replacement)
	case "normalize":
		return normalizeURLs(urls)
	default:
		return urls
	}
}

func filterByPrefix(urls []string, prefix string) []string {
	if prefix == "" {
		return urls
	}

	var result []string
	for _, url := range urls {
		if strings.HasPrefix(url, prefix) {
			result = append(result, url)
		}
	}
	return result
}

func filterNotByPrefix(urls []string, prefix string) []string {
	if prefix == "" {
		return urls
	}

	var result []string
	for _, url := range urls {
		if !strings.HasPrefix(url, prefix) {
			result = append(result, url)
		}
	}
	return result
}

func filterByContains(urls []string, value string) []string {
	if value == "" {
		return urls
	}

	var result []string
	for _, url := range urls {
		if strings.Contains(url, value) {
			result = append(result, url)
		}
	}
	return result
}

func filterNotByContains(urls []string, value string) []string {
	if value == "" {
		return urls
	}

	var result []string
	for _, url := range urls {
		if !strings.Contains(url, value) {
			result = append(result, url)
		}
	}
	return result
}

func filterByRegex(urls []string, pattern string) []string {
	if pattern == "" {
		return urls
	}

	re, err := regexp.Compile(pattern)
	if err != nil {
		slog.Warn("invalid regex pattern in filter_regex rule", "pattern", pattern, "error", err)
		return urls
	}

	var result []string
	for _, url := range urls {
		if re.MatchString(url) {
			result = append(result, url)
		}
	}
	return result
}

func prependToURLs(urls []string, prefix string, condition string) []string {
	if prefix == "" {
		return urls
	}

	var result []string
	for _, url := range urls {
		switch condition {
		case "if_relative":
			if strings.HasPrefix(url, "/") {
				result = append(result, prefix+url)
			} else {
				result = append(result, url)
			}
		case "if_protocol_relative":
			if strings.HasPrefix(url, "//") {
				result = append(result, prefix+url)
			} else {
				result = append(result, url)
			}
		default: // "always" or empty
			result = append(result, prefix+url)
		}
	}
	return result
}

func appendToURLs(urls []string, suffix string) []string {
	if suffix == "" {
		return urls
	}

	var result []string
	for _, url := range urls {
		result = append(result, url+suffix)
	}
	return result
}

func regexReplaceURLs(urls []string, pattern, replacement string) []string {
	if pattern == "" {
		return urls
	}

	re, err := regexp.Compile(pattern)
	if err != nil {
		slog.Warn("invalid regex pattern in regex_replace rule", "pattern", pattern, "error", err)
		return urls
	}

	var result []string
	for _, url := range urls {
		result = append(result, re.ReplaceAllString(url, replacement))
	}
	return result
}

func normalizeURLs(urls []string) []string {
	var result []string
	for _, url := range urls {
		// Remove trailing slash
		url = strings.TrimSuffix(url, "/")
		// Ensure protocol is lowercase
		if strings.HasPrefix(url, "HTTP://") {
			url = "http://" + url[7:]
		} else if strings.HasPrefix(url, "HTTPS://") {
			url = "https://" + url[8:]
		}
		result = append(result, url)
	}
	return result
}
