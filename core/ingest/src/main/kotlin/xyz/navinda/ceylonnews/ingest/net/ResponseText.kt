package xyz.navinda.ceylonnews.ingest.net

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import okhttp3.MediaType.Companion.toMediaTypeOrNull

private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
private val UTF16_LE_BOM = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
private val UTF16_BE_BOM = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
private val XML_ENCODING =
    Regex("encoding\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)

internal fun decodeBody(bytes: ByteArray, contentType: String?, charsetOverride: String?): String {
    if (bytes.hasPrefix(UTF8_BOM)) {
        return bytes.copyOfRange(3, bytes.size).toString(StandardCharsets.UTF_8)
    }
    if (bytes.hasPrefix(UTF16_LE_BOM)) {
        return bytes.copyOfRange(2, bytes.size).toString(StandardCharsets.UTF_16LE)
    }
    if (bytes.hasPrefix(UTF16_BE_BOM)) {
        return bytes.copyOfRange(2, bytes.size).toString(StandardCharsets.UTF_16BE)
    }
    val override = charsetOverride?.let(::charsetOrNull)
    val declared = contentType?.toMediaTypeOrNull()?.charset(null)
        ?: xmlCharset(bytes)
        ?: StandardCharsets.UTF_8
    return bytes.toString(override ?: declared)
}

private fun ByteArray.hasPrefix(prefix: ByteArray): Boolean =
    size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

private fun xmlCharset(bytes: ByteArray): Charset? {
    val prefix = String(bytes, 0, minOf(200, bytes.size), StandardCharsets.US_ASCII)
    val name = XML_ENCODING.find(prefix)?.groupValues?.getOrNull(1) ?: return null
    return charsetOrNull(name)
}

private fun charsetOrNull(name: String): Charset? =
    runCatching { Charset.forName(name) }.getOrNull()
