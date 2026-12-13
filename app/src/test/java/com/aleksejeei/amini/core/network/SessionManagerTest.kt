package com.aleksejeei.amini.core.network

import com.aleksejeei.amini.core.security.SessionPersistence
import com.aleksejeei.amini.core.security.StoredSession
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionManagerTest {
    @Test
    fun concurrentRefreshUsesSingleRefreshAndReturnsRotatedToken() = runTest {
        val store = FakeSessionPersistence()
        val refreshCalls = AtomicInteger()
        val manager = SessionManager(
            store = store,
            refresher = lazy {
                object : AccessTokenRefresher {
                    override suspend fun refreshAccessToken(): AppResult<RefreshedAccessToken> {
                        refreshCalls.incrementAndGet()
                        delay(50)
                        return AppResult.Success(RefreshedAccessToken("rotated-access", 900))
                    }
                }
            },
        )
        manager.saveLogin(
            serverUrl = "https://example.test",
            userId = "user",
            username = "user",
            deviceId = "device",
            deviceName = "device",
            accessToken = "old-access",
            expiresInSeconds = -1,
        )

        val tokens = coroutineScope {
            (1..20).map {
                async { manager.refreshIfNeeded("old-access") }
            }.map { it.await() }
        }

        assertEquals(1, refreshCalls.get())
        assertEquals(List(20) { "rotated-access" }, tokens)
        assertEquals("rotated-access", manager.sessionState.value?.accessToken)
    }

    @Test
    fun unauthorizedRefreshClearsSessionAndRefreshCookie() = runTest {
        val store = FakeSessionPersistence()
        val manager = SessionManager(
            store = store,
            refresher = lazy {
                object : AccessTokenRefresher {
                    override suspend fun refreshAccessToken(): AppResult<RefreshedAccessToken> =
                        AppResult.Failure(DomainError.Unauthorized())
                }
            },
        )
        manager.saveLogin(
            serverUrl = "https://example.test",
            userId = "user",
            username = "user",
            deviceId = "device",
            deviceName = "device",
            accessToken = "expired-access",
            expiresInSeconds = -1,
        )
        store.saveRefreshCookie("refresh", System.currentTimeMillis() + 60_000)

        assertNull(manager.validAccessToken())
        assertNull(manager.sessionState.value)
        assertNull(store.refreshCookie)
    }

    private class FakeSessionPersistence : SessionPersistence {
        var session: StoredSession? = null
        var refreshCookie: String? = null

        override fun saveSession(session: StoredSession) {
            this.session = session
        }

        override fun loadSession(): StoredSession? = session

        override fun saveRefreshCookie(value: String, expiresAt: Long) {
            refreshCookie = value
        }

        override fun loadRefreshCookie(): String? = refreshCookie

        override fun clearRefreshCookie() {
            refreshCookie = null
        }

        override fun clearSession() {
            session = null
        }
    }
}
