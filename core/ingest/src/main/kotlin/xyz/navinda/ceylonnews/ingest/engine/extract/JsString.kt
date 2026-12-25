package xyz.navinda.ceylonnews.ingest.engine.extract

/**
 * Decodes the text of a JavaScript string literal, as a script writes it between
 * quotes. Unknown escapes keep their character, so broken text still reads.
 */
internal object JsString {
    fun decode(text: String): String {
        val output = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val character = text[index]
            if (character != '\\' || index + 1 >= text.length) {
                output.append(character)
                index++
                continue
            }
            when (val escape = text[index + 1]) {
                '"' -> {
                    output.append('"')
                    index += 2
                }

                '\'' -> {
                    output.append('\'')
                    index += 2
                }

                '\\' -> {
                    output.append('\\')
                    index += 2
                }

                '/' -> {
                    output.append('/')
                    index += 2
                }

                'b' -> {
                    output.append('\b')
                    index += 2
                }

                'f' -> {
                    output.append('\u000C')
                    index += 2
                }

                'n' -> {
                    output.append('\n')
                    index += 2
                }

                'r' -> {
                    output.append('\r')
                    index += 2
                }

                't' -> {
                    output.append('\t')
                    index += 2
                }

                'u' -> {
                    val hex = text.substring(index + 2, minOf(index + 6, text.length))
                    val code = hex.takeIf { it.length == 4 }?.toIntOrNull(16)
                    if (code == null) {
                        output.append('u')
                        index += 2
                    } else {
                        output.append(code.toChar())
                        index += 6
                    }
                }

                'x' -> {
                    val hex = text.substring(index + 2, minOf(index + 4, text.length))
                    val code = hex.takeIf { it.length == 2 }?.toIntOrNull(16)
                    if (code == null) {
                        output.append('x')
                        index += 2
                    } else {
                        output.append(code.toChar())
                        index += 4
                    }
                }

                '\n' -> index += 2

                else -> {
                    output.append(escape)
                    index += 2
                }
            }
        }
        return output.toString()
    }
}
