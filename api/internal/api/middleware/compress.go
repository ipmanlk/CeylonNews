package middleware

import (
	"compress/gzip"
	"io"
	"net/http"
	"strings"
	"sync"
)

var gzipPool = sync.Pool{
	New: func() any { return gzip.NewWriter(io.Discard) },
}

// Compression gzips responses the client can accept. Article detail responses
// carry the full scraped HTML, so this is the difference between a few
// kilobytes and a few hundred on the wire.
func Compression(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !acceptsGzip(r) {
			next.ServeHTTP(w, r)
			return
		}

		writer := &gzipResponseWriter{ResponseWriter: w}
		defer writer.Close()

		next.ServeHTTP(writer, r)
	})
}

func acceptsGzip(r *http.Request) bool {
	for _, encoding := range strings.Split(r.Header.Get("Accept-Encoding"), ",") {
		if strings.EqualFold(strings.TrimSpace(strings.SplitN(encoding, ";", 2)[0]), "gzip") {
			return true
		}
	}
	return false
}

type gzipResponseWriter struct {
	http.ResponseWriter
	gzipWriter *gzip.Writer
	compress   bool
	decided    bool
}

func (w *gzipResponseWriter) WriteHeader(status int) {
	w.decide(status)
	w.ResponseWriter.WriteHeader(status)
}

func (w *gzipResponseWriter) Write(p []byte) (int, error) {
	if !w.decided {
		w.decide(http.StatusOK)
	}

	if !w.compress {
		return w.ResponseWriter.Write(p)
	}

	if w.gzipWriter == nil {
		gz := gzipPool.Get().(*gzip.Writer)
		gz.Reset(w.ResponseWriter)
		w.gzipWriter = gz
	}

	return w.gzipWriter.Write(p)
}

func (w *gzipResponseWriter) Close() {
	if w.gzipWriter == nil {
		return
	}
	_ = w.gzipWriter.Close()
	gzipPool.Put(w.gzipWriter)
	w.gzipWriter = nil
}

func (w *gzipResponseWriter) decide(status int) {
	if w.decided {
		return
	}
	w.decided = true

	header := w.ResponseWriter.Header()

	// Only bodies worth compressing, and never one that is already encoded.
	if status == http.StatusNoContent || status == http.StatusNotModified {
		return
	}
	if header.Get("Content-Encoding") != "" {
		return
	}
	if !compressibleContentType(header.Get("Content-Type")) {
		return
	}

	w.compress = true
	header.Set("Content-Encoding", "gzip")
	header.Del("Content-Length")
	addVary(header, "Accept-Encoding")
}

func compressibleContentType(contentType string) bool {
	contentType = strings.ToLower(strings.SplitN(contentType, ";", 2)[0])
	switch {
	case strings.HasPrefix(contentType, "text/"):
		return true
	case contentType == "application/json":
		return true
	case contentType == "application/problem+json":
		return true
	case contentType == "application/xml":
		return true
	case contentType == "application/javascript":
		return true
	case contentType == "image/svg+xml":
		return true
	default:
		return false
	}
}
