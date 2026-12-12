package xyz.navinda.ceylonnews.data.db

import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import xyz.navinda.ceylonnews.data.db.entity.FTS_TOKENIZER_ARGS

/**
 * Version 2 stores each search row's server snippet next to its ranking, so a
 * result keeps the fragment the query matched without asking again.
 */
internal val MIGRATION_1_2 = object : Migration(1, 2) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.prepare("ALTER TABLE search_results ADD COLUMN snippet TEXT").use { statement ->
            statement.step()
        }
    }
}

/**
 * Version 3 files saved articles into user-named folders. Saved rows keep
 * their data and start unfiled.
 */
internal val MIGRATION_2_3 = object : Migration(2, 3) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.prepare(
            "CREATE TABLE IF NOT EXISTS folders (" +
                "folder_id TEXT NOT NULL PRIMARY KEY, " +
                "name TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL)"
        ).use { it.step() }
        connection.prepare("ALTER TABLE saved_articles ADD COLUMN folder_id TEXT").use {
            it.step()
        }
    }
}

/**
 * Version 4 stores the article scroll fraction on its history row, so the
 * feed can resume reading. Old rows keep no progress and stay out of the
 * resume pick.
 */
internal val MIGRATION_3_4 = object : Migration(3, 4) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.prepare("ALTER TABLE read_history ADD COLUMN scroll REAL").use {
            it.step()
        }
    }
}

/**
 * Version 5 stores a nullable word count on each article summary. Existing rows
 * fall back to their excerpt until detail content is fetched again.
 */
internal val MIGRATION_4_5 = object : Migration(4, 5) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.prepare("ALTER TABLE articles ADD COLUMN word_count INTEGER").use {
            it.step()
        }
    }
}

