package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.PrintStream

/**
 * Signs the bundle written in a staging directory. A release never reads the private
 * key itself: the existing Gradle signing task does that.
 */
internal fun interface BundleSigner {
    fun sign(version: Int, publishedAt: String, directory: File): Boolean
}

/** Runs the Gradle task that builds and signs the staged bundle. */
internal class GradleBundleSigner(
    private val root: File,
    private val out: PrintStream = System.out,
    private val gradle: String = System.getenv("SOURCES_GRADLE")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: "./gradlew --console=plain -q"
) : BundleSigner {
    override fun sign(version: Int, publishedAt: String, directory: File): Boolean {
        val command = gradle.split(Regex("\\s+")) + listOf(
            ":tools:sources:publishRecipeBundle",
            "-PsourceVersion=$version",
            "-PsourcePublishedAt=$publishedAt",
            "-PsourceDistDirectory=${directory.absolutePath}"
        )
        val process = ProcessBuilder(command)
            .directory(root)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        if (exit != 0) {
            out.println(output.trim())
            out.println("The Gradle signing task failed with exit $exit.")
            return false
        }
        if (!directory.resolve("bundle.sig").isFile) {
            out.println("The Gradle signing task did not write bundle.sig.")
            return false
        }
        out.println("Signed version $version with the Gradle signing task.")
        return true
    }
}
