package xyz.navinda.ceylonnews.data.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class RecommendedSourcesTest {
    @Test
    fun `parses string ids and ignores unusable entries`() {
        val table = Json.parseToJsonElement(
            """{"en":["one"," two ","",7,null,"one"],"si":[],"bad":false}"""
        ).jsonObject

        assertEquals(
            mapOf("en" to setOf("one", "two")),
            RecommendedSources.from(table).byLanguage
        )
    }

    @Test
    fun `missing and malformed tables have no recommendations`() {
        assertEquals(RecommendedSources.None, RecommendedSources.from(null))
        assertEquals(
            RecommendedSources.None,
            RecommendedSources.from(Json.parseToJsonElement("""{"en":[]}""").jsonObject)
        )
    }
}
