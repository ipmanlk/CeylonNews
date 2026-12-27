package xyz.navinda.ceylonnews.testing

/**
 * Invented headlines and one body for a language. The words are made up and written in
 * that language's own script; no publisher text is used.
 */
data class FakeStories(
    val language: String,
    val newest: List<String>,
    val older: List<String>,
    val body: String,
    val searchWord: String,
    val script: IntRange
) {
    companion object {
        val English = FakeStories(
            language = "en",
            newest = listOf("Rain reaches the hills", "New harbour opens", "School term begins"),
            older = listOf("Tea prices rise", "Museum adds a wing"),
            body = "The whole story in plain words, long enough to read as an article.",
            searchWord = "harbour",
            script = 'a'.code..'z'.code
        )

        val Sinhala = FakeStories(
            language = "si",
            newest = listOf("කමිලා නලිසි වැදුම", "පරුවේ මදුසා රිසිල", "ගනිරෝ තුලිය දොසුම"),
            older = listOf("තුලිර වැලම", "මදුසා නලිකෝ"),
            body = "ඔමුරා තෙවිසු ගෙනාර. ඔමුරා තෙවිසු ගෙනාර ඩෙවාලි.",
            searchWord = "පරුවේ",
            script = 0x0D80..0x0DFF
        )

        val Tamil = FakeStories(
            language = "ta",
            newest = listOf("கமிலா நலிசு வருமு", "பருவேழ மதுசா ஏற்று", "கனிரோ துலியா தொடக்கு"),
            older = listOf("துலிர வலமு", "மதுசா நலிகோ"),
            body = "ஒமுரா தெவிசு கெனாரா. ஒமுரா தெவிசு கெனாரா டெவாலி.",
            searchWord = "பருவேழ",
            script = 0x0B80..0x0BFF
        )
    }
}
