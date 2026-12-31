package xyz.navinda.ceylonnews.ingest.net.policy

import org.junit.Assert.assertTrue
import org.junit.Test

class AdHostListTest {
    @Test
    fun `generated host list contains the pinned list within the expected size`() {
        assertTrue(AdHostList.domains.size in 1_000..3_000)
        assertTrue("doubleclick.net" in AdHostList.domains)
    }
}
