package content

import (
	"net/url"
	"strings"
)

// YouTubeVideoID returns the video ID when raw is a YouTube player URL:
// an embed, nocookie embed, watch, shorts or shortened youtu.be link.
// Anything else reports false, so advertisement and tracker iframes never
// match.
func YouTubeVideoID(raw string) (string, bool) {
	parsed, err := url.Parse(strings.TrimSpace(raw))
	if err != nil || parsed.Host == "" {
		return "", false
	}
	host := strings.ToLower(parsed.Host)
	switch {
	case strings.HasSuffix(host, "youtube.com"), strings.HasSuffix(host, "youtube-nocookie.com"):
		switch {
		case strings.HasPrefix(parsed.Path, "/embed/"):
			return firstPathSegment(strings.TrimPrefix(parsed.Path, "/embed/"))
		case parsed.Path == "/watch":
			return firstQueryValue(parsed.Query().Get("v"))
		case strings.HasPrefix(parsed.Path, "/shorts/"):
			return firstPathSegment(strings.TrimPrefix(parsed.Path, "/shorts/"))
		default:
			return "", false
		}
	case host == "youtu.be":
		return firstPathSegment(strings.TrimPrefix(parsed.Path, "/"))
	default:
		return "", false
	}
}

func firstPathSegment(value string) (string, bool) {
	value = strings.Trim(strings.TrimPrefix(value, "/"), "/")
	if index := strings.IndexAny(value, "/?&"); index >= 0 {
		value = value[:index]
	}
	if value == "" {
		return "", false
	}
	return value, true
}

func firstQueryValue(value string) (string, bool) {
	if value == "" {
		return "", false
	}
	if index := strings.IndexAny(value, "/?&"); index >= 0 {
		value = value[:index]
	}
	if value == "" {
		return "", false
	}
	return value, true
}
