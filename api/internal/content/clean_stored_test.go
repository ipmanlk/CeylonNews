package content

import (
	"strings"
	"testing"
)

func TestCleanStoredArticleRemovesStoredArtifacts(t *testing.T) {
	dirtyHTML := `<div id="content-body"><p>` +
		`<span class="sr-views">- {{hitsCtrl.values.hits}} views</span> ` +
		`මහවැලි ගංගාවේ ඉහළ ධාරා ප්රදේශයට අධික වර්ෂාපතනය හේතුවෙන් ගංවතුර අවධානමක් පවතී. ` +
		`ප්රදේශවාසීන්ට අවශ්ය අනතුරු ඇඟවීම් නිකුත් කර ඇත.</p></div>`
	dirtyText := "- 20 09 2026 - 12:34 - {{hitsCtrl.values.hits}} views - .. " +
		"මහවැලි ගංගාවේ ඉහළ ධාරා ප්රදේශයට අධික වර්ෂාපතනය හේතුවෙන් ගංවතුර අවධානමක් පවතී."

	title, html, text := CleanStoredArticle(
		"මහවැලිය පිටාර ගලයි - {{hitsCtrl.values.hits}} views",
		dirtyHTML,
		dirtyText,
	)

	for field, value := range map[string]string{"title": title, "html": html, "text": text} {
		lower := strings.ToLower(value)
		for _, banned := range []string{"{{", "hitsctrl", "views - .."} {
			if strings.Contains(lower, banned) {
				t.Errorf("cleaned %s still contains %q: %.140q", field, banned, value)
			}
		}
	}
	if text != "මහවැලි ගංගාවේ ඉහළ ධාරා ප්රදේශයට අධික වර්ෂාපතනය හේතුවෙන් ගංවතුර අවධානමක් පවතී." &&
		text != "මහවැලි ගංගාවේ ඉහළ ධාරා ප්රදේශයට අධික වර්ෂාපතනය හේතුවෙන් ගංවතුර අවධානමක් පවතී. ප්රදේශවාසීන්ට අවශ්ය අනතුරු ඇඟවීම් නිකුත් කර ඇත." {
		t.Errorf("cleaned text = %q", text)
	}

	// The pass must be idempotent: re-cleaning an already-clean row changes
	// nothing, so a repeated re-run writes nothing.
	title2, html2, text2 := CleanStoredArticle(title, html, text)
	if title2 != title || html2 != html || text2 != text {
		t.Errorf("cleaning is not idempotent:\nfirst  %q %q %q\nsecond %q %q %q",
			title, html, text, title2, html2, text2)
	}
}
