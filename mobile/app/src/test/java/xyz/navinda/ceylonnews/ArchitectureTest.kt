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
}
