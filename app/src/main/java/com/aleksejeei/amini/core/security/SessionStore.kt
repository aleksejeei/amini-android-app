package com.aleksejeei.amini.core.security

import android.content.Context
import androidx.core.content.edit
import com.aleksejeei.amini.core.crypto.AndroidKeyStoreLocalValueCipher
import com.aleksejeei.amini.core.crypto.AminiE2EE

data class StoredSession(
    val serverUrl: String,
    val userId: String,
    val username: String,
    val deviceId: String,
    val deviceName: String,
    val accessToken: String,
    val accessTokenExpiresAt: Long,
    val keyMustExist: Boolean = false,
)

interface SessionPersistence {
    fun saveSession(session: StoredSession)
    fun loadSession(): StoredSession?
    fun saveRefreshCookie(value: String, expiresAt: Long)
    fun loadRefreshCookie(): String?
    fun clearRefreshCookie()
    fun clearSession()
}

class SessionStore(
    context: Context,
    private val cipher: AndroidKeyStoreLocalValueCipher,
) : SessionPersistence {
    private val preferences = context.getSharedPreferences("amini_session_store", Context.MODE_PRIVATE)

    override fun saveSession(session: StoredSession) {
        preferences.edit {
            putString(KEY_SERVER_URL, session.serverUrl)
            putString(KEY_USER_ID, session.userId)
            putString(KEY_USERNAME, session.username)
            putString(KEY_DEVICE_ID, session.deviceId)
            putString(KEY_DEVICE_NAME, session.deviceName)
            putString(KEY_ACCESS_TOKEN, cipher.encrypt(session.accessToken))
            putLong(KEY_EXPIRES_AT, session.accessTokenExpiresAt)
            putBoolean(KEY_MUST_EXIST, session.keyMustExist)
        }
    }

    override fun loadSession(): StoredSession? {
        val serverUrl = preferences.getString(KEY_SERVER_URL, null) ?: return null
        val userId = preferences.getString(KEY_USER_ID, null) ?: return null
        val username = preferences.getString(KEY_USERNAME, null) ?: return null
        val deviceId = preferences.getString(KEY_DEVICE_ID, null) ?: return null
        val deviceName = preferences.getString(KEY_DEVICE_NAME, null) ?: "Android"
        val protectedToken = preferences.getString(KEY_ACCESS_TOKEN, null) ?: return null
        val token = cipher.decrypt(protectedToken) ?: return null
        return StoredSession(
            serverUrl = serverUrl,
            userId = userId,
            username = username,
            deviceId = deviceId,
            deviceName = deviceName,
            accessToken = token,
            accessTokenExpiresAt = preferences.getLong(KEY_EXPIRES_AT, 0L),
            keyMustExist = preferences.getBoolean(KEY_MUST_EXIST, false),
        )
    }

    override fun saveRefreshCookie(value: String, expiresAt: Long) {
        preferences.edit {
            putString(KEY_REFRESH_COOKIE, cipher.encrypt(value))
            putLong(KEY_REFRESH_COOKIE_EXPIRES_AT, expiresAt)
        }
    }

    override fun loadRefreshCookie(): String? {
        val expiresAt = preferences.getLong(KEY_REFRESH_COOKIE_EXPIRES_AT, 0L)
        if (expiresAt <= System.currentTimeMillis()) {
            clearRefreshCookie()
            return null
        }
        val protectedValue = preferences.getString(KEY_REFRESH_COOKIE, null) ?: return null
        return cipher.decrypt(protectedValue)
    }

    override fun clearRefreshCookie() {
        preferences.edit {
            remove(KEY_REFRESH_COOKIE)
            remove(KEY_REFRESH_COOKIE_EXPIRES_AT)
        }
    }

    override fun clearSession() {
        preferences.edit {
            remove(KEY_SERVER_URL)
            remove(KEY_USER_ID)
            remove(KEY_USERNAME)
            remove(KEY_DEVICE_ID)
            remove(KEY_DEVICE_NAME)
            remove(KEY_ACCESS_TOKEN)
            remove(KEY_EXPIRES_AT)
            remove(KEY_MUST_EXIST)
        }
    }

    fun clearAll() {
        preferences.edit { clear() }
    }

    companion object {
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_USERNAME = "username"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_ACCESS_TOKEN = "access_token_protected"
        private const val KEY_EXPIRES_AT = "access_token_expires_at"
        private const val KEY_MUST_EXIST = "key_must_exist"
        private const val KEY_REFRESH_COOKIE = "refresh_cookie_protected"
        private const val KEY_REFRESH_COOKIE_EXPIRES_AT = "refresh_cookie_expires_at"
    }
}
