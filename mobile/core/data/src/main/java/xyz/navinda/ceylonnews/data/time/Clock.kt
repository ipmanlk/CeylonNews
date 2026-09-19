package xyz.navinda.ceylonnews.data.time

/** The only source of wall-clock time in the data layer, so tests can control it. */
fun interface Clock {
    fun nowMillis(): Long
}
