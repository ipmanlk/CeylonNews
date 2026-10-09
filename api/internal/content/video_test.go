package content

import "testing"

func TestParseVideoEmbed(t *testing.T) {
	tests := []struct {
		name     string
		input    string
		provider string
		url      string
		ok       bool
	}{
		{name: "youtube embed", input: "https://www.youtube.com/embed/abc123?feature=oembed", provider: "youtube", url: "https://www.youtube.com/watch?v=abc123", ok: true},
		{name: "youtube nocookie", input: "https://www.youtube-nocookie.com/embed/abc123", provider: "youtube", url: "https://www.youtube.com/watch?v=abc123", ok: true},
		{name: "youtu.be", input: "https://youtu.be/abc123", provider: "youtube", url: "https://www.youtube.com/watch?v=abc123", ok: true},
		{name: "facebook plugin", input: "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fnews%2Fvideos%2F456", provider: "facebook", url: "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fnews%2Fvideos%2F456&show_text=false", ok: true},
		{name: "facebook reel", input: "https://web.facebook.com/reel/1544813924115389/", provider: "facebook", url: "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Freel%2F1544813924115389&show_text=false", ok: true},
		{name: "facebook watch", input: "https://www.facebook.com/watch/?v=123456", provider: "facebook", url: "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fwatch%3Fv%3D123456&show_text=false", ok: true},
		{name: "vimeo player", input: "https://player.vimeo.com/video/789", provider: "vimeo", url: "https://vimeo.com/789", ok: true},
		{name: "direct mp4", input: "https://example.com/clip.mp4", provider: "", url: "https://example.com/clip.mp4", ok: true},
		{name: "direct mp4 with query", input: "https://example.com/clip.mp4?token=x", provider: "", url: "https://example.com/clip.mp4?token=x", ok: true},
		{name: "direct m3u8", input: "https://example.com/live/manifest.m3u8", provider: "", url: "https://example.com/live/manifest.m3u8", ok: true},
		{name: "protocol-relative file", input: "//cdn.example.com/clip.mp4", provider: "", url: "https://cdn.example.com/clip.mp4", ok: true},
		{name: "lookalike host", input: "https://notyoutube.com/embed/abc123", provider: "", url: "", ok: false},
		{name: "advertisement iframe", input: "//www.dianomi.com/smartads.epl?id=3387", provider: "", url: "", ok: false},
		{name: "tracker iframe", input: "https://www.googletagmanager.com/ns.html?id=container", provider: "", url: "", ok: false},
		{name: "image is not video", input: "https://example.com/photo.jpg", provider: "", url: "", ok: false},
		{name: "page link is not video", input: "https://example.com/news/today", provider: "", url: "", ok: false},
		{name: "vimeo channel is not video", input: "https://vimeo.com/channels/news", provider: "", url: "", ok: false},
		{name: "empty", input: "", provider: "", url: "", ok: false},
		{name: "facebook without permalink", input: "https://www.facebook.com/plugins/video.php", provider: "", url: "", ok: false},
		{name: "facebook plugin with foreign href", input: "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fexample.com%2Fclip", provider: "", url: "", ok: false},
		{name: "vimeo channel video", input: "https://vimeo.com/channels/staffpicks/789", provider: "vimeo", url: "https://vimeo.com/789", ok: true},
		{name: "vimeo group video", input: "https://vimeo.com/groups/123/videos/456", provider: "vimeo", url: "https://vimeo.com/456", ok: true},
		{name: "vimeo channel page", input: "https://vimeo.com/channels/news", provider: "", url: "", ok: false},
		{name: "vimeo group page", input: "https://vimeo.com/groups/123/rules", provider: "", url: "", ok: false},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got, ok := ParseVideoEmbed(tt.input)
			if ok != tt.ok || string(got.Provider) != tt.provider || got.URL != tt.url {
				t.Errorf("ParseVideoEmbed(%q) = (%v, %v), want ({%q %q}, %v)", tt.input, got, ok, tt.provider, tt.url, tt.ok)
			}
		})
	}
}

func TestYouTubeVideoID(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
		ok    bool
	}{
		{name: "embed", input: "https://www.youtube.com/embed/70cVxeKKGWg", want: "70cVxeKKGWg", ok: true},
		{name: "embed with query", input: "https://www.youtube.com/embed/70cVxeKKGWg?feature=oembed", want: "70cVxeKKGWg", ok: true},
		{name: "nocookie embed", input: "https://www.youtube-nocookie.com/embed/70cVxeKKGWg", want: "70cVxeKKGWg", ok: true},
		{name: "watch", input: "https://www.youtube.com/watch?v=70cVxeKKGWg", want: "70cVxeKKGWg", ok: true},
		{name: "watch trailing slash", input: "https://www.youtube.com/watch/?v=70cVxeKKGWg", want: "70cVxeKKGWg", ok: true},
		{name: "live", input: "https://www.youtube.com/live/70cVxeKKGWg?si=abc", want: "70cVxeKKGWg", ok: true},
		{name: "legacy v", input: "https://www.youtube.com/v/70cVxeKKGWg", want: "70cVxeKKGWg", ok: true},
		{name: "shorts", input: "https://www.youtube.com/shorts/70cVxeKKGWg", want: "70cVxeKKGWg", ok: true},
		{name: "shortened", input: "https://youtu.be/70cVxeKKGWg", want: "70cVxeKKGWg", ok: true},
		{name: "advertisement iframe", input: "//www.dianomi.com/smartads.epl?id=3387", want: "", ok: false},
		{name: "tracker iframe", input: "https://www.googletagmanager.com/ns.html?id=container", want: "", ok: false},
		{name: "facebook plugin", input: "https://www.facebook.com/plugins/video.php?href=x", want: "", ok: false},
		{name: "vimeo player", input: "https://player.vimeo.com/video/123", want: "", ok: false},
		{name: "youtube homepage", input: "https://www.youtube.com/", want: "", ok: false},
		{name: "empty", input: "", want: "", ok: false},
		{name: "garbage", input: "://bad url", want: "", ok: false},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got, ok := YouTubeVideoID(tt.input)
			if got != tt.want || ok != tt.ok {
				t.Errorf("YouTubeVideoID(%q) = (%q, %v), want (%q, %v)", tt.input, got, ok, tt.want, tt.ok)
			}
		})
	}
}
