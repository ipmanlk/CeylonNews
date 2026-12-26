package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import xyz.navinda.ceylonnews.ingest.recipe.Bundle
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson
import xyz.navinda.ceylonnews.sources.BundleBuild

/** The current bundle, the baseline it was compared with, and the outputs that moved. */
internal data class DiffAnalysis(
    val current: Bundle,
    val baseline: Bundle,
    val changes: List<OutputChange>
)

/** Compares every pipeline's recipe hashes with the last published bundle. */
internal class DiffCommand(
    private val sourcesDirectory: File,
    private val rootDirectory: File,
    private val out: PrintStream = System.out
) {
    internal data class Output(
        val card: String,
        val latest: String,
        val history: String,
        val article: String
    ) {
        val fields: List<String>
            get() = listOf("card", "latest", "history", "article")

        fun valueOf(field: String): String = when (field) {
            "card" -> card
            "latest" -> latest
            "history" -> history
            else -> article
        }
    }

    fun run(): Boolean {
        val analysis = analyze() ?: return false
        report(analysis)
        return true
    }

    fun analyze(): DiffAnalysis? {
        val current = try {
            build(sourcesDirectory)
        } catch (error: Exception) {
            out.println("Cannot build the current sources: ${error.message}")
            return null
        }
        val published = sourcesDirectory.resolve("dist/bundle.json")
        val baseline = if (published.isFile) {
            out.println("Baseline: ${published.path}")
            readBundle(published)
        } else {
            out.println("No published bundle; baseline: the sources directory in git HEAD")
            buildAtHead()
        } ?: return null
        return DiffAnalysis(current, baseline, outputChanges(current, baseline))
    }

    fun report(analysis: DiffAnalysis) = printDiff(analysis, out)

    private fun build(directory: File): Bundle =
        BundleBuild(directory).build(1, KEY_ID, "1970-01-01T00:00:00Z").bundle

    private fun readBundle(file: File): Bundle =
        RecipeJson.format.decodeFromString(Bundle.serializer(), file.readText(Charsets.UTF_8))

    private fun buildAtHead(): Bundle? {
        val archive = Files.createTempFile("ceylonnews-sources", ".tar").toFile()
        val directory = Files.createTempDirectory("ceylonnews-sources").toFile()
        return try {
            val archiveRun = ProcessBuilder(
                "git",
                "-C",
                rootDirectory.absolutePath,
                "archive",
                "--format=tar",
                "--output=${archive.absolutePath}",
                "HEAD",
                "sources"
            ).redirectErrorStream(true).start()
            val archiveText = archiveRun.inputStream.bufferedReader().readText()
            val archiveCode = archiveRun.waitFor()
            if (archiveCode != 0) {
                out.println("Cannot read sources from git HEAD: ${archiveText.trim()}")
                return null
            }
            val extract = ProcessBuilder(
                "tar",
                "-xf",
                archive.absolutePath,
                "-C",
                directory.absolutePath
            ).redirectErrorStream(true).start()
            val extractText = extract.inputStream.bufferedReader().readText()
            if (extract.waitFor() != 0) {
                out.println("Cannot extract sources from git HEAD: ${extractText.trim()}")
                return null
            }
            build(directory.resolve("sources"))
        } catch (error: Exception) {
            out.println("Cannot read sources from git HEAD: ${error.message}")
            null
        } finally {
            archive.delete()
            directory.deleteRecursively()
        }
    }

    private companion object {
        const val KEY_ID = "ceylonnews-sources-prod-ml-dsa-65-v1"
    }
}

internal data class OutputChange(
    val id: String,
    val fields: List<String> = emptyList(),
    val added: Boolean = false,
    val removed: Boolean = false
)

/** Every pipeline whose recipe hashes differ, with the fields that moved. */
internal fun outputChanges(current: Bundle, baseline: Bundle): List<OutputChange> {
    val before = outputsOf(baseline)
    val after = outputsOf(current)
    return (before.keys + after.keys).sorted().mapNotNull { id ->
        val old = before[id]
        val new = after[id]
        when {
            old == null -> OutputChange(id, added = true)

            new == null -> OutputChange(id, removed = true)

            old != new -> OutputChange(
                id,
                old.fields.filter { old.valueOf(it) != new.valueOf(it) }
            )

            else -> null
        }
    }
}

private fun outputsOf(bundle: Bundle): Map<String, DiffCommand.Output> =
    bundle.pipelines.associate { pipeline ->
        val hashes = pipeline.recipes.first().hashes
        pipeline.id to
            DiffCommand.Output(hashes.card, hashes.latest, hashes.history, hashes.article)
    }

/** Prints the changes in a diff analysis the same way for every command. */
internal fun printDiff(analysis: DiffAnalysis, out: PrintStream) {
    analysis.changes.forEach { change ->
        when {
            change.added -> out.println("${change.id}  new pipeline")
            change.removed -> out.println("${change.id}  removed pipeline")
            else -> out.println("${change.id}  changed: ${change.fields.joinToString(", ")}")
        }
    }
    val count =
        (outputsOf(analysis.current).keys + outputsOf(analysis.baseline).keys).size
    out.println()
    out.println(
        "$count pipelines; ${analysis.changes.size} changed, " +
            "${count - analysis.changes.size} unchanged"
    )
}
