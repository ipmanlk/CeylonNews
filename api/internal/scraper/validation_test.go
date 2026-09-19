package scraper

import (
	"testing"

	"ipmanlk/cnapi/internal/model"
)

func TestValidationEngine_evaluateField_contains(t *testing.T) {
	tests := []struct {
		name          string
		value         string
		substr        string
		caseSensitive bool
		want          bool
	}{
		{name: "exact match", value: "Hello World", substr: "Hello", caseSensitive: true, want: true},
		{name: "case mismatch sensitive", value: "Hello World", substr: "hello", caseSensitive: true, want: false},
		{name: "case mismatch insensitive", value: "Hello World", substr: "hello", caseSensitive: false, want: true},
		{name: "empty substr", value: "anything", substr: "", caseSensitive: false, want: false},
		{name: "empty value", value: "", substr: "a", caseSensitive: false, want: false},
		{name: "substr longer than value", value: "hi", substr: "hello", caseSensitive: false, want: false},
		{name: "substr at end", value: "hello world", substr: "world", caseSensitive: true, want: true},
	}
	engine := &ValidationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			rule := ValidationRule{Type: "contains", Value: tt.substr, CaseSensitive: tt.caseSensitive}
			got := engine.evaluateField(tt.value, rule)
			if got != tt.want {
				t.Errorf("evaluateField(%q, %+v) = %v, want %v", tt.value, rule, got, tt.want)
			}
		})
	}
}

func TestValidationEngine_evaluateField_regex(t *testing.T) {
	tests := []struct {
		name    string
		value   string
		pattern string
		want    bool
	}{
		{name: "valid pattern matches", value: "hello123", pattern: `[a-z]+\d+`, want: true},
		{name: "valid pattern no match", value: "123456", pattern: `[a-z]+`, want: false},
		{name: "invalid pattern", value: "hello", pattern: `[invalid`, want: false},
		{name: "empty pattern", value: "hello", pattern: "", want: false},
	}
	engine := &ValidationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			rule := ValidationRule{Type: "regex", Pattern: tt.pattern}
			got := engine.evaluateField(tt.value, rule)
			if got != tt.want {
				t.Errorf("evaluateField(%q, %+v) = %v, want %v", tt.value, rule, got, tt.want)
			}
		})
	}
}

func TestValidationEngine_evaluateField_equals(t *testing.T) {
	tests := []struct {
		name          string
		value         string
		other         string
		caseSensitive bool
		want          bool
	}{
		{name: "exact match", value: "hello", other: "hello", caseSensitive: true, want: true},
		{name: "case sensitive mismatch", value: "Hello", other: "hello", caseSensitive: true, want: false},
		{name: "case insensitive match", value: "Hello", other: "hello", caseSensitive: false, want: true},
		{name: "empty string equals empty", value: "", other: "", caseSensitive: true, want: true},
	}
	engine := &ValidationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			rule := ValidationRule{Type: "equals", Value: tt.other, CaseSensitive: tt.caseSensitive}
			got := engine.evaluateField(tt.value, rule)
			if got != tt.want {
				t.Errorf("evaluateField(%q, %+v) = %v, want %v", tt.value, rule, got, tt.want)
			}
		})
	}
}

func TestValidationEngine_evaluateField_not_equals(t *testing.T) {
	tests := []struct {
		name          string
		value         string
		other         string
		caseSensitive bool
		want          bool
	}{
		{name: "different values", value: "hello", other: "world", caseSensitive: true, want: true},
		{name: "same values", value: "hello", other: "hello", caseSensitive: true, want: false},
		{name: "case insensitive different", value: "Hello", other: "hello", caseSensitive: false, want: false},
	}
	engine := &ValidationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			rule := ValidationRule{Type: "not_equals", Value: tt.other, CaseSensitive: tt.caseSensitive}
			got := engine.evaluateField(tt.value, rule)
			if got != tt.want {
				t.Errorf("evaluateField(%q, %+v) = %v, want %v", tt.value, rule, got, tt.want)
			}
		})
	}
}

func TestValidationEngine_evaluateField_min_length(t *testing.T) {
	tests := []struct {
		name  string
		value string
		limit string
		want  bool
	}{
		{name: "equal length passes", value: "hello", limit: "5", want: true},
		{name: "below length fails", value: "hi", limit: "10", want: false},
		{name: "above length passes", value: "hello world", limit: "5", want: true},
		{name: "non-numeric defaults to 0", value: "hi", limit: "abc", want: true}, // parseIntOrZero("abc") = 0, len("hi") >= 0
	}
	engine := &ValidationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			rule := ValidationRule{Type: "min_length", Value: tt.limit}
			got := engine.evaluateField(tt.value, rule)
			if got != tt.want {
				t.Errorf("evaluateField(%q, %+v) = %v, want %v", tt.value, rule, got, tt.want)
			}
		})
	}
}

func TestValidationEngine_evaluateField_max_length(t *testing.T) {
	tests := []struct {
		name  string
		value string
		limit string
		want  bool
	}{
		{name: "equal length passes", value: "hello", limit: "5", want: true},
		{name: "below length passes", value: "hi", limit: "10", want: true},
		{name: "above length fails", value: "hello world", limit: "5", want: false},
		{name: "non-numeric defaults to 0", value: "hi", limit: "abc", want: false}, // parseIntOrZero("abc") = 0, len("hi") <= 0 is false
	}
	engine := &ValidationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			rule := ValidationRule{Type: "max_length", Value: tt.limit}
			got := engine.evaluateField(tt.value, rule)
			if got != tt.want {
				t.Errorf("evaluateField(%q, %+v) = %v, want %v", tt.value, rule, got, tt.want)
			}
		})
	}
}

