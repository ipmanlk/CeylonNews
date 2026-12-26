package xyz.navinda.ceylonnews.data.catalog

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import xyz.navinda.ceylonnews.ingest.config.SourceBundleSignature
import xyz.navinda.ceylonnews.ingest.recipe.BundleRules

/** What asking one update address produced. */
internal sealed interface CatalogFetchOutcome {
    /** The address confirmed that its bundle is still the one matching the saved tag. */
    data class NotModified(val etag: String?) : CatalogFetchOutcome

    /** The address returned a complete bundle and its content-addressed signature. */
    data class Fetched(
        val bytes: ByteArray,
        val signature: ByteArray,
        val sha256: String,
        val etag: String?
    ) : CatalogFetchOutcome

    /** The address did not yield a complete signed bundle. */
    data class Failed(val note: String, val retryable: Boolean) : CatalogFetchOutcome
}

/** Fetches bundle bytes and the signature named by their checksum from one address. */
internal class CatalogBundleFetcher(private val client: OkHttpClient) {
    fun fetch(address: String, previousEtag: String?): CatalogFetchOutcome {
        val conditional = previousEtag != null
        val bundle = when (
            val answer =
                request(address, BUNDLE_PATH, previousEtag, BundleRules.MAX_BYTES, conditional)
        ) {
            is BodyOutcome.NotModified -> return CatalogFetchOutcome.NotModified(answer.etag)

            is BodyOutcome.Failed -> return CatalogFetchOutcome.Failed(
                answer.note,
                answer.retryable
            )

            is BodyOutcome.Content -> answer
        }
        val bytes = bundle.bytes
        val digest = catalogSha256Hex(bytes)
        val signature = request(
            address,
            "$SIGNATURES_PATH/$digest.sig",
            null,
            SourceBundleSignature.MAX_SIGNATURE_BYTES,
            conditional = false
        )
        return when (signature) {
            is BodyOutcome.Content -> CatalogFetchOutcome.Fetched(
                bytes = bytes,
                signature = signature.bytes,
                sha256 = digest,
                etag = bundle.etag
            )

            is BodyOutcome.NotModified -> CatalogFetchOutcome.Failed(
                "the signature response was not modified",
                retryable = false
            )

            is BodyOutcome.Failed -> signature.toFailure()
        }
    }

    private fun request(
        address: String,
        path: String,
        etag: String?,
        limit: Int,
        conditional: Boolean
    ): BodyOutcome {
        val request = Request.Builder()
            .url("$address/$path")
            .apply { if (etag != null) header("If-None-Match", etag) }
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                readResponse(response, limit, conditional)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IOException) {
            BodyOutcome.Failed("the address could not be reached", retryable = true)
        } catch (error: Exception) {
            BodyOutcome.Failed("the response could not be read", retryable = false)
        }
    }

    private fun readResponse(
        response: Response,
        limit: Int,
        conditional: Boolean
    ): BodyOutcome {
        if (response.code == HTTP_NOT_MODIFIED) {
            if (!conditional) {
                return BodyOutcome.Failed("an unexpected not-modified response", false)
            }
            return BodyOutcome.NotModified(response.header(ETAG))
        }
        if (response.code in HTTP_REDIRECTS) {
            return BodyOutcome.Failed("the server redirected the request", retryable = false)
        }
        if (response.code != HTTP_OK) {
            return BodyOutcome.Failed(
                "the server answered with HTTP ${response.code}",
                retryable = response.code >= HTTP_SERVER_ERROR ||
                    response.code == HTTP_TOO_MANY_REQUESTS ||
                    response.code == HTTP_TIMEOUT
            )
        }
        val body = response.body
        if (body.contentLength() > limit) {
            return BodyOutcome.Failed("the response was too large", retryable = false)
        }
        val bytes = try {
            readBounded(body.byteStream(), limit)
        } catch (error: IOException) {
            return BodyOutcome.Failed("the body was interrupted", retryable = true)
        }
        if (bytes == null) {
            return BodyOutcome.Failed("the response was too large", retryable = false)
        }
        return BodyOutcome.Content(bytes, response.header(ETAG))
    }

    private fun readBounded(input: InputStream, limit: Int): ByteArray? {
        input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > limit) return null
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }
    }

    private sealed interface BodyOutcome {
        data class NotModified(val etag: String?) : BodyOutcome

        data class Content(val bytes: ByteArray, val etag: String?) : BodyOutcome

        data class Failed(val note: String, val retryable: Boolean) : BodyOutcome
    }

    private fun BodyOutcome.toFailure(): CatalogFetchOutcome.Failed = when (this) {
        is BodyOutcome.Failed -> CatalogFetchOutcome.Failed(note, retryable)

        is BodyOutcome.NotModified ->
            CatalogFetchOutcome.Failed("an unexpected not-modified response", retryable = false)

        is BodyOutcome.Content ->
            CatalogFetchOutcome.Failed("the response was not handled", retryable = false)
    }

    private companion object {
        const val BUNDLE_PATH = "bundle.json"
        const val SIGNATURES_PATH = "signatures"
        const val HTTP_OK = 200
        const val HTTP_NOT_MODIFIED = 304
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val HTTP_TIMEOUT = 408
        const val HTTP_SERVER_ERROR = 500
        const val ETAG = "ETag"
        val HTTP_REDIRECTS = 300..399
    }
}

/** The lowercase SHA-256 checksum used to name the signature and record a bundle. */
internal fun catalogSha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
