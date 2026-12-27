package xyz.navinda.ceylonnews.testing

import android.content.Context
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.bouncycastle.jcajce.spec.MLDSAParameterSpec
import org.bouncycastle.jce.provider.BouncyCastleProvider
import xyz.navinda.ceylonnews.data.catalog.SignedBundle
import xyz.navinda.ceylonnews.platform.work.CatalogUpdateConfiguration
import xyz.navinda.ceylonnews.platform.work.PlatformCatalogPreviewKeySource

/**
 * A throwaway signing key for the graph tests. The production and preview keys stay
 * trusted, so the packaged bundle still verifies; only this key is added.
 */
object TestCatalogTrust {
    const val KEY_ID = "graph-test-catalog-key"

    private const val ALGORITHM = "ML-DSA-65"
    private const val BUNDLE_PATH = "catalog/bundle.json"

    private val provider = BouncyCastleProvider()

    private val keyPair: KeyPair by lazy {
        KeyPairGenerator.getInstance("MLDSA", provider)
            .apply { initialize(MLDSAParameterSpec.ml_dsa_65) }
            .generateKeyPair()
    }

    private val publicKey: String by lazy {
        Base64.getEncoder().encodeToString(keyPair.public.encoded)
    }

    /** The build's trusted keys, plus the test key. */
    fun configuration(context: Context): CatalogUpdateConfiguration {
        val built = CatalogUpdateConfiguration.fromBuild(
            previewKey = PlatformCatalogPreviewKeySource.create(context).read()
        )
        return built.copy(trustedKeys = built.trustedKeys + (KEY_ID to publicKey))
    }

    /**
     * The packaged bundle with its version raised by one and the same recipes, signed with
     * the test key. Installing it changes the version and nothing a pipeline runs.
     */
    fun newerBundle(context: Context): SignedBundle {
        val text = context.assets.open(BUNDLE_PATH).use { it.readBytes().toString(Charsets.UTF_8) }
        val root = Json.parseToJsonElement(text).jsonObject
        val version = root.getValue("version").jsonPrimitive.int
        val edited = JsonObject(
            root + mapOf(
                "version" to JsonPrimitive(version + 1),
                "key_id" to JsonPrimitive(KEY_ID)
            )
        )
        val bytes = edited.toString().toByteArray(Charsets.UTF_8)
        return SignedBundle(bytes, sign(bytes))
    }

    private fun sign(bytes: ByteArray): ByteArray {
        val signer = Signature.getInstance(ALGORITHM, provider)
        signer.initSign(keyPair.private)
        signer.update(bytes)
        val encoded = Base64.getEncoder().encodeToString(signer.sign())
        return "$ALGORITHM\n$KEY_ID\n$encoded\n".toByteArray(Charsets.US_ASCII)
    }
}
