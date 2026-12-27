package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.InputStream
import java.io.PrintStream
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import xyz.navinda.ceylonnews.ingest.net.PublicOnlyDns
import xyz.navinda.ceylonnews.ingest.recipe.BundleRead
import xyz.navinda.ceylonnews.ingest.recipe.BundleReader
import xyz.navinda.ceylonnews.ingest.recipe.BundleSignatureKeys

private const val MAX_BUNDLE_BYTES = 2L * 1024 * 1024
private val MAX_SIGNATURE_BYTES = BundleSignatureKeys.MAX_SIGNATURE_BYTES.toLong()
private const val SHORT_CACHE_SECONDS = 5 * 60L

/**
 * Downloads a published bundle the way the app does: first `bundle.json`, then the
 * signature named by the checksum of those exact bytes. It then checks the signature,
 * the version and the checksum against the publish log, so a phone would accept what
 * is on the host and it is the release the log records.
 */
internal class VerifyCommand(
    private val sources: File,
    private val out: PrintStream = System.out,
    private val client: OkHttpClient = verifyClient(allowLocal = false),
    private val reader: BundleReader = BundleReader(),
    private val allowLocal: Boolean = false
) {
    fun run(address: String): Boolean {
        val bundleUrl = bundleUrl(address) ?: return false
        if (allowLocal && bundleUrl.scheme == "http") {
            out.println(
                "Local test mode: HTTP is used for this loopback address only; " +
                    "the app downloads over HTTPS."
            )
        }
        out.println("Downloading $bundleUrl...")
        val bundleBytes = download(
            bundleUrl,
            "bundle.json",
            MAX_BUNDLE_BYTES,
            missing = "Upload bundle.json at ${baseOf(bundleUrl)} and check that the " +
                "address points at that folder."
        ) ?: return false
        val digest = sha256(bundleBytes)
        out.println("  ${bundleBytes.size} bytes, sha256 $digest")

        val signatureUrl = parentUrl(bundleUrl).newBuilder()
            .addPathSegment("signatures")
            .addPathSegment("$digest.sig")
            .build()
        out.println("Downloading $signatureUrl...")
        val signatureBytes = download(
            signatureUrl,
            "signatures/$digest.sig",
            MAX_SIGNATURE_BYTES,
            missing = "The signature is missing. Upload the whole signatures folder " +
                "next to bundle.json, before uploading bundle.json itself."
        ) ?: return false
        out.println("  ${signatureBytes.size} bytes")

        val read = reader.read(bundleBytes, signatureBytes)
        if (read is BundleRead.Rejected) {
            out.println("FAIL verify: the app would refuse this bundle:")
            read.problems.take(10).forEach { out.println("  $it") }
            if (read.problems.size > 10) out.println("  ... and more")
            return false
        }
        val accepted = read as BundleRead.Accepted
        out.println("Signature: valid, key ${accepted.keyId}")
        if (accepted.refused.isNotEmpty()) {
            out.println(
                "warning: ${accepted.refused.size} pipeline(s) in this bundle would be " +
                    "refused by the app; run make sources-release to build a clean bundle."
            )
            accepted.refused.take(5).forEach { out.println("  $it") }
        }

        val log = try {
            PublishLog(sources.resolve("published.json")).read()
        } catch (error: Exception) {
            out.println("FAIL verify: the publish log cannot be read: ${error.message}")
            return false
        }
        val version = accepted.envelope.version
        val newest = log.maxOfOrNull { it.version } ?: 0
        val entry = log.firstOrNull { it.version == version }
        if (entry == null) {
            out.println(
                "FAIL verify: the host offers version $version, which is not in " +
                    "sources/published.json. Only a bundle made by make sources-release " +
                    "may be uploaded; run make sources-release and upload its sources/dist."
            )
            return false
        }
        if (version < newest) {
            out.println(
                "FAIL verify: the host offers version $version, but the newest published " +
                    "version is $newest. The host is serving an old file or a cached copy; " +
                    "upload the current sources/dist and clear the host cache."
            )
            return false
        }
        if (entry.sha256 != digest) {
            out.println(
                "FAIL verify: the bundle on the host has sha256 $digest, but the publish " +
                    "log records ${entry.sha256} for version $version. The file changed " +
                    "after it was signed; upload sources/dist/bundle.json unchanged."
            )
            return false
        }
        if (entry.publishedAt != accepted.envelope.publishedAt) {
            out.println(
                "FAIL verify: the bundle says it was published at " +
                    "${accepted.envelope.publishedAt}, but the publish log records " +
                    "${entry.publishedAt} for version $version. Upload the bundle from " +
                    "the same release."
            )
            return false
        }

        val signatures = accepted.pipelines.size
        out.println(
            "Version $version is the newest in the publish log, checksum matches, " +
                "and $signatures pipeline(s) are in it."
        )
        out.println("PASS verify: phones will accept version $version.")
        return true
    }

    private fun bundleUrl(address: String): HttpUrl? {
        val trimmed = address.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            out.println(
                "FAIL verify: give the update address, for example " +
                    "URL=https://your-host.example/recipes"
            )
            return null
        }
        val bundleText = if (trimmed.endsWith("/bundle.json")) trimmed else "$trimmed/bundle.json"
        val url = bundleText.toHttpUrlOrNull()
        if (url == null) {
            out.println("FAIL verify: that is not one web address: $address")
            return null
        }
        if (url.scheme == "https") return url
        if (allowLocal && url.scheme == "http" && isLoopback(url.host)) return url
        val reason = if (url.scheme == "http" && isLoopback(url.host)) {
            "pass --local to test a loopback address over HTTP"
        } else {
            "the app downloads updates over HTTPS only"
        }
        out.println("FAIL verify: the address must use HTTPS; $reason.")
        return null
    }

    /**
     * Reads one file without following redirects, the way the app's updater does.
     * Returns null after printing what the owner has to fix on the host.
     */
    private fun download(
        url: HttpUrl,
        label: String,
        maxBytes: Long,
        missing: String
    ): ByteArray? {
        val request = Request.Builder().url(url).get().build()
        return try {
            client.newCall(request).execute().use { response ->
                if (response.code in 300..399) {
                    val target = response.header("Location").orEmpty()
                    out.println(
                        "FAIL verify: $url answered ${response.code} with a redirect" +
                            (if (target.isBlank()) "" else " to $target") +
                            ". The app never follows redirects, so it would get nothing. " +
                            "Turn the redirect off on the host and serve $label at the " +
                            "address itself."
                    )
                    return null
                }
                if (!response.isSuccessful) {
                    out.println(
                        "FAIL verify: $url answered ${response.code} ${response.message}. " +
                            missing
                    )
                    return null
                }
                response.header("Cache-Control")?.let { header ->
                    cacheWarning(url, header)?.let(out::println)
                }
                val declared = response.body.contentLength()
                if (declared > maxBytes) {
                    out.println("FAIL verify: $label is larger than ${maxBytes / 1024} KB.")
                    return null
                }
                val bytes = response.body.byteStream().use { readAtMost(it, maxBytes + 1) }
                if (bytes.size.toLong() > maxBytes) {
                    out.println("FAIL verify: $label is larger than ${maxBytes / 1024} KB.")
                    return null
                }
                bytes
            }
        } catch (error: Exception) {
            out.println("FAIL verify: cannot read $url: ${error.message}")
            null
        }
    }

    /** Warns when a host lets a copy of the bundle stay cached for too long. */
    private fun cacheWarning(url: HttpUrl, header: String): String? {
        val seconds = header.split(',')
            .mapNotNull { part ->
                val name = part.substringBefore('=').trim().lowercase()
                if (name != "max-age" && name != "s-maxage") return@mapNotNull null
                part.substringAfter('=', "").trim().toLongOrNull()
            }
            .maxOrNull()
            ?: return null
        if (seconds <= SHORT_CACHE_SECONDS) return null
        val minutes = seconds / 60
        return "warning: $url may be cached for $minutes minute(s). A phone could keep " +
            "seeing the old bundle for that long; set Cache-Control max-age to 300 or less."
    }

    private fun baseOf(url: HttpUrl): String = parentUrl(url).toString()

    private fun parentUrl(url: HttpUrl): HttpUrl =
        url.newBuilder().removePathSegment(url.pathSize - 1).build()

    private fun isLoopback(host: String): Boolean =
        host == "localhost" || host == "::1" || host.startsWith("127.")

    private fun sha256(bytes: ByteArray): String = CorpusFiles.sha256(bytes)
}

private fun readAtMost(stream: InputStream, limit: Long): ByteArray {
    val buffer = ByteArray(limit.toInt())
    var total = 0
    while (total < buffer.size) {
        val count = stream.read(buffer, total, buffer.size - total)
        if (count < 0) break
        total += count
    }
    return buffer.copyOf(total)
}

/** A client with the app updater's redirect and timeout rules, without public DNS in local tests. */
internal fun verifyClient(allowLocal: Boolean): OkHttpClient = OkHttpClient.Builder()
    .apply { if (!allowLocal) dns(PublicOnlyDns()) }
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .callTimeout(30, TimeUnit.SECONDS)
    .build()
