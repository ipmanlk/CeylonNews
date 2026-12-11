package xyz.navinda.ceylonnews.ingest.http

import java.io.IOException
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.Dns
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer

data class HttpResult(val url: String, val status: Int, val headers: Headers, val body: ByteArray) {
    val notModified: Boolean get() = status == 304

    fun bodyText(charsetOverride: String? = null): String {
        when {
            hasPrefix(
                UTF8_BOM
            ) -> return body.copyOfRange(3, body.size).toString(StandardCharsets.UTF_8)

            hasPrefix(UTF16_LE_BOM) -> {
                return body.copyOfRange(2, body.size).toString(StandardCharsets.UTF_16LE)
            }

            hasPrefix(UTF16_BE_BOM) -> {
                return body.copyOfRange(2, body.size).toString(StandardCharsets.UTF_16BE)
            }
        }
        val configured = charsetOverride?.let { Charset.forName(it) }
        val declared = headers["Content-Type"]?.toMediaTypeOrNull()?.charset(null)
            ?: xmlCharset()
            ?: StandardCharsets.UTF_8
        return body.toString(configured ?: declared)
    }

    private fun hasPrefix(prefix: ByteArray): Boolean =
        body.size >= prefix.size && prefix.indices.all { body[it] == prefix[it] }

    private fun xmlCharset(): Charset? {
        val prefix = String(body, 0, minOf(200, body.size), StandardCharsets.US_ASCII)
        val name = XML_ENCODING.find(prefix)?.groupValues?.getOrNull(1) ?: return null
        return runCatching { Charset.forName(name) }.getOrNull()
    }

    private companion object {
        val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val UTF16_LE_BOM = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        val UTF16_BE_BOM = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
        val XML_ENCODING = Regex("encoding\\s*=\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
    }
}

class ResponseTooLargeException(val limitBytes: Int) :
    IOException(
        "Response exceeded $limitBytes bytes"
    )

class NetworkHttpException(cause: IOException) : IOException(cause)

/** Executes bounded, rate-limited GETs using the app's shared HTTP cache. */
class HttpFetcher(
    client: OkHttpClient,
    private val gate: RequestGate = RequestGate(),
    private val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    private val retryDelay: suspend (Long) -> Unit = { delay(it) }
) {
    private val client = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        crawlDelayMillis: Long = 0,
        responseByteLimit: Int = maxResponseBytes,
        publisherHost: String? = null
    ): HttpResult {
        var request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .get()
            .build()
        var redirects = 0
        while (true) {
            if (publisherHost != null && !publisherHostMatches(request.url.host, publisherHost)) {
                throw PublisherHostException()
            }
            val result = gate.withPermit(request.url.host, crawlDelayMillis) {
                executeWithRetry(request, responseByteLimit)
            }
            val location = result.headers["Location"]
            val redirectUrl = if (result.status in REDIRECT_CODES && location != null) {
                request.url.resolve(location)
            } else {
                null
            } ?: return result
            if (redirects >= MAX_REDIRECTS) throw IOException("http_redirect_limit")
            if (publisherHost != null && !publisherHostMatches(redirectUrl.host, publisherHost)) {
                throw PublisherHostException()
            }
            if (publisherHost != null && request.url.isHttps && !redirectUrl.isHttps) {
                throw PublisherHostException()
            }
            request = redirectRequest(request, redirectUrl)
            redirects++
        }
    }

    /**
     * Follows a redirect without carrying credentials or validators to a
     * different origin. A publisher can redirect a feed to a CDN; that CDN
     * must not receive the app's conditional or authorization headers.
     */
    private fun redirectRequest(request: Request, redirectUrl: HttpUrl): Request {
        val sameOrigin = request.url.scheme == redirectUrl.scheme &&
            request.url.host == redirectUrl.host &&
            request.url.port == redirectUrl.port
        return request.newBuilder().url(redirectUrl).apply {
            if (!sameOrigin) {
                removeHeader("Authorization")
                removeHeader("Cookie")
                removeHeader("Proxy-Authorization")
                removeHeader("If-None-Match")
                removeHeader("If-Modified-Since")
            }
        }.build()
    }

    private fun publisherHostMatches(host: String, publisherHost: String): Boolean =
        host.equals(publisherHost, ignoreCase = true) ||
            host.endsWith(".$publisherHost", ignoreCase = true)

