package xyz.navinda.ceylonnews.data.content

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.model.Content

/** Compresses new block payloads and keeps the legacy JSON reader available. */
internal object StoredContentCodec {
    const val MAX_TEXT_BYTES = 100 * 1024
    const val MAX_BLOCK_BYTES = 300 * 1024
    const val MAX_HTML_BYTES = 1024 * 1024

    fun encode(json: String): ByteArray = ByteArrayOutputStream().use { output ->
        GZIPOutputStream(output).bufferedWriter(Charsets.UTF_8).use { it.write(json) }
        output.toByteArray()
    }

    fun decode(compressed: ByteArray?, legacyJson: String?): String {
        if (compressed == null) return legacyJson.orEmpty()
        return runCatching {
            GZIPInputStream(ByteArrayInputStream(compressed)).use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_BLOCK_BYTES) { "blocks_too_large" }
                    output.write(buffer, 0, read)
                }
                output.toByteArray().toString(Charsets.UTF_8)
            }
        }.getOrElse { legacyJson.orEmpty() }
    }

    fun decodeBlocks(entity: ArticleContentEntity): Content = ContentValidator.parse(
        entity.blocksVersion,
        ContentCodec.decode(decode(entity.blocksGzip, entity.blocksJson))
    )

    fun contentHash(json: String): String = MessageDigest.getInstance("SHA-256")
        .digest(json.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun truncateUtf8(value: String, maxBytes: Int): String {
        if (value.toByteArray(Charsets.UTF_8).size <= maxBytes) return value
        var chars = 0
        var bytes = 0
        while (chars < value.length) {
            val point = value.codePointAt(chars)
            val pointChars = Character.charCount(point)
            val pointBytes = String(Character.toChars(point)).toByteArray(Charsets.UTF_8).size
            if (bytes + pointBytes > maxBytes) break
            bytes += pointBytes
            chars += pointChars
        }
        return value.substring(0, chars)
    }
}
