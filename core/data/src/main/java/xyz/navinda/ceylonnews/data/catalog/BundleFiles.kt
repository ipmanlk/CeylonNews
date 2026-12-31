package xyz.navinda.ceylonnews.data.catalog

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Stores one verified bundle per version. A bundle is written to a temporary directory,
 * flushed to the disk and only then renamed into its final directory, so a reader never
 * sees a half-written bundle.
 */
internal class BundleFiles(root: File) {
    private val directory = File(root, BUNDLES_DIRECTORY)

    fun read(version: Int): SignedBundle? {
        val bundle = File(directory, version.toString())
        val bytes = File(bundle, BUNDLE_NAME)
        val signature = File(bundle, SIGNATURE_NAME)
        if (!bytes.isFile || !signature.isFile) return null
        return SignedBundle(bytes.readBytes(), signature.readBytes())
    }

    fun save(version: Int, bundle: SignedBundle) {
        directory.mkdirs()
        val target = File(directory, version.toString())
        val temporary = File(directory, "$version$TEMPORARY_SUFFIX")
        temporary.deleteRecursively()
        if (!temporary.mkdirs()) throw IOException("the bundle directory could not be created")
        try {
            writeSynced(File(temporary, BUNDLE_NAME), bundle.bytes)
            writeSynced(File(temporary, SIGNATURE_NAME), bundle.signature)
            target.deleteRecursively()
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (error: Exception) {
            temporary.deleteRecursively()
            throw error
        }
    }

    /** Removes interrupted writes and versions outside [keep]; returns the removed versions. */
    fun prune(keep: Set<Int>): Set<Int> {
        val entries = directory.listFiles().orEmpty()
        val removed = mutableSetOf<Int>()
        for (entry in entries) {
            val version = entry.name.toIntOrNull()
            if (entry.name.endsWith(TEMPORARY_SUFFIX)) {
                entry.deleteRecursively()
            } else if (version == null) {
                entry.deleteRecursively()
            } else if (version !in keep) {
                entry.deleteRecursively()
                removed += version
            }
        }
        return removed
    }

    fun deleteAll() {
        directory.deleteRecursively()
    }

    private fun writeSynced(target: File, bytes: ByteArray) {
        FileOutputStream(target).use { output ->
            output.write(bytes)
            output.flush()
            output.fd.sync()
        }
    }

    private companion object {
        const val BUNDLES_DIRECTORY = "bundles"
        const val BUNDLE_NAME = "bundle.json"
        const val SIGNATURE_NAME = "signature.sig"
        const val TEMPORARY_SUFFIX = ".tmp"
    }
}
