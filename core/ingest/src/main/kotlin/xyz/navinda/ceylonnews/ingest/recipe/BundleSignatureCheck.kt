package xyz.navinda.ceylonnews.ingest.recipe

import java.util.Base64
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters
import org.bouncycastle.crypto.signers.MLDSASigner

/** What a detached signature check found: the signing key it belongs to, or why it failed. */
sealed interface SignatureCheck {
    data class Valid(val keyId: String) : SignatureCheck

    data class Invalid(val reason: String) : SignatureCheck
}

/**
 * Checks the detached signature over the exact bundle bytes before the bundle is
 * decoded. Keys are pinned by id in the same text form the build's signing task uses,
 * and only public keys are held here.
 *
 * The three lines are the algorithm name, the key id and the signature in base64.
 */
internal object BundleSignatureCheck {
    const val MAX_SIGNATURE_BYTES = 8 * 1024
    private const val ALGORITHM = "ML-DSA-65"
    private const val LINE_COUNT = 3

    fun verify(
        payload: ByteArray,
        detachedSignature: ByteArray,
        trustedKeys: Map<String, String>
    ): SignatureCheck {
        if (payload.isEmpty() || payload.size > BundleRules.MAX_BYTES) {
            return SignatureCheck.Invalid("the signed bundle size is out of range")
        }
        if (detachedSignature.isEmpty() || detachedSignature.size > MAX_SIGNATURE_BYTES) {
            return SignatureCheck.Invalid("the detached signature size is out of range")
        }
        val lines = detachedSignature.toString(Charsets.US_ASCII).trim().split('\n')
        if (lines.size != LINE_COUNT) {
            return SignatureCheck.Invalid("the detached signature needs three lines")
        }
        if (lines[0].trim() != ALGORITHM) {
            return SignatureCheck.Invalid("the signature algorithm is not $ALGORITHM")
        }
        val keyId = lines[1].trim()
        if (keyId.isBlank()) {
            return SignatureCheck.Invalid("the detached signature names no key")
        }
        val encodedKey = trustedKeys[keyId]
            ?: return SignatureCheck.Invalid("the signing key $keyId is not pinned")
        val publicKey = try {
            publicKey(encodedKey)
        } catch (error: Exception) {
            return SignatureCheck.Invalid("the pinned key $keyId cannot be read")
        }
        val signature = try {
            Base64.getDecoder().decode(lines[2].trim())
        } catch (error: IllegalArgumentException) {
            return SignatureCheck.Invalid("the signature is not base64 text")
        }
        val verifier = MLDSASigner()
        verifier.init(false, publicKey)
        verifier.update(payload, 0, payload.size)
        val matches = try {
            verifier.verifySignature(signature)
        } catch (error: Exception) {
            false
        }
        return if (matches) {
            SignatureCheck.Valid(keyId)
        } else {
            SignatureCheck.Invalid("the signature does not match the bundle bytes")
        }
    }

    private fun publicKey(encodedKey: String): MLDSAPublicKeyParameters {
        val publicKeyInfo = SubjectPublicKeyInfo.getInstance(
            Base64.getDecoder().decode(encodedKey)
        )
        require(publicKeyInfo.algorithm.algorithm == NISTObjectIdentifiers.id_ml_dsa_65) {
            "the pinned key is not an ML-DSA-65 key"
        }
        return MLDSAPublicKeyParameters(
            MLDSAParameters.ml_dsa_65,
            publicKeyInfo.publicKeyData.bytes
        )
    }
}
