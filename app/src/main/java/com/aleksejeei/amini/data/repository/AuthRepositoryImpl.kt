package com.aleksejeei.amini.data.repository

import android.os.Build
import com.aleksejeei.amini.core.crypto.DeviceKeyManager
import com.aleksejeei.amini.core.network.SessionManager
import com.aleksejeei.amini.core.security.DeviceBinding
import com.aleksejeei.amini.core.security.DeviceBindingStore
import com.aleksejeei.amini.core.security.ServerConfigStore
import com.aleksejeei.amini.data.remote.api.AminiApi
import com.aleksejeei.amini.data.remote.api.ApiExecutor
import com.aleksejeei.amini.data.remote.dto.ChangePasswordRequestDto
import com.aleksejeei.amini.data.remote.dto.ConsentDto
import com.aleksejeei.amini.data.remote.dto.DeviceLoginDto
import com.aleksejeei.amini.data.remote.dto.LoginRequestDto
import com.aleksejeei.amini.data.remote.dto.PublishDeviceKeyRequestDto
import com.aleksejeei.amini.data.remote.dto.RegisterRequestDto
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import com.aleksejeei.amini.domain.model.AccountSession
import com.aleksejeei.amini.domain.model.DeviceIdentityInfo
import com.aleksejeei.amini.domain.model.User
import com.aleksejeei.amini.domain.repository.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

