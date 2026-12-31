package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.PrintStream
import kotlinx.serialization.encodeToString
import xyz.navinda.ceylonnews.ingest.recipe.Bundle
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson
import xyz.navinda.ceylonnews.sources.BundleValidation

/** The exact content of an earlier release, ready to be signed as the next version. */
internal data class Republish(val bytes: ByteArray, val pipelineIds: Set<String>)

/**
 * Turns the content of an earlier release into the next version. The file must be
 * an unchanged bundle from the publish log, and the result runs the same content
 * checks as a freshly built bundle before it is signed.
 */
internal fun prepareRepublish(
    sources: File,
    out: PrintStream,
    path: String,
    log: List<PublishEntry>,
    next: Int,
    publishedAt: String,
    publishedVersion: Int?
): Republish? {
    val file = File(path)
    if (!file.isFile) {
        out.println("FAIL release: the file to republish was not found: $path")
        return null
    }
    val bytes = file.readBytes()
    if (bytes.size > 2 * 1024 * 1024) {
        out.println("FAIL release: the file to republish is larger than 2 MB")
        return null
    }
    val digest = sha256(bytes)
    val bundle = try {
        RecipeJson.format.decodeFromString(
            Bundle.serializer(),
            bytes.toString(Charsets.UTF_8)
        )
    } catch (error: Exception) {
        if (log.none { it.sha256 == digest }) {
            out.println(
                "FAIL release: that file does not match any published checksum; " +
                    "use the bundle.json from that release unchanged"
            )
        } else {
            out.println(
                "FAIL release: the file to republish is not a bundle: ${error.message}"
            )
        }
        return null
    }
    val entry = log.firstOrNull { it.version == bundle.version }
    if (entry == null) {
        out.println(
            "FAIL release: version ${bundle.version} of that file is not in the " +
                "publish log; only content from an earlier release can be republished"
        )
        return null
    }
    if (entry.sha256 != digest) {
        out.println(
            "FAIL release: that file does not match the published checksum for " +
                "version ${bundle.version}; use the bundle.json from that release unchanged"
        )
        return null
    }
    if (publishedVersion != null && bundle.version >= publishedVersion) {
        out.println(
            "FAIL release: that file is version ${bundle.version}, not older than " +
                "the published version $publishedVersion. To publish the current " +
                "content again, use --force."
        )
        return null
    }
    val updated = bundle.copy(version = next, publishedAt = publishedAt)
    val text = RecipeJson.format.encodeToString(Bundle.serializer(), updated) + "\n"
    val problems = BundleValidation(sources).bundleProblems(text)
    if (problems.isNotEmpty()) {
        out.println("FAIL release: the content to republish has ${problems.size} problem(s):")
        problems.take(10).forEach { out.println("  $it") }
        return null
    }
    out.println(
        "Republishing the content of version ${bundle.version} as version $next."
    )
    return Republish(text.toByteArray(Charsets.UTF_8), bundle.pipelines.map { it.id }.toSet())
}
