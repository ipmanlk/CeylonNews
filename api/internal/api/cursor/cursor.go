// Package cursor encodes and decodes the opaque keyset cursors used by the v2
// list endpoints. A cursor carries an (ingested_at, id) position and an expiry;
// clients pass it back unchanged and must not parse it.
package cursor

import (
	"encoding/base64"
	"encoding/json"
	"errors"
	"time"

	"ipmanlk/cnapi/internal/model"
)

// ErrInvalidCursor is returned for malformed, truncated or expired cursors.
var ErrInvalidCursor = errors.New("cursor is invalid or expired")

// TTL is how long a generated cursor stays valid. A pagination walk is a
// session-length operation; on expiry the client refreshes.
const TTL = 24 * time.Hour

type payload struct {
	IngestedAt int64 `json:"t"`
	ID         int64 `json:"i"`
	ExpiresAt  int64 `json:"e"`
}

// Codec encodes and decodes cursors. The zero value is usable; Clock may be
// overridden in tests.
type Codec struct {
	// Clock returns the current time. Nil means time.Now.
	Clock func() time.Time
	// TTL overrides the default lifetime. Zero means TTL.
	TTL time.Duration
}

// New returns a Codec with the production clock and lifetime.
func New() Codec {
	return Codec{}
}

func (c Codec) now() time.Time {
	if c.Clock != nil {
		return c.Clock().UTC()
	}
	return time.Now().UTC()
}

func (c Codec) ttl() time.Duration {
	if c.TTL > 0 {
		return c.TTL
	}
	return TTL
}

// Encode renders a keyset as an opaque base64url string.
func (c Codec) Encode(keyset model.Keyset) string {
	body, err := json.Marshal(payload{
		IngestedAt: keyset.IngestedAtMillis,
		ID:         keyset.ID,
		ExpiresAt:  c.now().Add(c.ttl()).UnixMilli(),
	})
	if err != nil {
		return ""
	}
	return base64.RawURLEncoding.EncodeToString(body)
}

// Decode parses an opaque cursor and rejects anything malformed or expired.
func (c Codec) Decode(raw string) (model.Keyset, error) {
	if raw == "" {
		return model.Keyset{}, ErrInvalidCursor
	}

	body, err := base64.RawURLEncoding.DecodeString(raw)
	if err != nil {
		return model.Keyset{}, ErrInvalidCursor
	}

	var decoded payload
	if err := json.Unmarshal(body, &decoded); err != nil {
		return model.Keyset{}, ErrInvalidCursor
	}
	if decoded.ID <= 0 || decoded.IngestedAt < 0 || decoded.ExpiresAt <= 0 {
		return model.Keyset{}, ErrInvalidCursor
	}
	if c.now().UnixMilli() > decoded.ExpiresAt {
		return model.Keyset{}, ErrInvalidCursor
	}

	return model.Keyset{IngestedAtMillis: decoded.IngestedAt, ID: decoded.ID}, nil
}
