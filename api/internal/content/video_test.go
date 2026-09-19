package content

import "testing"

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
