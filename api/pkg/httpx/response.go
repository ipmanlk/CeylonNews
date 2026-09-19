package httpx

import (
	"encoding/json"
	"log/slog"
	"net/http"
)

type ErrorResponse struct {
	Error   string `json:"error"`
	Message string `json:"message,omitempty"`
	Code    int    `json:"code"`
}

func RespondJSON(w http.ResponseWriter, status int, data any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)

	if data != nil {
		if err := json.NewEncoder(w).Encode(data); err != nil {
			slog.Error("failed to encode JSON response", "error", err)
		}
	}
}

func RespondError(w http.ResponseWriter, status int, message string) {
	RespondJSON(w, status, ErrorResponse{
		Error:   http.StatusText(status),
		Message: message,
		Code:    status,
	})
}

func RespondBadRequest(w http.ResponseWriter, message string) {
	RespondError(w, http.StatusBadRequest, message)
}

func RespondNotFound(w http.ResponseWriter, message string) {
	if message == "" {
		message = "resource not found"
	}
	RespondError(w, http.StatusNotFound, message)
}

func RespondInternalError(w http.ResponseWriter, message string) {
	if message == "" {
		message = "internal server error"
	}
	RespondError(w, http.StatusInternalServerError, message)
}

// problemTypeBase is the namespace for machine-readable problem types. Clients
// key off Code; Type is documentation.
const problemTypeBase = "https://cnapi.navinda.me/problems/"

// ProblemContentType is the media type RFC 9457 defines for problem details.
const ProblemContentType = "application/problem+json"

// ProblemDetails is an RFC 9457 problem document as used by API v2.
type ProblemDetails struct {
	Type      string `json:"type"`
	Title     string `json:"title"`
	Status    int    `json:"status"`
	Detail    string `json:"detail,omitempty"`
	Instance  string `json:"instance,omitempty"`
	Code      string `json:"code"`
	RequestID string `json:"request_id,omitempty"`
}

// RespondProblem writes an RFC 9457 problem document. The request id is read
// from the context so every error echoes the X-Request-Id response header.
func RespondProblem(w http.ResponseWriter, r *http.Request, status int, code, detail string) {
	problem := ProblemDetails{
		Type:      problemTypeBase + code,
		Title:     http.StatusText(status),
		Status:    status,
		Detail:    detail,
		Code:      code,
		RequestID: RequestIDFromContext(r.Context()),
	}
	if r != nil {
		problem.Instance = r.URL.Path
	}

	w.Header().Set("Content-Type", ProblemContentType)
	w.WriteHeader(status)

	if err := json.NewEncoder(w).Encode(problem); err != nil {
		slog.Error("failed to encode problem response", "error", err)
	}
}
