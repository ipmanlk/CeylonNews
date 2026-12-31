package xyz.navinda.ceylonnews.ui.licenses

/**
 * Converts a bundled plain-text licence into flowing paragraphs. The source
 * files are wrapped for an 80-column terminal and centre their headings with
 * leading spaces, which reads as ragged, indented text on a phone. Words and
 * paragraph boundaries are preserved; only display whitespace changes.
 */
internal fun reflowLicense(body: String): String {
    val paragraphs = mutableListOf<String>()
    val current = StringBuilder()
    body.lineSequence().forEach { line ->
        val trimmed = line.trim()
        if (trimmed.isEmpty()) {
            if (current.isNotEmpty()) {
                paragraphs += current.toString()
                current.clear()
            }
        } else {
            if (current.isNotEmpty()) current.append(' ')
            current.append(trimmed.replace(WHITESPACE, " "))
        }
    }
    if (current.isNotEmpty()) paragraphs += current.toString()
    return paragraphs.joinToString("\n\n")
}

private val WHITESPACE = Regex("\\s+")
