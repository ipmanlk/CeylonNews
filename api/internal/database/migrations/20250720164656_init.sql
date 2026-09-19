-- +goose Up
-- +goose StatementBegin
CREATE TABLE articles (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    source_id TEXT NOT NULL,
    title TEXT NOT NULL,
    url TEXT NOT NULL UNIQUE,
    content_text TEXT NOT NULL,
    content_html TEXT,
    image_url TEXT,
    language TEXT NOT NULL CHECK (language IN ('en', 'si', 'ta')),
    published_at DATETIME NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
-- +goose StatementEnd

CREATE INDEX idx_articles_source_id ON articles(source_id);
CREATE INDEX idx_articles_language ON articles(language);
CREATE INDEX idx_articles_published_at ON articles(published_at);
CREATE INDEX idx_articles_url ON articles(url);

-- Full-text search over article title and body.
-- The trigram tokenizer is language-agnostic and supports substring
-- matching across English, Sinhala, and Tamil scripts.
-- +goose StatementBegin
CREATE VIRTUAL TABLE articles_fts USING fts5(
    title,
    content_text,
    tokenize='trigram',
    content='articles',
    content_rowid='id'
);
-- +goose StatementEnd

-- External-content FTS sync triggers. articles_fts is backed by the articles
-- table (content='articles'), so it must be kept in sync manually via these
-- triggers. Each writes a 'delete' row (old values) before an update/delete,
-- and an insert row (new values) after insert/update.
-- +goose StatementBegin
CREATE TRIGGER articles_fts_insert AFTER INSERT ON articles BEGIN
    INSERT INTO articles_fts(rowid, title, content_text) VALUES (new.id, new.title, new.content_text);
END;
-- +goose StatementEnd

-- +goose StatementBegin
CREATE TRIGGER articles_fts_delete AFTER DELETE ON articles BEGIN
    INSERT INTO articles_fts(articles_fts, rowid, title, content_text) VALUES('delete', old.id, old.title, old.content_text);
END;
-- +goose StatementEnd

-- +goose StatementBegin
CREATE TRIGGER articles_fts_update AFTER UPDATE ON articles BEGIN
    INSERT INTO articles_fts(articles_fts, rowid, title, content_text) VALUES('delete', old.id, old.title, old.content_text);
    INSERT INTO articles_fts(rowid, title, content_text) VALUES (new.id, new.title, new.content_text);
END;
-- +goose StatementEnd

-- +goose Down
DROP TRIGGER IF EXISTS articles_fts_update;
DROP TRIGGER IF EXISTS articles_fts_delete;
DROP TRIGGER IF EXISTS articles_fts_insert;
DROP TABLE IF EXISTS articles_fts;
DROP INDEX IF EXISTS idx_articles_url;
DROP INDEX IF EXISTS idx_articles_published_at;
DROP INDEX IF EXISTS idx_articles_language;
DROP INDEX IF EXISTS idx_articles_source_id;
DROP TABLE IF EXISTS articles;
