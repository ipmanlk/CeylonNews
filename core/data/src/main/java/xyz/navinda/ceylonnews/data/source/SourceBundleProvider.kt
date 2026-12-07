package xyz.navinda.ceylonnews.data.source

import xyz.navinda.ceylonnews.ingest.config.SourceBundle
import xyz.navinda.ceylonnews.ingest.config.SourceBundleSignature

/** Supplies the active signed catalog and atomically updates its stored copy. */
internal interface SourceBundleProvider {
    suspend fun active(): SourceBundle

    suspend fun update(force: Boolean = false): Result<Boolean>

    suspend fun reset(): Result<SourceBundle>
}

/** Loads the packaged signed catalog for JVM tests and offline fallback. */
internal class BundledSourceBundleProvider(
    private val classLoader: ClassLoader =
        BundledSourceBundleProvider::class.java.classLoader ?: ClassLoader.getSystemClassLoader(),
    private val verifier: SourceBundleSignature = SourceBundleSignature(
        SourceBundleSignature.productionKeys
    )
) : SourceBundleProvider {
    override suspend fun active(): SourceBundle {
        val payload = resource(BUNDLE_PATH)
        val signature = resource(SIGNATURE_PATH)
        return verifier.verify(payload, signature)
    }

    override suspend fun update(force: Boolean): Result<Boolean> = Result.success(false)

    override suspend fun reset(): Result<SourceBundle> = runCatching { active() }

    private fun resource(name: String): ByteArray =
        classLoader.getResourceAsStream(name)?.use { it.readBytes() }
            ?: error("Bundled source catalog is missing: $name")

    companion object {
        const val BUNDLE_PATH = "sources/bundle.json"
        const val SIGNATURE_PATH = "sources/bundle.sig"
    }
}