class AuthRepositoryImpl(
    private val api: AminiApi,
    private val executor: ApiExecutor,
    private val serverConfigStore: ServerConfigStore,
    private val sessionManager: SessionManager,
    private val deviceBindingStore: DeviceBindingStore,
    private val deviceKeyManager: DeviceKeyManager,
) : AuthRepository {
    override val account: StateFlow<AccountSession?> = sessionManager.accountState
    override val serverUrl: StateFlow<String?> = serverConfigStore.serverUrl

    override suspend fun setServerUrl(url: String): AppResult<String> = withContext(Dispatchers.IO) {
        when (val normalized = serverConfigStore.normalize(url)) {
            is AppResult.Failure -> normalized
            is AppResult.Success -> {
                if (serverConfigStore.serverUrl.value != normalized.value) {
                    sessionManager.clearSession()
                    serverConfigStore.setServerUrl(normalized.value)
                }
                normalized
            }
        }
    }


    override suspend fun clearServerUrl() {
        sessionManager.clearSession()
        serverConfigStore.clearServerUrl()
    }

    override suspend fun register(username: String, password: String): AppResult<User> = withContext(Dispatchers.IO) {
        val normalizedUsername = username.trim()
        if (normalizedUsername.isEmpty()) return@withContext AppResult.Failure(DomainError.Validation("Укажите имя пользователя"))
        if (password.isEmpty()) return@withContext AppResult.Failure(DomainError.Validation("Укажите пароль"))
        executor.call {
            api.register(
                RegisterRequestDto(
                    username = normalizedUsername,
                    password = password,
                    consent = ConsentDto(accepted = true, policyVersion = POLICY_VERSION),
                ),
            )
        }.map { dto -> User(id = dto.id, username = dto.username, createdAt = dto.createdAt) }
    }

    override suspend fun login(username: String, password: String, deviceName: String): AppResult<AccountSession> =
        withContext(Dispatchers.IO) {
            val server = serverConfigStore.serverUrl.value
                ?: return@withContext AppResult.Failure(DomainError.Validation("Сначала настройте сервер"))
            val normalizedUsername = username.trim()
            val normalizedDeviceName = deviceName.trim().ifBlank { defaultDeviceName() }
            if (normalizedUsername.isEmpty()) return@withContext AppResult.Failure(DomainError.Validation("Укажите имя пользователя"))
            if (password.isEmpty()) return@withContext AppResult.Failure(DomainError.Validation("Укажите пароль"))
            val existingBinding = deviceBindingStore.load(server, normalizedUsername)
            val device = if (existingBinding != null) {
                DeviceLoginDto(deviceId = existingBinding.deviceId)
            } else {
                DeviceLoginDto(name = normalizedDeviceName)
            }
            val result = executor.call {
                api.login(
                    LoginRequestDto(
                        username = normalizedUsername,
                        password = password,
                        device = device,
                    ),
                )
            }
            when (result) {
                is AppResult.Failure -> result
                is AppResult.Success -> {
                    val response = result.value
                    if (existingBinding != null && existingBinding.userId != response.user.id) {
                        sessionManager.clearSession()
                        return@withContext AppResult.Failure(
                            DomainError.Conflict("Сохранённое устройство принадлежит другому аккаунту"),
                        )
                    }
                    sessionManager.saveLogin(
                        serverUrl = server,
                        userId = response.user.id,
                        username = response.user.username,
                        deviceId = response.deviceId,
                        deviceName = normalizedDeviceName,
                        accessToken = response.accessToken,
                        expiresInSeconds = response.expiresIn,
                        keyMustExist = existingBinding != null,
                    )
                    deviceBindingStore.save(
                        server,
                        normalizedUsername,
                        DeviceBinding(userId = response.user.id, deviceId = response.deviceId),
                    )
                    AppResult.Success(
                        AccountSession(
                            serverUrl = server,
                            userId = response.user.id,
                            username = response.user.username,
                            deviceId = response.deviceId,
                            deviceName = normalizedDeviceName,
                        ),
                    )
                }
            }
        }

    override suspend fun logout(): AppResult<Unit> = withContext(Dispatchers.IO) {
        if (sessionManager.sessionState.value != null) {
            executor.empty { api.logout() }
        }
        sessionManager.clearSession()
        AppResult.Success(Unit)
    }

    override suspend fun changePassword(currentPassword: String, newPassword: String): AppResult<Unit> =
        withContext(Dispatchers.IO) {
            if (currentPassword.isEmpty() || newPassword.isEmpty()) {
                return@withContext AppResult.Failure(DomainError.Validation("Заполните текущий и новый пароль"))
            }
            val result = executor.empty {
                api.changePassword(
                    ChangePasswordRequestDto(
                        currentPassword = currentPassword,
                        newPassword = newPassword,
                    ),
                )
            }
            if (result is AppResult.Success) {
                sessionManager.clearSession()
            }
            result
        }

    override suspend fun exportAccount(): AppResult<String> = withContext(Dispatchers.IO) {
        executor.call { api.exportMe() }.map { export -> export.toString() }
    }

    override suspend fun deleteAccount(): AppResult<Unit> = withContext(Dispatchers.IO) {
        val result = executor.empty { api.deleteMe() }
        if (result is AppResult.Success) {
            sessionManager.clearSession()
        }
        result
    }

    override suspend fun ensureDeviceKey(): AppResult<DeviceIdentityInfo> = withContext(Dispatchers.IO) {
        val session = sessionManager.sessionState.value
            ?: return@withContext AppResult.Failure(DomainError.Unauthorized())
        var identity = deviceKeyManager.loadIdentity(session.serverUrl, session.userId, session.deviceId)
        val alreadyExisted = identity != null
        if (identity == null && session.keyMustExist) {
            return@withContext AppResult.Failure(
                DomainError.Crypto("Закрытый ключ устройства не найден. Восстановите резервную копию или используйте новое устройство."),
            )
        }
        if (identity == null) {
            identity = deviceKeyManager.createIdentity(session.serverUrl, session.userId, session.deviceId)
        }
        val devicesResponse = when (val result = executor.call { api.getDevices() }) {
            is AppResult.Failure -> return@withContext result
            is AppResult.Success -> result.value
        }
        val currentDevice = devicesResponse.items.firstOrNull { it.deviceId == session.deviceId }
            ?: return@withContext AppResult.Failure(DomainError.NotFound("Текущее устройство не найдено на сервере"))
        if (currentDevice.revokedAt != null) {
            return@withContext AppResult.Failure(DomainError.Unauthorized("Устройство отозвано"))
        }
        if (currentDevice.fingerprint.isEmpty()) {
            val publishResult = executor.call {
                api.publishDeviceKey(PublishDeviceKeyRequestDto(pubkey = identity.publicKeyBase64))
            }
            val publish = when (val result = publishResult) {
                is AppResult.Failure -> return@withContext result
                is AppResult.Success -> result.value
            }
            if (publish.deviceId != session.deviceId || publish.fingerprint != identity.fingerprint) {
                return@withContext AppResult.Failure(DomainError.Crypto("Сервер подтвердил другой ключ устройства"))
            }
        } else if (currentDevice.fingerprint != identity.fingerprint) {
            return@withContext AppResult.Failure(
                DomainError.Crypto("Локальный ключ не совпадает с опубликованным. Автоматическая замена запрещена."),
            )
        }
        AppResult.Success(
            DeviceIdentityInfo(
                deviceId = session.deviceId,
                publicKeyBase64 = identity.publicKeyBase64,
                fingerprint = identity.fingerprint,
                alreadyExisted = alreadyExisted,
            ),
        )
    }

    private fun defaultDeviceName(): String = "Android ${Build.MODEL.orEmpty()}".trim().ifBlank { "Android" }

    companion object {
        private const val POLICY_VERSION = "1.0"
    }
}
