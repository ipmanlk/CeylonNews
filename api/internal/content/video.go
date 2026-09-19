package content

import (
	"net/url"
	"strings"
)

// VideoProvider names a video host. Direct media files have no provider and
// play from their own URL.
type VideoProvider string

const (
	ProviderYouTube  VideoProvider = "youtube"
	ProviderFacebook VideoProvider = "facebook"
	ProviderVimeo    VideoProvider = "vimeo"
	ProviderDirect   VideoProvider = ""
)

// VideoEmbed is a playable video source found on an article page: the
// provider name and the canonical playback URL.
type VideoEmbed struct {
	Provider VideoProvider
	URL      string
}

// Direct reports whether the embed is a media file rather than a provider
// page.
func (embed VideoEmbed) Direct() bool {
	return embed.Provider == ProviderDirect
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
		return VideoEmbed{Provider: ProviderYouTube, URL: "https://www.youtube.com/watch?v=" + id}, true
	}
	if canonical, ok := facebookVideoURL(trimmed); ok {
		return VideoEmbed{Provider: ProviderFacebook, URL: canonical}, true
	}
	if canonical, ok := vimeoVideoURL(trimmed); ok {
		return VideoEmbed{Provider: ProviderVimeo, URL: canonical}, true
	}
	if direct, ok := directVideoURL(trimmed); ok {
		return VideoEmbed{URL: direct}, true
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
	case isDomain(host, "youtube.com"), isDomain(host, "youtube-nocookie.com"):
		switch {
		case strings.HasPrefix(parsed.Path, "/embed/"):
			return truncateID(strings.TrimPrefix(parsed.Path, "/embed/"))
		case parsed.Path == "/watch":
			return truncateID(parsed.Query().Get("v"))
		case strings.HasPrefix(parsed.Path, "/shorts/"):
			return truncateID(strings.TrimPrefix(parsed.Path, "/shorts/"))
		default:
			return "", false
		}
	case host == "youtu.be":
		return truncateID(strings.TrimPrefix(parsed.Path, "/"))
	default:
		return "", false
	}
}

// isDomain reports whether host is the domain or one of its subdomains.
// A plain suffix match would also accept lookalikes such as
// "notyoutube.com".
func isDomain(host, domain string) bool {
	return host == domain || strings.HasSuffix(host, "."+domain)
}

// truncateID cuts a video identifier at the first delimiter and reports
// whether anything remains.
func truncateID(value string) (string, bool) {
	value = strings.Trim(value, "/")
	if index := strings.IndexAny(value, "/?&"); index >= 0 {
		value = value[:index]
	}
	if value == "" {
		return "", false
	}
	return value, true
}

// facebookVideoURL recognises a Facebook plugin embed and returns the shared
// video permalink it points at. A plugin without a permalink carries no
// playable video, so it reports false instead of keeping a tracker URL.
func facebookVideoURL(raw string) (string, bool) {
	parsed, err := url.Parse(raw)
	if err != nil || parsed.Host == "" {
		return "", false
	}
	host := strings.ToLower(parsed.Host)
	if !isDomain(host, "facebook.com") || !strings.HasPrefix(parsed.Path, "/plugins/video.php") {
		return "", false
	}
	if href := parsed.Query().Get("href"); strings.HasPrefix(href, "http") {
		return href, true
	}
	return "", false
}

// vimeoVideoURL recognises a Vimeo player or page URL and returns the
// canonical video page. Channel and group paths carry the video ID in their
// last numeric segment.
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
	segments := strings.Split(strings.Trim(path, "/"), "/")
	last := len(segments) - 1
	if last < 0 || !isDigits(segments[last]) {
		return "", false
	}
	// A bare group or channel number names the collection, not a video.
	if last > 0 && (segments[last-1] == "groups" || segments[last-1] == "channels") {
		return "", false
	}
	return "https://vimeo.com/" + segments[last], true
}

func isDigits(value string) bool {
	if value == "" {
		return false
	}
	for _, digit := range value {
		if digit < '0' || digit > '9' {
			return false
		}
	}
	return true
}

// directVideoURL reports whether raw points at a media file the app plays,
// returning the URL with an explicit scheme. Protocol-relative sources gain
// https so the stored link plays without page context.
func directVideoURL(raw string) (string, bool) {
	trimmed := raw
	if strings.HasPrefix(trimmed, "//") {
		trimmed = "https:" + trimmed
	}
	parsed, err := url.Parse(trimmed)
	if err != nil || parsed.Host == "" {
		return "", false
	}
	if scheme := strings.ToLower(parsed.Scheme); scheme != "http" && scheme != "https" {
		return "", false
	}
	name := parsed.Path
	if index := strings.LastIndex(name, "/"); index >= 0 {
		name = name[index+1:]
	}
	extension := ""
	if index := strings.LastIndex(name, "."); index >= 0 {
		extension = strings.ToLower(name[index+1:])
	}
	if !directVideoExtensions[extension] {
		return "", false
	}
	return trimmed, true
}
