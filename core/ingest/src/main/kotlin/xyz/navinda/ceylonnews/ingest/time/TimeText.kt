package xyz.navinda.ceylonnews.ingest.time

import org.jsoup.parser.Parser

/** Normalizes the text before any date pattern is tried. */
object TimeText {
    /** A local timestamp followed by an IANA region id, as some CMSs emit. */
    internal val regionZone = Regex(
        """^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2})?)\s*""" +
            """([A-Za-z][A-Za-z_]+/[A-Za-z_]+)$"""
    )

    fun clean(text: String): String {
        val unescaped = Parser.unescapeEntities(text, false)
        return normalizeMeridiem(normalizeDigits(unescaped))
            // RFC 822 sometimes appends a redundant "(UTC)" after the offset.
            // Only universal names are dropped here; an ambiguous regional
            // abbreviation must go through the source's declared map.
            .replace(Regex("""\s*\((?:UTC|GMT|UT|SLST)\)\s*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /**
     * Tamil and Sinhala publishers write the day period as a localized
     * abbreviation that the platform formatter does not accept. Converting the
     * clock to 24-hour form lets the locale-aware date patterns parse it.
     */
    private fun normalizeMeridiem(text: String): String {
        val pattern = Regex(
            """(\d{1,2}):(\d{2})\s*(பி\.ப\.|மு\.ப\.|ප\.ව\.|පෙ\.ව\.)""",
            RegexOption.IGNORE_CASE
        )
        return pattern.replace(text) { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return@replace match.value
            val minute = match.groupValues[2]
            val afternoon = match.groupValues[3].startsWith("பி") ||
                match.groupValues[3].startsWith("ප.ව")
            val adjusted = when {
                afternoon && hour < 12 -> hour + 12
                !afternoon && hour == 12 -> 0
                else -> hour
            }
            "%02d:%s".format(adjusted, minute)
        }
    }

    fun stripWeekday(text: String): String {
        val weekdays = "Mon|Tue|Wed|Thu|Fri|Sat|Sun|Monday|Tuesday|Wednesday|Thursday|" +
            "Friday|Saturday|Sunday"
        return text.replaceFirst(Regex("^(?i)(?:$weekdays),?\\s+"), "")
    }

    /**
     * Replaces only abbreviations that are unambiguous. Regional names are
     * accepted only through the source's declared map; otherwise the value is
     * left alone so the parse fails and the resolver falls to another source.
     */
    fun replaceAbbreviations(text: String, context: TimeContext): String {
        var result = text.replace(
            Regex("""(?i)\b(?:GMT|UTC)\s*([+-]\d{2}:?\d{2})"""),
            "$1"
        )
        val fixed = mapOf(
            "GMT" to "+0000",
            "UTC" to "+0000",
            "UT" to "+0000",
            "SLST" to "+0530"
        )
        fixed.forEach { (abbreviation, offset) ->
            result = result.replace(
                Regex("""\b$abbreviation\b""", RegexOption.IGNORE_CASE),
                offset
            )
        }
        context.zoneAbbreviations.forEach { (abbreviation, offset) ->
            result = result.replace(
                Regex("""\b${Regex.escape(abbreviation)}\b""", RegexOption.IGNORE_CASE),
                offset
            )
        }
        return result.replace(Regex("""([+-]\d{2}):(\d{2})"""), "$1$2")
    }

    private fun normalizeDigits(text: String): String {
        val builder = StringBuilder(text.length)
        text.codePoints().forEach { codePoint ->
            if (codePoint in '0'.code..'9'.code) {
                builder.appendCodePoint(codePoint)
            } else if (Character.isDigit(codePoint)) {
                builder.append(Character.digit(codePoint, 10))
            } else {
                builder.appendCodePoint(codePoint)
            }
        }
        return builder.toString()
    }
}
