package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.testArticle
import xyz.navinda.ceylonnews.ingest.engine.ImageRef
import xyz.navinda.ceylonnews.ingest.recipe.ImageReferer

/** What a refresh writes for one list answer, against a real store. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class RefreshListSavingTest : FeedTestBase() {
    @Test
    fun `a story whose title never filled is not stored`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val unfilled = storyItem("https://ada.example/unfilled", filled = false)
        val lists = StubLists(latestAnswer = { pageAnswer(listOf(unfilled)) })

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(0, report.stories)
        assertEquals(0, database.articleDao().countInPipeline(TEST_PIPELINE))
    }

    @Test
    fun `an article that cannot be read does not lose the stories beside it`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val badUrl = "https://ada.example/bad-inline"
        val goodUrl = "https://ada.example/good-inline"
        val items = listOf(
            storyItem(badUrl, inlineBody = "A body that cannot be read"),
            storyItem(goodUrl, inlineBody = "A body that can be read")
        )
        val articles = StubArticles(failFor = { it == badUrl })
        val lists = StubLists(latestAnswer = { pageAnswer(items) })

        val report = service(lists, articles = articles, catalog = catalog)
            .refresh(RefreshRequest(force = true))

        assertEquals(2, report.stories)
        assertEquals(1, report.bodies)
        assertNotNull(database.storedStories()[badUrl])
        assertNotNull(database.storedStories()[goodUrl])
    }

    @Test
    fun `a story saved under a scoped id is found again through that id`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val url = "https://ada.example/scoped"
        val scopedId = sha256("$TEST_PIPELINE\u0000$url")
        val inserted = database.articleDao().insert(
            testArticle(articleId = scopedId, pipelineId = TEST_PIPELINE).copy(url = url)
        )
        val lists = StubLists(latestAnswer = { pageAnswer(listOf(storyItem(url))) })

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(1, report.stories)
        assertEquals(1, database.articleDao().countInPipeline(TEST_PIPELINE))
        assertEquals(inserted, checkNotNull(database.storedStories()[url]).rowId)
    }

    @Test
    fun `a lead image is fetched with the address the recipe chooses`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"), imageReferer = ImageReferer.SITE)
        val catalog = loadCatalog(recipe)
        val url = "https://ada.example/with-image"
        val item = storyItem(
            url,
            image = ImageRef("https://cdn.example/lead.jpg", width = 1200, height = 700)
        )
        val lists = StubLists(latestAnswer = { pageAnswer(listOf(item)) })

        service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        val stored = checkNotNull(database.storedStories()[url])
        assertEquals("https://cdn.example/lead.jpg", stored.imageUrl)
        assertEquals("https://ada.example/", stored.imageReferer)
    }

    @Test
    fun `a stored rejection gives the story another chance after five weeks`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val url = "https://ada.example/rejected"
        val lists = StubLists(
            latestAnswer = { pageAnswer(listOf(storyItem(url, rejected = "paywall"))) }
        )

        service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        val stored = checkNotNull(database.rejectedDao().byKey(url))
        assertEquals(
            TEST_NOW.toEpochMilli() + 35L * 24 * 60 * 60 * 1000,
            checkNotNull(stored.expiresAt)
        )
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
