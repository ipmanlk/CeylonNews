package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.FileOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** One published bundle, as the publish log records it. */
@Serializable
internal data class PublishEntry(
    val version: Int,
    @SerialName("sha256") val sha256: String,
    @SerialName("published_at") val publishedAt: String,
    val reason: String
)

/** The committed publish log beside the authoring files. */
internal class PublishLog(private val file: File) {
    fun read(): List<PublishEntry> {
        if (!file.isFile) return emptyList()
        val entries = try {
            JsonFormat.decodeFromString(
                kotlinx.serialization.builtins.ListSerializer(PublishEntry.serializer()),
                file.readText(Charsets.UTF_8)
            )
        } catch (error: Exception) {
            throw IllegalStateException("published.json is not readable: ${error.message}", error)
        }
        val versions = mutableSetOf<Int>()
        entries.forEach { entry ->
            require(entry.version > 0) { "published.json has a version that is not positive" }
            require(versions.add(entry.version)) {
                "published.json repeats version ${entry.version}"
            }
            require(SHA256.matches(entry.sha256)) {
                "published.json version ${entry.version} has an invalid checksum"
            }
            runCatching { Instant.parse(entry.publishedAt) }.getOrElse {
                throw IllegalStateException(
                    "published.json version ${entry.version} has an invalid date",
                    it
                )
            }
            require(entry.reason.isBlank().not()) {
                "published.json version ${entry.version} has no reason"
            }
            require(entry.reason.none { it == '\n' || it == '\r' }) {
                "published.json version ${entry.version} has a reason on more than one line"
            }
        }
        return entries.sortedBy { it.version }
    }

    fun write(entries: List<PublishEntry>) {
        val sorted = entries.sortedBy { it.version }
        require(sorted.map { it.version }.distinct().size == sorted.size) {
            "the publish log would repeat a version"
        }
        writeFileAtomically(
            file,
            (PrettyFormat.encodeToString(sorted) + "\n").toByteArray(Charsets.UTF_8)
        )
    }

    fun append(entry: PublishEntry): List<PublishEntry> {
        val entries = read()
        require(entries.none { it.version == entry.version }) {
            "version ${entry.version} is already in the publish log"
        }
        val updated = entries + entry
        write(updated)
        return updated
    }

    companion object {
        val SHA256 = Regex("^[0-9a-f]{64}$")
    }
}

/** Every app version's engine level, used when a recipe needs a newer engine. */
internal class EngineLevels(private val file: File) {
    fun read(): Map<String, Int> {
        if (!file.isFile) return emptyMap()
        val root = try {
            JsonFormat.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        } catch (error: Exception) {
            throw IllegalStateException(
                "engine-levels.json is not readable: ${error.message}",
                error
            )
        }
        val versions = root["versions"] as? JsonObject ?: return emptyMap()
        return versions.mapValues { (version, value) ->
            val level = (value as? JsonPrimitive)?.intOrNull
                ?: throw IllegalStateException(
                    "engine-levels.json version $version needs a whole level"
                )
            require(version.isNotBlank() && version.none { it == '\n' || it == '\r' }) {
                "engine-levels.json has a version that is not one line: $version"
            }
            level
        }
    }

    fun record(version: String, level: Int): Map<String, Int> {
        val appVersion = version.trim()
        require(
            appVersion.isNotEmpty() &&
                appVersion.none { it == '\n' || it == '\r' }
        ) { "app version must be one line" }
        require(level > 0) { "engine level must be positive" }
        val current = read()
        val existing = current[appVersion]
        if (existing != null) {
            require(existing == level) {
                "app version $appVersion already uses engine level $existing"
            }
            return current
        }
        val updated = current + (appVersion to level)
        val sorted = updated.entries
            .sortedWith(versionComparator())
            .associate { it.key to it.value }
        val text = PrettyFormat.encodeToString(EngineLevelsFile(sorted)) + "\n"
        writeFileAtomically(file, text.toByteArray(Charsets.UTF_8))
        return sorted
    }
}

