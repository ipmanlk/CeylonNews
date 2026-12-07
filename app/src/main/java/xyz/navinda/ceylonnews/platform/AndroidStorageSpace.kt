package xyz.navinda.ceylonnews.platform

import android.content.Context
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import xyz.navinda.ceylonnews.data.cache.StorageSpace

/** Reads free space from the app's data volume. */
class AndroidStorageSpace @Inject constructor(@ApplicationContext private val context: Context) :
    StorageSpace {
    override fun availableBytes(): Long = StatFs(context.filesDir.absolutePath).availableBytes
}
