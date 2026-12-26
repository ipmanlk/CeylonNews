package xyz.navinda.ceylonnews.ingest.config

import java.util.Base64
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters
import org.bouncycastle.crypto.signers.MLDSASigner
import xyz.navinda.ceylonnews.ingest.recipe.BundleSignatureKeys

/** Verifies the detached ML-DSA source-bundle signature before trusting its JSON. */
class SourceBundleSignature(private val trustedKeys: Map<String, String>) {
    fun verify(payload: ByteArray, detachedSignature: ByteArray): SourceBundle {
        require(payload.size in 1..MAX_BUNDLE_BYTES) { "source_bundle_size_invalid" }
        require(detachedSignature.size in 1..MAX_SIGNATURE_BYTES) {
            "source_signature_size_invalid"
        }
        val lines = detachedSignature.toString(Charsets.US_ASCII)
            .trim()
            .split('\n')
        require(lines.size == SIGNATURE_LINE_COUNT) { "source_signature_invalid" }
        require(lines[0].trim() == SIGNATURE_ALGORITHM) { "source_signature_algorithm_invalid" }
        val keyId = lines[1].trim()
        val encodedKey = trustedKeys[keyId] ?: error("source_signing_key_unknown")
        val publicKeyInfo = SubjectPublicKeyInfo.getInstance(
            Base64.getDecoder().decode(encodedKey)
        )
        require(publicKeyInfo.algorithm.algorithm == NISTObjectIdentifiers.id_ml_dsa_65) {
            "source_signing_key_algorithm_invalid"
        }
        val publicKey = MLDSAPublicKeyParameters(
            MLDSAParameters.ml_dsa_65,
            publicKeyInfo.publicKeyData.bytes
        )
        val verifier = MLDSASigner()
        verifier.init(false, publicKey)
        verifier.update(payload, 0, payload.size)
        require(verifier.verifySignature(Base64.getDecoder().decode(lines[2].trim()))) {
            "source_signature_mismatch"
        }
        val bundle = SourceBundleLoader.parse(payload.toString(Charsets.UTF_8))
        require(bundle.keyId == keyId) { "source_key_id_mismatch" }
        val errors = SourceValidator.validate(bundle)
        require(errors.isEmpty()) { errors.joinToString("\n") }
        return bundle
    }

    companion object {
        const val MAX_BUNDLE_BYTES = 2 * 1024 * 1024
        const val MAX_SIGNATURE_BYTES = BundleSignatureKeys.MAX_SIGNATURE_BYTES
        const val SIGNATURE_ALGORITHM = "ML-DSA-65"
        const val SIGNATURE_LINE_COUNT = 3
        const val PRODUCTION_KEY_ID = BundleSignatureKeys.PRODUCTION_KEY_ID
        val productionKeys = BundleSignatureKeys.productionKeys
    }
}
