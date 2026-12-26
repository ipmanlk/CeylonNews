package xyz.navinda.ceylonnews.data.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind

/** How a story key is written down, so two publishers cannot share one. */
class StoredKeysTest {
    @Test
    fun `an address is stored as itself`() {
        assertEquals(
            "ada.example/news/1",
            StoredKeys.of(ArticleKey("ada.example/news/1"), "ada/en")
        )
        assertFalse(StoredKeys.isPublisher("ada.example/news/1"))
    }

    @Test
    fun `a publisher id carries the pipeline that read it`() {
        assertEquals(
            "p:ada/en:1-702595",
            StoredKeys.of(ArticleKey("1-702595", ArticleKeyKind.PUBLISHER), "ada/en")
        )
        assertTrue(StoredKeys.isPublisher("p:ada/en:1-702595"))
    }
}
