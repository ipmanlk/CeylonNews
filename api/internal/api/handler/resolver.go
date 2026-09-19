package handler

// SourceResolver provides source display-name lookup by ID for API responses.
type SourceResolver interface {
	GetSourceNameByID(id string) (string, bool)
}
