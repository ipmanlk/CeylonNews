package xyz.navinda.ceylonnews.ingest.recipe

import org.junit.Assert.assertEquals
import org.junit.Test

/** An override replaces what it names and keeps every value it leaves out. */
class RecipeOverrideTest {
    @Test
    fun `a quality override keeps the base's other values`() {
        val base = Quality(minChars = 300, maxLinkShare = 0.9, needsSentence = false)

        val merged = base.mergeOverride(QualityOverride(minChars = 1))

        assertEquals(1, merged.minChars)
        assertEquals(60, merged.minCharsSelected)
        assertEquals(0.9, merged.maxLinkShare, 0.0)
        assertEquals(false, merged.needsSentence)
    }

    @Test
    fun `a quality override merges its phrase rule by key`() {
        val base = Quality(maxPhrases = MaxPhrases(list = "promo", max = 3))

        val merged = base.mergeOverride(
            QualityOverride(maxPhrases = MaxPhrasesOverride(max = 0))
        )

        assertEquals(MaxPhrases(list = "promo", max = 0), merged.maxPhrases)
    }

    @Test
    fun `a clean override replaces lists and merges tidy by key`() {
        val base = Clean(
            remove = listOf("old"),
            removeWords = listOf("advert"),
            tidy = Tidy(legalFooter = false)
        )

        val merged = base.mergeOverride(
            CleanOverride(remove = listOf("new"), tidy = TidyOverride(repeatedTitle = true))
        )

        assertEquals(listOf("new"), merged.remove)
        assertEquals(listOf("advert"), merged.removeWords)
        assertEquals(true, merged.tidy.repeatedTitle)
        assertEquals(false, merged.tidy.legalFooter)
        assertEquals(true, merged.tidy.sectionLabel)
    }

    @Test
    fun `a browser override keeps the recipe's other settings`() {
        val base = Browser(quietMs = 5_000, allowScripts = listOf("tag.js"), scroll = true)

        val merged = base.mergeOverride(BrowserOverride(capture = BrowserCapture.TEXT))

        assertEquals(5_000, merged.quietMs)
        assertEquals(true, merged.scroll)
        assertEquals(listOf("tag.js"), merged.allowScripts)
        assertEquals(BrowserCapture.TEXT, merged.capture)
    }

    @Test
    fun `a browser override replaces a list whole`() {
        val base = Browser(allowScripts = listOf("tag.js"))

        val merged = base.mergeOverride(BrowserOverride(allowScripts = listOf("other.js")))

        assertEquals(listOf("other.js"), merged.allowScripts)
    }

    @Test
    fun `a request header replaces one and a null removes one`() {
        val site = HeaderValues(mapOf("A" to "1", "B" to "2"))

        val merged = site.mergeOverride(HeaderValues(mapOf("B" to "3", "C" to null)))

        assertEquals(HeaderValues(mapOf("A" to "1", "B" to "3")), merged)
        assertEquals(null, merged?.values?.get("C"))
        assertEquals(site, site.mergeOverride(null))
    }

    @Test
    fun `an article entry's quality sits over the article's`() {
        val article = Article(quality = Quality(minChars = 500, maxLinkShare = 0.9))
        val entry = ArticleSource(
            kind = ArticleAs.PAGE,
            quality = QualityOverride(minChars = 1)
        )

        val merged = article.quality.mergeOverride(entry.quality)

        assertEquals(1, merged.minChars)
        assertEquals(0.9, merged.maxLinkShare, 0.0)
    }
}
