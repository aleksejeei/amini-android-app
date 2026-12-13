package com.aleksejeei.amini.data.repository

import com.aleksejeei.amini.core.crypto.AminiE2EE
import com.aleksejeei.amini.core.network.SessionManager
import com.aleksejeei.amini.data.local.dao.UserDao
import com.aleksejeei.amini.data.local.entity.UserEntity
import com.aleksejeei.amini.data.remote.api.AminiApi
import com.aleksejeei.amini.data.remote.api.ApiExecutor
import com.aleksejeei.amini.data.remote.dto.DeviceDto
import com.aleksejeei.amini.data.remote.dto.RenameDeviceRequestDto
import com.aleksejeei.amini.data.remote.dto.UserDto
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import com.aleksejeei.amini.domain.model.Device
import com.aleksejeei.amini.domain.model.DeviceKey
import com.aleksejeei.amini.domain.model.User
import com.aleksejeei.amini.domain.model.UserKeys
import com.aleksejeei.amini.domain.repository.UsersRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class UsersRepositoryImpl(
    private val api: AminiApi,
    private val executor: ApiExecutor,
    private val userDao: UserDao,
    private val sessionManager: SessionManager,
) : UsersRepository {
    override suspend fun searchUsers(query: String, limit: Int): AppResult<List<User>> = withContext(Dispatchers.IO) {
        val response = when (val result = executor.call { api.getUsers(query = query.trim().ifBlank { null }, limit = limit) }) {
            is AppResult.Failure -> return@withContext result
            is AppResult.Success -> result.value
        }
        val users = response.items.map { it.toDomain() }
        val ownerKey = sessionManager.ownerKey()
        if (ownerKey != null) {
            userDao.upsertAll(
                users.map { user ->
                    UserEntity(
                        ownerKey = ownerKey,
                        userId = user.id,
                        username = user.username,
                        online = user.online,
                        createdAt = user.createdAt,
                        updatedAt = System.currentTimeMillis(),
                    )
                },
            )
        }
        AppResult.Success(users)
    }

    override suspend fun getUserKeys(userId: String): AppResult<UserKeys> = withContext(Dispatchers.IO) {
        executor.call { api.getUserKeys(userId) }.map { response ->
            UserKeys(
                userId = response.userId,
                devices = response.devices.map { device ->
                    DeviceKey(
                        deviceId = device.deviceId,
                        publicKey = device.pubkey,
                        fingerprint = device.fingerprint,
                    )
                },
            )
        }
    }

    override suspend fun listDevices(): AppResult<List<Device>> = withContext(Dispatchers.IO) {
        executor.call { api.getDevices() }.map { response -> response.items.map { it.toDomain() } }
    }

    override suspend fun renameDevice(deviceId: String, name: String): AppResult<Device> = withContext(Dispatchers.IO) {
        val result = executor.call { api.renameDevice(deviceId, RenameDeviceRequestDto(name.trim())) }
        if (result is AppResult.Success && sessionManager.sessionState.value?.deviceId == deviceId) {
            sessionManager.renameCurrentDevice(result.value.name)
        }
        result.map { it.toDomain() }
    }

    override suspend fun revokeDevice(deviceId: String): AppResult<Unit> = withContext(Dispatchers.IO) {
        executor.empty { api.revokeDevice(deviceId) }
    }

    override suspend fun updatePresence(userId: String, online: Boolean) {
        val ownerKey = sessionManager.ownerKey() ?: return
        userDao.updatePresence(ownerKey, userId, online, System.currentTimeMillis())
    }

    override suspend fun getCachedUser(userId: String): User? {
        val ownerKey = sessionManager.ownerKey() ?: return null
        return userDao.get(ownerKey, userId)?.let { entity ->
            User(
                id = entity.userId,
                username = entity.username,
                online = entity.online,
                createdAt = entity.createdAt,
            )
        }
    }

    private fun UserDto.toDomain(): User = User(
        id = id,
        username = username,
        online = online,
        createdAt = createdAt,
    )

    private fun DeviceDto.toDomain(): Device = Device(
        deviceId = deviceId,
        userId = userId,
        name = name,
        publicKey = pubkey,
        fingerprint = fingerprint,
        createdAt = createdAt,
        lastSeenAt = lastSeenAt,
        revokedAt = revokedAt,
        current = current,
    )
}
