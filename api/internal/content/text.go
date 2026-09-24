package content

import (
	"html"
	"strings"
	"unicode"

	"ipmanlk/cnapi/internal/model"
)

// ExcerptLength is the longest excerpt the API returns, in characters.
const ExcerptLength = 200

// zeroWidth characters are formatting noise that search engines and readers
// should never see. U+200C and U+200D are deliberately kept: complex scripts
// such as Sinhala need the zero width joiner to form consonant ligatures
// (conjuncts, rakaransaya, yansaya) and the zero width non-joiner to block
// them, so removing either breaks the spelling.
var zeroWidth = strings.NewReplacer(
	"\u200b", "",
	"\u2060", "",
	"\ufeff", "",
	"\u180e", "",
)

// NormalizeText produces the single plain-text projection of an article body:
// entities decoded, zero-width characters removed, every whitespace run
// collapsed to one space, and the ends trimmed. Search, excerpts and snippets
// all read this form.
func NormalizeText(text string) string {
	if text == "" {
		return ""
	}
	text = html.UnescapeString(text)
	text = zeroWidth.Replace(text)
	text = strings.ReplaceAll(text, "\u00a0", " ")

	var builder strings.Builder
	builder.Grow(len(text))
	space := false
	for _, r := range text {
		if unicode.IsSpace(r) {
			if !space {
				builder.WriteByte(' ')
				space = true
			}
			continue
		}
		builder.WriteRune(r)
		space = false
	}
	return strings.TrimSpace(builder.String())
}

// Excerpt cuts a normalised body to the first limit characters on a sentence
// or word boundary. It never returns markup or an ellipsis with no words.
func Excerpt(text string, limit int) string {
	if limit <= 0 {
		limit = ExcerptLength
	}
	runes := []rune(text)
	if len(runes) <= limit {
		return strings.TrimSpace(text)
	}

	window := runes[:limit]
	if cut := lastSentenceBoundary(window); cut > 0 {
		return strings.TrimSpace(string(window[:cut]))
	}
	if cut := lastSpace(window); cut > 0 {
		return strings.TrimSpace(string(window[:cut]))
	}
	return strings.TrimSpace(string(clusterCut(window)))
}

// clusterCut backs a hard cut up to the nearest grapheme boundary, so a
// truncated excerpt never ends on a dangling combining mark or inside a
// conjunct that needs its zero width joiner.
//
// The boundary test is deliberately simpler than full UAX #29 grapheme
// segmentation. The segmentation libraries reachable from Go implement the
// Unicode 15.0 rules, which predate the GB9c Indic conjunct rule, so they
// would still place a cluster boundary between a virama and the consonant of
// a conjunct such as ක්ෂ — and a cut there would leave the dangling virama
// this function exists to prevent. Backing up over every combining mark and
// joiner is stricter than the standard for the scripts this service serves,
// and costs nothing for Latin text.
func clusterCut(window []rune) []rune {
	cut := len(window)
	for cut > 0 && joinsPreviousCluster(window[cut-1]) {
		cut--
	}
	return window[:cut]
}

// joinsPreviousCluster reports whether the rune continues the cluster before
// it: combining marks, and the joiners complex scripts rely on to form
// conjuncts.
func joinsPreviousCluster(r rune) bool {
	return unicode.In(r, unicode.Mn, unicode.Mc, unicode.Me) || r == '\u200c' || r == '\u200d'
}

// sentenceTerminators end a sentence in the languages this service indexes.
var sentenceTerminators = map[rune]bool{
	'.': true, '!': true, '?': true, ';': true,
	'\u0964': true, // Devanagari danda, used in some Sinhala text
	'\u3002': true, // CJK full stop
}

func lastSentenceBoundary(window []rune) int {
	minimum := len(window) / 3
	for index := len(window) - 1; index >= minimum; index-- {
		if sentenceTerminators[window[index]] {
			return index + 1
		}
	}
	return 0
}

func lastSpace(window []rune) int {
	for index := len(window) - 1; index >= 0; index-- {
		if window[index] == ' ' {
			return index
		}
	}
	return 0
}

// HasSentenceTerminator reports whether the text ends a sentence, which is a
// cheap proxy for "this is prose, not a link list".
func HasSentenceTerminator(text string) bool {
	for _, r := range text {
		if sentenceTerminators[r] {
			return true
		}
	}
	return false
}

