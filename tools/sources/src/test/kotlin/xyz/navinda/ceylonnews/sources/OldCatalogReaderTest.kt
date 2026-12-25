package xyz.navinda.ceylonnews.sources

import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.config.SourceConfig

class OldCatalogReaderTest {
    private val directory = File(requireNotNull(System.getProperty("authoringSourcesDirectory")))

    @Test
    fun `old reader on the sources directory picks only old source configs`() {
        val schema = SourceCatalogSchema(directory)
        val picked = SourcesTool.sourceConfigFiles(directory)
        assertTrue("the sources directory holds old source configs", picked.isNotEmpty())
        val sources = picked.map { file ->
            runCatching {
                Json.decodeFromString(SourceConfig.serializer(), schema.sourceConfigJson(file))
            }.getOrElse { throw AssertionError("${file.name} is not an old source config", it) }
        }
        assertEquals(picked.map { it.nameWithoutExtension }.toSet(), sources.map { it.id }.toSet())

        val jsonNames = directory.listFiles { file -> file.extension == "json" }
            ?.map(File::getName)
            .orEmpty()
            .toSet()
        assertTrue((jsonNames intersect LAYOUT_FILES).isNotEmpty())
        assertEquals(
            "every top-level JSON file outside the layered layout is read",
            jsonNames - LAYOUT_FILES,
            picked.map(File::getName).toSet()
        )
    }

    private companion object {
        /** Top-level JSON files that belong to the layered recipe layout. */
        val LAYOUT_FILES = setOf(
            "bundle.json",
            "settings.json",
            "retired.json",
            "engine-levels.json",
            "published.json"
        )
    }
}
