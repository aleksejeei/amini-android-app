package com.aleksejeei.amini.core.security

import android.content.Context
import androidx.core.content.edit
import com.aleksejeei.amini.BuildConfig
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class ServerConfigStore(context: Context) {
    private val preferences = context.getSharedPreferences("amini_server_config", Context.MODE_PRIVATE)
    private val mutableServerUrl = MutableStateFlow(preferences.getString(KEY_SERVER_URL, null) ?: DEFAULT_SERVER_URL)
    val serverUrl: StateFlow<String> = mutableServerUrl.asStateFlow()

    fun setServerUrl(normalizedUrl: String) {
        preferences.edit { putString(KEY_SERVER_URL, normalizedUrl) }
        mutableServerUrl.value = normalizedUrl
    }

    fun clearServerUrl() {
        preferences.edit { remove(KEY_SERVER_URL) }
        mutableServerUrl.value = DEFAULT_SERVER_URL
    }

    fun normalize(input: String): AppResult<String> {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return AppResult.Failure(DomainError.Validation("Укажите адрес сервера"))
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val parsed = withScheme.toHttpUrlOrNull()
            ?: return AppResult.Failure(DomainError.Validation("Неверный адрес сервера"))
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return AppResult.Failure(DomainError.Validation("Не указывайте логин и пароль в адресе сервера"))
        }
        if (parsed.encodedPath != "/" || parsed.query != null || parsed.fragment != null) {
            return AppResult.Failure(DomainError.Validation("Адрес сервера должен быть корнем без пути и параметров"))
        }
        val isHttp = parsed.scheme == "http"
        val isHttps = parsed.scheme == "https"
        if (!isHttp && !isHttps) {
            return AppResult.Failure(DomainError.Validation("Поддерживаются только HTTPS и локальный HTTP для отладки"))
        }
        if (!BuildConfig.DEBUG && !isHttps) {
            return AppResult.Failure(DomainError.Validation("В release-сборке требуется HTTPS"))
        }
        if (isHttp && !isLocalOrPrivateHost(parsed.host)) {
            return AppResult.Failure(DomainError.Validation("Небезопасный HTTP разрешён только для локальной отладки"))
        }
        val normalized = parsed.newBuilder().encodedPath("/").build().toString().removeSuffix("/")
        return AppResult.Success(normalized)
    }

    private fun isLocalOrPrivateHost(host: String): Boolean {
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "10.0.2.2") return true
        val parts = host.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it < 0 || it > 255 }) return false
        return parts[0] == 10 ||
            (parts[0] == 172 && parts[1] in 16..31) ||
            (parts[0] == 192 && parts[1] == 168)
    }

    companion object {
        const val DEFAULT_SERVER_URL = "https://api.cdnfolder.ru"
        private const val KEY_SERVER_URL = "server_url"
    }
}
