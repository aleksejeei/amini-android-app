package com.aleksejeei.amini.data.repository

import com.aleksejeei.amini.core.crypto.AminiE2EE
import com.aleksejeei.amini.core.network.SessionManager
import com.aleksejeei.amini.data.local.PendingKeyChangeStore
import com.aleksejeei.amini.data.local.dao.TrustedKeyDao
import com.aleksejeei.amini.data.local.entity.TrustedKeyEntity
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import com.aleksejeei.amini.domain.model.DeviceKey
import com.aleksejeei.amini.domain.model.PendingKeyChange
import com.aleksejeei.amini.domain.repository.TrustRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

class TrustedKeyStore(
    private val trustedKeyDao: TrustedKeyDao,
    private val pendingKeyChangeStore: PendingKeyChangeStore,
    private val sessionManager: SessionManager,
) : TrustRepository {
    suspend fun validateAndTouch(userId: String, devices: List<DeviceKey>): AppResult<Unit> {
        val ownerKey = sessionManager.ownerKey()
            ?: return AppResult.Failure(DomainError.Unauthorized())
        val now = System.currentTimeMillis()
        val activeDeviceIds = devices.map { it.deviceId }.toSet()
        trustedKeyDao.allKeyedForUser(ownerKey, userId)
            .filter { it.deviceId !in activeDeviceIds && !it.revoked }
            .forEach { trustedKeyDao.markRevoked(ownerKey, it.deviceId, now) }
        for (device in devices) {
            val actualFingerprint = try {
                AminiE2EE.fingerprintBase64Spki(device.publicKey)
            } catch (error: Exception) {
                return AppResult.Failure(DomainError.Crypto("Сервер вернул неверный ключ устройства"))
            }
            if (actualFingerprint != device.fingerprint.lowercase()) {
                return AppResult.Failure(DomainError.Crypto("Отпечаток ключа не соответствует публичному ключу"))
            }
            val existing = trustedKeyDao.get(ownerKey, userId, device.deviceId)
            if (existing == null) {
                trustedKeyDao.upsert(
                    TrustedKeyEntity(
                        ownerKey = ownerKey,
                        userId = userId,
                        deviceId = device.deviceId,
                        publicKey = device.publicKey,
                        fingerprint = actualFingerprint,
                        firstSeenAt = now,
                        lastSeenAt = now,
                        revoked = false,
                    ),
                )
            } else if (existing.fingerprint != actualFingerprint || existing.revoked) {
                pendingKeyChangeStore.save(
                    ownerKey = ownerKey,
                    userId = userId,
                    deviceId = device.deviceId,
                    currentFingerprint = existing.fingerprint,
                    pendingFingerprint = actualFingerprint,
                    pendingPublicKey = device.publicKey,
                )
                return AppResult.Failure(
                    DomainError.TrustViolation("Ключ устройства изменился. Проверьте отпечаток вне приложения и подтвердите его в разделе «Ключи и восстановление»"),
                )
            } else {
                trustedKeyDao.upsert(
                    existing.copy(
                        publicKey = device.publicKey,
                        lastSeenAt = now,
                        revoked = false,
                    ),
                )
            }
        }
        return AppResult.Success(Unit)
    }

    suspend fun cachedKeys(userId: String): List<DeviceKey> {
        val ownerKey = sessionManager.ownerKey() ?: return emptyList()
        return trustedKeyDao.forUser(ownerKey, userId).map { entity ->
            DeviceKey(
                deviceId = entity.deviceId,
                publicKey = entity.publicKey,
                fingerprint = entity.fingerprint,
            )
        }
    }

    suspend fun markRevoked(deviceId: String) {
        val ownerKey = sessionManager.ownerKey() ?: return
        trustedKeyDao.markRevoked(ownerKey, deviceId, System.currentTimeMillis())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observePendingKeyChanges(): Flow<List<PendingKeyChange>> {
        return sessionManager.sessionState.flatMapLatest { session ->
            val ownerKey = session?.let(sessionManager::ownerKey)
            if (ownerKey == null) flowOf(emptyList()) else pendingKeyChangeStore.observe(ownerKey)
        }
    }

    override suspend fun approvePendingKeyChange(userId: String, deviceId: String): AppResult<Unit> {
        val ownerKey = sessionManager.ownerKey()
            ?: return AppResult.Failure(DomainError.Unauthorized())
        val pending = pendingKeyChangeStore.get(ownerKey, userId, deviceId)
            ?: return AppResult.Failure(DomainError.NotFound("Ожидающее подтверждения изменение ключа не найдено"))
        val now = System.currentTimeMillis()
        val existing = trustedKeyDao.get(ownerKey, userId, deviceId)
        trustedKeyDao.upsert(
            TrustedKeyEntity(
                ownerKey = ownerKey,
                userId = userId,
                deviceId = deviceId,
                publicKey = pending.pendingPublicKey,
                fingerprint = pending.pendingFingerprint,
                firstSeenAt = existing?.firstSeenAt ?: now,
                lastSeenAt = now,
                revoked = false,
            ),
        )
        pendingKeyChangeStore.clear(ownerKey, userId, deviceId)
        return AppResult.Success(Unit)
    }
}
