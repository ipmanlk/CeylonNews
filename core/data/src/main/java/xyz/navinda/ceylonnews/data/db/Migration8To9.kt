package xyz.navinda.ceylonnews.data.db

import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection

/**
 * Version 9 adds archive cursors, gap state and the per-publisher quota, plus
 * the discovery provenance and on-demand body flag on articles. Existing rows
 * are live-feed rows, so they keep the default provenance.
 */
internal val MIGRATION_8_9 = object : Migration(8, 9) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execute(
            "ALTER TABLE articles ADD COLUMN discovered_via TEXT NOT NULL DEFAULT 'feed'"
        )
        connection.execute(
            "ALTER TABLE articles ADD COLUMN body_requested INTEGER NOT NULL DEFAULT 0"
        )
        connection.execute("ALTER TABLE source_state ADD COLUMN archive_type TEXT")
        connection.execute("ALTER TABLE source_state ADD COLUMN archive_config_hash TEXT")
        connection.execute("ALTER TABLE source_state ADD COLUMN depth_cursor_at INTEGER")
        connection.execute("ALTER TABLE source_state ADD COLUMN depth_token TEXT")
        connection.execute(
            "ALTER TABLE source_state ADD COLUMN depth_exhausted INTEGER NOT NULL DEFAULT 0"
        )
        connection.execute("ALTER TABLE source_state ADD COLUMN archive_last_run_at INTEGER")
        connection.execute(
            "ALTER TABLE source_state ADD COLUMN archive_failures INTEGER NOT NULL DEFAULT 0"
        )
        connection.execute(
            "ALTER TABLE source_state ADD COLUMN gap_state TEXT NOT NULL DEFAULT 'none'"
        )
        connection.execute("ALTER TABLE source_state ADD COLUMN gap_reason TEXT")
        connection.execute("ALTER TABLE source_state ADD COLUMN gap_target_at INTEGER")
        connection.execute("ALTER TABLE source_state ADD COLUMN gap_cursor_token TEXT")
        connection.execute("ALTER TABLE source_state ADD COLUMN head_urls TEXT")
        connection.execute("ALTER TABLE source_state ADD COLUMN head_newest_at INTEGER")
        connection.execute(
            "ALTER TABLE source_state ADD COLUMN archive_empty_pages INTEGER NOT NULL DEFAULT 0"
        )
        connection.execute("ALTER TABLE source_state ADD COLUMN gap_stop_urls TEXT")
        connection.execute(
            "CREATE TABLE IF NOT EXISTS source_quota (" +
                "source_id TEXT NOT NULL PRIMARY KEY, " +
                "day INTEGER NOT NULL, " +
                "attempts INTEGER NOT NULL)"
        )
    }
}

private fun SQLiteConnection.execute(sql: String) {
    prepare(sql).use { statement -> statement.step() }
}
