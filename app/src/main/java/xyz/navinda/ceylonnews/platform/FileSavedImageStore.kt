package xyz.navinda.ceylonnews.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.ingest.net.PublicOnlyDns

/** Whether the reader's data settings allow downloading a saved article image. */
internal interface ImageDownloadPolicy {
    suspend fun allowsDownload(): Boolean
}

/** Applies the stored image policy, including the current metered connection. */
@Singleton
internal class SettingsImageDownloadPolicy @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository
) : ImageDownloadPolicy {
    override suspend fun allowsDownload(): Boolean = when (settings.current().imageLoading) {
        ImageLoading.Always -> true
        ImageLoading.Never -> false
        ImageLoading.UnmeteredOnly -> !isMetered()
    }

    private fun isMetered(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}

/** Binds the app settings to the saved-image download gate. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class ImageDownloadPolicyModule {
    @Binds
    @Singleton
    abstract fun bindImageDownloadPolicy(
        policy: SettingsImageDownloadPolicy
    ): ImageDownloadPolicy
}

/** Copies a small verified publisher image into app-private storage while saved. */
@Singleton
class FileSavedImageStore internal constructor(
    context: Context,
    client: OkHttpClient,
    private val downloadPolicy: ImageDownloadPolicy
) : SavedImageStore {
    @Inject
    internal constructor(
        @ApplicationContext context: Context,
        downloadPolicy: ImageDownloadPolicy
    ) : this(context, downloadClient(), downloadPolicy)

    constructor(context: Context, client: OkHttpClient) :
        this(context, client, AlwaysImageDownloadPolicy)

    private val root = File(context.filesDir, "saved")
    private val activationMutex = Mutex()
    private val pinLocks = List(32) { Mutex() }
    private val client = client.newBuilder()
        .cache(null)
        .dns(PublicOnlyDns())
        .build()

    override suspend fun pin(articleId: String, imageUrl: String, referer: String?): String? =
        withContext(Dispatchers.IO) {
            if (!downloadPolicy.allowsDownload()) return@withContext null
            if (!ARTICLE_ID.matches(articleId)) return@withContext null
            val url = imageUrl.toHttpUrlOrNull()
                ?.takeIf { it.isHttps && isPublicHost(it.host) }
                ?: return@withContext null
            pinLock(articleId).withLock {
                pinLocked(articleId, url, referer)
            }
        }

    private suspend fun CoroutineScope.pinLocked(
        articleId: String,
        url: HttpUrl,
        referer: String?
    ): String? {
        val directory = File(root, articleId)
        val target = File(directory, IMAGE_FILE)
        if (target.isFile) return Uri.fromFile(target).toString()
        ensureActive()
        check(directory.mkdirs() || directory.isDirectory) { "saved_image_store_unavailable" }
        val request = Request.Builder()
            .url(url)
            .apply { referer?.takeIf(String::isNotBlank)?.let { header("Referer", it) } }
            .build()
        ensureActive()
        return client.newCall(request).execute().use { response ->
            ensureActive()
            if (!response.isSuccessful || !response.request.url.isHttps ||
                !isPublicHost(response.request.url.host)
            ) {
                return null
            }
            val body = response.body
            val mediaType = body.contentType()
            if (mediaType?.type != "image" || mediaType.subtype == "svg+xml") {
                return null
            }
            if (body.contentLength() > MAX_IMAGE_BYTES) return null
            val temporary = File.createTempFile("image-", ".tmp", directory)
            try {
                body.byteStream().use { input ->
                    FileOutputStream(temporary).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var bytes = 0L
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            bytes += count
                            require(bytes <= MAX_IMAGE_BYTES) { "saved_image_too_large" }
                            output.write(buffer, 0, count)
                        }
                        require(bytes > 0) { "saved_image_empty" }
                        output.fd.sync()
                    }
                }
                activationMutex.withLock {
                    ensureActive()
                    if (target.isFile) {
                        Uri.fromFile(target).toString()
                    } else {
                        val existingBytes = sizeBytesOnDisk(excluding = temporary)
                        if (existingBytes >= SOFT_BUDGET_BYTES ||
                            existingBytes + temporary.length() > HARD_BUDGET_BYTES
                        ) {
                            null
                        } else {
                            check(temporary.renameTo(target)) { "saved_image_activation_failed" }
                            Uri.fromFile(target).toString()
                        }
                    }
                }
            } finally {
                temporary.delete()
                if (directory.listFiles().isNullOrEmpty()) directory.delete()
            }
        }
    }

    private fun pinLock(articleId: String): Mutex =
        pinLocks[(articleId.hashCode() and Int.MAX_VALUE) % pinLocks.size]

    override suspend fun unpin(articleId: String) = withContext(Dispatchers.IO) {
        if (ARTICLE_ID.matches(articleId)) File(root, articleId).deleteRecursively()
    }

    override suspend fun pruneOrphans(savedArticleIds: Set<String>) {
        withContext(Dispatchers.IO) {
            root.listFiles()?.forEach { directory ->
                if (directory.name !in savedArticleIds) directory.deleteRecursively()
            }
        }
    }

    override suspend fun sizeBytes(): Long = withContext(Dispatchers.IO) { sizeBytesOnDisk() }

    override suspend fun clearAll() {
        withContext(Dispatchers.IO) { root.deleteRecursively() }
    }

    private fun sizeBytesOnDisk(excluding: File? = null): Long =
        root.walkTopDown()
            .filter { it.isFile && it != excluding }
            .sumOf(File::length)

    private fun isPublicHost(host: String): Boolean {
        val value = host.lowercase()
        if (value == "localhost" || value.endsWith(".local")) return false
        if (value.endsWith(".localhost") || value.endsWith(".internal")) return false
        if (value.contains(':') || value.firstOrNull()?.isDigit() == true) {
            return runCatching {
                PublicOnlyDns().lookup(value).isNotEmpty()
            }.getOrDefault(false)
        }
        return true
    }

    private companion object {
        val ARTICLE_ID = Regex("^[a-f0-9]{64}$")
        const val IMAGE_FILE = "image"
        const val MAX_IMAGE_BYTES = 5L * 1024 * 1024
        const val SOFT_BUDGET_BYTES = 15L * 1024 * 1024
        const val HARD_BUDGET_BYTES = 25L * 1024 * 1024
    }
}

private object AlwaysImageDownloadPolicy : ImageDownloadPolicy {
    override suspend fun allowsDownload(): Boolean = true
}

/** The client for stored images: public addresses only, and no redirects to other hosts. */
private fun downloadClient(): OkHttpClient = OkHttpClient.Builder()
    .dns(PublicOnlyDns())
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .callTimeout(30, TimeUnit.SECONDS)
    .build()
