package xyz.navinda.ceylonnews.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = FileSavedImageStoreTestApplication::class, sdk = [36])
class FileSavedImageStoreTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val articleId = "a".repeat(64)
    private val root = File(context.filesDir, "saved")

    @After
    fun removeTestFiles() {
        root.deleteRecursively()
    }

    @Test
    fun `pin stores a bounded image and unpin removes it`() = runTest {
        val store = store("image/jpeg", byteArrayOf(1, 2, 3, 4))

        val savedUrl = store.pin(articleId, "https://publisher.example/image.jpg", null)

        assertTrue(savedUrl.orEmpty().startsWith("file://"))
        assertEquals(4L, store.sizeBytes())
        assertEquals(savedUrl, store.pin(articleId, "https://publisher.example/other.jpg", null))

        store.unpin(articleId)

        assertEquals(0L, store.sizeBytes())
        assertFalse(File(root, articleId).exists())
    }

    @Test
    fun `two pins of one article do not write the stored image together`() = runBlocking {
        val requests = AtomicInteger(0)
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondRequest = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val call = requests.incrementAndGet()
            if (call == 1) {
                firstStarted.countDown()
                releaseFirst.await(2, TimeUnit.SECONDS)
            } else {
                secondRequest.countDown()
            }
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "image/jpeg")
                .body(byteArrayOf(1, 2, 3).toResponseBody("image/jpeg".toMediaType()))
                .build()
        }.build()
        val store = FileSavedImageStore(context, client)

        val first = async(Dispatchers.IO) {
            store.pin(articleId, "https://publisher.example/first.jpg", null)
        }
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS))
        val second = async(Dispatchers.IO) {
            store.pin(articleId, "https://publisher.example/second.jpg", null)
        }
        val secondStarted = secondRequest.await(300, TimeUnit.MILLISECONDS)
        releaseFirst.countDown()
        val firstUrl = first.await()
        val secondUrl = second.await()

        assertFalse("the second pin must wait for the first", secondStarted)
        assertEquals(firstUrl, secondUrl)
        assertEquals(1, requests.get())
        assertEquals(3L, store.sizeBytes())
        assertTrue(File(File(root, articleId), "image").isFile)
    }

    @Test
    fun `pin rejects insecure urls and non image responses`() = runTest {
        val store = store("text/html", "not an image".toByteArray())

        assertNull(store.pin(articleId, "http://publisher.example/image.jpg", null))
        assertNull(store.pin(articleId, "https://publisher.example/image.jpg", null))
        assertEquals(0L, store.sizeBytes())
    }

    @Test
    fun `orphan cleanup keeps only saved article folders`() = runTest {
        val saved = "b".repeat(64)
        val orphan = "c".repeat(64)
        val store = store("image/jpeg", byteArrayOf(1))
        store.pin(saved, "https://publisher.example/saved.jpg", null)
        store.pin(orphan, "https://publisher.example/orphan.jpg", null)

        store.pruneOrphans(setOf(saved))

        assertTrue(File(root, saved).exists())
        assertFalse(File(root, orphan).exists())
    }

    @Test
    fun `saved image soft budget stops additional pinned images`() = runTest {
        val bytes = ByteArray(5 * 1024 * 1024) { 1 }
        val store = store("image/jpeg", bytes)

        repeat(3) { index ->
            val id = index.toString(16).padStart(64, '0')
            assertNotNull(store.pin(id, "https://publisher.example/$index.jpg", null))
        }

        assertEquals(15L * 1024 * 1024, store.sizeBytes())
        assertNull(store.pin("f".repeat(64), "https://publisher.example/extra.jpg", null))
    }

    @Test
    fun `the stored image policy can block a download`() = runTest {
        val store = FileSavedImageStore(
            context,
            OkHttpClient.Builder().addInterceptor(
                imageResponse("image/jpeg", byteArrayOf(1, 2, 3))
            ).build(),
            object : ImageDownloadPolicy {
                override suspend fun allowsDownload(): Boolean = false
            }
        )

        assertNull(store.pin(articleId, "https://publisher.example/image.jpg", null))
        assertFalse(File(root, articleId).exists())
    }

    private fun store(contentType: String, bytes: ByteArray) = FileSavedImageStore(
        context,
        OkHttpClient.Builder().addInterceptor(imageResponse(contentType, bytes)).build()
    )

    private fun imageResponse(contentType: String, bytes: ByteArray) = Interceptor { chain ->
        val mediaType = contentType.toMediaType()
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Content-Type", contentType)
            .body(bytes.toResponseBody(mediaType))
            .build()
    }
}

internal class FileSavedImageStoreTestApplication : Application()
