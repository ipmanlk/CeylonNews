package xyz.navinda.ceylonnews.ui.source

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.Language

/** Browsing a source must request one of the languages the publisher carries. */
class SourceLanguageTest {
    @Test
    fun `stored language is kept when the source supports it`() {
        assertEquals(
            Language.En,
            supportedSourceLanguage(Language.En, listOf("si", "en", "ta"))
        )
    }

    @Test
    fun `a source without the stored language falls back to its first one`() {
        assertEquals(
            Language.Ta,
            supportedSourceLanguage(Language.En, listOf("ta"))
        )
    }

    @Test
    fun `unknown codes are ignored`() {
        assertEquals(
            Language.Si,
            supportedSourceLanguage(Language.En, listOf("", "xx", "si"))
        )
    }

    @Test
    fun `an unknown source keeps the stored language`() {
        assertEquals(
            Language.En,
            supportedSourceLanguage(Language.En, emptyList())
        )
    }

    @Test
    fun `a search result language wins when the source supports it`() {
        assertEquals(
            Language.Ta,
            sourceLanguageFor(
                stored = Language.En,
                requested = Language.Ta,
                supportedCodes = listOf("si", "en", "ta")
            )
        )
    }

    @Test
    fun `a missing result language falls back to the publisher language`() {
        assertEquals(
            Language.Si,
            sourceLanguageFor(
                stored = Language.En,
                requested = Language.Ta,
                supportedCodes = listOf("si")
            )
        )
    }

    @Test
    fun `an unknown requested language keeps the stored one`() {
        assertEquals(
            Language.En,
            sourceLanguageFor(
                stored = Language.En,
                requested = Language.Unknown,
                supportedCodes = listOf("si", "en")
            )
        )
    }
}
