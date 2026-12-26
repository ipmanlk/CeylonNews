package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.catalog.CatalogInstall
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.store.FolderEntity
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey

/**
 * A publisher moves to a new domain. The app installs a recipe with a host alias, then the
 * next refresh lists the same story under the new address. The stored story and the saved
 * copy must stay one story each.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class DomainMoveStoriesTest : FeedTestBase() {
    private val oldKey = ArticleKey("ada.example/news/101")
    private val newKey = ArticleKey("new.example/news/101")

    @Test
    fun `a domain move keeps each stored and saved story once`() = runTest {
        val old = ownRecipe(covers = listOf("main"))
        val moved = old.copy(
            site = old.site.copy(
                domains = listOf("ada.example", "new.example"),
                hostAliases = mapOf("ada.example" to "new.example")
            )
        )
        val catalog = loadCatalog(old)
        val before = StubLists(
            latestAnswer = {
                pageAnswer(
                    items = listOf(
                        storyItem(
                            "https://ada.example/news/101",
                            at = TEST_NOW.minusSeconds(3600),
                            keys = listOf(oldKey)
                        )
                    )
                )
            }
        )
        service(before, catalog = catalog).refresh(RefreshRequest())

        val rowId = checkNotNull(database.articleDao().rowIdForKey(oldKey.value))
        val articleId = checkNotNull(database.articleDao().byRowId(rowId)).articleId
        database.savedArticleDao().saveFolder(FolderEntity("f1", "Reading", 1))
        database.savedArticleDao().save(
            SavedArticleEntity(
                articleId = articleId,
                savedAt = 1,
                title = "Headline 101",
                sourceName = "Ada",
                ingestedAt = 1,
                folderId = "f1"
            )
        )
        database.readHistoryDao().markRead(rowId, TEST_NOW.toEpochMilli(), 0.5f)

        val installed = catalog.install(
            signedBundle(2, moved, hashes = catalogHashes(latest = "latest-2"))
        )
        assertTrue(installed is CatalogInstall.Activated)

        clock.advance(31)
        val after = StubLists(
            latestAnswer = {
                pageAnswer(
                    items = listOf(
                        storyItem(
                            "https://new.example/news/101",
                            at = TEST_NOW.minusSeconds(3600),
                            keys = listOf(newKey)
                        )
                    )
                )
            }
        )
        service(after, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(1, database.articleDao().countInPipeline(TEST_PIPELINE))
        assertEquals(rowId, database.articleDao().rowIdForKey(newKey.value))
        assertNull(database.articleDao().rowIdForKey(oldKey.value))
        assertEquals(articleId, checkNotNull(database.articleDao().byRowId(rowId)).articleId)
        val saved = checkNotNull(database.savedArticleDao().byArticleId(articleId))
        assertEquals("f1", saved.folderId)
        assertEquals(1, database.savedArticleDao().count())
        assertNotNull(database.readHistoryDao().byRow(rowId))
    }
}
