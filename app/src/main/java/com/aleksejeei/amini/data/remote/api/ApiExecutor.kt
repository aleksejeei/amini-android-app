package com.aleksejeei.amini.data.remote.api

import com.aleksejeei.amini.core.network.AccessTokenRefresher
import com.aleksejeei.amini.core.network.RefreshedAccessToken
import com.aleksejeei.amini.data.remote.dto.ApiErrorResponseDto
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import retrofit2.Response

class ApiExecutor(private val json: Json) {
    suspend fun <T> call(block: suspend () -> Response<T>): AppResult<T> {
        return try {
            val response = block()
            if (response.isSuccessful) {
                val body = response.body()
                if (body != null) {
                    AppResult.Success(body)
                } else {
                    AppResult.Failure(DomainError.Unknown("Сервер вернул пустой ответ"))
                }
            } else {
                AppResult.Failure(mapError(response))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: SocketTimeoutException) {
            AppResult.Failure(DomainError.Timeout())
        } catch (error: IOException) {
            AppResult.Failure(DomainError.Network())
        } catch (error: SerializationException) {
            AppResult.Failure(DomainError.Unknown("Не удалось разобрать ответ сервера"))
        } catch (error: Exception) {
            AppResult.Failure(DomainError.Unknown("Непредвиденная ошибка сетевого запроса"))
        }
    }

    suspend fun empty(block: suspend () -> Response<Void?>): AppResult<Unit> {
        return try {
            val response = block()
            if (response.isSuccessful) {
                AppResult.Success(Unit)
            } else {
                AppResult.Failure(mapError(response))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: SocketTimeoutException) {
            AppResult.Failure(DomainError.Timeout())
        } catch (error: IOException) {
            AppResult.Failure(DomainError.Network())
        } catch (error: Exception) {
            AppResult.Failure(DomainError.Unknown("Непредвиденная ошибка сетевого запроса"))
        }
    }

    private fun mapError(response: Response<*>): DomainError {
        val rawError = response.errorBody()?.string().orEmpty()
        val parsed = if (rawError.isNotBlank()) {
            try {
                json.decodeFromString(ApiErrorResponseDto.serializer(), rawError).error
            } catch (error: Exception) {
                null
            }
        } else {
            null
        }
        val code = parsed?.code.orEmpty()
        val baseMessage = parsed?.message.orEmpty().ifBlank { "Ошибка сервера ${response.code()}" }
        val detailsMessage = parsed?.details.orEmpty().mapNotNull { detail ->
            val field = detail.field?.takeIf { it.isNotBlank() }
            val reason = detail.reason?.takeIf { it.isNotBlank() }
            when {
                field != null && reason != null -> "$field: $reason"
                reason != null -> reason
                else -> field
            }
        }.joinToString("; ")
        val serverMessage = if (detailsMessage.isBlank()) baseMessage else "$baseMessage ($detailsMessage)"
        val requestId = parsed?.requestId
        return when (response.code()) {
            400 -> DomainError.Validation(serverMessage)
            401 -> when (code) {
                "INVALID_CREDENTIALS" -> DomainError.InvalidCredentials()
                "TOKEN_EXPIRED", "REFRESH_EXPIRED", "TOKEN_REUSED" -> DomainError.SessionExpired()
                else -> DomainError.Unauthorized(serverMessage)
            }
            403 -> if (code == "ACCOUNT_BLOCKED") DomainError.AccountBlocked() else DomainError.AccessDenied(serverMessage)
            404 -> DomainError.NotFound(serverMessage)
            409 -> when (code) {
                "USERNAME_TAKEN" -> DomainError.UsernameTaken()
                "DEVICE_LIMIT_EXCEEDED" -> DomainError.DeviceLimitExceeded()
                else -> DomainError.Conflict(serverMessage)
            }
            413 -> DomainError.PayloadTooLarge(serverMessage)
            415 -> DomainError.UnsupportedFileType(serverMessage)
            422 -> DomainError.KeyMismatch(serverMessage)
            429 -> DomainError.RateLimited(
                retryAfterSeconds = response.headers()["Retry-After"]?.toLongOrNull(),
                message = serverMessage,
            )
            else -> DomainError.Server(
                code = code.ifBlank { "HTTP_${response.code()}" },
                message = serverMessage,
                httpStatus = response.code(),
                requestId = requestId,
            )
        }
    }
}

class RetrofitAccessTokenRefresher(
    private val api: AminiApi,
    private val executor: ApiExecutor,
) : AccessTokenRefresher {
    override suspend fun refreshAccessToken(): AppResult<RefreshedAccessToken> {
        return executor.call { api.refresh() }.map { response ->
            RefreshedAccessToken(
                accessToken = response.accessToken,
                expiresInSeconds = response.expiresIn,
            )
        }
    }
}
