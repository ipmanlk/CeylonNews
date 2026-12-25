package xyz.navinda.ceylonnews.ingest.engine

import java.io.File
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.recipe.Article
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleImage
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Browser
import xyz.navinda.ceylonnews.ingest.recipe.Card
import xyz.navinda.ceylonnews.ingest.recipe.Check
import xyz.navinda.ceylonnews.ingest.recipe.Clean
import xyz.navinda.ceylonnews.ingest.recipe.Dates
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Quality
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeDefaults
import xyz.navinda.ceylonnews.ingest.recipe.Site
import xyz.navinda.ceylonnews.ingest.recipe.Tidy
import xyz.navinda.ceylonnews.ingest.recipe.Value

internal object ArticleTestSupport {
    val WORDS: Map<String, WordTable> by lazy { loadWords() }

    val PLAIN: Clean = Clean(
        remove = emptyList(),
        removeWords = emptyList(),
        leading = emptyList(),
        trailing = emptyList(),
        anywhere = emptyList(),
        tidy = Tidy(
            repeatedTitle = false,
            sectionLabel = false,
            trailingLinks = false,
            dateLines = false,
            legalFooter = false
        )
    )

    fun recipe(
        domains: List<String> = listOf("example.lk"),
        words: String = "en",
        from: List<ArticleSource> = listOf(page(url = "{url}")),
        body: Value = Value.One(Extractor(css = ".entry-content")),
        title: Value = RecipeDefaults.ARTICLE_TITLE,
        published: Value = RecipeDefaults.ARTICLE_PUBLISHED,
        updated: Value = RecipeDefaults.ARTICLE_UPDATED,
        image: ArticleImage = ArticleImage(),
        clean: Clean = PLAIN,
        checks: List<Check>? = null,
        quality: Quality = Quality(minCharsSelected = 60)
    ): Recipe = Recipe(
        site = Site(domains = domains),
        dates = Dates(),
        words = words,
        browser = Browser(),
        latest = Listing.SameAsHistory(),
        history = History.Missing("mixed"),
        card = Card(),
        article = Article(
            from = from,
            body = body,
            title = title,
            published = published,
            updated = updated,
            image = image,
            clean = clean,
            checks = checks,
            quality = quality
        )
    )

    fun page(url: String = "{url}"): ArticleSource = ArticleSource(
        kind = ArticleAs.PAGE,
        fetch = Fetch(
            url = url,
            via = listOf(xyz.navinda.ceylonnews.ingest.recipe.Via.BROWSER)
        )
    )

    fun json(
        url: String = "{url}",
        body: Value = Value.One(Extractor(json = "content.rendered")),
        title: Value? = Value.One(Extractor(json = "title.rendered")),
        published: Value? = null,
        updated: Value? = null
    ): ArticleSource = ArticleSource(
        kind = ArticleAs.JSON,
        fetch = Fetch(
            url = url,
            via = listOf(xyz.navinda.ceylonnews.ingest.recipe.Via.BROWSER)
        ),
        body = body,
        title = title,
        published = published,
        updated = updated
    )

    fun inline(): ArticleSource = ArticleSource(kind = ArticleAs.INLINE)

    fun excerpt(
        quality: xyz.navinda.ceylonnews.ingest.recipe.QualityOverride =
            xyz.navinda.ceylonnews.ingest.recipe.QualityOverride(
                minChars = 1,
                minCharsSelected = 1,
                needsSentence = false
            )
    ): ArticleSource = ArticleSource(kind = ArticleAs.EXCERPT, quality = quality)

    fun runner(
        english: WordTable = WORDS.getValue("en"),
        tables: Map<String, WordTable> = WORDS.filterKeys { it != "en" },
        renderer: PageRenderer? = null,
        fetcher: xyz.navinda.ceylonnews.ingest.net.HttpFetcher? = null,
        limiter: ArticleWorkLimiter = ArticleWorkLimiter(2),
        processingLimit: java.time.Duration = java.time.Duration.ofSeconds(2),
        nanoTime: () -> Long = System::nanoTime,
        sourceId: String = "test-source",
        clock: java.time.Clock = java.time.Clock.systemUTC()
    ): RecipeArticleRunner = RecipeArticleRunner(
        sourceId = sourceId,
        fetcher = fetcher,
        tables = tables,
        english = english,
        renderer = renderer,
        clock = clock,
        limiter = limiter,
        processingLimit = processingLimit,
        nanoTime = nanoTime
    )

    fun pageHtml(
        body: String,
        title: String = "Invented report on the harbour",
        head: String = "",
        contentClass: String = "entry-content"
    ): String = """
        <!doctype html>
        <html>
          <head>
            <meta charset="utf-8">
            <title>$title</title>
            <meta property="og:title" content="$title">
            <meta property="article:published_time" content="2026-12-04T08:30:00+05:30">
            <meta property="article:modified_time" content="2026-12-04T09:00:00+05:30">
            $head
          </head>
          <body>
            <article class="$contentClass">
              $body
            </article>
          </body>
        </html>
    """.trimIndent()

    fun words(code: String): WordTable = WORDS.getValue(code)

    private fun loadWords(): Map<String, WordTable> {
        val directory = wordsDirectory()
        return listOf("en", "si", "ta").associateWith { code ->
            WordTable.fromJson(File(directory, "$code.json").readText())
        }
    }

    private fun wordsDirectory(): File {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val candidate = File(directory, "sources/shared/words")
            if (File(candidate, "en.json").isFile) return candidate
            directory = directory.parentFile
        }
        error("Word tables not found")
    }
}
