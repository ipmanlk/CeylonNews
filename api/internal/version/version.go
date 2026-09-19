// Package version carries the build identity reported by /api/v2/health. The
// values are overridden at build time with:
//
//	-ldflags "-X ipmanlk/cnapi/internal/version.SHA=$(git rev-parse HEAD) \
//	          -X ipmanlk/cnapi/internal/version.Number=$(cat VERSION)"
package version

var (
	// SHA is the deployed git commit, injected at build time.
	SHA = "unknown"
	// Number is the API build version, injected at build time.
	Number = "dev"
)
