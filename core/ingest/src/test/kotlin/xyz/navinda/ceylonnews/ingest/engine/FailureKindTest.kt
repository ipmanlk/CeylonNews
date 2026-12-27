package xyz.navinda.ceylonnews.ingest.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/** The failure kinds that mark the recipe as the probable problem. */
class FailureKindTest {
    @Test
    fun `only four failure kinds blame the recipe`() {
        val blamed = FailureKind.entries.filter { it.isRecipeProblem }.toSet()
        assertEquals(
            setOf(
                FailureKind.WRONG_TYPE,
                FailureKind.NO_ITEMS,
                FailureKind.NO_BODY,
                FailureKind.CHECKS_FAILED
            ),
            blamed
        )
    }
}
