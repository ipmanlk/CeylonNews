package xyz.navinda.ceylonnews.sources.recipe

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.sources.drills.DrillRenderer
import xyz.navinda.ceylonnews.sources.drills.tryRecipe

/** The real News.lk English recipe, run on a short invented list of cards. */
class NewsLkRecipeTest {
    private val publisher = File(requireNotNull(System.getProperty("authoringSourcesDirectory")))
        .resolve("publishers/news-lk.json")

    @Test
    fun storyDatesComeFromTheImageAddresses() {
        val rows = latestRows(runOnInventedList())
        assertEquals(
            listOf(
                "news-lk/harbour" to "2026-12-24",
                "news-lk/market" to "2026-12-22",
                "news-lk/school" to "2026-12-19"
            ),
            rows.filter { it.second != "no date" }
        )
    }

    @Test
    fun cardWithoutImageDoesNotBecomeTheNewestStory() {
        val rows = latestRows(runOnInventedList())
        assertTrue(rows.toString(), rows.isNotEmpty())
        assertEquals("news-lk/harbour", rows.first().first)
        assertTrue(
            rows.toString(),
            rows.filter {
                it.first == "news-lk/card-without-picture"
            }.all { it.second == "no date" }
        )
    }

    /** The run's list rows in page order: the address and the date text as printed. */
    private fun latestRows(output: String): List<Pair<String, String>> = output.lines()
        .mapNotNull { line -> ROW.find(line) }
        .map { match ->
            val printed = match.groupValues[1]
            val day = if (printed == "no date") {
                printed
            } else {
                Instant.parse(printed).atZone(ZoneId.of("Asia/Colombo")).toLocalDate().toString()
            }
            story(match.groupValues[2]) to day
        }

    private fun story(url: String): String =
        "news-lk/" + url.substringAfterLast('/').substringAfter("invented-").substringBefore('-')

    private fun runOnInventedList(): String {
        val folder = Files.createTempDirectory("news-lk-recipe").toFile()
        try {
            folder.resolve("routes.json").writeText(
                """
                [
                  {"path": "/news/", "file": "news.html"},
                  {"path": "/news/invented-", "prefix": true, "file": "article.html"}
                ]
                """.trimIndent(),
                StandardCharsets.UTF_8
            )
            val news = page("news-lk-cards.html")
            folder.resolve("news.html").writeText(news, StandardCharsets.UTF_8)
            folder.resolve(
                "article.html"
            ).writeText(page("news-lk-article.html"), StandardCharsets.UTF_8)
            return tryRecipe(folder, publisher, "news-lk/en", DrillRenderer(news)).output
        } finally {
            folder.deleteRecursively()
        }
    }

    private fun page(name: String): String =
        requireNotNull(javaClass.getResource("/samples/$name")).readText(StandardCharsets.UTF_8)

    private companion object {
        val ROW = Regex("""^\s+\d+\.\s+(.+?)\s{2}.*?(https://news\.lk/news/invented-\S+)$""")
    }
}
