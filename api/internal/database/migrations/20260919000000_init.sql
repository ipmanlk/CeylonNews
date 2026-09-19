-- +goose Up
-- The initial v2 schema: articles with epoch-millisecond timestamps, an FTS5
-- trigram index kept in sync by triggers, and the crawl-state tables the
-- scheduler rewrites between runs.

CREATE TABLE articles (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    source_id     TEXT    NOT NULL,
    canonical_url TEXT    NOT NULL UNIQUE,
    url           TEXT    NOT NULL,
    title         TEXT    NOT NULL,
    excerpt       TEXT,
    content_text  TEXT    NOT NULL,
    content_html  TEXT,
    content_blocks        TEXT,
    content_blocks_version INTEGER,
    image_url     TEXT,
    image_width   INTEGER,
    image_height  INTEGER,
    language      TEXT    NOT NULL CHECK (language IN ('en','si','ta')),
    configured_language TEXT NOT NULL,
    language_source     TEXT NOT NULL DEFAULT 'config',
    extractor     TEXT,
    ingested_at   INTEGER NOT NULL,
    published_at_ms INTEGER,
    published_at_trusted INTEGER NOT NULL DEFAULT 0,
    updated_at    INTEGER NOT NULL
);

CREATE INDEX idx_articles_ingested
    ON articles(ingested_at DESC, id DESC);
CREATE INDEX idx_articles_language_ingested
    ON articles(language, ingested_at DESC, id DESC);
CREATE INDEX idx_articles_source_ingested
    ON articles(source_id, ingested_at DESC, id DESC);
CREATE INDEX idx_articles_retention ON articles(ingested_at);

-- Full-text search over article title, excerpt and body. The trigram tokenizer
-- is language-agnostic and supports substring matching across English, Sinhala
-- and Tamil scripts.
-- +goose StatementBegin
CREATE VIRTUAL TABLE articles_fts USING fts5(
    title,
    excerpt,
    content_text,
    tokenize = 'trigram',
    content = 'articles',
    content_rowid = 'id'
);
-- +goose StatementEnd

-- articles_fts is backed by the articles table (content = 'articles'), so it is
-- synced manually. Each trigger writes a 'delete' row (old values) before an
-- update or delete, and an insert row (new values) after an insert or update.
-- +goose StatementBegin
CREATE TRIGGER articles_fts_insert AFTER INSERT ON articles BEGIN
    INSERT INTO articles_fts(rowid, title, excerpt, content_text)
    VALUES (new.id, new.title, new.excerpt, new.content_text);
END;
-- +goose StatementEnd

-- +goose StatementBegin
CREATE TRIGGER articles_fts_delete AFTER DELETE ON articles BEGIN
    INSERT INTO articles_fts(articles_fts, rowid, title, excerpt, content_text)
    VALUES ('delete', old.id, old.title, old.excerpt, old.content_text);
END;
-- +goose StatementEnd

-- +goose StatementBegin
CREATE TRIGGER articles_fts_update AFTER UPDATE ON articles BEGIN
    INSERT INTO articles_fts(articles_fts, rowid, title, excerpt, content_text)
    VALUES ('delete', old.id, old.title, old.excerpt, old.content_text);
    INSERT INTO articles_fts(rowid, title, excerpt, content_text)
    VALUES (new.id, new.title, new.excerpt, new.content_text);
END;
-- +goose StatementEnd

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
DROP TRIGGER IF EXISTS articles_fts_update;
DROP TRIGGER IF EXISTS articles_fts_delete;
DROP TRIGGER IF EXISTS articles_fts_insert;
DROP TABLE IF EXISTS articles_fts;
DROP INDEX IF EXISTS idx_articles_retention;
DROP INDEX IF EXISTS idx_articles_source_ingested;
DROP INDEX IF EXISTS idx_articles_language_ingested;
DROP INDEX IF EXISTS idx_articles_ingested;
DROP TABLE IF EXISTS articles;