@Serializable
private data class EngineLevelsFile(val versions: Map<String, Int> = emptyMap())

private fun versionComparator(): Comparator<Map.Entry<String, Int>> =
    Comparator { left, right ->
        val leftParts = versionParts(left.key)
        val rightParts = versionParts(right.key)
        val shared = minOf(leftParts.size, rightParts.size)
        var difference = 0
        for (index in 0 until shared) {
            difference = leftParts[index].compareTo(rightParts[index])
            if (difference != 0) break
        }
        if (difference != 0) difference else left.key.compareTo(right.key)
    }

private fun versionParts(value: String): List<Int> =
    value.split('.').map { part -> part.toIntOrNull() ?: Int.MAX_VALUE }

/** What an interrupted release needs to finish forward or roll back. */
@Serializable
internal data class ReleaseJournal(
    val version: Int,
    @SerialName("sha256") val sha256: String,
    @SerialName("published_at") val publishedAt: String,
    val reason: String,
    val staged: String,
    val backup: String,
    @SerialName("had_dist") val hadDist: Boolean
) {
    fun entry(): PublishEntry = PublishEntry(version, sha256, publishedAt, reason)
}

internal fun releaseBuildDirectory(root: File): File = root.resolve("build/release")

internal fun releaseStageDirectory(root: File, version: Int): File =
    releaseBuildDirectory(root).resolve("stage-$version")

internal fun releaseBackupDirectory(root: File, version: Int): File =
    releaseBuildDirectory(root).resolve("backup-$version")

internal fun releaseJournalFile(root: File): File =
    releaseBuildDirectory(root).resolve("journal.json")

/** The version in sources/dist/bundle.json, or null when no bundle was published. */
internal fun distBundleVersion(sources: File): Int? {
    val file = sources.resolve("dist/bundle.json")
    if (!file.isFile) return null
    return bundleVersionOf(file)
}

internal fun bundleVersionOf(file: File): Int {
    val root = try {
        JsonFormat.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
    } catch (error: Exception) {
        throw IllegalStateException("${file.path} is not readable: ${error.message}", error)
    }
    val version = (root["version"] as? JsonPrimitive)?.intOrNull
        ?: throw IllegalStateException("${file.path} has no version")
    require(version > 0) { "${file.path} has a version that is not positive" }
    return version
}

/**
 * Finishes or rolls back a release that stopped between staging and the committed
 * files, so the publish log and sources/dist always agree.
 */
internal fun recoverInterruptedRelease(root: File, sources: File, out: PrintStream): Boolean {
    val journalFile = releaseJournalFile(root)
    if (!journalFile.isFile) {
        releaseBuildDirectory(root).listFiles { file ->
            file.isDirectory && (file.name.startsWith("stage-") || file.name.startsWith("backup-"))
        }.orEmpty().forEach(File::deleteRecursively)
        return true
    }
    val journal = try {
        JsonFormat.decodeFromString(
            ReleaseJournal.serializer(),
            journalFile.readText(Charsets.UTF_8)
        )
    } catch (error: Exception) {
        out.println("Cannot read the interrupted release journal: ${error.message}")
        return false
    }
    val log = try {
        PublishLog(sources.resolve("published.json")).read()
    } catch (error: Exception) {
        out.println("Cannot recover the interrupted release: ${error.message}")
        return false
    }
    val distFile = sources.resolve("dist/bundle.json")
    val distHash = if (distFile.isFile) CorpusFiles.sha256(distFile.readBytes()) else null
    val logged = log.firstOrNull { it.version == journal.version }
    if (logged != null && logged.sha256 != journal.sha256) {
        out.println(
            "The publish log has version ${journal.version} with a different checksum; " +
                "the interrupted release needs a person"
        )
        return false
    }
    if (logged != null) {
        if (distHash != journal.sha256) {
            out.println(
                "The publish log has version ${journal.version}, but sources/dist " +
                    "does not match it; the interrupted release needs a person"
            )
            return false
        }
        out.println("The interrupted release ${journal.version} was already committed.")
    } else if (distHash == journal.sha256) {
        PublishLog(sources.resolve("published.json")).write(log + journal.entry())
        out.println("Completed the interrupted release ${journal.version}.")
    } else {
        val dist = sources.resolve("dist")
        val backup = File(journal.backup)
        if (!distFile.isFile) {
            if (backup.isDirectory) {
                moveAtomically(backup, dist)
            } else if (journal.hadDist) {
                out.println(
                    "The old sources/dist is missing and its backup was not found; " +
                        "the interrupted release needs a person"
                )
                return false
            }
        }
        out.println("Rolled back the interrupted release ${journal.version}.")
    }
    File(journal.staged).parentFile?.deleteRecursively()
    File(journal.backup).deleteRecursively()
    journalFile.delete()
    return true
}

