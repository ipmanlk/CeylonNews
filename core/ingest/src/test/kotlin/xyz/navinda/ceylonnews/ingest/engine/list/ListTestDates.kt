package xyz.navinda.ceylonnews.ingest.engine.list

import java.io.File
import java.time.Instant
import java.time.ZoneId
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.engine.time.DateReadContext
import xyz.navinda.ceylonnews.ingest.engine.time.DateReader
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable

/** Fixed clock, zone and English date words shared by the list parser tests. */
internal object ListTestDates {
    val now: Instant = Instant.parse("2026-12-04T12:00:00Z")

    private val english: WordTable = load("en")

    val dates: ListDates = ListDates(
        DateReader(english, english),
        DateReadContext(
            now = now,
            zone = ZoneId.of("Asia/Colombo"),
            source = TimeSource.LIST
        )
    )

    private fun load(language: String): WordTable =
        WordTable.fromJson(File(wordsDirectory(), "$language.json").readText())

    private fun wordsDirectory(): File {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val candidate = File(directory, "sources/shared/words")
            if (File(candidate, "en.json").isFile) return candidate
            directory = directory.parentFile
        }
        error("The word tables were not found")
    }
}
