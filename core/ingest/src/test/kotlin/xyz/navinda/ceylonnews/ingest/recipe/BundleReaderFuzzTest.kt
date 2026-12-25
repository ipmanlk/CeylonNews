package xyz.navinda.ceylonnews.ingest.recipe

import java.util.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** Damage at random places, signed again so the damage is seen by the parser. */
class BundleReaderFuzzTest {
    @Test
    fun `a few hundred damaged and re-signed copies never throw`() {
        val original = bundleBytes(testBundle)
        val random = Random(20_261_225L)
        var acceptedCopies = 0

        repeat(DAMAGED_COPIES) { copy ->
            val damaged = original.copyOf()
            repeat(1 + random.nextInt(4)) {
                val index = random.nextInt(damaged.size)
                damaged[index] = random.nextInt(256).toByte()
            }
            val result = testReader().read(damaged, testSign(damaged))

            assertTrue(
                "copy $copy returned ${result::class.simpleName}",
                result is BundleRead.Accepted || result is BundleRead.Rejected
            )
            if (result is BundleRead.Accepted) acceptedCopies++
        }

        assertTrue(
            "all damaged copies were refused before the pipelines were read",
            acceptedCopies > 0
        )
    }

    private companion object {
        const val DAMAGED_COPIES = 300
    }
}
