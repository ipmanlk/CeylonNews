package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser

/**
 * The plain-text projection every other stage reads: decoded entities, no
 * zero-width noise, one space between words. Sinhala and Tamil joiners stay
 * because they control shaping; search normalizes a separate copy.
 */
object Text {
    const val EXCERPT_LENGTH = 200

    private val zeroWidth = Regex("[\\u200B\\u2060\\uFEFF\\u180E]")
    private val sentenceTerminators = setOf('.', '!', '?', ';', '\u0964', '\u3002')

    fun normalize(input: String): String {
        if (input.isEmpty()) return ""
        var text = Parser.unescapeEntities(input, false)
        text = zeroWidth.replace(text, "")
        text = text.replace('\u00A0', ' ')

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

    fun excerpt(text: String, limit: Int = EXCERPT_LENGTH): String {
        val effectiveLimit = if (limit <= 0) EXCERPT_LENGTH else limit
        val runes = text.codePoints().toArray()
        if (runes.size <= effectiveLimit) return text.trim()

        val window = runes.copyOf(effectiveLimit)
        val sentenceCut = lastSentenceBoundary(window)
        if (sentenceCut > 0) return String(window, 0, sentenceCut).trim()
        val spaceCut = lastSpace(window)
        if (spaceCut > 0) return String(window, 0, spaceCut).trim()
        return String(window, 0, clusterCut(window)).trim()
    }

    fun hasSentenceTerminator(text: String): Boolean =
        text.codePoints().anyMatch { it.toChar() in sentenceTerminators }

    /**
     * Backs a hard cut over combining marks and joiners so a Sinhala conjunct
     * is never split. This is deliberately stricter than grapheme segmentation
     * because this cut is only used when no sentence or word boundary fits.
     */
    fun clusterCut(window: IntArray): Int {
        var cut = window.size
        while (cut > 0 && joinsPreviousCluster(window[cut - 1])) {
            cut--
        }
        return cut
    }

    fun joinsPreviousCluster(codePoint: Int): Boolean {
        val type = Character.getType(codePoint)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt() ||
            codePoint == 0x200C ||
            codePoint == 0x200D
    }

    /** The share of visible text inside anchors, 0..1. Empty input scores 1. */
    fun linkDensity(html: String): Double {
        if (html.isBlank()) return 1.0
        val document = Jsoup.parseBodyFragment(html)
        var total = 0
        var linked = 0

        fun walk(node: Node, inLink: Boolean) {
            when (node) {
                is TextNode -> {
                    val text = node.text().trim()
                    if (text.isEmpty()) return
                    val length = text.codePointCount(0, text.length)
                    total += length
                    if (inLink) linked += length
                }

                is Element -> {
                    if (node.normalName() == "script" || node.normalName() == "style") return
                    val nextInLink = inLink || node.normalName() == "a"
                    node.childNodes().forEach { walk(it, nextInLink) }
                }

                else -> node.childNodes().forEach { walk(it, inLink) }
            }
        }

        walk(document, false)
        return if (total == 0) 1.0 else linked.toDouble() / total
    }

    private fun lastSentenceBoundary(window: IntArray): Int {
        val minimum = window.size / 3
        for (index in window.size - 1 downTo minimum) {
            if (window[index].toChar() in sentenceTerminators) return index + 1
        }
        return 0
    }

    private fun lastSpace(window: IntArray): Int {
        for (index in window.size - 1 downTo 0) {
            if (window[index] == ' '.code) return index
        }
        return 0
    }
}

/** The three content languages the app serves. */
enum class IngestLanguage(val code: String) {
    En("en"),
    Si("si"),
    Ta("ta")
}

data class LanguageDetection(val language: String, val source: String, val detected: String)

object LanguageDetector {
    const val SOURCE_CONFIG = "config"
    const val SOURCE_DETECTED = "detected"
    const val SOURCE_MISMATCH = "mismatch"

    /**
     * Reads the dominant script of the title and the first 500 body characters.
     * A clear script wins; a mixed or empty sample keeps the configured value.
     */
    fun detect(title: String, body: String, configured: String): LanguageDetection {
        val sample = title + " " + firstCodePoints(body, 500)
        var sinhala = 0
        var tamil = 0
        var latin = 0
        sample.codePoints().forEach { codePoint ->
            when {
                codePoint in 0x0D80..0x0DFF -> sinhala++
                codePoint in 0x0B80..0x0BFF -> tamil++
                Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN -> latin++
            }
        }
        val detected = dominantScript(sinhala, tamil, latin)
        return when {
            detected.isEmpty() -> LanguageDetection(configured, SOURCE_CONFIG, "")
            detected == configured -> LanguageDetection(configured, SOURCE_DETECTED, detected)
            else -> LanguageDetection(detected, SOURCE_MISMATCH, detected)
        }
    }

    private fun dominantScript(sinhala: Int, tamil: Int, latin: Int): String = when {
        sinhala == 0 && tamil == 0 && latin == 0 -> ""
        sinhala == 0 && tamil == 0 -> IngestLanguage.En.code
        sinhala > tamil && sinhala > latin -> IngestLanguage.Si.code
        tamil > sinhala && tamil > latin -> IngestLanguage.Ta.code
        latin > sinhala && latin > tamil -> IngestLanguage.En.code
        else -> ""
    }

    private fun firstCodePoints(text: String, limit: Int): String {
        val count = text.codePointCount(0, text.length)
        if (count <= limit) return text
        val end = text.offsetByCodePoints(0, limit)
        return text.substring(0, end)
    }
}