/**
 * Moves the staged signed bundle into sources/dist and appends the publish log entry.
 * The journal makes a stop between the two steps recoverable.
 */
internal fun commitRelease(
    root: File,
    sources: File,
    entry: PublishEntry,
    stagedDist: File,
    out: PrintStream
): Boolean {
    val journal = ReleaseJournal(
        version = entry.version,
        sha256 = entry.sha256,
        publishedAt = entry.publishedAt,
        reason = entry.reason,
        staged = stagedDist.absolutePath,
        backup = releaseBackupDirectory(root, entry.version).absolutePath,
        hadDist = sources.resolve("dist").isDirectory
    )
    val journalFile = releaseJournalFile(root)
    writeFileAtomically(
        journalFile,
        (PrettyFormat.encodeToString(journal) + "\n").toByteArray(Charsets.UTF_8)
    )
    val dist = sources.resolve("dist")
    val backup = releaseBackupDirectory(root, entry.version)
    try {
        if (dist.exists()) {
            backup.deleteRecursively()
            moveAtomically(dist, backup)
        }
        moveAtomically(stagedDist, dist)
        PublishLog(sources.resolve("published.json")).append(entry)
    } catch (error: Exception) {
        out.println("The release did not commit: ${error.message}")
        if (rollbackCommit(dist, backup, stagedDist, entry)) journalFile.delete()
        return false
    }
    backup.deleteRecursively()
    stagedDist.parentFile?.deleteRecursively()
    journalFile.delete()
    return true
}

private fun rollbackCommit(
    dist: File,
    backup: File,
    staged: File,
    entry: PublishEntry
): Boolean {
    if (!dist.exists()) {
        if (backup.isDirectory) moveAtomically(backup, dist)
        return true
    }
    val bundle = dist.resolve("bundle.json")
    if (!bundle.isFile || CorpusFiles.sha256(bundle.readBytes()) != entry.sha256) {
        return true
    }
    staged.deleteRecursively()
    staged.parentFile?.mkdirs()
    moveAtomically(dist, staged)
    if (backup.isDirectory) moveAtomically(backup, dist)
    return true
}

/** Atomic file replacement in one directory, with a synced temporary file. */
internal fun writeFileAtomically(file: File, bytes: ByteArray) {
    val parent = file.absoluteFile.parentFile
        ?: throw IllegalArgumentException("a file needs a parent directory: $file")
    parent.mkdirs()
    val temporary = File(parent, ".${file.name}.tmp")
    try {
        FileOutputStream(temporary).use { stream ->
            stream.write(bytes)
            stream.flush()
            stream.fd.sync()
        }
        Files.move(
            temporary.toPath(),
            file.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING
        )
    } finally {
        temporary.delete()
    }
}

internal fun moveAtomically(from: File, to: File) {
    to.parentFile?.mkdirs()
    Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
}

internal fun sha256(bytes: ByteArray): String = CorpusFiles.sha256(bytes)

private val JsonFormat = Json {
    explicitNulls = false
    encodeDefaults = true
}

private val PrettyFormat = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
    explicitNulls = false
    encodeDefaults = true
}
