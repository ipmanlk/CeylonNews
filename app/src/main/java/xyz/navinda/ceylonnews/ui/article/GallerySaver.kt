package xyz.navinda.ceylonnews.ui.article

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whether saving needs the legacy write permission on this SDK. */
fun needsGalleryPermission(sdk: Int): Boolean = sdk < Build.VERSION_CODES.Q

/**
 * A gallery file name from the image URL: the last path slug, lowercased to
 * letters, digits and dashes, plus the save time so repeats never collide.
 */
fun galleryDisplayName(url: String, nowMillis: Long): String {
    val last = url.substringAfterLast('/').substringBefore('?').substringBefore('#')
    val stem = last.replace(Regex("\\.[a-zA-Z0-9]{2,5}$"), "")
    val slug = stem.lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .take(40)
        .ifBlank { "image" }
    return "$slug-$nowMillis.jpg"
}

/**
 * Saves article photos to the gallery. The bitmap comes from the shared Coil
 * cache when the viewer already showed it, so saving rarely hits the network
 * twice. API 29 and later needs no permission; API 28 goes through the legacy
 * write permission the caller requests first.
 */
class GallerySaver(
    private val context: Context,
    private val load: suspend (String) -> Bitmap? = { url -> defaultLoad(context, url) }
) {
    /** Writes the photo and reports whether it landed. */
    suspend fun save(url: String, nowMillis: Long = System.currentTimeMillis()): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val bitmap = load(url) ?: return@withContext false
                val name = galleryDisplayName(url, nowMillis)
                val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CeylonNews")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(collection, values) ?: return@withContext false
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) {
                            throw IllegalStateException("compress failed")
                        }
                    } ?: throw IllegalStateException("no output stream")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        resolver.update(
                            uri,
                            ContentValues().apply {
                                put(MediaStore.Images.Media.IS_PENDING, 0)
                            },
                            null,
                            null
                        )
                    }
                    true
                } catch (_: Exception) {
                    resolver.delete(uri, null, null)
                    false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }

    private companion object {
        suspend fun defaultLoad(context: Context, url: String): Bitmap? {
            val result = SingletonImageLoader.get(context).execute(
                ImageRequest.Builder(context).data(url).build()
            )
            return ((result as? SuccessResult)?.image as? BitmapImage)?.bitmap
        }
    }
}
