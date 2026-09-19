# Keep the Go version in step with api/mise.toml. Mise manages the local
# toolchain only; the image stays on the official Go base to keep production
# builds minimal.
FROM golang:1.25-alpine AS builder

# Pure-Go SQLite (modernc.org/sqlite) — no C toolchain required
RUN apk add --no-cache git

WORKDIR /app

COPY go.mod go.sum ./

RUN go mod download

COPY . .

# The deployed commit and version are baked in so /api/v2/health reports the
# exact build that is running.
ARG GIT_SHA=unknown
ARG API_VERSION=dev
RUN CGO_ENABLED=0 GOOS=linux go build \
    -ldflags "-X ipmanlk/cnapi/internal/version.SHA=${GIT_SHA} -X ipmanlk/cnapi/internal/version.Number=${API_VERSION}" \
    -o cnapi ./cmd/server

FROM alpine:latest

# wget is used by the container healthcheck
RUN apk add --no-cache ca-certificates wget

WORKDIR /app

COPY --from=builder /app/cnapi .

COPY --from=builder /app/sources ./sources

RUN mkdir -p data

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=10s --start-period=5s --retries=3 \
  CMD wget --no-verbose --tries=1 --spider http://localhost:8080/health || exit 1

CMD ["./cnapi"]
