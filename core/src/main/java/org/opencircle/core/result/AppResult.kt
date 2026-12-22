package org.opencircle.core.result

sealed interface AppResult<out T> {
    data class Success<T>(val data: T) : AppResult<T>
    data class Error(val error: AppError) : AppResult<Nothing>
}

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> = when (this) {
    is AppResult.Success -> AppResult.Success(transform(data))
    is AppResult.Error -> this
}

sealed interface AppError {
    val userMessage: String
    val code: String

    data class Unauthorized(
        override val userMessage: String = "Authentication failed (HTTP 401). Your Bearer token may be expired or invalid."
    ) : AppError {
        override val code: String = "HTTP_401"
    }

    data class ForbiddenUpstreamWaf(
        override val userMessage: String = "Access blocked by upstream server or bot protection (HTTP 403 / Cloudflare WAF). OpenCircle does not bypass server security controls."
    ) : AppError {
        override val code: String = "HTTP_403_WAF"
    }

    data class RateLimited(
        override val userMessage: String = "Rate limit exceeded (HTTP 429). Please increase your sync interval and retry later."
    ) : AppError {
        override val code: String = "HTTP_429"
    }

    data class NetworkUnavailable(
        override val userMessage: String = "Network unavailable. Showing locally cached data."
    ) : AppError {
        override val code: String = "NETWORK_ERROR"
    }

    data class InvalidConfiguration(
        override val userMessage: String
    ) : AppError {
        override val code: String = "CONFIG_ERROR"
    }

    data class ServerError(
        val statusCode: Int,
        override val userMessage: String = "Upstream server returned HTTP $statusCode."
    ) : AppError {
        override val code: String = "HTTP_$statusCode"
    }

    data class Unknown(
        override val userMessage: String
    ) : AppError {
        override val code: String = "UNKNOWN"
    }
}
