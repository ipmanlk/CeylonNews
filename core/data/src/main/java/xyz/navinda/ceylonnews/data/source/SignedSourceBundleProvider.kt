package xyz.navinda.ceylonnews.data.source

import android.content.Context
import android.util.AtomicFile
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.config.SourceBundle
import xyz.navinda.ceylonnews.ingest.config.SourceBundleSignature

/** Verifies and atomically activates signed source catalogs from the app domain. */
@Singleton
internal class SignedSourceBundleProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    @Named("ingest_http_cache") private val client: OkHttpClient,
    private val clock: Clock,
    @Named("source_bundle_base_url") baseUrl: String,
    private val verifier: SourceBundleSignature
) : SourceBundleProvider {
    private val mutex = Mutex()
    private val origin = baseUrl.trim().takeIf(String::isNotEmpty)?.toHttpUrlOrNull()
    private val root = File(context.filesDir, "source_bundles")
    private val pointer = AtomicFile(File(root, "active_version"))
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val bundled = BundledSourceBundleProvider(context.classLoader, verifier)

    override suspend fun active(): SourceBundle = withContext(Dispatchers.IO) {
        if (origin == null) {
            bundled.active()
        } else {
            val packaged = bundled.active()
            val cached = loadCached()
            cached?.takeIf { it.bundleVersion >= packaged.bundleVersion } ?: packaged
        }
    }

    override suspend fun update(force: Boolean): Result<Boolean> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val endpoint = origin ?: return@withContext Result.success(false)
            val base = endpoint.toString().trimEnd('/')
            try {
                val packaged = bundled.active()
                val current = loadCached()
                    ?.takeIf { it.bundleVersion >= packaged.bundleVersion }
                    ?: packaged
                val now = clock.nowMillis()
                val nextCheck = preferences.getLong(KEY_NEXT_CHECK, 0L)
                if (!force && now < nextCheck) return@withContext Result.success(false)

                val cached = pointer.baseFile.exists()
                val etag = preferences.getString(KEY_ETAG, null).takeIf { cached }

                val request = Request.Builder()
                    .url("$base/bundle.json")
                    .cacheControl(CacheControl.FORCE_NETWORK)
                    .header("Accept", "application/json")
                    .apply { if (etag != null) header("If-None-Match", etag) }
                    .build()
                val payload: ByteArray
                val responseEtag: String?
                client.newCall(request).execute().use { response ->
                    requireTrustedResponse(response.request.url)
                    if (response.code == HTTP_NOT_MODIFIED) {
                        scheduleNextCheck(now)
                        return@withContext Result.success(false)
                    }
                    check(response.isSuccessful) { "source_bundle_http_${response.code}" }
                    payload = readBounded(response.body, SourceBundleSignature.MAX_BUNDLE_BYTES)
                    responseEtag = response.header("ETag")
                }
                val digest = sha256(payload)
                val signatureRequest = Request.Builder()
                    .url("$base/signatures/$digest.sig")
                    .build()
                val detached = client.newCall(signatureRequest).execute().use { response ->
                    requireTrustedResponse(response.request.url)
                    check(response.isSuccessful) { "source_signature_http_${response.code}" }
                    readBounded(response.body, SourceBundleSignature.MAX_SIGNATURE_BYTES)
                }
                val updated = verifier.verify(payload, detached)
                require(updated.bundleVersion > current.bundleVersion) {
                    "source_bundle_version_not_increasing"
                }
                writeBundle(updated.bundleVersion, payload, detached)
                preferences.edit {
                    putString(KEY_ETAG, responseEtag)
                    putLong(KEY_NEXT_CHECK, nextCheckAt(now))
                }
                Result.success(true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                preferences.edit {
                    putLong(KEY_NEXT_CHECK, clock.nowMillis() + RETRY_MILLIS)
                }
                Result.failure(error)
            }
        }
    }

    override suspend fun reset(): Result<SourceBundle> = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                pointer.delete()
                root.listFiles().orEmpty().filter {
                    it.isDirectory
                }.forEach(File::deleteRecursively)
                preferences.edit { clear() }
                Result.success(bundled.active())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
    }

    private fun loadCached(): SourceBundle? {
        val version = runCatching {
            pointer.openRead().bufferedReader().use { it.readLine().toLong() }
        }.getOrNull() ?: return null
        val versionDirectory = File(root, version.toString())
        val payload = File(versionDirectory, BUNDLE_FILE).takeIf(File::isFile)?.readBytes()
            ?: return discardCache()
        val detached = File(versionDirectory, SIGNATURE_FILE).takeIf(File::isFile)?.readBytes()
            ?: return discardCache()
        return runCatching {
            verifier.verify(payload, detached).also {
                require(it.bundleVersion == version) { "source_cache_version_mismatch" }
            }
        }.getOrElse {
            discardCache()
        }
    }

    private fun discardCache(): SourceBundle? {
        pointer.delete()
        preferences.edit { remove(KEY_ETAG) }
        return null
    }

    private fun writeBundle(version: Long, payload: ByteArray, detached: ByteArray) {
        val directory = File(root, version.toString())
        check(directory.mkdirs() || directory.isDirectory) { "source_cache_unavailable" }
        writeAtomic(File(directory, BUNDLE_FILE), payload)
        writeAtomic(File(directory, SIGNATURE_FILE), detached)
        val pointerStream = pointer.startWrite()
        try {
            pointerStream.write("$version\n".toByteArray(Charsets.US_ASCII))
            pointer.finishWrite(pointerStream)
        } catch (error: Exception) {
            pointer.failWrite(pointerStream)
            throw error
        }
        root.listFiles().orEmpty()
            .filter { it.isDirectory && it.name != version.toString() }
            .forEach(File::deleteRecursively)
    }

    private fun writeAtomic(file: File, bytes: ByteArray) {
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            atomic.failWrite(stream)
            throw error
        }
    }

    private fun readBounded(body: ResponseBody?, limit: Int): ByteArray {
        val source = checkNotNull(body) { "source_response_empty" }.byteStream()
        return source.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                require(total <= limit) { "source_response_too_large" }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }

    private fun requireTrustedResponse(url: HttpUrl) {
        val endpoint = origin ?: throw IllegalArgumentException("source_bundle_disabled")
        require(
            url.scheme == endpoint.scheme &&
                url.host == endpoint.host &&
                url.port == endpoint.port
        ) { "source_bundle_redirect_rejected" }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private fun scheduleNextCheck(now: Long) {
        preferences.edit { putLong(KEY_NEXT_CHECK, nextCheckAt(now)) }
    }

    private fun nextCheckAt(now: Long): Long = now + DAY_MILLIS + Random.nextLong(JITTER_MILLIS)

    private companion object {
        const val PREFERENCES = "source_bundle_updates"
        const val KEY_ETAG = "etag"
        const val KEY_NEXT_CHECK = "next_check_at"
        const val BUNDLE_FILE = "bundle.json"
        const val SIGNATURE_FILE = "bundle.sig"
        const val HTTP_NOT_MODIFIED = 304
        const val DAY_MILLIS = 24 * 60 * 60 * 1000L
        const val JITTER_MILLIS = 2 * 60 * 60 * 1000L
        const val RETRY_MILLIS = 15 * 60 * 1000L
    }
}
