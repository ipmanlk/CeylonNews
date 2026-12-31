package xyz.navinda.ceylonnews.platform

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/** One mapping decides which restriction every refresh, list and article meets first. */
class NetworkStateMappingTest {
    @Test
    fun `a missing connection is offline whatever the other settings say`() {
        assertEquals(
            NetworkState.OFFLINE,
            networkState(
                online = false,
                dataSaver = true,
                metered = true,
                allowMobileData = false
            )
        )
    }

    @Test
    fun `data saver blocks before the mobile data choice`() {
        assertEquals(
            NetworkState.DATA_SAVER,
            networkState(
                online = true,
                dataSaver = true,
                metered = true,
                allowMobileData = false
            )
        )
    }

    @Test
    fun `a metered connection is refused when mobile data is off`() {
        assertEquals(
            NetworkState.MOBILE_DATA_OFF,
            networkState(
                online = true,
                dataSaver = false,
                metered = true,
                allowMobileData = false
            )
        )
    }

    @Test
    fun `an unmetered connection ignores the mobile data choice`() {
        assertEquals(
            NetworkState.READY,
            networkState(
                online = true,
                dataSaver = false,
                metered = false,
                allowMobileData = false
            )
        )
    }

    @Test
    fun `a metered connection is ready when mobile data is allowed`() {
        assertEquals(
            NetworkState.READY,
            networkState(
                online = true,
                dataSaver = false,
                metered = true,
                allowMobileData = true
            )
        )
    }

    @Test
    fun `Data Saver leaves an unmetered connection alone`() {
        assertEquals(
            NetworkState.READY,
            networkState(
                online = true,
                dataSaver = true,
                metered = false,
                allowMobileData = false
            )
        )
    }
}
