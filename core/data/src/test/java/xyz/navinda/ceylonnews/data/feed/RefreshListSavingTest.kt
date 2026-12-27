package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.testArticle
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind
import xyz.navinda.ceylonnews.ingest.engine.ImageRef
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.time.StoryOrigin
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
    fun `a stored rejection gives the story another chance after thirty days`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val url = "https://ada.example/rejected"
        val lists = StubLists(
            latestAnswer = { pageAnswer(listOf(storyItem(url, rejected = "paywall"))) }
        )

        service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        val stored = checkNotNull(database.rejectedDao().byKey(url))
        assertEquals(
            TEST_NOW.toEpochMilli() + 30L * 24 * 60 * 60 * 1000,
            checkNotNull(stored.expiresAt)
        )
    }

    @Test
    fun `two publishers that reuse a story id keep their own stories`() = runTest {
        val id = "1-702595"
        val recipes = mapOf(
            "lankadeepa/si" to ownRecipe(covers = listOf("main")),
            "dailymirror/en" to ownRecipe(covers = listOf("main"))
        )
        val catalog = loadCatalogPipelines(recipes)
        val lists = StubLists(
            latestAnswer = { call ->
                val url = "https://${call.sourceId}.example/news/$id"
                pageAnswer(listOf(publisherStory(url, id)))
            }
        )

        val service = service(lists, catalog = catalog)
        service.refresh(RefreshRequest(force = true))
        assertEquals(1, database.articleDao().countInPipeline("lankadeepa/si"))
        assertEquals(1, database.articleDao().countInPipeline("dailymirror/en"))
        assertEquals(2, database.articleDao().count())
        val lankadeepaRow = database.articleDao().rowIdForKey("p:lankadeepa/si:$id")
        val mirrorRow = database.articleDao().rowIdForKey("p:dailymirror/en:$id")
        assertNotNull(lankadeepaRow)
        assertNotNull(mirrorRow)
        assertNotEquals(lankadeepaRow, mirrorRow)

        service.refresh(RefreshRequest(force = true))
        assertEquals(2, database.articleDao().count())
        assertEquals(1, database.articleDao().countInPipeline("lankadeepa/si"))
        assertEquals(1, database.articleDao().countInPipeline("dailymirror/en"))
    }

    @Test
    fun `two addresses for one publisher id in a pipeline keep one story`() = runTest {
        val id = "1-702595"
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val first = "https://ada.example/news/first"
        val second = "https://ada.example/news/second"
        val lists = StubLists(
            latestAnswer = {
                pageAnswer(listOf(publisherStory(first, id), publisherStory(second, id)))
            }
        )

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(2, report.stories)
        assertEquals(1, database.articleDao().count())
        val row = database.articleDao().rowIdForKey("p:$TEST_PIPELINE:$id")
        assertNotNull(row)
        assertEquals(row, database.articleDao().rowIdForKey(first))
        assertEquals(row, database.articleDao().rowIdForKey(second))
    }

    @Test
    fun `a rejection in one publisher leaves the same id in another`() = runTest {
        val id = "1-702595"
        val recipes = mapOf(
            "lankadeepa/si" to ownRecipe(covers = listOf("main")),
            "dailymirror/en" to ownRecipe(covers = listOf("main"))
        )
        val catalog = loadCatalogPipelines(recipes)
        val rejectedUrl = "https://lankadeepa.example/news/$id"
        val keptUrl = "https://dailymirror.example/news/$id"
        val lists = StubLists(
            latestAnswer = { call ->
                val url = if (call.sourceId == "lankadeepa") rejectedUrl else keptUrl
                pageAnswer(
                    listOf(
                        publisherStory(
                            url,
                            id,
                            reason = if (url ==
                                rejectedUrl
                            ) {
                                "paywall"
                            } else {
                                null
                            }
                        )
                    )
                )
            }
        )

        service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(0, database.articleDao().countInPipeline("lankadeepa/si"))
        assertEquals(1, database.articleDao().countInPipeline("dailymirror/en"))
        assertNotNull(database.rejectedDao().byKey(rejectedUrl))
        assertNull(database.rejectedDao().byKey(keptUrl))
    }

    @Test
    fun `a rejection that carries only a publisher id is scoped to its pipeline`() = runTest {
        val id = "1-702595"
        val rejected = storyItem(
            url = "",
            keys = listOf(ArticleKey(id, ArticleKeyKind.PUBLISHER)),
            rejected = "paywall"
        )

        StorySaver(database, clock::nowMillis).save(
            fallbackInfo("lankadeepa/si"),
            listOf(PageItems(listOf(rejected), TEST_NOW)),
            StoryOrigin.LATEST,
            TEST_NOW
        )

        assertNotNull(database.rejectedDao().byKey("p:lankadeepa/si:$id"))
        assertNull(database.rejectedDao().byKey("p:dailymirror/en:$id"))
    }

    /** A story named by its address and by the publisher's id. */
    private fun publisherStory(url: String, id: String, reason: String? = null) = storyItem(
        url = url,
        keys = listOf(ArticleKey(url), ArticleKey(id, ArticleKeyKind.PUBLISHER)),
        rejected = reason
    )

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    @Test
    fun `a fill page raw article is stored beside its list story`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val url = "https://ada.example/filled"
        val raw = RawArticle(
            url = url,
            finalUrl = url,
            content = "<p>filled page body</p>",
            fetchedAt = TEST_NOW,
            answerNow = TEST_NOW
        )
        val item = storyItem(url).copy(rawArticle = raw)
        val lists = StubLists(latestAnswer = { pageAnswer(listOf(item)) })
        val store = rawStore()

        val report = service(lists, catalog = catalog, rawCopies = store)
            .refresh(RefreshRequest(force = true))

        assertEquals(1, report.stories)
        val row = checkNotNull(database.storedStories()[url])
        val entity = checkNotNull(database.articleContentDao().rawFor(row.rowId))
        assertEquals("page", entity.kind)
        assertEquals(raw.content, store.load(entity)?.content)
        assertTrue(store.exists(entity.file))
    }
}
