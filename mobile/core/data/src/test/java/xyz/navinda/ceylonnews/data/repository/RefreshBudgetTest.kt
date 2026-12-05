package xyz.navinda.ceylonnews.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshBudgetTest {
    @Test
    fun `body and byte ceilings stop further work`() {
        val budget = RefreshBudget(
            maxBodies = 2,
            maxBytes = 100,
            maxBrowserPages = 0,
            maxBrowserBytes = 0
        )

        assertTrue(budget.canStart(browser = false))
        budget.record(bytes = 40, browser = false)
        assertTrue(budget.canStart(browser = false))
        budget.record(bytes = 60, browser = false)
        assertFalse(budget.canStart(browser = false))
        assertFalse(budget.canStart(browser = true))
    }

    @Test
    fun `browser page and byte ceilings do not block non browser work`() {
        val budget = RefreshBudget(
            maxBodies = 4,
            maxBytes = 500,
            maxBrowserPages = 1,
            maxBrowserBytes = 100
        )

        budget.record(bytes = 100, browser = true)

        assertFalse(budget.canStart(browser = true))
        assertTrue(budget.canStart(browser = false))
    }
}
