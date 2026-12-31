package xyz.navinda.ceylonnews.data.log

/** The narrow logging seam the data layer uses. */
internal fun interface CnLogger {
    fun warn(message: String, throwable: Throwable?)
}

/** A logger that does nothing. Tests and the default constructor use it. */
internal val NoopLogger = CnLogger { _, _ -> }
