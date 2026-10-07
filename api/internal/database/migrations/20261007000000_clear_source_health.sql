-- +goose Up
-- Source health is keyed by source ID. Rows written before the keying fix
-- stored the display name instead, so they can never match a real source and
-- would only linger. Health is rebuilt on every scrape run, so clearing it is
-- safe.

DELETE FROM source_health;

-- +goose Down
SELECT 1;
