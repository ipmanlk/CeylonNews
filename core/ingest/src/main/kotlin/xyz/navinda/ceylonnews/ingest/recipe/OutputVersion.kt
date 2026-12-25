package xyz.navinda.ceylonnews.ingest.recipe

/**
 * The app's version of the cleaning output. It is mixed into the `card` and `article`
 * hashes, so an app update that changes cleaning makes those hashes differ.
 */
object OutputVersion {
    const val CURRENT = 1
}
