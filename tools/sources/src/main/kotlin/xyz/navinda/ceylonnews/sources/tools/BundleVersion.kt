package xyz.navinda.ceylonnews.sources.tools

import java.io.PrintStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

private const val MAX_VERSION_BYTES = 2L * 1024 * 1024

private fun readAtMost(stream: java.io.InputStream, limit: Long): ByteArray {
    val buffer = ByteArray(limit.toInt())
    var total = 0
    while (total < buffer.size) {
        val count = stream.read(buffer, total, buffer.size - total)
        if (count < 0) break
        total += count
    }
    return buffer.copyOf(total)
}

/** Reads the version a published address offers, without trusting or using its contents. */
internal fun fetchBundleVersion(
    client: OkHttpClient,
    address: String,
    out: PrintStream
): Int? {
    val target = bundleAddress(address)
    if (target == null) {
        out.println("FAIL release: the address must be one HTTPS bundle address")
        return null
    }
    val request = Request.Builder().url(target).get().build()
    return try {
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                out.println(
                    "FAIL release: $target answered ${response.code}; " +
                        "cannot compare its version"
                )
                return null
            }
            val body = response.body
            val declared = body.contentLength()
            if (declared > MAX_VERSION_BYTES) {
                out.println("FAIL release: $target is larger than 2 MB")
                return null
            }
            val bytes = body.byteStream().use { stream ->
                readAtMost(stream, MAX_VERSION_BYTES + 1)
            }
            if (bytes.size.toLong() > MAX_VERSION_BYTES) {
                out.println("FAIL release: $target is larger than 2 MB")
                return null
            }
            val text = bytes.toString(Charsets.UTF_8)
            val version = try {
                Json.parseToJsonElement(text).jsonObject
                    .let { (it["version"] as? JsonPrimitive)?.intOrNull }
            } catch (error: Exception) {
                null
            }
            if (version == null || version <= 0) {
                out.println("FAIL release: $target is not a bundle with a version")
                return null
            }
            out.println("The address offers version $version.")
            version
        }
    } catch (error: Exception) {
        out.println("FAIL release: cannot read $target: ${error.message}")
        null
    }
}

/** The bundle address at a base address, so a version can be read before publishing. */
internal fun bundleAddress(address: String): String? {
    val trimmed = address.trim().trimEnd('/')
    if (trimmed.isEmpty()) return null
    val full = if (trimmed.endsWith("/bundle.json")) trimmed else "$trimmed/bundle.json"
    val url = full.toHttpUrlOrNull() ?: return null
    if (url.scheme != "https") return null
    return url.toString()
}
