package xyz.navinda.ceylonnews.ingest.engine.text

/**
 * The plain-text projection the text operations read: decoded entities, no
 * zero-width noise, one space between words. Sinhala and Tamil joiners stay.
 */
internal object TextFormat {
    private const val ZERO_WIDTH = "\u200B\u2060\uFEFF\u180E"

    fun normalize(input: String): String {
        if (input.isEmpty()) return ""
        var text = input.replace('\u00A0', ' ')
        text = text.filterNot { it in ZERO_WIDTH }
        val builder = StringBuilder(text.length)
        var pendingSpace = false
        for (character in text) {
            if (character.isWhitespace()) {
                if (!pendingSpace) {
                    builder.append(' ')
                    pendingSpace = true
                }
            } else {
                builder.append(character)
                pendingSpace = false
            }
        }
        return builder.toString().trim()
    }

    /** Visible length in code points, so a combining mark does not count twice. */
    fun length(text: String): Int = text.codePointCount(0, text.length)

    /** Whether one of the language's sentence endings appears anywhere. */
    fun hasSentenceEnd(text: String, ends: List<String>): Boolean =
        ends.any { end -> end.isNotEmpty() && text.contains(end) }
}
