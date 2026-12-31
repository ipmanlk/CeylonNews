package xyz.navinda.ceylonnews.ingest.engine

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.fetch.CheckRules
import xyz.navinda.ceylonnews.ingest.engine.list.CardRules
import xyz.navinda.ceylonnews.ingest.recipe.Check
import xyz.navinda.ceylonnews.ingest.recipe.CheckField
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Value

class ArticleChecksTest {
    private val url = "https://example.lk/news/42/harbour"

    private fun passes(
        check: Check,
        title: String = "Harbour reopens",
        excerpt: String = "A short excerpt",
        body: String = "The harbour reopened after repairs.",
        source: ExtractionSource? = null
    ): Boolean = CheckRules.rejection(
        checks = listOf(check),
        title = title,
        url = url,
        excerpt = excerpt,
        body = body,
        source = source,
        tick = {}
    ) == null

    @Test
    fun `contains and not_contains ignore capitals while equals is exact`() {
        assertTrue(passes(Check(field = CheckField.TITLE, contains = "HARBOUR")))
        assertFalse(passes(Check(field = CheckField.TITLE, contains = "airport")))
        assertFalse(passes(Check(field = CheckField.TITLE, notContains = "harbour")))
        assertTrue(passes(Check(field = CheckField.TITLE, notContains = "airport")))
        assertTrue(passes(Check(field = CheckField.TITLE, equals = "Harbour reopens")))
        assertFalse(passes(Check(field = CheckField.TITLE, equals = "harbour reopens")))
        assertTrue(passes(Check(field = CheckField.TITLE, notEquals = "Other title")))
        assertFalse(passes(Check(field = CheckField.TITLE, notEquals = "Harbour reopens")))
    }

    @Test
    fun `matches and not_matches use recipe patterns with case flags`() {
        val pattern = RecipePattern("(?i)^harbour\\s+reopens")
        assertTrue(passes(Check(field = CheckField.TITLE, matches = pattern)))
        assertFalse(passes(Check(field = CheckField.TITLE, notMatches = pattern)))
        assertTrue(passes(Check(field = CheckField.TITLE, notMatches = RecipePattern("^Other$"))))
        assertFalse(passes(Check(field = CheckField.TITLE, matches = RecipePattern("^Other$"))))
    }

    @Test
    fun `min_chars and max_chars count code points`() {
        assertTrue(passes(Check(field = CheckField.BODY, minChars = 35)))
        assertFalse(passes(Check(field = CheckField.BODY, minChars = 36)))
        assertTrue(passes(Check(field = CheckField.BODY, maxChars = 35)))
        assertFalse(passes(Check(field = CheckField.BODY, maxChars = 34)))
        assertTrue(
            passes(
                Check(field = CheckField.BODY, maxChars = 2),
                body = "\uD83D\uDE00\uD83D\uDE00"
            )
        )
        assertFalse(
            passes(
                Check(field = CheckField.BODY, minChars = 3),
                body = "\uD83D\uDE00\uD83D\uDE00"
            )
        )
    }

    @Test
    fun `checks read excerpt url and a page value and missing value is empty`() {
        val page = ExtractionSource.ofPage(
            """<html><head><meta property="og:title" content="Harbour reopens"></head></html>"""
        )
        val value = Value.One(Extractor(meta = "og:title"))
        assertTrue(passes(Check(value = value, equals = "Harbour reopens"), source = page))
        assertFalse(passes(Check(value = value, notEquals = "Harbour reopens"), source = page))
        assertTrue(passes(Check(field = CheckField.EXCERPT, contains = "short")))
        assertTrue(passes(Check(field = CheckField.URL, contains = "/news/42/")))
        assertFalse(
            passes(
                Check(value = Value.One(Extractor(meta = "missing")), minChars = 1),
                source = page
            )
        )
    }

    @Test
    fun `checks read a json value on a json source`() {
        val source = ExtractionSource.ofJson(
            Json.parseToJsonElement("""{"type":"article","meta":{"format":"long"}}""")
        )
        assertTrue(
            passes(
                Check(
                    value = Value.One(Extractor(json = "type")),
                    notEquals = "advert"
                ),
                source = source
            )
        )
        assertFalse(
            passes(
                Check(
                    value = Value.One(Extractor(json = "meta.format")),
                    equals = "short"
                ),
                source = source
            )
        )
    }

    @Test
    fun `shared checks report the first failed reason and count card code points`() {
        val checks = listOf(
            Check(field = CheckField.TITLE, minChars = 6),
            Check(field = CheckField.BODY, notContains = "bad")
        )
        assertEquals(
            "check:title:min_chars",
            CheckRules.rejection(checks, "short", url, null, "good body", null)
        )
        assertEquals(
            "check:body:not_contains",
            CheckRules.rejection(checks, "long title", url, null, "bad body", null)
        )
        val emoji = "\uD83D\uDE00\uD83D\uDE00"
        assertEquals(
            "check:title:min_chars",
            CardRules.rejection(
                listOf(Check(field = CheckField.TITLE, minChars = 3)),
                emoji,
                null,
                null,
                url,
                null
            )
        )
        assertEquals(
            null,
            CardRules.rejection(
                listOf(Check(field = CheckField.TITLE, minChars = 2)),
                emoji,
                null,
                null,
                url,
                null
            )
        )
        assertEquals(
            "check:title:not_contains",
            CardRules.rejection(
                listOf(Check(field = CheckField.TITLE, notContains = "harbour")),
                "Harbour",
                null,
                null,
                url,
                null
            )
        )
    }
}
