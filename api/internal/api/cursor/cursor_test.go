package cursor

import (
	"encoding/base64"
	"errors"
	"strings"
	"testing"
	"time"

	"ipmanlk/cnapi/internal/model"
)

func TestCodecRoundTrip(t *testing.T) {
	codec := Codec{}
	keyset := model.Keyset{IngestedAtMillis: 1789285820000, ID: 42}

	encoded := codec.Encode(keyset)
	if encoded == "" {
		t.Fatal("Encode returned an empty cursor")
	}
	if strings.ContainsAny(encoded, "+/=") {
		t.Fatalf("cursor is not base64url without padding: %q", encoded)
	}

	decoded, err := codec.Decode(encoded)
	if err != nil {
		t.Fatalf("Decode failed: %v", err)
	}
	if decoded != keyset {
		t.Fatalf("round trip mismatch: got %+v, want %+v", decoded, keyset)
	}
}

func TestCodecRejectsMalformed(t *testing.T) {
	codec := Codec{}

	// A syntactically valid base64 value that is not our JSON payload.
	notJSON := base64.RawURLEncoding.EncodeToString([]byte("not json"))
	// JSON with a missing id.
	missingID := base64.RawURLEncoding.EncodeToString([]byte(`{"t":1,"e":9999999999999}`))
	// An id of zero is never a real position.
	zeroID := base64.RawURLEncoding.EncodeToString([]byte(`{"t":1,"i":0,"e":9999999999999}`))

	for name, raw := range map[string]string{
		"empty":          "",
		"not base64":     "!!!not-base64!!!",
		"not json":       notJSON,
		"missing id":     missingID,
		"zero id":        zeroID,
		"truncated":      base64.RawURLEncoding.EncodeToString([]byte(`{"t":1,"i":7`)),
		"random payload": "eyJ4IjoxfQ",
	} {
		t.Run(name, func(t *testing.T) {
			if _, err := codec.Decode(raw); !errors.Is(err, ErrInvalidCursor) {
				t.Fatalf("Decode(%q) = %v, want ErrInvalidCursor", raw, err)
			}
		})
	}
}

func TestCodecRejectsExpired(t *testing.T) {
	now := time.Date(2026, 9, 13, 5, 0, 0, 0, time.UTC)
	clock := func() time.Time { return now }

	issuer := Codec{Clock: clock, TTL: time.Hour}
	encoded := issuer.Encode(model.Keyset{IngestedAtMillis: 1, ID: 1})

	after := now.Add(2 * time.Hour)
	verifier := Codec{Clock: func() time.Time { return after }}
	if _, err := verifier.Decode(encoded); !errors.Is(err, ErrInvalidCursor) {
		t.Fatalf("Decode of expired cursor = %v, want ErrInvalidCursor", err)
	}
}

func TestCodecAcceptsWithinTTL(t *testing.T) {
	now := time.Date(2026, 9, 13, 5, 0, 0, 0, time.UTC)

	issuer := Codec{Clock: func() time.Time { return now }}
	encoded := issuer.Encode(model.Keyset{IngestedAtMillis: 1, ID: 1})

	later := now.Add(TTL - time.Minute)
	verifier := Codec{Clock: func() time.Time { return later }}
	if _, err := verifier.Decode(encoded); err != nil {
		t.Fatalf("Decode within TTL failed: %v", err)
	}
}
