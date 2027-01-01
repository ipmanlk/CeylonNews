package xyz.navinda.ceylonnews.data.settings

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app's short lists only name pipelines the packaged bundle carries. */
class RecommendedSourcesTest {
    @Test
    fun `every recommended id exists with its language in the packaged bundle`() {
        val bundle = Json.Default.parseToJsonElement(bundleFile().readText()).jsonObject
        val byLanguage = bundle.getValue("pipelines").jsonArray
            .map { it.jsonObject }
            .groupBy(
                keySelector = { it.getValue("language").jsonPrimitive.content },
                valueTransform = {
                    it.getValue("source").jsonObject.getValue("id").jsonPrimitive.content
                }
            )

        for (language in RecommendedSources.languages()) {
            val available = byLanguage[language].orEmpty().toSet()
            val missing = RecommendedSources.idsFor(language) - available
            assertTrue(
                "missing $language recommended sources: $missing",
                missing.isEmpty()
            )
        }
    }

    private fun bundleFile(): File {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val candidate = File(directory, "sources/dist/bundle.json")
            if (candidate.isFile) return candidate
            directory = directory.parentFile
        }
        error("The packaged source bundle was not found")
    }
}
