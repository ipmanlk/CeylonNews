package xyz.navinda.ceylonnews.data.mapper

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.network.dto.ArticleDto
import xyz.navinda.ceylonnews.data.network.dto.ImageDto
import xyz.navinda.ceylonnews.data.network.dto.SourceRefDto

class ArticleMapperTest {
    private fun dto(
        ingestedAt: String = "2026-09-13T04:35:12Z",
        language: String = "si"
    ) = ArticleDto(
        id = "231446",
        source = SourceRefDto(id = "mawrata", name = "Mawrata"),
        title = "A title",
        url = "https://example.test/story",
        language = language,
        ingestedAt = ingestedAt,
        excerpt = "An excerpt",
        image = ImageDto(url = "https://example.test/image.jpg", width = 1200, height = 630)
    )

    @Test
    fun `an RFC 3339 timestamp becomes epoch millis`() {
        val entity = dto().toEntity(fetchedAt = 100L)!!

        assertEquals(Instant.parse("2026-09-13T04:35:12Z").toEpochMilli(), entity.ingestedAt)
        assertEquals("si", entity.language)
        assertEquals(1200, entity.imageWidth)
        assertEquals(100L, entity.fetchedAt)
    }

    @Test
    fun `an unknown language falls back to the raw code`() {
        val entity = dto(language = "de").toEntity(fetchedAt = 1L)!!

        assertEquals("de", entity.language)
        assertEquals(Language.Unknown, entity.toSummary().language)
    }

    @Test
    fun `a malformed timestamp drops the item instead of defaulting to now`() {
        assertNull(dto(ingestedAt = "yesterday").toEntity(fetchedAt = 1L))
    }

    @Test
    fun `a summary keeps the image dimensions for layout`() {
        val summary = dto().toEntity(fetchedAt = 1L)!!.toSummary()

        assertEquals("Mawrata", summary.sourceName)
        assertEquals(1200, summary.imageWidth)
        assertEquals(630, summary.imageHeight)
    }
}
