package xyz.navinda.ceylonnews.data.log

/** The narrow logging seam the data layer uses. */
fun interface CnLogger {
    fun warn(message: String, throwable: Throwable?)
}

/** A logger that does nothing. Tests and the default constructor use it. */
val NoopLogger = CnLogger { _, _ -> }
