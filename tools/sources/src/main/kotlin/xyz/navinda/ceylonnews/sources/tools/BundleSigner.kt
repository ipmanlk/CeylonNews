package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.PrintStream

/**
 * Signs bundle content into a staging directory. A release never reads the private
 * key itself: the existing Gradle signing task does that.
 */
internal interface BundleSigner {
    /** Builds and signs the current authoring files as a new version. */
    fun sign(version: Int, publishedAt: String, directory: File): Boolean

    /** Signs exact bundle bytes, for publishing earlier content under a new version. */
    fun signBytes(bytes: ByteArray, directory: File): Boolean
}

/** Runs the Gradle tasks that build and sign a staged bundle. */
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
        return runSigning(command, "build and sign version $version", directory)
    }

    override fun signBytes(bytes: ByteArray, directory: File): Boolean {
        directory.mkdirs()
        val bundleFile = directory.resolve("bundle.json")
        bundleFile.writeBytes(bytes)
        val command = gradle.split(Regex("\\s+")) + listOf(
            ":tools:sources:signRecipeBundleFile",
            "-PsourceSignFile=${bundleFile.absolutePath}",
            "-PsourceDistDirectory=${directory.absolutePath}"
        )
        return runSigning(command, "sign the given bundle content", directory)
    }

    private fun runSigning(command: List<String>, what: String, directory: File): Boolean {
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
        out.println("Signed $what with the Gradle signing task.")
        return true
    }
}
