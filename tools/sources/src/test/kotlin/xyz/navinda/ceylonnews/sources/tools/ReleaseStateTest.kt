package xyz.navinda.ceylonnews.sources.tools

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseStateTest {
    private val json = Json

    @Test
    fun `the publish log keeps every version once in order`() {
        val file = Files.createTempDirectory("release-log").toFile().resolve("published.json")
        val log = PublishLog(file)
        assertTrue(log.read().isEmpty())
        val early = PublishEntry(1, sha(1), "2026-12-25T06:00:00Z", "first release")
        val later = PublishEntry(2, sha(2), "2026-12-26T06:00:00Z", "new feed")
        log.write(listOf(later, early))

        assertEquals(listOf(1, 2), log.read().map { it.version })
        assertTrue(file.readText().trim().startsWith("["))
        assertTrue(file.readText().contains("\n  "))
        assertThrows(IllegalArgumentException::class.java) {
            log.append(early.copy(publishedAt = "2026-12-27T06:00:00Z"))
        }
    }

    @Test
    fun `the publish log refuses a checksum that is not a sha256`() {
        val file = Files.createTempDirectory("release-log").toFile().resolve("published.json")
        file.writeText(
            """[{"version":1,"sha256":"nope","published_at":""" +
                """"2026-12-25T06:00:00Z","reason":"first release"}]"""
        )

        assertThrows(IllegalArgumentException::class.java) { PublishLog(file).read() }
    }

    @Test
    fun `engine levels record an app version once and sort it`() {
        val file = Files.createTempDirectory("release-levels").toFile()
            .resolve("engine-levels.json")
        val levels = EngineLevels(file)
        assertTrue(levels.read().isEmpty())

        levels.record("11.0.1", 1)
        levels.record("11.0.0", 1)
        levels.record("11.0.2", 2)

        assertEquals(
            listOf("11.0.0", "11.0.1", "11.0.2"),
            levels.read().keys.toList()
        )
        assertEquals(2, levels.read()["11.0.2"])
        assertThrows(IllegalArgumentException::class.java) { levels.record("11.0.1", 2) }
    }

    @Test
    fun `the version in a published bundle is read`() {
        val directory = Files.createTempDirectory("release-version").toFile()
        val file = directory.resolve("dist/bundle.json")
        file.parentFile.mkdirs()
        file.writeText("""{"version":7}""")

        assertEquals(7, distBundleVersion(directory))
        assertThrows(IllegalStateException::class.java) {
            bundleVersionOf(directory.resolve("missing.json"))
        }
    }

    @Test
    fun `a committed release moves the staged bundle and logs it`() {
        val root = Files.createTempDirectory("release-commit").toFile()
        val sources = root.resolve("sources")
        val old = sources.resolve("dist/bundle.json")
        old.parentFile.mkdirs()
        old.writeText("old")
        val staged = root.resolve("stage/dist")
        staged.mkdirs()
        val bytes = "new".toByteArray(Charsets.UTF_8)
        staged.resolve("bundle.json").writeBytes(bytes)
        val entry = PublishEntry(2, sha(bytes), "2026-12-26T06:00:00Z", "second release")

        val committed = commitRelease(root, sources, entry, staged, capture())

        assertTrue(committed)
        assertTrue(sources.resolve("dist/bundle.json").readBytes().contentEquals(bytes))
        assertEquals(listOf(entry), PublishLog(sources.resolve("published.json")).read())
        assertFalse(releaseJournalFile(root).isFile)
        assertFalse(root.resolve("stage").exists())
        assertFalse(sources.resolve("dist/bundle.json").readBytes().isEmpty())
    }

    @Test
    fun `a stop after moving the bundle finishes the log on the next start`() {
        val root = Files.createTempDirectory("release-forward").toFile()
        val sources = root.resolve("sources")
        val bytes = "new".toByteArray(Charsets.UTF_8)
        sources.resolve("dist/bundle.json").parentFile.mkdirs()
        sources.resolve("dist/bundle.json").writeBytes(bytes)
        val journal = ReleaseJournal(
            version = 3,
            sha256 = sha(bytes),
            publishedAt = "2026-12-26T06:00:00Z",
            reason = "new source",
            staged = root.resolve("stage/dist").absolutePath,
            backup = root.resolve("backup").absolutePath,
            hadDist = true
        )
        writeJournal(root, journal)

        val recovered = recoverInterruptedRelease(root, sources, capture())

        assertTrue(recovered)
        assertEquals(
            listOf(3),
            PublishLog(sources.resolve("published.json")).read().map { it.version }
        )
        assertFalse(releaseJournalFile(root).isFile)
    }

    @Test
    fun `a stop before moving the new bundle restores the old one`() {
        val root = Files.createTempDirectory("release-rollback").toFile()
        val sources = root.resolve("sources")
        val old = "old".toByteArray(Charsets.UTF_8)
        val backup = root.resolve("backup")
        backup.mkdirs()
        backup.resolve("bundle.json").writeBytes(old)
        val staged = root.resolve("stage/dist")
        staged.mkdirs()
        staged.resolve("bundle.json").writeBytes("new".toByteArray(Charsets.UTF_8))
        val journal = ReleaseJournal(
            version = 4,
            sha256 = sha("new".toByteArray(Charsets.UTF_8)),
            publishedAt = "2026-12-26T06:00:00Z",
            reason = "new source",
            staged = staged.absolutePath,
            backup = backup.absolutePath,
            hadDist = true
        )
        writeJournal(root, journal)

        val recovered = recoverInterruptedRelease(root, sources, capture())

        assertTrue(recovered)
        assertTrue(sources.resolve("dist/bundle.json").readBytes().contentEquals(old))
        assertTrue(PublishLog(sources.resolve("published.json")).read().isEmpty())
        assertFalse(releaseJournalFile(root).isFile)
    }

    @Test
    fun `a first release stopped before moving leaves no bundle and no log`() {
        val root = Files.createTempDirectory("release-first").toFile()
        val sources = root.resolve("sources")
        val staged = root.resolve("stage/dist")
        staged.mkdirs()
        staged.resolve("bundle.json").writeBytes("new".toByteArray(Charsets.UTF_8))
        val journal = ReleaseJournal(
            version = 1,
            sha256 = sha("new".toByteArray(Charsets.UTF_8)),
            publishedAt = "2026-12-26T06:00:00Z",
            reason = "first release",
            staged = staged.absolutePath,
            backup = root.resolve("backup").absolutePath,
            hadDist = false
        )
        writeJournal(root, journal)

        val recovered = recoverInterruptedRelease(root, sources, capture())

        assertTrue(recovered)
        assertFalse(sources.resolve("dist/bundle.json").isFile)
        assertTrue(PublishLog(sources.resolve("published.json")).read().isEmpty())
        assertFalse(releaseJournalFile(root).isFile)
    }

    private fun writeJournal(root: File, journal: ReleaseJournal) {
        writeFileAtomically(
            releaseJournalFile(root),
            (json.encodeToString(ReleaseJournal.serializer(), journal) + "\n")
                .toByteArray(Charsets.UTF_8)
        )
    }

    private fun sha(value: Int): String = sha("bundle $value".toByteArray(Charsets.UTF_8))

    private fun sha(bytes: ByteArray): String = CorpusFiles.sha256(bytes)

    private fun capture(): PrintStream =
        PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8)
}
