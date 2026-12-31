package xyz.navinda.ceylonnews.sources

import java.io.File
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import xyz.navinda.ceylonnews.sources.recipe.AuthoringException
import xyz.navinda.ceylonnews.sources.recipe.RecipeAuthoring
import xyz.navinda.ceylonnews.sources.recipe.SharedTables

/** Writes the finished recipes, word tables and shared tables the app tests read. */
internal object TestFixtures {
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        explicitNulls = false
        encodeDefaults = true
    }

    fun write(sourcesDirectory: File, resourcesDirectory: File) {
        val authoring = RecipeAuthoring(sourcesDirectory)
        val refs = authoring.pipelines()
        val sharedTables = SharedTables(sourcesDirectory).tables()
        val recipesDirectory = resourcesDirectory.resolve("recipes")
        val wordsDirectory = resourcesDirectory.resolve("words")
        val tablesDirectory = resourcesDirectory.resolve("tables")
        for (directory in listOf(recipesDirectory, wordsDirectory, tablesDirectory)) {
            directory.deleteRecursively()
            directory.mkdirs()
        }
        for (ref in refs) {
            val recipe = authoring.build(ref.publisherId, ref.language).recipe
            write(
                File(recipesDirectory, "${ref.id.replace('/', '-')}.json"),
                json.encodeToString(JsonElement.serializer(), recipe) + "\n"
            )
        }
        write(File(recipesDirectory, "index.txt"), refs.joinToString("\n") { it.id } + "\n")
        for (language in LANGUAGES) {
            copy(
                sourcesDirectory.resolve("shared/words/$language.json"),
                wordsDirectory.resolve("$language.json")
            )
        }
        copy(
            sourcesDirectory.resolve("shared/defaults.json"),
            resourcesDirectory.resolve("defaults.json")
        )
        for (table in sharedTables) {
            write(
                File(tablesDirectory, "${table.key}.json"),
                json.encodeToString(JsonElement.serializer(), table.fixture) + "\n"
            )
        }
    }

    private fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        file.writeText(text, Charsets.UTF_8)
    }

    private fun copy(source: File, target: File) {
        if (!source.isFile) {
            throw AuthoringException("file not found: ${source.path}")
        }
        target.parentFile?.mkdirs()
        source.copyTo(target, overwrite = true)
    }

    private val LANGUAGES = listOf("en", "si", "ta")
}
