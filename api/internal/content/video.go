package content

import (
	"net/url"
	"strings"
)

// VideoEmbed is a playable video source found on an article page: the
// provider name and the canonical playback URL. Direct media files have an
// empty provider and play from their own URL.
type VideoEmbed struct {
	Provider string
	URL      string
}

// directVideoExtensions are media file extensions the app plays inline. The
// set mirrors the player's list so the backend never labels a file the app
// cannot play.
var directVideoExtensions = map[string]bool{
	"mp4": true, "webm": true, "m3u8": true, "mpd": true, "mov": true, "m4v": true,
}

// ParseVideoEmbed recognises a playable video source: YouTube players,
// Facebook plugin embeds, Vimeo players and direct media files. Advertisement
// and tracker iframes never match.
func ParseVideoEmbed(raw string) (VideoEmbed, bool) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return VideoEmbed{}, false
	}
	if id, ok := YouTubeVideoID(trimmed); ok {
		return VideoEmbed{Provider: "youtube", URL: "https://www.youtube.com/watch?v=" + id}, true
	}
	if canonical, ok := facebookVideoURL(trimmed); ok {
		return VideoEmbed{Provider: "facebook", URL: canonical}, true
	}
	if canonical, ok := vimeoVideoURL(trimmed); ok {
		return VideoEmbed{Provider: "vimeo", URL: canonical}, true
	}
	if directVideoURL(trimmed) {
		return VideoEmbed{URL: trimmed}, true
	}
	return VideoEmbed{}, false
}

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

// facebookVideoURL recognises a Facebook plugin embed and returns the shared
// video permalink it points at, falling back to the plugin URL itself.
func facebookVideoURL(raw string) (string, bool) {
	parsed, err := url.Parse(raw)
	if err != nil || parsed.Host == "" {
		return "", false
	}
	host := strings.ToLower(parsed.Host)
	if !strings.HasSuffix(host, "facebook.com") || !strings.HasPrefix(parsed.Path, "/plugins/video.php") {
		return "", false
	}
	if href := parsed.Query().Get("href"); strings.HasPrefix(href, "http") {
		return href, true
	}
	return raw, true
}

// vimeoVideoURL recognises a Vimeo player embed and returns the canonical
// video page.
func vimeoVideoURL(raw string) (string, bool) {
	parsed, err := url.Parse(raw)
	if err != nil || parsed.Host == "" {
		return "", false
	}
	path := parsed.Path
	switch strings.ToLower(parsed.Host) {
	case "player.vimeo.com":
		path = strings.TrimPrefix(path, "/video/")
	case "vimeo.com":
	default:
		return "", false
	}
	id, ok := firstPathSegment(path)
	if !ok {
		return "", false
	}
	for _, digit := range id {
		if digit < '0' || digit > '9' {
			return "", false
		}
	}
	return "https://vimeo.com/" + id, true
}

// directVideoURL reports whether raw points at a media file the app plays.
func directVideoURL(raw string) bool {
	parsed, err := url.Parse(raw)
	if err != nil || (parsed.Scheme != "http" && parsed.Scheme != "https") {
		return false
	}
	name := parsed.Path
	if index := strings.LastIndex(name, "/"); index >= 0 {
		name = name[index+1:]
	}
	extension := ""
	if index := strings.LastIndex(name, "."); index >= 0 {
		extension = strings.ToLower(name[index+1:])
	}
	return directVideoExtensions[extension]
}
