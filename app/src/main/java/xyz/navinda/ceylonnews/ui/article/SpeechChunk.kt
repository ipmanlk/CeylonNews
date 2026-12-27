package xyz.navinda.ceylonnews.ui.article

import android.speech.tts.TextToSpeech

/** One utterance's span of the article text, as absolute character offsets. */
internal data class SpeechChunk(val start: Int, val end: Int)

/**
 * Splits [text] into spans no longer than [maxLength], preferring sentence
 * endings and then whitespace so an utterance holds whole sentences where the
 * text allows. The offsets index the original text, which keeps pause, resume
 * and stop arithmetic in one coordinate space.
 */
internal fun speechChunks(text: String, maxLength: Int): List<SpeechChunk> {
    if (text.isEmpty()) return emptyList()
    val limit = maxLength.coerceAtLeast(1)
    val chunks = mutableListOf<SpeechChunk>()
    var start = 0
    while (start < text.length) {
        var end = (start + limit).coerceAtMost(text.length)
        if (end < text.length) {
            end = chunkBoundary(text, start, end)
            if (end > start && end < text.length &&
                text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()
            ) {
                end -= 1
            }
            if (end <= start) end = (start + limit).coerceAtMost(text.length)
        }
        chunks += SpeechChunk(start, end)
        start = end
    }
    return chunks
}

/**
 * The end of the chunk beginning at [start] and limited by [limit]. The last
 * sentence ending inside the span wins; a word gap is next; a word longer than
 * the limit is cut at the limit.
 */
private fun chunkBoundary(text: String, start: Int, limit: Int): Int {
    var sentenceEnd = -1
    var wordEnd = -1
    for (index in start until limit) {
        val char = text[index]
        when {
            char == '\n' -> sentenceEnd = index + 1
            char in SENTENCE_ENDINGS -> sentenceEnd = index + 1
            char.isWhitespace() -> wordEnd = index + 1
        }
    }
    if (sentenceEnd > start) return extendSentence(text, sentenceEnd, limit)
    if (wordEnd > start) return wordEnd
    return limit
}

/** Includes closing marks and one whitespace run after a sentence ending. */
private fun extendSentence(text: String, end: Int, limit: Int): Int {
    var index = end
    var whitespaceTaken = false
    while (index < limit) {
        val char = text[index]
        when {
            char in CLOSING_MARKS -> index += 1

            char.isWhitespace() && !whitespaceTaken -> {
                index += 1
                whitespaceTaken = true
            }

            else -> break
        }
    }
    return index
}

/** Punctuation that ends a sentence in the content languages. */
private const val SENTENCE_ENDINGS = ".!?。！？।෴"

/** Marks that belong to the sentence before them. */
private const val CLOSING_MARKS = "\"'”’)]}>»"