    private suspend fun executeWithRetry(request: Request, responseByteLimit: Int): HttpResult {
        var attempt = 0
        while (true) {
            attempt++
            val result = try {
                withContext(Dispatchers.IO) {
                    client.newCall(request).execute().use { response ->
                        response.toResult(responseByteLimit)
                    }
                }
            } catch (error: ResponseTooLargeException) {
                throw error
            } catch (error: IOException) {
                if (attempt >= MAX_ATTEMPTS) throw NetworkHttpException(error)
                retryDelay(backoffMillis(attempt))
                continue
            }
            if (!shouldRetry(result.status) || attempt >= MAX_ATTEMPTS) return result
            retryDelay(retryAfterMillis(result.headers["Retry-After"]) ?: backoffMillis(attempt))
        }
    }

    private fun Response.toResult(maxBytes: Int): HttpResult {
        val output = Buffer()
        val source = body.source()
        var copied = 0L
        while (copied <= maxBytes) {
            val read = source.read(output, minOf(8192L, maxBytes.toLong() + 1 - copied))
            if (read == -1L) break
            copied += read
        }
        if (copied > maxBytes) throw ResponseTooLargeException(maxBytes)
        return HttpResult(request.url.toString(), code, headers, output.readByteArray())
    }

    private fun shouldRetry(status: Int): Boolean = status == 429 || status in 500..599

    private fun backoffMillis(attempt: Int): Long = 1_000L shl (attempt - 1).coerceAtMost(2)

    private fun retryAfterMillis(value: String?): Long? {
        val retryAfter = value?.trim() ?: return null
        val delayMillis = retryAfter.toLongOrNull()?.times(1_000L)
            ?: runCatching {
                ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant()
                    .toEpochMilli() - Instant.now().toEpochMilli()
            }.getOrNull()
            ?: return null
        return delayMillis.coerceIn(0, MAX_RETRY_AFTER_MILLIS)
    }

    private companion object {
        const val DEFAULT_MAX_RESPONSE_BYTES = 5 * 1024 * 1024
        const val MAX_ATTEMPTS = 3
        const val MAX_RETRY_AFTER_MILLIS = 30_000L
        const val MAX_REDIRECTS = 10
        val REDIRECT_CODES = setOf(300, 301, 302, 303, 307, 308)
    }
}

class PublisherHostException : IOException("publisher_host_rejected")

/** Applies the app-wide and per-host request limits. */
class RequestGate(
    private val globalLimit: Int = 4,
    private val perHostLimit: Int = 2,
    private val minimumHostSpacingMillis: Long = 5_000L,
    private val nowNanos: () -> Long = System::nanoTime,
    private val wait: suspend (Long) -> Unit = { delay(it) }
) {
    private val global = Semaphore(globalLimit)
    private val hosts = ConcurrentHashMap<String, HostGate>()

    suspend fun <T> withPermit(
        host: String,
        crawlDelayMillis: Long = 0,
        block: suspend () -> T
    ): T {
        global.acquire()
        try {
            val hostGate = hosts.computeIfAbsent(host) { HostGate(perHostLimit) }
            hostGate.semaphore.acquire()
            try {
                hostGate.spacingMutex.withLock {
                    val waitNanos = hostGate.nextStartNanos - nowNanos()
                    if (waitNanos > 0) wait(waitNanos / 1_000_000L)
                    hostGate.nextStartNanos = nowNanos() + TimeUnit.MILLISECONDS.toNanos(
                        maxOf(minimumHostSpacingMillis, crawlDelayMillis)
                    )
                }
                return block()
            } finally {
                hostGate.semaphore.release()
            }
        } finally {
            global.release()
        }
    }

    private class HostGate(limit: Int) {
        val semaphore = Semaphore(limit)
        val spacingMutex = Mutex()
        var nextStartNanos = 0L
    }
}

/** Creates the mobile client with bounded calls, a disk cache, and source headers. */
object IngestHttpClient {
    fun create(
        cache: Cache,
        userAgent: String,
        dns: Dns = Dns.SYSTEM
    ): OkHttpClient = OkHttpClient.Builder()
        .cache(cache)
        .dns(dns)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", userAgent)
                .header("X-Ceylon-News", "1")
                .build()
            chain.proceed(request)
        }
        .build()
}
