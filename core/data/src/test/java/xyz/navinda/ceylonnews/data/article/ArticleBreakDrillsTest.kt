package xyz.navinda.ceylonnews.data.article

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Clock as JavaClock
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.catalog.CatalogInstall
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.catalog.catalogWordTable
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.RecipeArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson

/**
 * Article breaks after launch, with the real engine and a real test database. A fixed
 * article recipe repairs stored text from its raw copy with no download. A saved article
 * keeps its text when a later recipe gives an empty or a broken result.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class ArticleBreakDrillsTest : ArticleTestBase() {
    private val english = WordTable.fromJson(catalogWordTable().toString())
    private val junkSentence = "Enter your email address to join the list."
    private val goodText = "Crews finished the repairs on the harbour road on Thursday morning."

    @Test
    fun `a fixed article recipe repairs junk-laden text from its raw copy without a download`() =
        runBlocking {
            val catalog =
                loadCatalog(
                    recipe = articleRecipe(clean = "{}"),
                    hashes = catalogHashes(article = "article-1")
                )
            val rows = listOf(
                storeStory("junk-saved", saved = true, sortAt = clock.nowMillis() - 2_000L),
                storeStory("junk-open", saved = false, sortAt = clock.nowMillis() - 1_000L)
            )
            for (row in rows) {
                saveBody(row, "$goodText $junkSentence", articleHash = "article-1")
                saveRawCopy(row, rawArticle(row.url, content = pageWithJunk()))
            }
            val installed = catalog.install(
                signedBundle(
                    version = 2,
                    recipe = articleRecipe(clean = cutJunkClean()),
                    hashes = catalogHashes(article = "article-2")
                )
            )
            assertTrue(installed is CatalogInstall.Activated)

            val report = articleService(catalog, offlineRunner()).reprocess()

            assertEquals(2, report.processed)
            assertEquals(2, report.repaired)
            assertEquals(0, report.failed)
            for (row in rows) {
                val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
                assertTrue(body.text.orEmpty(), body.text.orEmpty().contains("Crews finished"))
                assertFalse(body.text.orEmpty(), body.text.orEmpty().contains(junkSentence))
                assertEquals("article-2", body.articleHash)
            }
        }

    @Test
    fun `a saved article keeps its text when a later recipe gives a broken or empty result`() =
        runBlocking {
            val catalog =
                loadCatalog(
                    recipe = articleRecipe(clean = "{}"),
                    hashes = catalogHashes(article = "article-1")
                )
            val row = storeStory("saved-good", saved = true)
            val oldText = "$goodText The saved article has a long complete body that must stay."
            saveBody(row, oldText, articleHash = "article-1")
            saveRawCopy(row, rawArticle(row.url, content = pageWithJunk()))

            catalog.install(
                signedBundle(
                    version = 2,
                    recipe = articleRecipe(selector = ".no-such-container", clean = "{}"),
                    hashes = catalogHashes(article = "article-2")
                )
            )
            val broken = articleService(catalog, offlineRunner()).reprocess()

            assertEquals(0, broken.repaired)
            assertEquals(1, broken.failed)
            assertEquals(
                oldText,
                checkNotNull(database.articleContentDao().bodyFor(row.rowId)).text
            )

            catalog.install(
                signedBundle(
                    version = 3,
                    recipe = articleRecipe(clean = """{"anywhere": [{"cut": "(?s).+"}]}"""),
                    hashes = catalogHashes(article = "article-3")
                )
            )
            val emptied = articleService(catalog, offlineRunner()).reprocess()

            assertEquals(0, emptied.repaired)
            assertEquals(1, emptied.failed)
            val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
            assertEquals(oldText, body.text)
            assertNotNull(database.articleContentDao().rawFor(row.rowId))
            assertEquals(1, database.savedArticleDao().count())
        }

    /** The real engine, with every download refused: a repair must come from the raw copy. */
    private fun offlineRunner(): ArticleRunner {
        val real = RecipeArticleRunner(
            fetcher = HttpFetcher(baseClient = OkHttpClient()),
            tables = mapOf("words-en" to english),
            english = english,
            clock = JavaClock.fixed(ARTICLE_NOW, ZoneOffset.UTC)
        )
        return object : ArticleRunner by real {
            override suspend fun fetch(
                recipe: Recipe,
                sourceId: String,
                ref: ArticleRef,
                lane: Lane,
                budget: RunBudget
            ): RawArticle = error("a repair must not download the page")
        }
    }

    private fun articleRecipe(
        selector: String = ".article-body",
        clean: String
    ): Recipe = RecipeJson.format.decodeFromString(
        Recipe.serializer(),
        """
        {
          "site": {"domains": ["ada.example"], "timezone": "Asia/Colombo"},
          "dates": {"formats": [], "zones": {}, "order": "dmy"},
          "words": "words-en",
          "browser": {},
          "latest": {
            "fetch": {"via": ["http"], "url": "https://ada.example/news"},
            "parse": {"as": "html", "items": "article", "url": {"css": "a", "attr": "href"}}
          },
          "history": {"none": "No older list is available"},
          "card": {},
          "article": {
            "from": [{"as": "page", "fetch": {"via": ["http"], "url": "{url}"}}],
            "body": [{"css": "$selector", "text": "html"}],
            "quality": {"min_chars": 30, "min_chars_selected": 15, "needs_sentence": true},
            "clean": $clean
          }
        }
        """.trimIndent()
    )

    private fun cutJunkClean(): String =
        """{"anywhere": [{"cut": "(?i)Enter your email address to join the list\\."}]}"""

    private fun pageWithJunk(): String = """
        <!doctype html>
        <html>
          <head>
            <meta charset="utf-8">
            <title>Harbour road story</title>
            <meta property="og:title" content="Harbour road story">
            <meta property="article:published_time" content="2026-12-26T05:30:00+05:30">
          </head>
          <body>
            <article>
              <h1>Harbour road story</h1>
              <div class="article-body">
                <p>$goodText</p>
                <p class="signup">$junkSentence</p>
                <p>The city council said the new surface would carry heavy lorries for the first time.</p>
              </div>
            </article>
          </body>
        </html>
    """.trimIndent()
}
