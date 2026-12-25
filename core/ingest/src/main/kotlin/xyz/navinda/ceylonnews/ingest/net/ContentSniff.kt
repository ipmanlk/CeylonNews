package xyz.navinda.ceylonnews.ingest.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaTypeOrNull

internal fun contentTypeMatches(
    expected: ExpectedContent,
    contentType: String?,
    body: ByteArray,
    charsetOverride: String? = null
): Boolean = when (expected) {
    ExpectedContent.ANY -> true
    ExpectedContent.JSON -> matchesJson(contentType, body, charsetOverride)
    ExpectedContent.HTML -> matchesHtml(contentType, body, charsetOverride)
    ExpectedContent.XML -> matchesXml(contentType, body, charsetOverride)
}

private fun matchesHtml(
    contentType: String?,
    body: ByteArray,
    charsetOverride: String?
): Boolean {
    if (body.isEmpty()) return true
    val prefix = decodePrefix(body, contentType, charsetOverride)
    if (prefix.isEmpty()) return true
    if (!isHtmlMediaType(contentType) &&
        (prefix.startsWith("{") || prefix.startsWith("[")) &&
        parsesAsJsonContainer(body, contentType, charsetOverride)
    ) {
        return false
    }
    val first = firstElementName(prefix) ?: return true
    return first !in FEED_ROOTS
}

private fun matchesXml(
    contentType: String?,
    body: ByteArray,
    charsetOverride: String?
): Boolean {
    if (body.isEmpty()) return false
    val prefix = decodePrefix(body, contentType, charsetOverride)
    if (prefix.isEmpty()) return false
    val first = firstElementName(prefix) ?: return false
    return first !in HTML_ROOTS
}

private fun matchesJson(
    contentType: String?,
    body: ByteArray,
    charsetOverride: String?
): Boolean {
    if (body.isEmpty()) return false
    val prefix = decodePrefix(body, contentType, charsetOverride)
    if (prefix.isEmpty()) return false
    val first = prefix[0]
    if (first == '{' || first == '[') return true
    if (!isJsonMediaType(contentType)) return false
    val lower = prefix.lowercase()
    return first == '"' ||
        first == '-' ||
        first in '0'..'9' ||
        lower.startsWith("null") ||
        lower.startsWith("true") ||
        lower.startsWith("false")
}

private fun decodePrefix(
    body: ByteArray,
    contentType: String?,
    charsetOverride: String?
): String {
    val bytes = body.copyOf(minOf(body.size, CONTENT_SNIFF_BYTES))
    return decodeBody(bytes, contentType, charsetOverride)
        .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
}

private fun parsesAsJsonContainer(
    body: ByteArray,
    contentType: String?,
    charsetOverride: String?
): Boolean {
    val text = decodeBody(body, contentType, charsetOverride)
        .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
    if (!text.startsWith("{") && !text.startsWith("[")) return false
    val element = runCatching { Json.parseToJsonElement(text) }.getOrNull()
    return element is JsonObject || element is JsonArray
}

private fun mediaType(contentType: String?): String? {
    val parsed = contentType?.toMediaTypeOrNull() ?: return null
    return "${parsed.type}/${parsed.subtype}".lowercase()
}

private fun isHtmlMediaType(contentType: String?): Boolean {
    val media = mediaType(contentType) ?: return false
    return media == "text/html" ||
        media == "application/xhtml+xml" ||
        media.endsWith("+html")
}

private fun isJsonMediaType(contentType: String?): Boolean {
    val media = mediaType(contentType) ?: return false
    return media.endsWith("/json") || media.endsWith("+json")
}

private fun firstElementName(text: String): String? {
    var index = 0
    while (index < text.length) {
        while (index < text.length &&
            (text[index].isWhitespace() || text[index] == '\uFEFF')
        ) {
            index++
        }
        if (index >= text.length) return null
        if (text[index] != '<') return null
        if (text.startsWith("<!--", index)) {
            val end = text.indexOf("-->", index + 4)
            if (end < 0) return null
            index = end + 3
            continue
        }
        if (text.startsWith("<?", index)) {
            val end = text.indexOf("?>", index + 2)
            if (end < 0) return null
            index = end + 2
            continue
        }
        if (text.startsWith("<![CDATA[", index)) {
            val end = text.indexOf("]]>", index + 9)
            if (end < 0) return null
            index = end + 3
            continue
        }
        if (text.regionMatches(index, "<!DOCTYPE", 0, 9, ignoreCase = true)) {
            val end = doctypeEnd(text, index + 9)
            if (end < 0) return null
            index = end + 1
            continue
        }
        if (text.startsWith("</", index) || text.startsWith("<!", index)) return null
        var nameEnd = index + 1
        while (nameEnd < text.length && isNameChar(text[nameEnd])) nameEnd++
        if (nameEnd == index + 1) return null
        return text.substring(index + 1, nameEnd).lowercase()
    }
    return null
}

private fun isNameChar(c: Char): Boolean =
    c.isLetterOrDigit() || c == ':' || c == '-' || c == '_' || c == '.'

private fun doctypeEnd(text: String, start: Int): Int {
    var depth = 0
    var quote: Char? = null
    var index = start
    while (index < text.length) {
        val c = text[index]
        if (quote != null) {
            if (c == quote) quote = null
        } else {
            when (c) {
                '"', '\'' -> quote = c
                '[' -> depth++
                ']' -> if (depth > 0) depth--
                '>' -> if (depth == 0) return index
            }
        }
        index++
    }
    return -1
}

internal fun looksLikeHtml(text: String): Boolean {
    var prefix = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
    if (prefix.startsWith("<?xml", ignoreCase = true)) {
        val end = prefix.indexOf("?>")
        if (end < 0) return false
        prefix = prefix.substring(end + 2).trimStart(' ', '\t', '\r', '\n')
    }
    prefix = prefix.take(HTML_SNIFF_CHARS)
    if (!prefix.startsWith("<")) return false
    val lower = prefix.lowercase()
    return lower.startsWith("<!doctype html") ||
        lower.startsWith("<html") ||
        lower.startsWith("<head") ||
        lower.startsWith("<body") ||
        lower.startsWith("<title") ||
        lower.startsWith("<meta") ||
        lower.startsWith("<script") ||
        lower.startsWith("<div") ||
        lower.startsWith("<section") ||
        lower.startsWith("<article") ||
        lower.startsWith("<form") ||
        lower.startsWith("<p") ||
        lower.startsWith("<span") ||
        lower.startsWith("<!--")
}

private val FEED_ROOTS = setOf("rss", "feed", "rdf:rdf", "urlset", "sitemapindex")
private val HTML_ROOTS = setOf("html", "head", "body")

internal const val CONTENT_SNIFF_BYTES = 4096
internal const val BOT_CHECK_SNIFF_BYTES = 128 * 1024
private const val HTML_SNIFF_CHARS = 512
