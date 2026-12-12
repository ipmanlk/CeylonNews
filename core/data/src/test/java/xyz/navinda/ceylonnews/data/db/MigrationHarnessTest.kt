package xyz.navinda.ceylonnews.data.db

import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Exercises the Room migrations. Each case seeds the previous schema, runs the
 * migration, and validates the result while the seeded row survives.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class MigrationHarnessTest {
    private val databaseFile = File("build/tmp/migration-harness/CnDatabase.db")

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        databaseFile,
        BundledSQLiteDriver(),
        CnDatabase::class
    )

    @Before
    fun removePreviousDatabase() {
        listOf(databaseFile, File("${databaseFile.path}-wal"), File("${databaseFile.path}-shm"))
            .forEach { it.delete() }
    }

    @Test
    fun `migrating to version 4 keeps history rows without progress`() = runTest {
        helper.createDatabase(3).apply {
            prepare(
                "INSERT INTO read_history (article_id, read_at) " +
                    "VALUES ('read-1', 1000)"
            ).use { it.step() }
        }.close()

        helper.runMigrationsAndValidate(4, listOf(MIGRATION_3_4)).use { connection ->
            connection.prepare(
                "SELECT article_id, read_at, scroll FROM read_history"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("read-1", statement.getText(0))
                assertEquals(1_000, statement.getLong(1))
                assertTrue(statement.isNull(2))
            }
        }
    }

    @Test
    fun `migrating to version 5 adds a nullable article word count`() = runTest {
        helper.createDatabase(4).apply {
            prepare(
                "INSERT INTO articles " +
                    "(id, source_id, source_name, title, url, language, ingested_at, " +
                    "excerpt, image_url, image_width, image_height, fetched_at, " +
                    "content_fetched_at) " +
                    "VALUES ('article-1', 'source', 'Source', 'Title', " +
                    "'https://example.test/1', 'en', 1000, NULL, NULL, NULL, NULL, 1000, NULL)"
            ).use { it.step() }
        }.close()

        helper.runMigrationsAndValidate(5, listOf(MIGRATION_4_5)).use { connection ->
            connection.prepare("SELECT id, word_count FROM articles").use { statement ->
                assertTrue(statement.step())
                assertEquals("article-1", statement.getText(0))
                assertTrue(statement.isNull(1))
            }
        }
    }

    @Test
    fun `migrating to version 6 keeps saved content and builds local search`() = runTest {
        helper.createDatabase(5).apply {
            prepare(
                "INSERT INTO articles " +
                    "(id, source_id, source_name, title, url, language, ingested_at, " +
                    "excerpt, image_url, image_width, image_height, fetched_at, " +
                    "content_fetched_at, word_count) " +
                    "VALUES ('article-1', 'source', 'Source', 'Sinhala cricket', " +
                    "'https://example.test/story', 'si', 1000, 'Match report', NULL, " +
                    "NULL, NULL, 2000, 1500, 25)"
            ).use { it.step() }
            prepare(
                "INSERT INTO article_content " +
                    "(article_id, blocks_version, blocks_json, content_text, fetched_at) " +
                    "VALUES ('article-1', 1, '[]', 'Colombo cricket match', 1500)"
            ).use { it.step() }
            prepare(
                "INSERT INTO saved_articles " +
                    "(article_id, saved_at, title, source_name, image_url, ingested_at) " +
                    "VALUES ('article-1', 1600, 'Sinhala cricket', 'Source', NULL, 1000)"
            ).use { it.step() }
            prepare(
                "INSERT INTO read_history (article_id, read_at) " +
                    "VALUES ('article-1', 1700)"
            ).use { it.step() }
        }.close()

        helper.runMigrationsAndValidate(6, listOf(MIGRATION_5_6)).use { connection ->
            connection.prepare(
                "SELECT first_seen_at, sort_at, row_updated_at, state FROM articles " +
                    "WHERE id = 'article-1'"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals(1000, statement.getLong(0))
                assertEquals(1000, statement.getLong(1))
                assertEquals(2000, statement.getLong(2))
                assertEquals("summary", statement.getText(3))
            }
            connection.prepare(
                "SELECT normalized_url, is_canonical FROM article_urls " +
                    "WHERE article_id = 'article-1'"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("https://example.test/story", statement.getText(0))
                assertEquals(1, statement.getLong(1))
            }
            connection.prepare(
                "SELECT blocks_json, blocks_gzip, body_bytes FROM article_content " +
                    "WHERE article_id = 'article-1'"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("[]", statement.getText(0))
                assertTrue(statement.isNull(1))
                assertEquals("[]Colombo cricket match".length.toLong(), statement.getLong(2))
            }
            connection.prepare(
                "SELECT article_id FROM saved_articles WHERE article_id = 'article-1'"
            ).use { assertTrue(it.step()) }
            connection.prepare(
                "SELECT article_id FROM read_history WHERE article_id = 'article-1'"
            ).use { assertTrue(it.step()) }
            connection.prepare(
                "SELECT rowid FROM articles_fts WHERE articles_fts MATCH 'Colombo'"
            ).use { assertTrue(it.step()) }
            connection.prepare(
                "SELECT COUNT(*) FROM article_search_map WHERE article_id = 'article-1'"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals(1, statement.getLong(0))
            }
            listOf("remote_keys", "feed_meta", "search_results", "sources").forEach { table ->
                connection.prepare(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = '$table'"
                ).use { statement ->
                    assertTrue(statement.step())
                    assertEquals(0, statement.getLong(0))
                }
            }
        }
    }

    @Test
    fun `migrating to version 7 keeps saved image snapshots`() = runTest {
        helper.createDatabase(6).apply {
            prepare(
                "INSERT INTO saved_articles " +
                    "(article_id, saved_at, title, source_name, image_url, ingested_at, " +
                    "folder_id) VALUES ('saved-1', 1000, 'Title', 'Source', " +
                    "'https://example.test/image.jpg', 500, NULL)"
            ).use { it.step() }
        }.close()

        helper.runMigrationsAndValidate(7, listOf(MIGRATION_6_7)).use { connection ->
            connection.prepare(
                "SELECT image_url, image_referer FROM saved_articles WHERE article_id = 'saved-1'"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("https://example.test/image.jpg", statement.getText(0))
                assertTrue(statement.isNull(1))
            }
        }
    }

    @Test
    fun `migrating to version 8 preserves saved date snapshot fields`() = runTest {
        helper.createDatabase(7).apply {
            prepare(
                "INSERT INTO saved_articles " +
                    "(article_id, saved_at, title, source_name, image_url, ingested_at, " +
                    "folder_id, image_referer) VALUES " +
                    "('saved-1', 1000, 'Title', 'Source', NULL, 500, NULL, NULL)"
            ).use { it.step() }
        }.close()

        helper.runMigrationsAndValidate(8, listOf(MIGRATION_7_8)).use { connection ->
            connection.prepare(
                "SELECT published_at, time_precision, time_confidence, time_kind, time_status " +
                    "FROM saved_articles WHERE article_id = 'saved-1'"
            ).use { statement ->
                assertTrue(statement.step())
                assertTrue(statement.isNull(0))
                assertEquals("day", statement.getText(1))
                assertEquals(0, statement.getLong(2))
                assertEquals("added", statement.getText(3))
                assertEquals("missing", statement.getText(4))
            }
        }
    }

    @Test
    fun failedVersionSixMigrationRollsBackSchema() = runTest {
        helper.createDatabase(5).use { connection ->
            connection.prepare("BEGIN IMMEDIATE").use { it.step() }
            var migrationCompleted = false
            try {
                MIGRATION_5_6.migrate(connection)
                migrationCompleted = true
                error("force migration transaction rollback")
            } catch (_: IllegalStateException) {
                connection.prepare("ROLLBACK").use { it.step() }
            }
            assertTrue(migrationCompleted)

            val columns = buildSet {
                connection.prepare("PRAGMA table_info(articles)").use { statement ->
                    while (statement.step()) add(statement.getText(1))
                }
            }
            assertTrue("ingested_at" in columns)
            assertTrue("first_seen_at" !in columns)
            connection.prepare(
                "SELECT COUNT(*) FROM sqlite_master WHERE name = 'articles_fts'"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals(0, statement.getLong(0))
            }
        }
    }

    @Test
    fun `migrating to version 2 keeps search rows with an empty snippet`() = runTest {
        helper.createDatabase(1).use { connection ->
            connection.prepare(
                "INSERT INTO search_results (list_key, article_id, position) " +
                    "VALUES ('cricket', 'article-1', 0)"
            ).use { it.step() }
        }

        helper.runMigrationsAndValidate(2, listOf(MIGRATION_1_2)).use { connection ->
            connection.prepare(
                "SELECT article_id, position, snippet FROM search_results"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("article-1", statement.getText(0))
                assertEquals(0, statement.getLong(1))
                assertTrue(statement.isNull(2))
            }
        }
    }

    @Test
    fun `migrating to version 3 keeps saved rows unfiled with folders working`() = runTest {
        helper.createDatabase(2).apply {
            prepare(
                "INSERT INTO saved_articles " +
                    "(article_id, saved_at, title, source_name, image_url, ingested_at) " +
                    "VALUES ('saved-1', 1000, 'Title', 'Source', NULL, 500)"
            ).use { it.step() }
        }.close()

        helper.runMigrationsAndValidate(3, listOf(MIGRATION_2_3)).use { connection ->
            connection.prepare(
                "SELECT article_id, title, folder_id FROM saved_articles"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("saved-1", statement.getText(0))
                assertEquals("Title", statement.getText(1))
                assertTrue(statement.isNull(2))
            }
            connection.prepare(
                "INSERT INTO folders (folder_id, name, created_at) VALUES ('f1', 'Tech', 1)"
            ).use { it.step() }
            connection.prepare("SELECT name FROM folders").use { statement ->
                assertTrue(statement.step())
                assertEquals("Tech", statement.getText(0))
            }
        }
    }

    @Test
    fun `migrating to version 10 rebuilds search with mark-aware tokens`() = runTest {
        helper.createDatabase(9).apply {
            prepare(
                "INSERT INTO articles " +
                    "(id, source_id, source_name, title, url, language, first_seen_at, " +
                    "excerpt, image_url, image_width, image_height, fetched_at, " +
                    "content_fetched_at) " +
                    "VALUES ('article-1', 'source', 'Source', 'පුවත් විස්තර', " +
                    "'https://example.test/1', 'si', 1000, NULL, NULL, NULL, NULL, 1000, NULL)"
            ).use { it.step() }
            prepare(
                "INSERT INTO article_content " +
                    "(article_id, blocks_version, blocks_json, content_text, fetched_at) " +
                    "VALUES ('article-1', 1, '[]', 'පුවත් විස්තර', 1500)"
            ).use { it.step() }
            prepare(
                "INSERT INTO article_search_map (article_id) VALUES ('article-1')"
            ).use { it.step() }
            prepare(
                "INSERT INTO articles_fts(rowid, title, excerpt, search_text) " +
                    "SELECT rowid, title, '', '' FROM articles"
            ).use { it.step() }
        }.close()

        helper.runMigrationsAndValidate(10, listOf(MIGRATION_9_10)).use { connection ->
            connection.prepare(
                "SELECT COUNT(*) FROM articles_fts WHERE articles_fts MATCH 'පුවත්'"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals(1, statement.getLong(0))
            }
            connection.prepare(
                "SELECT COUNT(*) FROM articles_fts WHERE articles_fts MATCH 'පිවත්'"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals(0, statement.getLong(0))
            }
            connection.prepare(
                "SELECT COUNT(*) FROM article_search_map WHERE article_id = 'article-1'"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals(1, statement.getLong(0))
            }
        }
    }

    @Test
    fun `migrating to version 9 adds archive state and keeps existing rows`() = runTest {
        helper.createDatabase(8).apply {
            prepare(
                "INSERT INTO articles " +
                    "(id, source_id, source_name, title, url, language, first_seen_at, " +
                    "excerpt, image_url, image_width, image_height, fetched_at, " +
                    "content_fetched_at) " +
                    "VALUES ('article-1', 'source', 'Source', 'Title', " +
                    "'https://example.test/1', 'en', 1000, NULL, NULL, NULL, NULL, 1000, NULL)"
            ).use { it.step() }
            prepare(
                "INSERT INTO source_state " +
                    "(source_id, language, next_due_at) VALUES ('source', 'en', 0)"
            ).use { it.step() }
        }.close()

        helper.runMigrationsAndValidate(9, listOf(MIGRATION_8_9)).use { connection ->
            connection.prepare(
                "SELECT discovered_via, body_requested FROM articles"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("feed", statement.getText(0))
                assertEquals(0, statement.getLong(1))
            }
            connection.prepare(
                "SELECT gap_state, depth_exhausted, archive_empty_pages FROM source_state"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("none", statement.getText(0))
                assertEquals(0, statement.getLong(1))
                assertEquals(0, statement.getLong(2))
            }
            connection.prepare(
                "INSERT INTO source_quota (source_id, day, attempts) VALUES ('source', 1, 1)"
            ).use { it.step() }
        }
    }
}
