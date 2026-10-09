package middleware

import (
	"bytes"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"strconv"
	"strings"
)

// cacheBufferLimit is the largest body we will hold to compute an ETag. API
// list and detail responses stay well under it; anything larger is streamed
// straight through without an ETag rather than buffered in memory.
const cacheBufferLimit = 1 << 20

// cachePolicy is a per-route Cache-Control value. cacheable false means the
// route must not be stored and gets no ETag.
type cachePolicy struct {
	cacheControl string
	cacheable    bool
}

// Cache sets a per-route Cache-Control policy and a weak ETag for successful
// GET responses, answering If-None-Match with 304. ETags are weak because the
// same JSON may be served gzipped or plain depending on Accept-Encoding.
func Cache(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet {
			next.ServeHTTP(w, r)
			return
		}

		policy := cachePolicyFor(r.URL.Path)
		if !policy.cacheable {
			w.Header().Set("Cache-Control", "no-store")
			next.ServeHTTP(w, r)
			return
		}

		w.Header().Set("Cache-Control", policy.cacheControl)

		writer := &cacheWriter{ResponseWriter: w, status: http.StatusOK}
		defer func() {
			if recovered := recover(); recovered != nil {
				// A panic is answered by the recovery middleware that wraps this
				// one; writing a status here would commit it first.
				panic(recovered)
			}
			writer.finish(r)
		}()

		next.ServeHTTP(writer, r)
	})
}

func cachePolicyFor(path string) cachePolicy {
	switch {
	case path == "/api/v1/articles":
		return cachePolicy{"public, max-age=60", true}
	case strings.HasPrefix(path, "/api/v1/articles/"):
		// Article detail, including its content_html.
		return cachePolicy{"public, max-age=3600", true}
	case path == "/api/v1/search/sources" || path == "/api/v1/search/languages" || path == "/api/v1/search/sources/by-language":
		return cachePolicy{"public, max-age=86400", true}
	case path == "/api/v1/search" || path == "/api/v1/search/recent":
		return cachePolicy{"public, max-age=60", true}

	case path == "/api/v2/articles" || path == "/api/v2/articles/recent":
		return cachePolicy{"public, max-age=60, stale-while-revalidate=300", true}
	case strings.HasSuffix(path, "/related"):
		return cachePolicy{"public, max-age=300", true}
	case strings.HasPrefix(path, "/api/v2/articles/"):
		// Article detail. Checked after /related, which is the same prefix.
		return cachePolicy{"public, max-age=3600", true}
	case path == "/api/v2/search":
		return cachePolicy{"public, max-age=60", true}
	case path == "/api/v2/sources":
		return cachePolicy{"public, max-age=60, stale-while-revalidate=300", true}
	default:
		return cachePolicy{}
	}
}

type cacheWriter struct {
	http.ResponseWriter
	status      int
	buffer      bytes.Buffer
	overflow    bool
	wroteHeader bool
	sentHeader  bool
}

func (w *cacheWriter) WriteHeader(status int) {
	if w.wroteHeader {
		return
	}
	w.wroteHeader = true
	w.status = status
}

func (w *cacheWriter) Write(p []byte) (int, error) {
	if !w.wroteHeader {
		w.WriteHeader(http.StatusOK)
	}

	if w.overflow {
		return w.ResponseWriter.Write(p)
	}

	if w.buffer.Len()+len(p) > cacheBufferLimit {
		w.sendHeader()
		if _, err := w.ResponseWriter.Write(w.buffer.Bytes()); err != nil {
			return 0, err
		}
		w.buffer.Reset()
		w.overflow = true
		return w.ResponseWriter.Write(p)
	}

	return w.buffer.Write(p)
}

func (w *cacheWriter) sendHeader() {
	if w.sentHeader {
		return
	}
	w.sentHeader = true
	w.ResponseWriter.WriteHeader(w.status)
}

func (w *cacheWriter) finish(r *http.Request) {
	if w.overflow {
		return
	}

	if w.status != http.StatusOK {
		// Errors and redirects must not be stored under the route's public
		// policy; the validator belongs to the successful representation only.
		w.Header().Set("Cache-Control", "no-store")
		w.sendHeader()
		if w.buffer.Len() > 0 {
			_, _ = w.ResponseWriter.Write(w.buffer.Bytes())
		}
		return
	}

	body := w.buffer.Bytes()
	etag := weakETag(validatorBody(body))

	w.Header().Set("ETag", etag)

	if etagMatches(r.Header.Get("If-None-Match"), etag) {
		w.Header().Del("Content-Length")
		w.status = http.StatusNotModified
		w.sendHeader()
		return
	}

	w.Header().Set("Content-Length", strconv.Itoa(len(body)))
	w.sendHeader()
	_, _ = w.ResponseWriter.Write(body)
}

func weakETag(body []byte) string {
	sum := sha256.Sum256(body)
	return `W/"` + base64.RawURLEncoding.EncodeToString(sum[:16]) + `"`
}

// validatorBody drops the envelope's generated_at timestamp before the body is
// hashed. The field records the moment the response was assembled, so leaving
// it in would change the validator on every request even when the underlying
// data is identical, and If-None-Match would never match.
func validatorBody(body []byte) []byte {
	var document map[string]json.RawMessage
	if err := json.Unmarshal(body, &document); err != nil {
		return body
	}
	if _, found := document["generated_at"]; !found {
		return body
	}
	delete(document, "generated_at")
	canonical, err := json.Marshal(document)
	if err != nil {
		return body
	}
	return canonical
}

func etagMatches(header, etag string) bool {
	if header == "" {
		return false
	}
	if header == "*" {
		return true
	}

	// Compare each candidate ignoring the weak prefix, which is how the spec
	// defines matching for If-None-Match.
	target := trimWeak(etag)
	for _, candidate := range splitETags(header) {
		if trimWeak(candidate) == target {
			return true
		}
	}
	return false
}

func trimWeak(etag string) string {
	etag = trimSpaces(etag)
	if len(etag) > 2 && etag[:2] == "W/" {
		return etag[2:]
	}
	return etag
}

func splitETags(header string) []string {
	var parts []string
	start := 0
	for i := 0; i < len(header); i++ {
		if header[i] == ',' {
			parts = append(parts, trimSpaces(header[start:i]))
			start = i + 1
		}
	}
	return append(parts, trimSpaces(header[start:]))
}

func trimSpaces(value string) string {
	start := 0
	for start < len(value) && (value[start] == ' ' || value[start] == '\t') {
		start++
	}
	end := len(value)
	for end > start && (value[end-1] == ' ' || value[end-1] == '\t') {
		end--
	}
	return value[start:end]
}