/** Adds local ingest state, URL aliases, compressed-content fields and FTS search. */
internal val MIGRATION_5_6 = object : Migration(5, 6) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execute(
            "ALTER TABLE articles RENAME COLUMN ingested_at TO first_seen_at"
        )
        connection.execute("ALTER TABLE articles ADD COLUMN image_referer TEXT")
        connection.execute("ALTER TABLE articles ADD COLUMN published_at INTEGER")
        connection.execute(
            "ALTER TABLE articles ADD COLUMN time_precision TEXT NOT NULL DEFAULT 'day'"
        )
        connection.execute(
            "ALTER TABLE articles ADD COLUMN time_confidence INTEGER NOT NULL DEFAULT 0"
        )
        connection.execute("ALTER TABLE articles ADD COLUMN time_source TEXT")
        connection.execute(
            "ALTER TABLE articles ADD COLUMN time_kind TEXT NOT NULL DEFAULT 'added'"
        )
        connection.execute(
            "ALTER TABLE articles ADD COLUMN time_status TEXT NOT NULL DEFAULT 'missing'"
        )
        connection.execute("ALTER TABLE articles ADD COLUMN published_raw TEXT")
        connection.execute("ALTER TABLE articles ADD COLUMN published_zone TEXT")
        connection.execute("ALTER TABLE articles ADD COLUMN updated_at INTEGER")
        connection.execute(
            "ALTER TABLE articles ADD COLUMN feed_position INTEGER NOT NULL DEFAULT 0"
        )
        connection.execute("ALTER TABLE articles ADD COLUMN sort_at INTEGER NOT NULL DEFAULT 0")
        connection.execute("UPDATE articles SET sort_at = first_seen_at")
        connection.execute(
            "ALTER TABLE articles ADD COLUMN row_updated_at INTEGER NOT NULL DEFAULT 0"
        )
        connection.execute("UPDATE articles SET row_updated_at = fetched_at")
        connection.execute("ALTER TABLE articles ADD COLUMN state TEXT NOT NULL DEFAULT 'summary'")
        connection.execute(
            "ALTER TABLE articles ADD COLUMN source_revision INTEGER NOT NULL DEFAULT 1"
        )
        connection.execute("ALTER TABLE articles ADD COLUMN claim_owner TEXT")
        connection.execute("ALTER TABLE articles ADD COLUMN claim_until INTEGER")
        connection.execute(
            "CREATE INDEX IF NOT EXISTS index_articles_language_sort_at_id " +
                "ON articles(language, sort_at, id)"
        )
        connection.execute(
            "CREATE INDEX IF NOT EXISTS index_articles_source_id_sort_at_id " +
                "ON articles(source_id, sort_at, id)"
        )
        connection.execute("DROP INDEX IF EXISTS index_articles_ingested_at_id")
        connection.execute("DROP INDEX IF EXISTS index_articles_language_ingested_at_id")
        connection.execute("DROP INDEX IF EXISTS index_articles_source_id_ingested_at_id")

        connection.execute("ALTER TABLE article_content ADD COLUMN blocks_gzip BLOB")
        connection.execute(
            "ALTER TABLE article_content ADD COLUMN body_bytes INTEGER NOT NULL DEFAULT 0"
        )
        connection.execute(
            "UPDATE article_content SET body_bytes = " +
                "length(CAST(blocks_json AS BLOB)) + " +
                "length(CAST(COALESCE(content_text, '') AS BLOB))"
        )
        connection.execute("ALTER TABLE article_content ADD COLUMN extractor TEXT")
        connection.execute("ALTER TABLE article_content ADD COLUMN content_hash TEXT")
        connection.execute("ALTER TABLE article_content ADD COLUMN body_html TEXT")

        connection.execute(
            "CREATE TABLE IF NOT EXISTS article_urls (" +
                "normalized_url TEXT NOT NULL PRIMARY KEY, article_id TEXT NOT NULL, " +
                "is_canonical INTEGER NOT NULL DEFAULT 0, " +
                "FOREIGN KEY(article_id) REFERENCES articles(id) ON DELETE CASCADE)"
        )
        connection.execute(
            "CREATE INDEX IF NOT EXISTS index_article_urls_article_id ON article_urls(article_id)"
        )
        connection.execute(
            "INSERT OR IGNORE INTO article_urls(normalized_url, article_id, is_canonical) " +
                "SELECT url, id, 1 FROM articles " +
                "ORDER BY CASE " +
                "WHEN id IN (SELECT article_id FROM saved_articles) THEN 0 " +
                "WHEN id IN (SELECT article_id FROM read_history) THEN 1 ELSE 2 END, " +
                "fetched_at DESC, id"
        )

        connection.execute(
            "CREATE TABLE IF NOT EXISTS source_state (" +
                "source_id TEXT NOT NULL, language TEXT NOT NULL, etag TEXT, last_modified TEXT, " +
                "next_due_at INTEGER NOT NULL DEFAULT 0, " +
                "failure_count INTEGER NOT NULL DEFAULT 0, " +
                "last_success_at INTEGER, last_error TEXT, " +
                "lease_owner TEXT, lease_until INTEGER, " +
                "discovered_count INTEGER NOT NULL DEFAULT 0, " +
                "accepted_count INTEGER NOT NULL DEFAULT 0, " +
                "transfer_bytes INTEGER NOT NULL DEFAULT 0, " +
                "PRIMARY KEY(source_id, language))"
        )
        connection.execute(
            "CREATE INDEX IF NOT EXISTS index_source_state_next_due_at ON source_state(next_due_at)"
        )
        connection.execute(
            "CREATE TABLE IF NOT EXISTS rejected_urls (" +
                "normalized_url TEXT NOT NULL PRIMARY KEY, source_id TEXT NOT NULL, " +
                "language TEXT NOT NULL, reason TEXT NOT NULL, expires_at INTEGER NOT NULL)"
        )
        connection.execute(
            "CREATE INDEX IF NOT EXISTS index_rejected_urls_expires_at ON rejected_urls(expires_at)"
        )
        connection.execute(
            "CREATE TABLE IF NOT EXISTS article_search_map (" +
                "rowid INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, article_id TEXT NOT NULL, " +
                "FOREIGN KEY(article_id) REFERENCES articles(id) ON DELETE CASCADE)"
        )
        connection.execute(
            "CREATE UNIQUE INDEX IF NOT EXISTS index_article_search_map_article_id " +
                "ON article_search_map(article_id)"
        )
        connection.execute(
            "INSERT OR IGNORE INTO article_search_map(article_id) SELECT id FROM articles"
        )
        connection.execute(
            "CREATE VIRTUAL TABLE IF NOT EXISTS articles_fts " +
                "USING fts5(title, excerpt, search_text, tokenize=`unicode61`)"
        )
        connection.execute(
            "INSERT INTO articles_fts(rowid, title, excerpt, search_text) " +
                "SELECT m.rowid, a.title, COALESCE(a.excerpt, ''), " +
                "substr(COALESCE(c.content_text, a.excerpt, ''), 1, 500) " +
                "FROM article_search_map m JOIN articles a ON a.id = m.article_id " +
                "LEFT JOIN article_content c ON c.article_id = a.id"
        )
        connection.execute(
            "CREATE TRIGGER IF NOT EXISTS article_search_map_delete " +
                "AFTER DELETE ON article_search_map BEGIN " +
                "DELETE FROM articles_fts WHERE rowid = OLD.rowid; END"
        )
        connection.execute("DROP TABLE IF EXISTS remote_keys")
        connection.execute("DROP TABLE IF EXISTS feed_meta")
        connection.execute("DROP TABLE IF EXISTS search_results")
        connection.execute("DROP TABLE IF EXISTS sources")
    }
}

