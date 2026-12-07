package xyz.navinda.ceylonnews

import com.lemonappdev.konsist.api.Konsist
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The module boundaries the design relies on. A boundary is only real when a
 * test fails the moment an import crosses it.
 */
class ArchitectureTest {
    private val scope = Konsist.scopeFromProject()

    @Test
    fun `design system does not import data or app packages`() {
        val forbidden = listOf(
            "xyz.navinda.ceylonnews.data",
            "xyz.navinda.ceylonnews.ui"
        )
        val offending = scope.files
            .filter { it.path.contains("/core/designsystem/") }
            .flatMap { file ->
                file.imports
                    .filter { import -> forbidden.any { import.name.startsWith(it) } }
                    .map { import -> "${file.path} -> ${import.name}" }
            }

        assertTrue("design system crossed a module boundary: $offending", offending.isEmpty())
    }

    @Test
    fun `data layer does not import Compose`() {
        val offending = scope.files
            .filter { it.path.contains("/core/data/") }
            .flatMap { file ->
                file.imports
                    .filter { import -> import.name.startsWith("androidx.compose") }
                    .map { import -> "${file.path} -> ${import.name}" }
            }

        assertTrue("data layer imported Compose: $offending", offending.isEmpty())
    }

    @Test
    fun `ingest core does not import Android APIs`() {
        val offending = scope.files
            .filter { it.path.contains("/core/ingest/") }
            .flatMap { file ->
                file.imports
                    .filter { import -> import.name.startsWith("android.") }
                    .map { import -> "${file.path} -> ${import.name}" }
            }

        assertTrue("ingest core imported Android: $offending", offending.isEmpty())
    }

    @Test
    fun `only the renderer and publisher embed player import android webkit`() {
        val permitted = listOf(
            "/platform/browser/",
            "/ui/article/ProviderEmbedPlayer.kt"
        )
        val offending = scope.files
            .flatMap { file ->
                file.imports
                    .filter { import -> import.name.startsWith("android.webkit") }
                    .filterNot { permitted.any { path -> file.path.contains(path) } }
                    .map { import -> "${file.path} -> ${import.name}" }
            }

        assertTrue("android.webkit escaped the renderer: $offending", offending.isEmpty())
    }

    @Test
    fun `app main does not reach into the database package or Room`() {
        val offending = scope.files
            .filter { it.path.contains("/app/src/main/") }
            .flatMap { file ->
                file.imports
                    .filter { import ->
                        import.name.startsWith("xyz.navinda.ceylonnews.data.db") ||
                            import.name.startsWith("androidx.room3")
                    }
                    .map { import -> "${file.path} -> ${import.name}" }
            }

        assertTrue("app main crossed the database boundary: $offending", offending.isEmpty())
    }

    @Test
    fun `feature packages only depend on shared ui`() {
        val features = listOf(
            "article",
            "history",
            "home",
            "language",
            "licenses",
            "saved",
            "search",
            "settings",
            "source"
        )
        val offending = scope.files
            .filter { it.path.contains("/app/src/main/") }
            .flatMap { file ->
                val feature = features.firstOrNull { file.path.contains("/ui/$it/") }
                if (feature == null) return@flatMap emptyList()
                file.imports
                    .filter { import -> import.name.startsWith("xyz.navinda.ceylonnews.ui.") }
                    .filterNot { import ->
                        import.name.startsWith("xyz.navinda.ceylonnews.ui.common") ||
                            import.name.startsWith("xyz.navinda.ceylonnews.ui.$feature.")
                    }
                    .map { import -> "${file.path} -> ${import.name}" }
            }

        assertTrue("feature packages imported each other: $offending", offending.isEmpty())
    }
}
