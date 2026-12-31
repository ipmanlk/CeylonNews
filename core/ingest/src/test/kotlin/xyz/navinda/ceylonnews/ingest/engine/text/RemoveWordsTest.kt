package xyz.navinda.ceylonnews.ingest.engine.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoveWordsTest {
    @Test
    fun `identifier parts split at name boundaries`() {
        assertEquals(listOf("ad", "box"), RemoveWords.identifierParts("AD-box"))
        assertEquals(listOf("print", "btn"), RemoveWords.identifierParts("printBTN"))
        assertEquals(listOf("html", "print"), RemoveWords.identifierParts("HTMLPrint"))
        assertEquals(listOf("mp3", "player"), RemoveWords.identifierParts("mp3Player"))
        assertEquals(listOf("print", "button"), RemoveWords.identifierParts("print_button"))
        assertEquals(listOf("blueprint"), RemoveWords.identifierParts("blueprint"))
        assertEquals(listOf("ad", "box"), RemoveWords.identifierParts("AD_box"))
    }

    @Test
    fun `a letter inside a capital run is not a whole word`() {
        val html = """
            <div class="AD-box">Buy now</div>
            <div class="HTMLPrint">Print this page</div>
            <p>Useful reporting with enough detail for readers.</p>
        """.trimIndent()
        val result = BodyCleaner.clean(
            html,
            TestWords.plain(removeWords = listOf("a", "h", "p")),
            TestWords.ENGLISH
        )
        assertTrue(result.text.contains("Buy now"))
        assertTrue(result.text.contains("Print this page"))
        assertTrue(result.text.contains("Useful reporting"))
    }
}
