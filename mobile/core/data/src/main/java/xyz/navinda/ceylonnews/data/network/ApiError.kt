package xyz.navinda.ceylonnews.data.network

/**
 * The typed failures a repository can hand back. A screen maps these to copy;
 * it never reads a raw message or a status code.
 */
sealed class ApiError(message: String? = null) : Exception(message) {
    data class Http(
        val status: Int,
        val code: String?,
        val detail: String?,
        val requestId: String?
    ) : ApiError(detail)

    data class Timeout(val requestId: String? = null) : ApiError("timeout")

    data class Network(val requestId: String? = null) : ApiError("network")

    data class Parse(val requestId: String? = null) : ApiError("parse")
}
