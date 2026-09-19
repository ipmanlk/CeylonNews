-- +goose Up
-- Retention deletes by age, so created_at needs an index of its own.
CREATE INDEX IF NOT EXISTS idx_articles_created_at ON articles(created_at);

-- +goose Down
DROP INDEX IF EXISTS idx_articles_created_at;