func TestValidationEngine_Validate(t *testing.T) {
	tests := []struct {
		name     string
		config   ValidationConfig
		article  *model.ScrapedArticle
		wantKeep bool
	}{
		{
			name:     "skip rule matched",
			config:   ValidationConfig{Skip: []ValidationRule{{Field: "title", Type: "equals", Value: "bad", CaseSensitive: true}}},
			article:  &model.ScrapedArticle{Title: "bad"},
			wantKeep: false,
		},
		{
			name:     "require rule failed",
			config:   ValidationConfig{Require: []ValidationRule{{Field: "title", Type: "min_length", Value: "10"}}},
			article:  &model.ScrapedArticle{Title: "short"},
			wantKeep: false,
		},
		{
			name:     "all pass",
			config:   ValidationConfig{Require: []ValidationRule{{Field: "title", Type: "min_length", Value: "1"}}},
			article:  &model.ScrapedArticle{Title: "valid title"},
			wantKeep: true,
		},
		{
			name: "skip evaluated before require",
			config: ValidationConfig{
				Skip:    []ValidationRule{{Field: "title", Type: "equals", Value: "bad", CaseSensitive: true}},
				Require: []ValidationRule{{Field: "title", Type: "equals", Value: "bad", CaseSensitive: true}},
			},
			article:  &model.ScrapedArticle{Title: "bad"},
			wantKeep: false,
		},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			engine := NewValidationEngine(tt.config)
			got, _ := engine.Validate(tt.article)
			if got != tt.wantKeep {
				t.Errorf("Validate(%+v) = %v, want %v", tt.article, got, tt.wantKeep)
			}
		})
	}
}

func TestValidationEngine_ValidateTitle(t *testing.T) {
	tests := []struct {
		name     string
		config   ValidationConfig
		title    string
		wantKeep bool
	}{
		{
			name:     "title skip rule matched",
			config:   ValidationConfig{Skip: []ValidationRule{{Field: "title", Type: "equals", Value: "bad", CaseSensitive: true}}},
			title:    "bad",
			wantKeep: false,
		},
		{
			name:     "any skip rule matched on title",
			config:   ValidationConfig{Skip: []ValidationRule{{Field: "any", Type: "equals", Value: "bad", CaseSensitive: true}}},
			title:    "bad",
			wantKeep: false,
		},
		{
			name:     "body-only skip rules skipped",
			config:   ValidationConfig{Skip: []ValidationRule{{Field: "body", Type: "contains", Value: "bad"}}},
			title:    "bad content",
			wantKeep: true,
		},
		{
			name:     "body-only require rules skipped",
			config:   ValidationConfig{Require: []ValidationRule{{Field: "body", Type: "contains", Value: "required"}}},
			title:    "",
			wantKeep: true,
		},
		{
			name:     "title require rule passes",
			config:   ValidationConfig{Require: []ValidationRule{{Field: "title", Type: "min_length", Value: "3"}}},
			title:    "valid title",
			wantKeep: true,
		},
		{
			name:     "title require rule fails",
			config:   ValidationConfig{Require: []ValidationRule{{Field: "title", Type: "min_length", Value: "100"}}},
			title:    "short",
			wantKeep: false,
		},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			engine := NewValidationEngine(tt.config)
			got, _ := engine.ValidateTitle(tt.title)
			if got != tt.wantKeep {
				t.Errorf("ValidateTitle(%q) = %v, want %v", tt.title, got, tt.wantKeep)
			}
		})
	}
}

func TestValidationEngine_evaluateRule_fieldAny(t *testing.T) {
	tests := []struct {
		name    string
		article *model.ScrapedArticle
		rule    ValidationRule
		want    bool
	}{
		{
			name:    "title matches",
			article: &model.ScrapedArticle{Title: "hello world", ContentText: "goodbye"},
			rule:    ValidationRule{Field: "any", Type: "contains", Value: "hello", CaseSensitive: true},
			want:    true,
		},
		{
			name:    "body matches",
			article: &model.ScrapedArticle{Title: "goodbye", ContentText: "hello world"},
			rule:    ValidationRule{Field: "any", Type: "contains", Value: "hello", CaseSensitive: true},
			want:    true,
		},
		{
			name:    "neither matches",
			article: &model.ScrapedArticle{Title: "foo", ContentText: "bar"},
			rule:    ValidationRule{Field: "any", Type: "contains", Value: "hello", CaseSensitive: true},
			want:    false,
		},
		{
			name:    "both match",
			article: &model.ScrapedArticle{Title: "hello", ContentText: "hello"},
			rule:    ValidationRule{Field: "any", Type: "contains", Value: "hello", CaseSensitive: true},
			want:    true,
		},
	}
	engine := &ValidationEngine{}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := engine.evaluateRule(tt.article, tt.rule)
			if got != tt.want {
				t.Errorf("evaluateRule(%+v, %+v) = %v, want %v", tt.article, tt.rule, got, tt.want)
			}
		})
	}
}

func TestValidationEngine_evaluateField_unknownType(t *testing.T) {
	engine := &ValidationEngine{}
	rule := ValidationRule{Type: "nonexistent_type", Value: "anything"}
	got := engine.evaluateField("test", rule)
	if got != false {
		t.Errorf("evaluateField with unknown type = %v, want false", got)
	}
}

func TestValidationEngine_evaluateRule_unknownField(t *testing.T) {
	engine := &ValidationEngine{}
	article := &model.ScrapedArticle{Title: "hello", ContentText: "world"}
	rule := ValidationRule{Field: "unknown", Type: "contains", Value: "hello"}
	got := engine.evaluateRule(article, rule)
	if got != false {
		t.Errorf("evaluateRule with unknown field = %v, want false", got)
	}
}
