package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestRunAcceptsHealthyDeployment(t *testing.T) {
	server := httptest.NewServer(healthyHandler("abc123"))
	defer server.Close()

	if err := run(server.URL, "abc123", server.Client()); err != nil {
		t.Fatalf("run returned %v", err)
	}
}

func TestRunRejectsShaMismatch(t *testing.T) {
	server := httptest.NewServer(healthyHandler("other"))
	defer server.Close()

	err := run(server.URL, "abc123", server.Client())
	if err == nil || !strings.Contains(err.Error(), "git_sha") {
		t.Fatalf("expected a git_sha error, got %v", err)
	}
}

func TestRunSkipsShaWhenUnknown(t *testing.T) {
	server := httptest.NewServer(healthyHandler("anything"))
	defer server.Close()

	if err := run(server.URL, "unknown", server.Client()); err != nil {
		t.Fatalf("run returned %v", err)
	}
}

func TestRunRejectsFeedWithoutETag(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.URL.Path == healthPath:
			w.Header().Set("Content-Type", "application/json")
			_, _ = w.Write([]byte(`{"status":"ok","git_sha":"abc123"}`))
		default:
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte(`{"items":[]}`))
		}
	}))
	defer server.Close()

	err := run(server.URL, "abc123", server.Client())
	if err == nil || !strings.Contains(err.Error(), "ETag") {
		t.Fatalf("expected an ETag error, got %v", err)
	}
}

func TestRunRejectsBadCursorWithoutProblemContentType(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.URL.Path == healthPath:
			w.Header().Set("Content-Type", "application/json")
			_, _ = w.Write([]byte(`{"status":"ok","git_sha":"abc123"}`))
		case r.URL.Query().Get("cursor") != "":
			w.WriteHeader(http.StatusBadRequest)
			_, _ = w.Write([]byte(`bad cursor`))
		case r.Header.Get("If-None-Match") != "":
			w.WriteHeader(http.StatusNotModified)
		default:
			w.Header().Set("ETag", `"etag-1"`)
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte(`{"items":[]}`))
		}
	}))
	defer server.Close()

	err := run(server.URL, "abc123", server.Client())
	if err == nil || !strings.Contains(err.Error(), "content type") {
		t.Fatalf("expected a content-type error, got %v", err)
	}
}

func TestGetAppliesTimeout(t *testing.T) {
	server := httptest.NewServer(healthyHandler("abc123"))
	defer server.Close()

	client := server.Client()
	if err := run(server.URL, "abc123", client); err != nil {
		t.Fatalf("run returned %v", err)
	}
	if client.Timeout != requestTimeout {
		t.Fatalf("timeout is %s, want %s", client.Timeout, requestTimeout)
	}
}

func healthyHandler(sha string) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.URL.Path == healthPath:
			w.Header().Set("Content-Type", "application/json")
			body, _ := json.Marshal(healthBody{Status: "ok", GitSHA: sha})
			_, _ = w.Write(body)
		case r.URL.Query().Get("cursor") != "":
			w.Header().Set("Content-Type", problemJSONType)
			w.WriteHeader(http.StatusBadRequest)
			_, _ = w.Write([]byte(`{"code":"invalid_cursor"}`))
		case r.Header.Get("If-None-Match") != "":
			w.WriteHeader(http.StatusNotModified)
		default:
			w.Header().Set("ETag", `"etag-1"`)
			w.Header().Set("Content-Type", "application/json")
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte(`{"items":[]}`))
		}
	})
}
