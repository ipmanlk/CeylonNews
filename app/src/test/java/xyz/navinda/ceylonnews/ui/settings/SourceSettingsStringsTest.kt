package xyz.navinda.ceylonnews.ui.settings

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** The source section's text is the same set of keys in English, Sinhala and Tamil. */
class SourceSettingsStringsTest {
    @Test
    fun `every new source setting string exists in all three languages`() {
        val missing = NEW_KEYS.filterNot { key -> languageFiles.all { key in names(it) } }

        assertTrue("missing translations: $missing", missing.isEmpty())
    }

    private fun names(file: File): Set<String> {
        val xml = file.readText()
        return NAMES.findAll(xml).mapTo(mutableSetOf()) { it.groupValues[1] }
    }

    private fun resourceRoot(): File = listOf(
        File("src/main/res"),
        File("app/src/main/res")
    ).first { it.isDirectory }

    private val languageFiles: List<File> by lazy {
        listOf("values", "values-si", "values-ta")
            .map { resourceRoot().resolve("$it/strings.xml") }
    }

    private companion object {
        val NAMES = Regex("<(?:string|plurals) name=\"([^\"]+)\"")

        val NEW_KEYS = listOf(
            "settings_source_bundle",
            "settings_bundle_version",
            "settings_bundle_packaged_version",
            "settings_bundle_downloaded_version",
            "settings_last_checked",
            "settings_last_updated",
            "settings_last_error",
            "settings_never",
            "settings_no_error",
            "settings_check_now",
            "settings_checking",
            "settings_check_now_current",
            "settings_check_now_updated",
            "settings_source_health",
            "settings_source_health_note",
            "settings_source_health_empty",
            "source_health_healthy",
            "source_health_stale",
            "source_health_failing",
            "source_health_paused",
            "source_health_needs_app_open",
            "source_health_needs_update"
        )
    }
}
