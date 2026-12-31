package xyz.navinda.ceylonnews.platform

import kotlinx.coroutines.flow.Flow

/** Connectivity signals needed by feed actions. */
interface NetworkStatus {
    val isOnline: Flow<Boolean>

    fun isMetered(): Boolean
}
