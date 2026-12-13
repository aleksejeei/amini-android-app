package com.aleksejeei.amini.data.repository

import com.aleksejeei.amini.core.crypto.AminiE2EE
import com.aleksejeei.amini.core.crypto.CryptoException
import com.aleksejeei.amini.core.crypto.DeviceKeyManager
import com.aleksejeei.amini.core.crypto.KeyBackupCrypto
import com.aleksejeei.amini.core.network.SessionManager
import com.aleksejeei.amini.data.local.dao.RecoveryStateDao
import com.aleksejeei.amini.data.local.entity.RecoveryPendingKeyEntity
import com.aleksejeei.amini.data.local.entity.RecoveryStateEntity
import com.aleksejeei.amini.data.remote.api.AminiApi
import com.aleksejeei.amini.data.remote.api.ApiExecutor
import com.aleksejeei.amini.data.remote.dto.KeyBackupRequestDto
import com.aleksejeei.amini.data.remote.dto.RecoveryKeyDto
import com.aleksejeei.amini.data.remote.dto.RecoveryMessageDto
import com.aleksejeei.amini.data.remote.dto.RecoverySubmitRequestDto
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import com.aleksejeei.amini.domain.model.AccountSession
import com.aleksejeei.amini.domain.model.KeyBackupInfo
import com.aleksejeei.amini.domain.model.RecoveryProgress
import com.aleksejeei.amini.domain.model.RecoveryResult
import com.aleksejeei.amini.domain.repository.RecoveryRepository
import java.security.MessageDigest
import java.security.PrivateKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class RecoveryRepositoryImpl(
    private val api: AminiApi,
    private val executor: ApiExecutor,
    private val sessionManager: SessionManager,
    private val deviceKeyManager: DeviceKeyManager,
    private val recoveryStateDao: RecoveryStateDao,
) : RecoveryRepository {

    override suspend fun createCurrentDeviceBackup(password: String): AppResult<Unit> = withContext(Dispatchers.IO) {
        if (password.isEmpty()) {
            return@withContext AppResult.Failure(DomainError.Validation("Введите отдельный пароль резервной копии"))
        }
        val session = sessionManager.sessionState.value
            ?: return@withContext AppResult.Failure(DomainError.Unauthorized())
        val identity = deviceKeyManager.loadIdentity(session.serverUrl, session.userId, session.deviceId)
            ?: return@withContext AppResult.Failure(DomainError.Crypto("Закрытый ключ текущего устройства не найден"))
        val existingBackups = when (val result = executor.call { api.getKeyBackups() }) {
            is AppResult.Failure -> return@withContext result
            is AppResult.Success -> result.value.items
        }
        existingBackups.firstOrNull { it.deviceId == session.deviceId }?.let { existing ->
            val existingBytes = try {
                AminiE2EE.base64Decode(existing.encryptedBlob, "existing key backup")
            } catch (error: CryptoException) {
                null
            }
            if (existingBytes == null || existingBytes.isEmpty() || existingBytes[0].toInt() != 0x01) {
                return@withContext AppResult.Failure(
                    DomainError.Crypto("Существующая резервная копия имеет неизвестный формат и не будет перезаписана автоматически"),
                )
            }
        }
        val encryptedBlob = try {
            KeyBackupCrypto.encryptBackup(
                entries = listOf(
                    com.aleksejeei.amini.core.crypto.KeyBackupEntry(
                        fingerprint = identity.fingerprint,
                        pkcs8Base64 = identity.pkcs8Base64,
                    ),
                ),
                password = password,
                userId = session.userId,
                sourceDeviceId = session.deviceId,
            )
        } catch (error: Exception) {
            return@withContext AppResult.Failure(DomainError.Crypto("Не удалось создать резервную копию ключа"))
        }
        val decodedSize = try {
            AminiE2EE.base64Decode(encryptedBlob, "key backup").size
        } catch (error: CryptoException) {
            0
        }
        if (decodedSize == 0 || decodedSize > KeyBackupCrypto.MAX_DECODED_BLOB_BYTES) {
            return@withContext AppResult.Failure(DomainError.PayloadTooLarge("Резервная копия превышает серверный лимит"))
        }
        executor.call {
            api.putKeyBackup(
                deviceId = session.deviceId,
                body = KeyBackupRequestDto(encryptedBlob = encryptedBlob),
            )
        }.map { Unit }
    }

    override suspend fun listKeyBackups(): AppResult<List<KeyBackupInfo>> = withContext(Dispatchers.IO) {
        val session = sessionManager.sessionState.value
            ?: return@withContext AppResult.Failure(DomainError.Unauthorized())
        executor.call { api.getKeyBackups() }.map { response ->
            response.items.map { backup ->
                KeyBackupInfo(
                    deviceId = backup.deviceId,
                    createdAt = backup.createdAt,
                    updatedAt = backup.updatedAt,
                    currentDevice = backup.deviceId == session.deviceId,
                )
            }
        }
    }

    override suspend fun restoreHistory(
        sourceDeviceId: String,
        password: String,
        onProgress: suspend (RecoveryProgress) -> Unit,
    ): AppResult<RecoveryResult> = withContext(Dispatchers.IO) {
        val session = sessionManager.sessionState.value
            ?: return@withContext AppResult.Failure(DomainError.Unauthorized())
        val canonicalSource = try {
            AminiE2EE.canonicalUuid(sourceDeviceId)
        } catch (error: CryptoException) {
            return@withContext AppResult.Failure(DomainError.Validation("Неверный идентификатор устройства резервной копии"))
        }
        if (canonicalSource == session.deviceId) {
            return@withContext AppResult.Failure(DomainError.Validation("Нельзя восстановить историю с текущего устройства"))
        }
        val identity = deviceKeyManager.loadIdentity(session.serverUrl, session.userId, session.deviceId)
            ?: return@withContext AppResult.Failure(DomainError.Crypto("Закрытый ключ текущего устройства не найден"))
        val ownerKey = sessionManager.ownerKey(session)
            ?: return@withContext AppResult.Failure(DomainError.Unauthorized())

        val backups = when (val result = executor.call { api.getKeyBackups() }) {
            is AppResult.Failure -> return@withContext result
            is AppResult.Success -> result.value.items
        }
        val backup = backups.firstOrNull { it.deviceId == canonicalSource }
            ?: return@withContext AppResult.Failure(DomainError.NotFound("Резервная копия выбранного устройства не найдена"))
        val sourceKeys = try {
            KeyBackupCrypto.decryptAndValidateBackup(
                encryptedBlobBase64 = backup.encryptedBlob,
                password = password,
                userId = session.userId,
                sourceDeviceId = canonicalSource,
            )
        } catch (error: CryptoException) {
            return@withContext AppResult.Failure(DomainError.Crypto("Неверный пароль или резервная копия повреждена"))
        }
        if (sourceKeys.isEmpty()) {
            return@withContext AppResult.Failure(DomainError.Crypto("В резервной копии нет подходящих ключей"))
        }

        val existingState = recoveryStateDao.get(
            ownerKey = ownerKey,
            sourceDeviceId = canonicalSource,
            targetDeviceId = session.deviceId,
            targetFingerprint = identity.fingerprint,
        )
        var afterSeq = existingState?.takeIf { !it.completed }?.lastSeq ?: 0L
        var scanned = 0
        var accepted = 0
        var skipped = 0
        val affectedChatIds = linkedSetOf<String>()

        suspend fun reportProgress() {
            onProgress(
                RecoveryProgress(
                    scanned = scanned,
                    accepted = accepted,
                    skipped = skipped,
                    afterSeq = afterSeq,
                ),
            )
        }

        suspend fun submitPrepared(keys: List<RecoveryPendingKeyEntity>): AppResult<Int> {
            val request = RecoverySubmitRequestDto(
                sourceDeviceId = canonicalSource,
                targetFingerprint = identity.fingerprint,
                keys = keys.map { RecoveryKeyDto(messageId = it.messageId, key = it.keyBase64) },
            )
            return when (val result = executor.call { api.submitRecoveryKeys(request) }) {
                is AppResult.Failure -> result
                is AppResult.Success -> {
                    if (result.value.accepted != keys.size) {
                        AppResult.Failure(DomainError.Server("UNEXPECTED_RESPONSE", "Сервер подтвердил не весь пакет восстановления", 200))
                    } else {
                        recoveryStateDao.deletePendingKeys(
                            ownerKey = ownerKey,
                            sourceDeviceId = canonicalSource,
                            targetDeviceId = session.deviceId,
                            messageIds = keys.map { it.messageId },
                        )
                        AppResult.Success(result.value.accepted)
                    }
                }
            }
        }

        val previouslyPrepared = recoveryStateDao.pendingKeys(ownerKey, canonicalSource, session.deviceId)
        if (previouslyPrepared.isNotEmpty()) {
            when (val result = submitPrepared(previouslyPrepared)) {
                is AppResult.Failure -> return@withContext result
                is AppResult.Success -> accepted += result.value
            }
        }

        while (true) {
            val page = when (val result = executor.call {
                api.getRecoveryHistory(
                    sourceDeviceId = canonicalSource,
                    afterSeq = afterSeq,
                    limit = 100,
                )
            }) {
                is AppResult.Failure -> return@withContext result
                is AppResult.Success -> result.value
            }
            if (page.sourceDeviceId != canonicalSource ||
                page.targetDeviceId != session.deviceId ||
                page.targetFingerprint.lowercase() != identity.fingerprint.lowercase()
            ) {
                return@withContext AppResult.Failure(DomainError.Crypto("Сервер подтвердил другое целевое устройство восстановления"))
            }

            val prepared = mutableListOf<RecoveryPendingKeyEntity>()
            for (item in page.items) {
                scanned += 1
                affectedChatIds += item.chatId
                val rewrapped = rewrapRecoveryItem(
                    item = item,
                    sourceKeys = sourceKeys.map { it.privateKey },
                    targetPublicKey = identity.keyPair.public,
                    targetPrivateKey = identity.keyPair.private,
                )
                if (rewrapped == null) {
                    skipped += 1
                } else {
                    prepared += RecoveryPendingKeyEntity(
                        ownerKey = ownerKey,
                        sourceDeviceId = canonicalSource,
                        targetDeviceId = session.deviceId,
                        messageId = item.messageId,
                        keyBase64 = rewrapped,
                        createdAt = System.currentTimeMillis(),
                    )
                }
            }

            if (prepared.isNotEmpty()) {
                recoveryStateDao.upsertPendingKeys(prepared)
                when (val result = submitPrepared(prepared)) {
                    is AppResult.Failure -> return@withContext result
                    is AppResult.Success -> accepted += result.value
                }
            }

            afterSeq = maxOf(afterSeq, page.lastSeq)
            val completed = !page.hasMore
            recoveryStateDao.upsert(
                RecoveryStateEntity(
                    ownerKey = ownerKey,
                    sourceDeviceId = canonicalSource,
                    targetDeviceId = session.deviceId,
                    targetFingerprint = identity.fingerprint,
                    lastSeq = afterSeq,
                    completed = completed,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            reportProgress()
            if (completed) break
        }

        AppResult.Success(
            RecoveryResult(
                sourceDeviceId = canonicalSource,
                scanned = scanned,
                accepted = accepted,
                skipped = skipped,
                affectedChatIds = affectedChatIds.toList(),
                completed = true,
            ),
        )
    }

    private fun rewrapRecoveryItem(
        item: RecoveryMessageDto,
        sourceKeys: List<PrivateKey>,
        targetPublicKey: java.security.PublicKey,
        targetPrivateKey: PrivateKey,
    ): String? {
        val wrapped = try {
            AminiE2EE.base64Decode(item.key, "recovery message key")
        } catch (error: CryptoException) {
            return null
        }
        val aesKey = sourceKeys.firstNotNullOfOrNull { privateKey ->
            try {
                AminiE2EE.rsaOaepDecrypt(privateKey, wrapped).takeIf { it.size == 32 }
            } catch (error: Exception) {
                null
            }
        } ?: return null

        return try {
            val aad = AminiE2EE.messageAad(item.chatId, item.clientMsgId, item.senderDeviceId)
            AminiE2EE.decryptMessagePayloadWithAesKey(
                dataBase64 = item.data,
                ivBase64 = item.iv,
                aesKey = aesKey,
                aad = aad,
                expectedKind = item.type,
            )
            val rewrapped = AminiE2EE.rsaOaepEncrypt(targetPublicKey, aesKey)
            val verified = AminiE2EE.rsaOaepDecrypt(targetPrivateKey, rewrapped)
            if (!MessageDigest.isEqual(aesKey, verified)) return null
            AminiE2EE.base64Encode(rewrapped)
        } catch (error: Exception) {
            null
        }
    }
}
