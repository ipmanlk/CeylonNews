-- +goose Up
-- The reset replaces the legacy text-timestamp schema with epoch-millisecond
-- INTEGER timestamps. Before the legacy table is dropped, its id watermark is
-- captured so AUTOINCREMENT can resume above every id the old app may still
-- hold in a cached feed or article page.
-- +goose StatementBegin
CREATE TEMP TABLE _v2_pre_reset_max AS
    SELECT COALESCE(MAX(id), 0) AS max_id FROM articles;
-- +goose StatementEnd

-- The FTS sync triggers live on articles and go with it; the FTS table itself
-- is dropped separately.
DROP TABLE IF EXISTS articles_fts;
DROP TABLE IF EXISTS articles;

-- +goose StatementBegin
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
-- +goose StatementEnd

CREATE INDEX idx_articles_ingested
    ON articles(ingested_at DESC, id DESC);
CREATE INDEX idx_articles_language_ingested
    ON articles(language, ingested_at DESC, id DESC);
CREATE INDEX idx_articles_source_ingested
    ON articles(source_id, ingested_at DESC, id DESC);
CREATE INDEX idx_articles_retention ON articles(ingested_at);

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

-- sqlite_sequence has no unique constraint, so the watermark is written with a
-- delete/insert rather than an upsert. A zero watermark leaves no seed row.
-- +goose StatementBegin
DELETE FROM sqlite_sequence WHERE name = 'articles';
INSERT INTO sqlite_sequence(name, seq)
    SELECT 'articles', max_id FROM _v2_pre_reset_max WHERE max_id > 0;
DROP TABLE _v2_pre_reset_max;
-- +goose StatementEnd

-- +goose Down
DROP TRIGGER IF EXISTS articles_fts_update;
DROP TRIGGER IF EXISTS articles_fts_delete;
DROP TRIGGER IF EXISTS articles_fts_insert;
DROP TABLE IF EXISTS articles_fts;
DROP INDEX IF EXISTS idx_articles_retention;
DROP INDEX IF EXISTS idx_articles_source_ingested;
DROP INDEX IF EXISTS idx_articles_language_ingested;
DROP INDEX IF EXISTS idx_articles_ingested;
DROP TABLE IF EXISTS articles;
