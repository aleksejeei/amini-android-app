package com.aleksejeei.amini.core.network

import com.aleksejeei.amini.core.crypto.AminiE2EE
import com.aleksejeei.amini.core.security.SessionPersistence
import com.aleksejeei.amini.core.security.StoredSession
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import com.aleksejeei.amini.domain.model.AccountSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class RefreshedAccessToken(
    val accessToken: String,
    val expiresInSeconds: Long,
)

interface AccessTokenRefresher {
    suspend fun refreshAccessToken(): AppResult<RefreshedAccessToken>
}

class SessionManager(
    private val store: SessionPersistence,
    private val refresher: Lazy<AccessTokenRefresher>,
) {
    private val refreshMutex = Mutex()
    private val mutableSession = MutableStateFlow(store.loadSession())
    private val mutableAccount = MutableStateFlow(mutableSession.value?.toAccountSession())

    val sessionState: StateFlow<StoredSession?> = mutableSession.asStateFlow()
    val accountState: StateFlow<AccountSession?> = mutableAccount.asStateFlow()

    fun saveLogin(
        serverUrl: String,
        userId: String,
        username: String,
        deviceId: String,
        deviceName: String,
        accessToken: String,
        expiresInSeconds: Long,
        keyMustExist: Boolean = false,
    ) {
        val session = StoredSession(
            serverUrl = serverUrl,
            userId = userId,
            username = username,
            deviceId = deviceId,
            deviceName = deviceName,
            accessToken = accessToken,
            accessTokenExpiresAt = System.currentTimeMillis() + expiresInSeconds * 1000L,
            keyMustExist = keyMustExist,
        )
        store.saveSession(session)
        mutableSession.value = session
        mutableAccount.value = session.toAccountSession()
    }

    fun renameCurrentDevice(deviceName: String) {
        val current = mutableSession.value ?: return
        val updated = current.copy(deviceName = deviceName)
        store.saveSession(updated)
        mutableSession.value = updated
        mutableAccount.value = updated.toAccountSession()
    }

    fun clearSession() {
        store.clearSession()
        store.clearRefreshCookie()
        mutableSession.value = null
        mutableAccount.value = null
    }

    fun ownerKey(session: StoredSession? = mutableSession.value): String? {
        val current = session ?: return null
        val source = "${current.serverUrl}|${current.userId}|${current.deviceId}"
        return AminiE2EE.sha256(source.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    suspend fun validAccessToken(): String? {
        val current = mutableSession.value ?: return null
        return if (current.accessTokenExpiresAt - System.currentTimeMillis() <= EXPIRY_SKEW_MS) {
            refreshIfNeeded(current.accessToken)
        } else {
            current.accessToken
        }
    }

    suspend fun refreshIfNeeded(previousToken: String?): String? {
        val snapshot = mutableSession.value ?: return null
        if (previousToken != null && snapshot.accessToken != previousToken && !snapshot.isExpiringSoon()) {
            return snapshot.accessToken
        }
        return refreshMutex.withLock {
            val current = mutableSession.value ?: return@withLock null
            if (previousToken != null && current.accessToken != previousToken && !current.isExpiringSoon()) {
                return@withLock current.accessToken
            }
            val result = try {
                refresher.value.refreshAccessToken()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppResult.Failure(DomainError.Network())
            }
            when (result) {
                is AppResult.Success -> {
                    val updated = current.copy(
                        accessToken = result.value.accessToken,
                        accessTokenExpiresAt = System.currentTimeMillis() + result.value.expiresInSeconds * 1000L,
                    )
                    store.saveSession(updated)
                    mutableSession.value = updated
                    updated.accessToken
                }
                is AppResult.Failure -> {
                    when (result.error) {
                        is DomainError.Unauthorized,
                        is DomainError.SessionExpired,
                        is DomainError.AccountBlocked,
                        -> clearSession()
                        else -> Unit
                    }
                    null
                }
            }
        }
    }

    private fun StoredSession.isExpiringSoon(): Boolean =
        accessTokenExpiresAt - System.currentTimeMillis() <= EXPIRY_SKEW_MS

    private fun StoredSession.toAccountSession(): AccountSession = AccountSession(
        serverUrl = serverUrl,
        userId = userId,
        username = username,
        deviceId = deviceId,
        deviceName = deviceName,
    )

    companion object {
        private const val EXPIRY_SKEW_MS = 30_000L
    }
}
