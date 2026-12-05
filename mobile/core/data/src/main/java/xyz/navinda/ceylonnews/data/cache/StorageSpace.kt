package xyz.navinda.ceylonnews.data.cache

/** Available app storage, supplied by the Android platform. */
fun interface StorageSpace {
    fun availableBytes(): Long
}
