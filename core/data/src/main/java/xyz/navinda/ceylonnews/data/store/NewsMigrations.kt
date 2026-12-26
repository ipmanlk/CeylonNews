package xyz.navinda.ceylonnews.data.store

import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection

/**
 * Version 2 remembers story pages that were opened without filling a missing field, so
 * later refreshes can leave them alone for a while.
 */
val NEWS_MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execute(
            "CREATE TABLE IF NOT EXISTS `fill_attempts` (" +
                "`pipeline_id` TEXT NOT NULL, `key` TEXT NOT NULL, " +
                "`attempts` INTEGER NOT NULL, `last_attempt_at` INTEGER, " +
                "PRIMARY KEY(`pipeline_id`, `key`))"
        )
    }
}

/** Every migration the new store needs, in order. */
val NEWS_MIGRATIONS: Array<Migration> = arrayOf(NEWS_MIGRATION_1_2)

private fun SQLiteConnection.execute(sql: String) {
    prepare(sql).use { statement -> statement.step() }
}
