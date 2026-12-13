package com.aleksejeei.amini.data.remote.api

import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class ApiExecutorTest {
    private val executor = ApiExecutor(Json { ignoreUnknownKeys = true })

    @Test
    fun mapsValidationErrorByStatusAndKeepsRequestIdOutOfValidationType() = runTest {
        val result = executor.call<String> {
            Response.error(
                400,
                """{"error":{"code":"VALIDATION_ERROR","message":"bad field","request_id":"req-1"}}"""
                    .toResponseBody("application/json".toMediaType()),
            )
        }
        assertTrue(result is AppResult.Failure)
        assertTrue((result as AppResult.Failure).error is DomainError.Validation)
        assertEquals("bad field", result.error.message)
    }

    @Test
    fun validationErrorIncludesFieldDetailsForActionableFeedback() = runTest {
        val result = executor.call<String> {
            Response.error(
                400,
                """{"error":{"code":"VALIDATION_ERROR","message":"request validation failed","details":[{"field":"password","reason":"too short"}]}}"""
                    .toResponseBody("application/json".toMediaType()),
            )
        }
        assertEquals("request validation failed (password: too short)", (result as AppResult.Failure).error.message)
    }

    @Test
    fun mapsKeyMismatchAndRateLimitToTypedErrors() = runTest {
        val mismatch = executor.call<String> {
            Response.error(
                422,
                """{"error":{"code":"KEY_MISMATCH","message":"keys changed"}}"""
                    .toResponseBody("application/json".toMediaType()),
            )
        }
        assertTrue((mismatch as AppResult.Failure).error is DomainError.KeyMismatch)

        val limited = executor.call<String> {
            Response.error<String>(
                429,
                """{"error":{"code":"RATE_LIMITED","message":"slow down"}}"""
                    .toResponseBody("application/json".toMediaType()),
            ).also { }
        }
        assertTrue((limited as AppResult.Failure).error is DomainError.RateLimited)
    }

    @Test
    fun emptyAcceptsNoContent() = runTest {
        val result = executor.empty { Response.success<Void?>(204, null) }
        assertTrue(result is AppResult.Success)
    }

    @Test
    fun unknownFieldsInSuccessfulPayloadAreIgnoredBySharedJsonConfiguration() {
        val json = Json { ignoreUnknownKeys = true }
        val dto = json.decodeFromString(
            com.aleksejeei.amini.data.remote.dto.UserDto.serializer(),
            """{"id":"u","username":"alice","online":true,"created_at":1,"future_field":{"x":1}}""",
        )
        assertEquals("alice", dto.username)
    }
}
