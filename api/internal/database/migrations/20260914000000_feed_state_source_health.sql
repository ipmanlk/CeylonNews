-- +goose Up
-- Validators for feeds. A feed that answers with an ETag or Last-Modified can
-- be revalidated cheaply on the next poll instead of downloading its body.
CREATE TABLE feed_state (
    url             TEXT PRIMARY KEY,
    etag            TEXT NOT NULL DEFAULT '',
    last_modified   TEXT NOT NULL DEFAULT '',
    updated_at_ms   INTEGER NOT NULL
);

-- One row per source language, rewritten after every scrape attempt. The
-- consecutive-failure count drives the scheduler's adaptive backoff.
CREATE TABLE source_health (
    source_id            TEXT NOT NULL,
    language             TEXT NOT NULL,
    last_attempt_ms      INTEGER NOT NULL DEFAULT 0,
    last_success_ms      INTEGER,
    consecutive_failures INTEGER NOT NULL DEFAULT 0,
    discovered           INTEGER NOT NULL DEFAULT 0,
    inserted             INTEGER NOT NULL DEFAULT 0,
    updated              INTEGER NOT NULL DEFAULT 0,
    skipped              INTEGER NOT NULL DEFAULT 0,
    skipped_by_reason    TEXT NOT NULL DEFAULT '{}',
    mean_duration_ms     INTEGER NOT NULL DEFAULT 0,
    last_error           TEXT NOT NULL DEFAULT '',
    disabled_reason      TEXT NOT NULL DEFAULT '',
    image_missing        INTEGER NOT NULL DEFAULT 0,
    updated_at_ms        INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (source_id, language)
);

-- +goose Down
DROP TABLE IF EXISTS source_health;
DROP TABLE IF EXISTS feed_state;
