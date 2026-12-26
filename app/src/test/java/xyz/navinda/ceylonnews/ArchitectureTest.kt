package xyz.navinda.ceylonnews

import com.lemonappdev.konsist.api.Konsist
import java.io.File
import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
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
    fun `ingest core does not import Android or AndroidX APIs`() {
        val offending = scope.files
            .filter { it.path.contains("/core/ingest/") }
            .flatMap { file ->
                file.imports
                    .filter { import ->
                        import.name.startsWith("android.") ||
                            import.name.startsWith("androidx.")
                    }
                    .map { import -> "${file.path} -> ${import.name}" }
            }

        assertTrue("ingest core imported Android or AndroidX: $offending", offending.isEmpty())
    }

    @Test
    fun `timeline uses only recipe and the shared engine contracts`() {
        val allowedEngine = setOf(
            "xyz.navinda.ceylonnews.ingest.engine.ArticleKey",
            "xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind",
            "xyz.navinda.ceylonnews.ingest.engine.FailureKind",
            "xyz.navinda.ceylonnews.ingest.engine.Item",
            "xyz.navinda.ceylonnews.ingest.engine.ListResult",
            "xyz.navinda.ceylonnews.ingest.engine.TimePrecision"
        )
        val offending = scope.files
            .filter {
                it.path.contains(
                    "/core/ingest/src/main/kotlin/xyz/navinda/ceylonnews/ingest/timeline/"
                )
            }
            .flatMap { file ->
                file.imports
                    .filter { import ->
                        val name = import.name
                        name.startsWith("xyz.navinda.ceylonnews.ingest.") &&
                            !name.startsWith("xyz.navinda.ceylonnews.ingest.recipe.") &&
                            !name.startsWith("xyz.navinda.ceylonnews.ingest.timeline.") &&
                            name !in allowedEngine
                    }
                    .map { import -> "${file.path} -> ${import.name}" }
            }

        assertTrue("timeline crossed its ingest boundary: $offending", offending.isEmpty())
    }

    @Test
    fun `view models never call the engine, fetcher or DAOs`() {
        val forbidden = listOf(
            "xyz.navinda.ceylonnews.ingest.engine",
            "xyz.navinda.ceylonnews.ingest.net",
            "xyz.navinda.ceylonnews.ingest.http",
            "xyz.navinda.ceylonnews.data.store",
            "xyz.navinda.ceylonnews.data.db",
            "xyz.navinda.ceylonnews.data.catalog",
            "androidx.room"
        )
        val offending = scope.files
            .filter { file ->
                file.path.contains("/app/src/main/") &&
                    file.path.substringAfterLast('/').endsWith("ViewModel.kt")
            }
            .flatMap { file ->
                file.imports
                    .filter { import -> forbidden.any { import.name.startsWith(it) } }
                    .map { import -> "${file.path} -> ${import.name}" }
            }

        assertTrue(
            "a view model reached the engine or data stores: $offending",
            offending.isEmpty()
        )
    }

    @Test
    fun `new ingest packages hold no publisher names or Sinhala or Tamil text`() {
        val markers = listOf(
            "/ingest/recipe/",
            "/ingest/engine/",
            "/ingest/net/",
            "/ingest/timeline/"
        )
        val files = scope.files.filter { file ->
            file.path.contains("/core/ingest/src/main/kotlin/xyz/navinda/ceylonnews/ingest/") &&
                markers.any { file.path.contains(it) }
        }
        assertTrue("no new ingest source files were found", files.isNotEmpty())
        val tokens = publisherTokens()
        assertTrue("no publisher tokens were read", tokens.isNotEmpty())
        val patterns = tokens.associateWith { token ->
            Regex("(?i)(?<![a-z0-9-])${Regex.escape(token)}(?![a-z0-9-])")
        }
        val scripts = Regex("[\u0D80-\u0DFF\u0B80-\u0BFF]")
        val offending = files.flatMap { file ->
            val text = file.text
            val names = patterns.mapNotNull { (token, pattern) ->
                if (pattern.containsMatchIn(text)) "${file.path} -> $token" else null
            }
            val script = if (scripts.containsMatchIn(text)) {
                listOf("${file.path} -> Sinhala or Tamil text")
            } else {
                emptyList()
            }
            names + script
        }

        assertTrue(
            "new ingest packages named a publisher or held Sinhala or Tamil text: $offending",
            offending.isEmpty()
        )
    }

    @Test
    fun `new ingest and data packages import no old packages`() {
        val newPackages =
            listOf("/ingest/recipe/", "/ingest/engine/", "/ingest/net/", "/ingest/timeline/") +
                listOf(
                    "catalog",
                    "store",
                    "feed",
                    "fetch",
                    "article",
                    "library",
                    "health",
                    "diagnostics",
                    "alerts"
                ).map { "/data/$it/" }
        val oldPackages = listOf(
            "xyz.navinda.ceylonnews.data.db",
            "xyz.navinda.ceylonnews.data.repository",
            "xyz.navinda.ceylonnews.data.source",
            "xyz.navinda.ceylonnews.ingest.clean",
            "xyz.navinda.ceylonnews.ingest.config",
            "xyz.navinda.ceylonnews.ingest.discovery",
            "xyz.navinda.ceylonnews.ingest.extraction",
            "xyz.navinda.ceylonnews.ingest.http",
            "xyz.navinda.ceylonnews.ingest.image",
            "xyz.navinda.ceylonnews.ingest.policy",
            "xyz.navinda.ceylonnews.ingest.time"
        )
        val offending = scope.files
            .filter { file ->
                (file.path.contains("/core/ingest/") || file.path.contains("/core/data/")) &&
                    newPackages.any { file.path.contains(it) }
            }
            .flatMap { file ->
                file.imports
                    .filter { import ->
                        oldPackages.any { old ->
                            import.name == old || import.name.startsWith("$old.")
                        }
                    }
                    .map { import -> "${file.path} -> ${import.name}" }
            }

        assertTrue("new packages imported old packages: $offending", offending.isEmpty())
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

    private fun publisherTokens(): Set<String> {
        val directory = File(requireNotNull(System.getProperty("publisherSourcesDirectory")))
        val files = directory.listFiles { file -> file.isFile && file.extension == "json" }
            ?.sortedBy(File::getName)
            .orEmpty()
        val tokens = linkedSetOf<String>()
        for (file in files) {
            val root = Json.parseToJsonElement(file.readText()).jsonObject
            addText(root["id"], tokens)
            addText(root["name"], tokens)
            val homepage = (root["homepage"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            val host = runCatching { URI(homepage).host }.getOrNull()?.lowercase()
            if (!host.isNullOrBlank()) {
                tokens += host
                if (host.startsWith("www.")) tokens += host.removePrefix("www.")
            }
            val domains = (root["site"] as? JsonObject)?.get("domains") as? JsonArray
            domains?.forEach { value -> addText(value, tokens) }
        }
        return tokens
    }

    private fun addText(
        value: kotlinx.serialization.json.JsonElement?,
        tokens: MutableSet<String>
    ) {
        val text = (value as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.trim()
        if (!text.isNullOrEmpty()) tokens += text
    }
}
