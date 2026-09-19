package xyz.navinda.ceylonnews.data.db

import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection

/**
 * Version 2 stores each search row's server snippet next to its ranking, so a
 * result keeps the fragment the query matched without asking again.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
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
val MIGRATION_2_3 = object : Migration(2, 3) {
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
val MIGRATION_3_4 = object : Migration(3, 4) {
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
val MIGRATION_4_5 = object : Migration(4, 5) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.prepare("ALTER TABLE articles ADD COLUMN word_count INTEGER").use {
            it.step()
        }
    }
}
