package xyz.navinda.ceylonnews.ingest.net

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import okio.Buffer
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane

/** Runs one HTTP attempt with retries, body limits and host pause handling. */
internal class FetchTransport(
    baseClient: OkHttpClient,
    private val clock: Clock,
    private val wait: suspend (Long) -> Unit,
    private val scheduler: RequestScheduler,
    private val pauseStore: HostPauseStore,
    private val limits: ResponseLimits
) {
    private val client = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val removed = request.tag(RemovedHeaderNames::class.java)?.names
            if (removed.isNullOrEmpty()) {
                chain.proceed(request)
            } else {
                val cleaned = request.newBuilder().apply {
                    removed.forEach { removeHeader(it) }
                }.build()
                chain.proceed(cleaned)
            }
        }
        .build()

    suspend fun pauseFailure(scope: HostScope): FetchResult.Failed? {
        val until = pauseStore.pausedUntil(scope) ?: return null
        if (until.isAfter(clock.instant())) {
            return FetchResult.Failed(
                FailureKind.RATE_LIMITED,
                retryAt = until,
                detail = "host_pause"
            )
        }
        return null
    }

    suspend fun pauseForRateLimit(
        scope: HostScope,
        status: Int,
        retryAfter: String?
    ): FetchResult.Failed {
        val now = clock.instant()
        val delayMillis = parseRetryAfterMillis(retryAfter, now)
            ?: DEFAULT_RATE_LIMIT_PAUSE_MILLIS
        val until = now.plusMillis(delayMillis.coerceIn(0, MAX_RETRY_AFTER_MILLIS))
        pauseStore.pause(scope, until)
        return FetchResult.Failed(
            FailureKind.RATE_LIMITED,
            retryAt = until,
            detail = "status_$status"
        )
    }

    suspend fun executeWithRetry(
        template: RequestTemplate,
        scope: HostScope,
        lane: Lane,
        extraDelayMillis: Long,
        budget: RunBudget,
        resource: FetchResource
    ): AttemptOutcome {
        var attempt = 0
        while (true) {
            attempt++
            val outcome = scheduler.withPermit(scope, lane, extraDelayMillis) {
                if (!budget.takeRequest()) {
                    return@withPermit AttemptOutcome.Failure(
                        FailureKind.TOO_LARGE,
                        detail = "run_request_budget"
                    )
                }
                executeOnce(template, budget, resource)
            }
            val retry = when (outcome) {
                is AttemptOutcome.Failure ->
                    outcome.kind == FailureKind.NETWORK ||
                        outcome.kind == FailureKind.TIMEOUT

                is AttemptOutcome.Response -> shouldRetryStatus(outcome)
            }
            if (!retry || attempt >= MAX_ATTEMPTS) return outcome
            wait(backoffMillis(attempt))
        }
    }

    private fun shouldRetryStatus(response: AttemptOutcome.Response): Boolean {
        val status = response.status
        if (status !in 500..599) return false
        if (status == 503 && response.headers["Retry-After"] != null) return false
        return true
    }

    private suspend fun executeOnce(
        template: RequestTemplate,
        budget: RunBudget,
        resource: FetchResource
    ): AttemptOutcome {
        val request = template.toRequest()
        return try {
            withContext(Dispatchers.IO) {
                client.newCall(request).execute().use { response ->
                    val status = response.code
                    if (status !in 200..299) {
                        return@use AttemptOutcome.Response(
                            status = status,
                            headers = response.headers,
                            body = ByteArray(0),
                            url = request.url.toString()
                        )
                    }
                    readSuccessfulBody(response, template.url, budget, resource)
                }
            }
        } catch (error: IOException) {
            when (error) {
                is SocketTimeoutException -> AttemptOutcome.Failure(
                    FailureKind.TIMEOUT,
                    detail = error.message ?: "timeout"
                )

                is UnknownHostException -> AttemptOutcome.Failure(
                    FailureKind.NETWORK,
                    detail = error.message ?: "unknown_host"
                )

                else -> AttemptOutcome.Failure(
                    FailureKind.NETWORK,
                    detail = error.message ?: error.javaClass.simpleName
                )
            }
        }
    }

    private fun readSuccessfulBody(
        response: Response,
        url: HttpUrl,
        budget: RunBudget,
        resource: FetchResource
    ): AttemptOutcome {
        val resourceLimit = limits.bytesFor(resource)
        val budgetLimit = budget.remainingBytes
        val declared = response.body.contentLength()
        if (declared > resourceLimit) {
            return AttemptOutcome.Failure(FailureKind.TOO_LARGE, detail = "response_size")
        }
        if (declared >= 0 && declared > budgetLimit) {
            return AttemptOutcome.Failure(FailureKind.TOO_LARGE, detail = "run_byte_budget")
        }
        val allowed = minOf(resourceLimit, budgetLimit)
        val output = Buffer()
        val source = response.body.source()
        var copied = 0L
        while (true) {
            val read = source.read(output, minOf(READ_CHUNK_BYTES, allowed + 1 - copied))
            if (read == -1L) break
            copied += read
            if (copied > allowed) break
        }
        if (copied > allowed) {
            val detail = if (allowed < resourceLimit) "run_byte_budget" else "response_size"
            return AttemptOutcome.Failure(FailureKind.TOO_LARGE, detail = detail)
        }
        if (!budget.consumeBytes(copied)) {
            return AttemptOutcome.Failure(FailureKind.TOO_LARGE, detail = "run_byte_budget")
        }
        return AttemptOutcome.Response(
            status = response.code,
            headers = response.headers,
            body = output.readByteArray(),
            url = url.toString()
        )
    }

    private fun parseRetryAfterMillis(value: String?, now: Instant): Long? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val seconds = text.toLongOrNull()
        if (seconds != null) {
            return seconds.coerceIn(0, MAX_RETRY_AFTER_MILLIS / 1_000L) * 1_000L
        }
        val date = runCatching {
            ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
        }.getOrNull() ?: return null
        return Duration.between(now, date).toMillis()
            .coerceIn(0, MAX_RETRY_AFTER_MILLIS)
    }

    private fun backoffMillis(attempt: Int): Long =
        1_000L shl (attempt - 1).coerceAtMost(2)

    sealed interface AttemptOutcome {
        data class Response(
            val status: Int,
            val headers: Headers,
            val body: ByteArray,
            val url: String
        ) : AttemptOutcome

        data class Failure(
            val kind: FailureKind,
            val detail: String? = null,
            val retryAt: Instant? = null
        ) : AttemptOutcome
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
        const val READ_CHUNK_BYTES = 8_192L
        const val MAX_RETRY_AFTER_MILLIS = 24L * 60 * 60 * 1_000
        const val DEFAULT_RATE_LIMIT_PAUSE_MILLIS = 15L * 60 * 1_000
    }
}

internal fun createDefaultClient(): OkHttpClient = OkHttpClient.Builder()
    .dns(PublicOnlyDns())
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .callTimeout(30, TimeUnit.SECONDS)
    .build()
