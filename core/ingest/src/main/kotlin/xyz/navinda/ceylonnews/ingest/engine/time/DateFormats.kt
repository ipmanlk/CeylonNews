package xyz.navinda.ceylonnews.ingest.engine.time

/**
 * Checks the date formats a recipe declares. It reads the same format letters the
 * parser reads, so a build can refuse a format the parser would never use.
 */
object DateFormats {
    private val special = setOf("iso_utc", "iso_local", "epoch_s", "epoch_ms")

    private const val LETTERS = "yMdHhmsaEZX"

    /** True for a special name, or for a format with at least one date letter. */
    fun isValid(format: String): Boolean {
        if (format in special) return true
        var index = 0
        var letters = 0
        while (index < format.length) {
            val character = format[index]
            if (character == '\'') {
                index++
                var closed = false
                while (index < format.length) {
                    if (format[index] == '\'') {
                        if (index + 1 < format.length && format[index + 1] == '\'') {
                            index += 2
                        } else {
                            index++
                            closed = true
                            break
                        }
                    } else {
                        index++
                    }
                }
                if (!closed) return false
                continue
            }
            if (character.isWhitespace()) {
                while (index < format.length && format[index].isWhitespace()) index++
                continue
            }
            val length = tokenLength(format, index)
            if (length > 0) {
                letters++
                index += length
                continue
            }
            if (character in LETTERS) return false
            index++
        }
        return letters > 0
    }

    private fun tokenLength(format: String, index: Int): Int {
        fun run(character: Char): Int {
            var end = index
            while (end < format.length && format[end] == character) end++
            return end - index
        }
        return when (format[index]) {
            'y' -> run('y').takeIf { it == 2 || it == 4 } ?: 0
            'M' -> run('M').takeIf { it in 1..4 } ?: 0
            'd', 'H', 'h', 'm', 's' -> run(format[index]).takeIf { it in 1..2 } ?: 0
            'a' -> if (run('a') == 1) 1 else 0
            'E' -> run('E').takeIf { it in 1..4 } ?: 0
            'Z', 'X' -> if (run(format[index]) == 1) 1 else 0
            else -> 0
        }
    }
}
