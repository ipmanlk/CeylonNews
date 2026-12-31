package xyz.navinda.ceylonnews.data.article

import androidx.room3.withWriteTransaction
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.store.ArticleRawEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.RawCopyRow
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.RawArticle

/** A raw copy written to a fresh file, waiting for the transaction that records it. */
class PreparedRaw internal constructor(
    val fileName: String,
    val entity: ArticleRawEntity,
    val file: File
) {
    /** Binds a file prepared before its story row existed to the row that saved it. */
    fun forArticle(articleRow: Long): PreparedRaw =
        PreparedRaw(fileName, entity.copy(articleRow = articleRow), file)
}

/**
 * Keeps compressed copies of reduced pages beside the database. Files are written under a
 * new name and renamed into place, so a failed write or transaction never damages the old
 * copy. Cleaning removes rows whose files are missing and unreferenced files past their grace.
 */
class RawCopyStore(
    val directory: File,
    private val database: NewsDatabase? = null,
    private val clock: Clock = Clock { System.currentTimeMillis() },
    private val limits: RawCopyLimits = RawCopyLimits(),
    private val storage: StorageSpace = StorageSpace { Long.MAX_VALUE }
) {
    /** Writes one eligible raw answer and returns the row ready for the same transaction. */
    fun prepare(articleRow: Long, raw: RawArticle, now: Instant): PreparedRaw? {
        if (!eligible(raw)) return null
        return try {
            val json = RawArticleCodec.encode(raw)
            val bytes = gzip(json)
            if (bytes.size.toLong() > limits.maxFileBytes) return null
            if (storage.availableBytes() < bytes.size.toLong()) return null
            if (!directory.isDirectory && !directory.mkdirs()) return null
            val name = "raw-$articleRow-${UUID.randomUUID()}.gz"
            val target = File(directory, name)
            val temporary = File(directory, "$name.tmp")
            try {
                FileOutputStream(temporary).use { output ->
                    output.write(bytes)
                    output.fd.sync()
                }
                try {
                    Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                } catch (unsupported: java.nio.file.AtomicMoveNotSupportedException) {
                    Files.move(
                        temporary.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING
                    )
                }
            } catch (error: IOException) {
                temporary.delete()
                target.delete()
                return null
            }
            val kind = raw.kind?.name?.lowercase()
                ?: when {
                    !raw.content.isNullOrBlank() -> "page"
                    !raw.inlineBody.isNullOrBlank() -> "inline"
                    else -> "page"
                }
            val entity = ArticleRawEntity(
                articleRow = articleRow,
                file = name,
                kind = kind,
                baseUrl = raw.finalUrl ?: raw.url,
                fetchedAt = (raw.fetchedAt ?: now).toEpochMilli(),
                bytes = bytes.size.toLong()
            )
            PreparedRaw(name, entity, target)
        } catch (error: Exception) {
            null
        }
    }

    /** Removes a prepared file that was never committed. */
    fun discard(prepared: PreparedRaw) {
        runCatching { prepared.file.delete() }
    }

    fun deleteFile(name: String) {
        fileFor(name)?.let { runCatching { it.delete() } }
    }

    fun exists(name: String): Boolean = fileFor(name)?.isFile == true

    fun fileFor(name: String): File? {
        if (name.isBlank() || name.contains('/') || name.contains('\\') || name.contains("..")) {
            return null
        }
        return try {
            val root = directory.canonicalFile
            val candidate = File(root, name)
            val parent = candidate.canonicalFile.parentFile ?: return null
            if (parent == root) candidate else null
        } catch (error: IOException) {
            null
        } catch (error: SecurityException) {
            null
        }
    }

    fun load(name: String): RawArticle? {
        val file = fileFor(name) ?: return null
        if (!file.isFile) return null
        val decoded = decodeFile(file)
        if (decoded == null) runCatching { file.delete() }
        return decoded
    }

    suspend fun load(entity: ArticleRawEntity): RawArticle? {
        val file = fileFor(entity.file)
        if (file == null || !file.isFile) {
            database?.articleContentDao()?.deleteRaw(entity.articleRow)
            return null
        }
        val decoded = decodeFile(file)
        if (decoded == null) {
            runCatching { file.delete() }
            database?.articleContentDao()?.deleteRaw(entity.articleRow)
            return null
        }
        return decoded
    }

    private fun eligible(raw: RawArticle): Boolean =
        !raw.content.isNullOrBlank() || !raw.inlineBody.isNullOrBlank()

    private fun gzip(json: String): ByteArray {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { gzip ->
            gzip.write(json.toByteArray(StandardCharsets.UTF_8))
        }
        return output.toByteArray()
    }

    private fun decodeFile(file: File): RawArticle? = try {
        val text = GZIPInputStream(ByteArrayInputStream(file.readBytes())).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_DECOMPRESSED_BYTES) return null
                output.write(buffer, 0, read)
            }
            output.toByteArray().toString(StandardCharsets.UTF_8)
        }
        RawArticleCodec.decode(text)
    } catch (error: Exception) {
        null
    }

    /**
     * Removes rows whose files are missing and old orphan files, then applies the age, count
     * and byte limits. Saved copies are pinned against the unsaved rules and fit their own
     * allowance, evicting oldest first. Damaged copies are removed when they are loaded.
     */
    suspend fun clean(): RawCleanupReport {
        val dao = database?.articleContentDao() ?: return RawCleanupReport()
        var rowsDeleted = 0
        var filesDeleted = 0
        var bytesFreed = 0L
        val removed = mutableSetOf<Long>()
        val rows = dao.rawRows()
        val referenced = mutableSetOf<String>()
        val valid = mutableListOf<RawCopyRow>()
        val now = clock.nowMillis()
        for (row in rows) {
            val file = fileFor(row.file)
            if (file == null || !file.isFile) {
                dao.deleteRaw(row.articleRow)
                rowsDeleted++
            } else {
                referenced += row.file
                valid += row
            }
        }
        directory.listFiles()?.forEach { file ->
            val orphan = file.isFile && file.name !in referenced
            if (orphan && now - file.lastModified() > ORPHAN_GRACE_MILLIS) {
                val length = file.length()
                if (file.delete()) {
                    filesDeleted++
                    bytesFreed += length
                }
            }
        }
        suspend fun drop(row: RawCopyRow) {
            if (!removed.add(row.articleRow)) return
            val file = fileFor(row.file)
            if (file != null && file.isFile) {
                val length = file.length()
                if (file.delete()) {
                    filesDeleted++
                    bytesFreed += length
                }
            }
            dao.deleteRaw(row.articleRow)
            rowsDeleted++
        }
        val ageMillis = TimeUnit.DAYS.toMillis(limits.maxAgeDays.coerceAtLeast(0))
        val cutoff = now - ageMillis
        valid.filter { it.saved == 0 }
            .filter { (it.fetchedAt ?: it.sortAt) < cutoff }
            .forEach { drop(it) }
        val unsaved = valid.filter { it.saved == 0 && it.articleRow !in removed }
            .sortedWith(compareBy<RawCopyRow> { it.sortAt }.thenBy { it.articleRow })
        val extraCount = unsaved.size - limits.maxUnsaved
        if (extraCount > 0) unsaved.take(extraCount).forEach { drop(it) }
        var unsavedBytes = valid.filter { it.saved == 0 && it.articleRow !in removed }
            .sumOf { byteSize(it) }
        val byAge = valid.filter { it.saved == 0 && it.articleRow !in removed }
            .sortedWith(compareBy<RawCopyRow> { it.sortAt }.thenBy { it.articleRow })
            .iterator()
        while (unsavedBytes > limits.maxUnsavedBytes && byAge.hasNext()) {
            val row = byAge.next()
            if (row.articleRow in removed) continue
            unsavedBytes -= byteSize(row)
            drop(row)
        }
        val saved = valid.filter { it.saved != 0 && it.articleRow !in removed }
            .sortedWith(compareBy<RawCopyRow> { it.sortAt }.thenBy { it.articleRow })
            .iterator()
        var savedBytes = valid.filter { it.saved != 0 && it.articleRow !in removed }
            .sumOf { byteSize(it) }
        while (savedBytes > limits.maxSavedBytes && saved.hasNext()) {
            val row = saved.next()
            if (row.articleRow in removed) continue
            savedBytes -= byteSize(row)
            drop(row)
        }
        return RawCleanupReport(rowsDeleted, filesDeleted, bytesFreed)
    }

    /**
     * Removes every raw copy of an unsaved story, with its row and file. Saved stories keep
     * their copy. Clear cache and low-storage cleanup use this; the ordinary limits stay in
     * [clean].
     */
    suspend fun dropUnsaved(): RawCleanupReport {
        val dao = database?.articleContentDao() ?: return RawCleanupReport()
        val rows = dao.rawRows().filter { it.saved == 0 }
        var filesDeleted = 0
        var bytesFreed = 0L
        for (row in rows) {
            val file = fileFor(row.file)
            if (file != null && file.isFile) {
                val length = file.length()
                if (file.delete()) {
                    filesDeleted++
                    bytesFreed += length
                }
            }
        }
        val rowsDeleted = if (rows.isEmpty()) {
            0
        } else {
            database.withWriteTransaction { dao.deleteRawRows(rows.map { it.articleRow }) }
        }
        return RawCleanupReport(rowsDeleted, filesDeleted, bytesFreed)
    }

    /**
     * Empties the raw directory, including files no row names and files younger than the
     * orphan grace, then removes every raw row. A reset needs this because once the rows
     * are gone nothing else lists the files.
     */
    suspend fun clearAll(): RawCleanupReport {
        val db = database
        var filesDeleted = 0
        var bytesFreed = 0L
        directory.listFiles()?.filter { it.isFile }?.forEach { file ->
            val length = file.length()
            if (file.delete()) {
                filesDeleted++
                bytesFreed += length
            }
        }
        val rowsDeleted = if (db == null) {
            0
        } else {
            db.withWriteTransaction { db.articleContentDao().deleteAllRaw() }
        }
        return RawCleanupReport(rowsDeleted, filesDeleted, bytesFreed)
    }

    private fun byteSize(row: RawCopyRow): Long =
        fileFor(row.file)?.takeIf { it.isFile }?.length() ?: row.bytes ?: 0L

    private companion object {
        const val MAX_DECOMPRESSED_BYTES = 32 * 1024 * 1024
        const val ORPHAN_GRACE_MILLIS = 60L * 60 * 1000
    }
}
