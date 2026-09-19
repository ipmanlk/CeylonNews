package xyz.navinda.ceylonnews.data.network

import java.io.IOException
import java.io.InterruptedIOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import xyz.navinda.ceylonnews.data.network.dto.ProblemDto

/**
 * Runs one API call and turns the ways it can fail into a typed [ApiError]. A
 * coroutine cancellation is never swallowed; it always propagates.
 */
object ApiCall {
    private const val REQUEST_ID_HEADER = "X-Request-Id"

    suspend fun <T> safe(call: suspend () -> T): Result<T> = try {
        Result.success(call())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (http: HttpException) {
        Result.failure(http.toApiError())
    } catch (timeout: InterruptedIOException) {
        // Covers the socket read timeout and OkHttp's whole-call timeout.
        Result.failure(ApiError.Timeout())
    } catch (io: IOException) {
        Result.failure(ApiError.Network())
    } catch (serialization: SerializationException) {
        Result.failure(ApiError.Parse())
    }

    private fun HttpException.toApiError(): ApiError {
        val requestId = response()?.headers()?.get(REQUEST_ID_HEADER)
        val body = response()?.errorBody()?.string()
        val problem = body
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { CnJson.decodeFromString<ProblemDto>(it) }.getOrNull() }
        return ApiError.Http(
            status = code(),
            code = problem?.code,
            detail = problem?.detail,
            requestId = problem?.requestId ?: requestId
        )
    }
}
