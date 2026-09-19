package scraper

import (
	"testing"

	"ipmanlk/cnapi/internal/model"
)

func TestApplyLanguageConfigCarriesGateOverrides(t *testing.T) {
	language := LanguageConfig{
		Language: "si",
		Extraction: ExtractionConfig{
			Content: ContentConfig{
				Gate: ContentGateConfig{MinTextLength: 400, MaxLinkDensity: 0.2},
			},
		},
	}

	var article model.ScrapedArticle
	applyLanguageConfig(&article, language)

	if article.Language != model.LangSi || article.ConfiguredLanguage != model.LangSi {
		t.Errorf("unexpected language: %s/%s", article.Language, article.ConfiguredLanguage)
	}
	if article.QualityGate == nil {
		t.Fatal("expected gate overrides")
	}
	if article.QualityGate.MinTextLength != 400 || article.QualityGate.MaxLinkDensity != 0.2 {
		t.Errorf("unexpected gate: %+v", article.QualityGate)
	}
}

func TestApplyLanguageConfigWithoutGate(t *testing.T) {
	var article model.ScrapedArticle
	applyLanguageConfig(&article, LanguageConfig{Language: "en"})

	if article.QualityGate != nil {
		t.Errorf("expected no gate override, got %+v", article.QualityGate)
	}
	if article.ConfiguredLanguage != model.LangEn {
		t.Errorf("unexpected configured language: %s", article.ConfiguredLanguage)
	}
}

func TestContentGateConfigHasAny(t *testing.T) {
	if (ContentGateConfig{}).HasAny() {
		t.Error("empty gate should not report a value")
	}
	if !(ContentGateConfig{Disabled: true}).HasAny() {
		t.Error("disabled gate should report a value")
	}
}