// LinkDensity is the share of visible text that sits inside anchors, in the
// range 0..1. An empty body scores 1.
func LinkDensity(contentHTML string) float64 {
	total := 0
	linked := 0
	tokenizer := newTextWalker()
	tokenizer.walk([]byte(contentHTML), func(text string, inLink bool) {
		length := len([]rune(strings.TrimSpace(text)))
		if length == 0 {
			return
		}
		total += length
		if inLink {
			linked += length
		}
	})
	if total == 0 {
		if linked == 0 {
			return 1
		}
		return 1
	}
	return float64(linked) / float64(total)
}

// Language detection compares the dominant script of the sample with the
// configured language. The source values match the storage column.
const (
	LanguageSourceConfig   = "config"
	LanguageSourceDetected = "detected"
	LanguageSourceMismatch = "mismatch"
)

// LanguageDetection is the result of reading an article's scripts.
type LanguageDetection struct {
	Language string
	Source   string
	// Detected is the script's language when it is unambiguous, and empty
	// otherwise.
	Detected string
}

// DetectLanguage reads the dominant script of the title and the first 500
// characters of the body. Sinhala and Tamil are matched by their Unicode
// blocks; everything else counts as Latin. When one script clearly dominates,
// the article is relabelled to it; otherwise the configured value is kept.
func DetectLanguage(title, body, configured string) LanguageDetection {
	sample := title + " " + firstRunes(body, 500)

	sinhala := 0
	tamil := 0
	latin := 0
	for _, r := range sample {
		switch {
		case r >= 0x0D80 && r <= 0x0DFF:
			sinhala++
		case r >= 0x0B80 && r <= 0x0BFF:
			tamil++
		case unicode.Is(unicode.Latin, r):
			latin++
		}
	}

	detected := dominantScript(sinhala, tamil, latin)
	if detected == "" {
		return LanguageDetection{Language: configured, Source: LanguageSourceConfig}
	}
	if detected == configured {
		return LanguageDetection{Language: configured, Source: LanguageSourceDetected, Detected: detected}
	}
	return LanguageDetection{Language: detected, Source: LanguageSourceMismatch, Detected: detected}
}

// dominantScript returns the language of the clearly dominant script, or an
// empty string when no script stands out.
func dominantScript(sinhala, tamil, latin int) string {
	switch {
	case sinhala == 0 && tamil == 0 && latin == 0:
		return ""
	case sinhala == 0 && tamil == 0:
		return string(model.LangEn)
	case sinhala > tamil && sinhala > latin:
		return string(model.LangSi)
	case tamil > sinhala && tamil > latin:
		return string(model.LangTa)
	case latin > sinhala && latin > tamil:
		return string(model.LangEn)
	default:
		return ""
	}
}

func firstRunes(text string, limit int) string {
	runes := []rune(text)
	if len(runes) <= limit {
		return text
	}
	return string(runes[:limit])
}

// VisibleText returns the readable text of a sanitised HTML fragment, with
// runs separated by spaces. It is the reference projection used to check that
// the block converter does not lose body text.
func VisibleText(rawHTML string) string {
	safe := Sanitize(rawHTML)
	if strings.TrimSpace(safe) == "" {
		return ""
	}
	var builder strings.Builder
	newTextWalker().walk([]byte(safe), func(text string, _ bool) {
		builder.WriteString(" ")
		builder.WriteString(text)
	})
	return builder.String()
}

// PlainText concatenates every visible string in the blocks, including image
// captions. It is the reverse projection used to check that the converter does
// not lose body text.
func PlainText(blocks []Block) string {
	var builder strings.Builder
	for _, block := range blocks {
		switch block.Type {
		case TypeParagraph, TypeHeading:
			writeSpans(&builder, block.Spans)
		case TypeImage:
			if len(block.Caption) > 0 {
				writeSpans(&builder, block.Caption)
			}
		case TypeList:
			for _, item := range block.Items {
				builder.WriteString(" " + PlainText(item))
			}
		case TypeQuote:
			builder.WriteString(" " + PlainText(block.Blocks))
		case TypeTable:
			for _, cell := range block.Header {
				writeSpans(&builder, cell)
			}
			for _, row := range block.Rows {
				for _, cell := range row {
					writeSpans(&builder, cell)
				}
			}
		case TypeEmbed:
			builder.WriteString(" " + block.Title)
		}
	}
	return builder.String()
}

func writeSpans(builder *strings.Builder, spans []Span) {
	for _, span := range spans {
		builder.WriteString(" ")
		builder.WriteString(span.Text)
	}
}