/** Saves the publisher referer with the Saved screen's image snapshot. */
internal val MIGRATION_6_7 = object : Migration(6, 7) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execute("ALTER TABLE saved_articles ADD COLUMN image_referer TEXT")
    }
}

/** Preserves resolved publisher dates in saved snapshots after article pruning. */
internal val MIGRATION_7_8 = object : Migration(7, 8) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execute("ALTER TABLE saved_articles ADD COLUMN published_at INTEGER")
        connection.execute(
            "ALTER TABLE saved_articles ADD COLUMN time_precision TEXT NOT NULL DEFAULT 'day'"
        )
        connection.execute(
            "ALTER TABLE saved_articles ADD COLUMN time_confidence INTEGER NOT NULL DEFAULT 0"
        )
        connection.execute("ALTER TABLE saved_articles ADD COLUMN time_source TEXT")
        connection.execute(
            "ALTER TABLE saved_articles ADD COLUMN time_kind TEXT NOT NULL DEFAULT 'added'"
        )
        connection.execute(
            "ALTER TABLE saved_articles ADD COLUMN time_status TEXT NOT NULL DEFAULT 'missing'"
        )
        connection.execute("ALTER TABLE saved_articles ADD COLUMN published_raw TEXT")
        connection.execute("ALTER TABLE saved_articles ADD COLUMN published_zone TEXT")
        connection.execute("ALTER TABLE saved_articles ADD COLUMN updated_at INTEGER")
    }
}

/**
 * Version 10 rebuilds the article search index with a tokenizer that keeps
 * Sinhala and Tamil combining marks inside their words. The stable map rows
 * stay, so every stored article gets a fresh index entry.
 */
internal val MIGRATION_9_10 = object : Migration(9, 10) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execute("DROP TRIGGER IF EXISTS article_search_map_delete")
        connection.execute("DROP TABLE IF EXISTS articles_fts")
        connection.execute(
            "CREATE VIRTUAL TABLE IF NOT EXISTS `articles_fts` USING FTS5(" +
                "`title`, `excerpt`, `search_text`, " +
                "tokenize=`unicode61 $FTS_TOKENIZER_ARGS`)"
        )
        connection.execute(
            "INSERT INTO articles_fts(rowid, title, excerpt, search_text) " +
                "SELECT m.rowid, a.title, COALESCE(a.excerpt, ''), " +
                "substr(COALESCE(c.content_text, a.excerpt, ''), 1, 500) " +
                "FROM article_search_map m JOIN articles a ON a.id = m.article_id " +
                "LEFT JOIN article_content c ON c.article_id = a.id"
        )
        connection.execute(
            "CREATE TRIGGER IF NOT EXISTS article_search_map_delete " +
                "AFTER DELETE ON article_search_map BEGIN " +
                "DELETE FROM articles_fts WHERE rowid = OLD.rowid; END"
        )
        connection.execute(
            "CREATE INDEX IF NOT EXISTS index_read_history_read_at " +
                "ON read_history(read_at)"
        )
        connection.execute(
            "CREATE INDEX IF NOT EXISTS index_saved_articles_saved_at " +
                "ON saved_articles(saved_at)"
        )
        connection.execute(
            "CREATE INDEX IF NOT EXISTS index_saved_articles_folder_id_saved_at " +
                "ON saved_articles(folder_id, saved_at)"
        )
        connection.execute(
            "CREATE INDEX IF NOT EXISTS index_articles_language_first_seen_at " +
                "ON articles(language, first_seen_at)"
        )
    }
}

private fun SQLiteConnection.execute(sql: String) {
    prepare(sql).use { statement -> statement.step() }
}
