.PHONY: help api-build api-dev api-test api-test-short api-test-integration api-test-race api-test-cover api-lint api-reset-db api-schema-check api-content-rerun api-image-audit api-smoke-live source-test browser-api-test android-build android-test android-lint android-format android-release android-run

help:
	@echo "Ceylon News - Available Commands"
	@echo "  make api-build            - Build production binary (with deployed git SHA)"
	@echo "  make api-dev              - Run development server"
	@echo "  make api-test             - Run all API tests (fast, no network)"
	@echo "  make api-test-short       - Run fast unit tests only (skip slow)"
	@echo "  make api-test-integration - Run source integration tests (needs browser-api)"
	@echo "  make api-test-race        - Run all tests with race detector"
	@echo "  make api-test-cover       - Run all tests with coverage report"
	@echo "  make api-lint             - Run gofmt, go vet and staticcheck"
	@echo "  make api-reset-db         - Delete the local DB and rebuild the clean schema"
	@echo "  make api-schema-check     - Assert the live DB matches the clean schema"
	@echo "  make api-content-rerun    - Re-run the block converter over older rows"
	@echo "  make api-image-audit      - Report articles with missing or tiny images"
	@echo "  make api-smoke-live       - Check a deployed API (needs API_BASE_URL)"
	@echo "  make browser-api-test     - Run the browser service tests (no Chrome needed)"
	@echo "  make android-build        - Build the Android debug APK"
	@echo "  make android-test         - Run the JVM unit tests"
	@echo "  make android-lint         - Run the formatting, lint and source-rule gates"
	@echo "  make android-format       - Apply Android formatting"
	@echo "  make android-release      - Build the Android release bundle (AAB)"
	@echo "  make android-run          - Install the debug app on a device"

GIT_SHA ?= $(shell git rev-parse --short HEAD 2>/dev/null || echo unknown)
API_VERSION ?= 2.0.0

api-build:
	cd api && go build -ldflags "-X ipmanlk/cnapi/internal/version.SHA=$(GIT_SHA) -X ipmanlk/cnapi/internal/version.Number=$(API_VERSION)" -o build/cnapi ./cmd/server

api-dev:
	cd api && go run cmd/server/main.go

api-test:
	cd api && go test -v ./...

api-test-short:
	cd api && go test -v -short ./...

api-test-integration:
	cd api && go test -v --tags "integration" -run TestSources ./internal/scraper/

api-test-race:
	cd api && go test -v -race ./...

api-test-cover:
	cd api && go test -coverprofile=coverage.out ./... && go tool cover -func=coverage.out

api-lint:
	cd api && test -z "$$(gofmt -l .)" && go vet ./... && staticcheck ./...

api-reset-db:
	cd api && go run ./cmd/reset-db

api-schema-check:
	cd api && go run ./cmd/schema-check

api-content-rerun:
	cd api && go run ./cmd/content-rerun

api-image-audit:
	cd api && go run ./cmd/image-audit

# Checks a deployed API without touching the database. API_BASE_URL is the
# deployment root; EXPECT_SHA pins the build the deployment must report.
api-smoke-live:
	cd api && go run ./cmd/smoke -base-url "$${API_BASE_URL:?set API_BASE_URL to the deployment root}" -expect-sha "$${EXPECT_SHA:-unknown}"

browser-api-test:
	cd api/browser-api && python3 -m pytest -q

android-build:
	cd mobile && ./gradlew :app:assembleDebug

android-test:
	cd mobile && ./gradlew testDebugUnitTest

android-lint:
	cd mobile && ./gradlew spotlessCheck lintDebug verifySourceRules

android-format:
	cd mobile && ./gradlew spotlessApply

android-release:
	cd mobile && ./gradlew :app:bundleRelease

android-run:
	cd mobile && ./gradlew :app:installDebug

# Source testing — test a single source by ID (e.g., make source-test SRC=bbc)
source-test:
	cd api && go test -v --tags "integration" -run 'TestSources/$(SRC)' ./internal/scraper/