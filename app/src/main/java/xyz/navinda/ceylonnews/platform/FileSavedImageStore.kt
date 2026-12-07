package xyz.navinda.ceylonnews.platform

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import xyz.navinda.ceylonnews.data.cache.SavedImageStore

/** Copies a small verified publisher image into app-private storage while saved. */
@Singleton
class FileSavedImageStore @Inject constructor(
    @ApplicationContext context: Context,
    @Named("ingest_http_cache") client: OkHttpClient
) : SavedImageStore {
    private val root = File(context.filesDir, "saved")
    private val activationMutex = Mutex()
    private val client = client.newBuilder()
        .cache(null)
        .dns(
            object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val addresses = Dns.SYSTEM.lookup(hostname).filter(::isPublicAddress)
                    if (addresses.isEmpty()) throw UnknownHostException("non_public_image_host")
                    return addresses
                }
            }
        )
        .build()

    override suspend fun pin(articleId: String, imageUrl: String, referer: String?): String? =
        withContext(Dispatchers.IO) {
            if (!ARTICLE_ID.matches(articleId)) return@withContext null
            val url = imageUrl.toHttpUrlOrNull()
                ?.takeIf { it.isHttps && isPublicHost(it.host) }
                ?: return@withContext null
            val directory = File(root, articleId)
            val target = File(directory, IMAGE_FILE)
            if (target.isFile) return@withContext Uri.fromFile(target).toString()
            check(directory.mkdirs() || directory.isDirectory) { "saved_image_store_unavailable" }
            val request = Request.Builder()
                .url(url)
                .apply { referer?.takeIf(String::isNotBlank)?.let { header("Referer", it) } }
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful || !response.request.url.isHttps ||
                    !isPublicHost(response.request.url.host)
                ) {
                    return@withContext null
                }
                val body = response.body
                val mediaType = body.contentType()
                if (mediaType?.type != "image" || mediaType.subtype == "svg+xml") {
                    return@withContext null
                }
                if (body.contentLength() > MAX_IMAGE_BYTES) return@withContext null
                val temporary = File.createTempFile("image-", ".tmp", directory)
                try {
                    body.byteStream().use { input ->
                        FileOutputStream(temporary).use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var bytes = 0L
                            while (true) {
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
                        if (target.isFile) return@withLock Uri.fromFile(target).toString()
                        val existingBytes = sizeBytesOnDisk(excluding = temporary)
                        if (existingBytes >= SOFT_BUDGET_BYTES ||
                            existingBytes + temporary.length() > HARD_BUDGET_BYTES
                        ) {
                            return@withLock null
                        }
                        check(temporary.renameTo(target)) { "saved_image_activation_failed" }
                        Uri.fromFile(target).toString()
                    }
                } finally {
                    temporary.delete()
                    if (directory.listFiles().isNullOrEmpty()) directory.delete()
                }
            }
        }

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
            return runCatching { InetAddress.getByName(value) }
                .getOrNull()?.let(::isPublicAddress) == true
        }
        return true
    }

    private fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress
        ) {
            return false
        }
        return when (address) {
            is Inet4Address -> {
                val bytes = address.address.map { it.toInt() and 0xff }
                val first = bytes[0]
                val second = bytes[1]
                !(
                    first == 0 || first == 10 || first == 127 ||
                        (first == 169 && second == 254) ||
                        (first == 172 && second in 16..31) ||
                        (first == 192 && second == 168) ||
                        (first == 100 && second in 64..127) ||
                        (first == 198 && second in 18..19) || first >= 224
                    )
            }

            is Inet6Address -> {
                val first = address.address.first().toInt() and 0xff
                first and 0xfe != 0xfc
            }

            else -> true
        }
    }

    private companion object {
        val ARTICLE_ID = Regex("^[a-f0-9]{64}$")
        const val IMAGE_FILE = "image"
        const val MAX_IMAGE_BYTES = 5L * 1024 * 1024
        const val SOFT_BUDGET_BYTES = 15L * 1024 * 1024
        const val HARD_BUDGET_BYTES = 25L * 1024 * 1024
    }
}
