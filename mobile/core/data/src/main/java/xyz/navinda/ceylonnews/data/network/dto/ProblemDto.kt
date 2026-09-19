package xyz.navinda.ceylonnews.data.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The RFC 9457 problem body v2 returns for every error. `code` is the stable
 * value the client maps to a message; `detail` is for logs only.
 */
@Serializable
data class ProblemDto(
    val type: String? = null,
    val title: String? = null,
    val status: Int? = null,
    val detail: String? = null,
    val instance: String? = null,
    val code: String? = null,
    @SerialName("request_id") val requestId: String? = null
)
