package httpx

import "net/http"

// RespondPaginated sends a paginated response as JSON.
// It accepts any paginated value and encodes it with status 200.
func RespondPaginated(w http.ResponseWriter, result any) {
	RespondJSON(w, http.StatusOK, result)
}
