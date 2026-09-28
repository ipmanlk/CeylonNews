# Build the HTTP service, then ship it next to a pinned obscura release
# binary. The whole runtime is two static binaries on a minimal base, which
# keeps the image far smaller than the Chrome install it replaces.

FROM golang:1.25-bookworm AS builder
WORKDIR /src
COPY go.mod main.go ./
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/browser-api .

# Fetch the pinned obscura release with stealth support. The stealth variant
# impersonates a real Chrome TLS handshake, which bot-protected news sites
# require; the plain build is rejected by several of them.
FROM debian:bookworm-slim AS engine
ARG OBSCURA_VERSION=0.2.3
ARG TARGETARCH
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl ca-certificates \
    && rm -rf /var/lib/apt/lists/*
RUN case "${TARGETARCH}" in \
        amd64) archive_arch=x86_64 ;; \
        arm64) archive_arch=aarch64 ;; \
        *) echo "unsupported architecture: ${TARGETARCH}" >&2; exit 1 ;; \
    esac \
    && curl -fsSL --retry 3 -o /tmp/obscura.tar.gz \
        "https://github.com/h4ckf0r0day/obscura/releases/download/v${OBSCURA_VERSION}/obscura-${archive_arch}-linux-stealth.tar.gz" \
    && tar -xzf /tmp/obscura.tar.gz -C /tmp \
    && mkdir -p /out \
    && mv /tmp/obscura /out/obscura \
    && rm -rf /tmp/obscura.tar.gz /tmp/obscura-worker

# distroless/cc provides the glibc and CA certificates the engine needs, with
# no shell or package manager. The nonroot user keeps a compromised engine
# from running with elevated privileges.
FROM gcr.io/distroless/cc-debian12:nonroot
COPY --from=builder /out/browser-api /app/browser-api
COPY --from=engine /out/obscura /app/obscura
WORKDIR /app
ENV BROWSER_OBSCURA_BIN=/app/obscura
EXPOSE 8000
ENTRYPOINT ["/app/browser-api"]
