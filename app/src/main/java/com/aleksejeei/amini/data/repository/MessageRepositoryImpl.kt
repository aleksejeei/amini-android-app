package com.aleksejeei.amini.data.repository

import com.aleksejeei.amini.core.crypto.AminiE2EE
import com.aleksejeei.amini.core.crypto.CryptoException
import com.aleksejeei.amini.core.crypto.DeviceKeyManager
import com.aleksejeei.amini.core.crypto.LocalValueCipher
import com.aleksejeei.amini.core.network.SessionManager
import com.aleksejeei.amini.core.realtime.RealtimeCommandException
import com.aleksejeei.amini.core.realtime.RealtimeClient
import com.aleksejeei.amini.core.storage.AttachmentStore
import com.aleksejeei.amini.data.local.dao.ChatDao
import com.aleksejeei.amini.data.local.dao.MessageDao
import com.aleksejeei.amini.data.local.dao.OutboxDao
import com.aleksejeei.amini.data.local.dao.SyncStateDao
import com.aleksejeei.amini.data.local.entity.MessageEntity
import com.aleksejeei.amini.data.local.entity.OutboxEntity
import com.aleksejeei.amini.data.local.entity.SyncStateEntity
import com.aleksejeei.amini.data.mapper.MessageEntityMapper
import com.aleksejeei.amini.data.mapper.RemoteMessageDecoder
import com.aleksejeei.amini.data.remote.api.AminiApi
import com.aleksejeei.amini.data.remote.api.ApiExecutor
import com.aleksejeei.amini.data.remote.dto.MessageDto
import com.aleksejeei.amini.data.remote.dto.MessageSavedDto
import com.aleksejeei.amini.data.remote.dto.StatusUpdateDto
import com.aleksejeei.amini.data.remote.dto.UnreadUpdateDto
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import com.aleksejeei.amini.domain.model.ConversationMessage
import com.aleksejeei.amini.domain.model.DeliveryStatus
import com.aleksejeei.amini.domain.model.DownloadedAttachment
import com.aleksejeei.amini.domain.model.HistoryPage
import com.aleksejeei.amini.domain.model.MessageContent
import com.aleksejeei.amini.domain.model.MessageType
import com.aleksejeei.amini.domain.model.RealtimeConnectionState
import com.aleksejeei.amini.domain.model.SendState
import com.aleksejeei.amini.domain.repository.ChatRepository
import com.aleksejeei.amini.domain.repository.MessageRepository
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

class MessageRepositoryImpl(
    private val api: AminiApi,
    private val executor: ApiExecutor,
    private val realtimeClient: RealtimeClient,
    private val sessionManager: SessionManager,
    private val chatRepository: ChatRepository,
    private val deviceKeyManager: DeviceKeyManager,
    private val trustedKeyStore: TrustedKeyStore,
    private val messageDao: MessageDao,
    private val outboxDao: OutboxDao,
    private val syncStateDao: SyncStateDao,
    private val chatDao: ChatDao,
    private val remoteMessageDecoder: RemoteMessageDecoder,
    private val messageMapper: MessageEntityMapper,
    private val localValueCipher: LocalValueCipher,
    private val attachmentStore: AttachmentStore,
    private val json: Json,
) : MessageRepository {
    override val realtimeState: StateFlow<RealtimeConnectionState> = realtimeClient.state

    private val outboxMutex = Mutex()
    private val syncMutex = Mutex()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeMessages(chatId: String): Flow<List<ConversationMessage>> {
        return sessionManager.sessionState.flatMapLatest { session ->
            val ownerKey = sessionManager.ownerKey(session)
            if (session == null || ownerKey == null) {
                flowOf(emptyList())
            } else {
                messageDao.observeMessages(ownerKey, chatId).map { entities ->
                    entities.map(messageMapper::toDomain)
                }
            }
        }.flowOn(Dispatchers.IO)
    }

    override suspend fun refreshHistory(chatId: String, before: String?, limit: Int): AppResult<HistoryPage> =
        withContext(Dispatchers.IO) {
            val context = currentContextOrNull()
                ?: return@withContext AppResult.Failure(DomainError.Unauthorized())
            val response = when (val result = executor.call { api.getHistory(chatId = chatId, before = before, limit = limit) }) {
                is AppResult.Failure -> return@withContext result
                is AppResult.Success -> result.value
            }
            val entities = response.items.map { dto ->
                remoteMessageDecoder.decode(
                    dto = dto,
                    ownerKey = context.ownerKey,
                    privateKey = context.privateKey,
                    currentUserId = context.userId,
                )
            }
            messageDao.upsertAll(entities)
            AppResult.Success(
                HistoryPage(
                    messages = entities.map(messageMapper::toDomain),
                    nextCursor = response.nextCursor,
                ),
            )
        }

    override suspend fun prepareEncryption(chatId: String?, recipientUserId: String?): AppResult<Unit> = withContext(Dispatchers.IO) {
        val context = currentContextOrNull() ?: return@withContext AppResult.Failure(DomainError.Unauthorized())
        val target = when (val result = resolveTarget(chatId, recipientUserId, context.userId)) {
            is AppResult.Failure -> return@withContext result
            is AppResult.Success -> result.value
        }
        when (
            val result = loadTrustedRecipients(
                target.participantUserIds,
                currentUserId = context.userId,
                currentDeviceId = context.deviceId,
                currentPublicKeyBase64 = context.publicKeyBase64,
                currentFingerprint = context.fingerprint,
            )
        ) {
            is AppResult.Failure -> result
            is AppResult.Success -> AppResult.Success(Unit)
        }
    }

    override suspend fun sendTextMessage(
        chatId: String?,
        recipientUserId: String?,
        text: String,
    ): AppResult<ConversationMessage> = withContext(Dispatchers.IO) {
        val innerPayload = try {
            AminiE2EE.encodeTextPayload(text)
        } catch (error: CryptoException) {
            return@withContext AppResult.Failure(DomainError.Validation(error.message ?: "Неверное сообщение"))
        }
        sendEncryptedPayload(
            chatId = chatId,
            recipientUserId = recipientUserId,
            type = MessageType.TEXT,
            innerPayload = innerPayload,
            clientMsgId = UUID.randomUUID().toString(),
        )
    }

    override suspend fun sendFileMessage(
        chatId: String,
        fileName: String,
        declaredMimeType: String,
        bytes: ByteArray,
    ): AppResult<ConversationMessage> = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) return@withContext AppResult.Failure(DomainError.Validation("Файл пуст"))
        if (bytes.size > MAX_FILE_PLAINTEXT_BYTES) {
            return@withContext AppResult.Failure(DomainError.PayloadTooLarge("Файл превышает серверный лимит 25 МиБ"))
        }
        val context = currentContextOrNull()
            ?: return@withContext AppResult.Failure(DomainError.Unauthorized())
        val chatResult = executor.call { api.getChat(chatId) }
        if (chatResult is AppResult.Failure) {
            return@withContext AppResult.Failure(DomainError.Validation("Сначала создайте чат текстовым сообщением"))
        }
        val clientMsgId = UUID.randomUUID().toString()
        val messageAad = AminiE2EE.messageAad(chatId, clientMsgId, context.deviceId)
        val encryptedFile = try {
            AminiE2EE.encryptFileBytes(bytes, messageAad)
        } catch (error: CryptoException) {
            return@withContext AppResult.Failure(DomainError.Crypto(error.message ?: "Не удалось зашифровать файл"))
        }
        val mime = declaredMimeType.substringBefore(';').trim().lowercase().ifBlank { "application/octet-stream" }
        val uploadResult = executor.call {
            api.uploadFile(
                chatId = chatId.toRequestBody("text/plain".toMediaType()),
                declaredType = mime.toRequestBody("text/plain".toMediaType()),
                file = MultipartBody.Part.createFormData(
                    "file",
                    "encrypted-blob",
                    encryptedFile.first.toRequestBody("application/octet-stream".toMediaType()),
                ),
            )
        }
        val upload = when (val result = uploadResult) {
            is AppResult.Failure -> return@withContext result
            is AppResult.Success -> result.value
        }
        val innerPayload = try {
            AminiE2EE.encodeFilePayload(
                fileId = upload.fileId,
                name = fileName.substringAfterLast('/').substringAfterLast('\\').ifBlank { "attachment" },
                mime = mime,
                size = bytes.size.toLong(),
                fileKeyBase64 = encryptedFile.second,
                fileIvBase64 = encryptedFile.third,
            )
        } catch (error: Exception) {
            return@withContext AppResult.Failure(DomainError.Crypto("Не удалось подготовить описание файла"))
        }
        sendEncryptedPayload(
            chatId = chatId,
            recipientUserId = null,
            type = MessageType.FILE,
            innerPayload = innerPayload,
            clientMsgId = clientMsgId,
        )
    }

    override suspend fun downloadAttachment(message: ConversationMessage): AppResult<DownloadedAttachment> =
        withContext(Dispatchers.IO) {
            val attachment = message.content as? MessageContent.FileAttachment
                ?: return@withContext AppResult.Failure(DomainError.Validation("Сообщение не является вложением"))
            val senderDeviceId = message.senderDeviceId
                ?: return@withContext AppResult.Failure(DomainError.Crypto("Нет устройства отправителя для проверки файла"))
            attachmentStore.existing(attachment.fileId, attachment.name)?.let { existing ->
                return@withContext AppResult.Success(
                    DownloadedAttachment(
                        fileId = attachment.fileId,
                        fileName = attachment.name,
                        mime = attachment.mime,
                        size = attachment.size,
                    ),
                )
            }
            val responseBody = when (val result = executor.call { api.downloadFile(attachment.fileId) }) {
                is AppResult.Failure -> return@withContext result
                is AppResult.Success -> result.value
            }
            val encrypted = try {
                responseBody.bytes()
            } catch (error: Exception) {
                return@withContext AppResult.Failure(DomainError.Network())
            }
            if (encrypted.size != attachment.size.toInt() + 16) {
                return@withContext AppResult.Failure(DomainError.Crypto("Размер зашифрованного файла не совпадает с описанием"))
            }
            val plaintext = try {
                AminiE2EE.decryptFileBytes(
                    encrypted = encrypted,
                    fileKeyBase64 = attachment.fileKeyBase64,
                    fileIvBase64 = attachment.fileIvBase64,
                    messageAad = AminiE2EE.messageAad(message.chatId, message.clientMsgId, senderDeviceId),
                )
            } catch (error: CryptoException) {
                return@withContext AppResult.Failure(DomainError.Crypto(error.message ?: "Проверка файла не прошла"))
            }
            if (plaintext.size.toLong() != attachment.size) {
                return@withContext AppResult.Failure(DomainError.Crypto("Размер файла после расшифровки не совпадает"))
            }
            val file = attachmentStore.save(attachment.fileId, attachment.name, plaintext)
            AppResult.Success(
                DownloadedAttachment(
                    fileId = attachment.fileId,
                    fileName = attachment.name,
                    mime = attachment.mime,
                    size = plaintext.size.toLong(),
                ),
            )
        }

    override suspend fun markRead(chatId: String, upToMessageId: String): AppResult<Unit> = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("chat_id", chatId)
            put("up_to_message_id", upToMessageId)
        }
        val sent = realtimeClient.sendEvent("read", payload)
        if (!sent) return@withContext AppResult.Failure(DomainError.Network("WebSocket не подключён"))
        sessionManager.ownerKey()?.let { ownerKey -> chatDao.updateUnreadCount(ownerKey, chatId, 0) }
        AppResult.Success(Unit)
    }

    override suspend fun syncNow(): AppResult<Unit> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val context = currentContextOrNull()
                ?: return@withContext AppResult.Failure(DomainError.Unauthorized())
            var sinceSeq = syncStateDao.get(context.ownerKey)?.lastSeq ?: 0L
            var firstError: DomainError? = null
            do {
                val page = when (val result = executor.call { api.getSync(sinceSeq = sinceSeq, limit = 500) }) {
                    is AppResult.Failure -> return@withContext result
                    is AppResult.Success -> result.value
                }
                for (event in page.events) {
                    try {
                        processRealtimeEvent(event.type, event.payload)
                        sinceSeq = maxOf(sinceSeq, event.seq)
                        syncStateDao.upsert(
                            SyncStateEntity(
                                ownerKey = context.ownerKey,
                                lastSeq = sinceSeq,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                    } catch (error: Exception) {
                        firstError = DomainError.Unknown("Не удалось обработать событие синхронизации")
                        break
                    }
                }
                if (firstError != null) break
                sinceSeq = maxOf(sinceSeq, page.lastSeq)
                syncStateDao.upsert(
                    SyncStateEntity(
                        ownerKey = context.ownerKey,
                        lastSeq = sinceSeq,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
            } while (page.hasMore)
            firstError?.let { AppResult.Failure(it) } ?: AppResult.Success(Unit)
        }
    }

    override suspend fun flushPendingOutbox(): AppResult<Unit> = withContext(Dispatchers.IO) {
        val context = currentContextOrNull()
            ?: return@withContext AppResult.Failure(DomainError.Unauthorized())
        val pending = outboxDao.pending(context.ownerKey)
        var firstError: DomainError? = null
        for (outbox in pending) {
            val result = transmitOutbox(outbox)
            if (result is AppResult.Failure && firstError == null) firstError = result.error
        }
        firstError?.let { AppResult.Failure(it) } ?: AppResult.Success(Unit)
    }

    suspend fun processRealtimeEvent(type: String, payload: JsonElement) {
        when (type) {
            "message", "message_sync" -> {
                val dto = json.decodeFromJsonElement(MessageDto.serializer(), payload)
                processIncomingMessage(dto)
            }
            "status_update" -> {
                val dto = json.decodeFromJsonElement(StatusUpdateDto.serializer(), payload)
                val ownerKey = sessionManager.ownerKey() ?: return
                messageDao.updateDeliveryStatus(ownerKey, dto.messageId, dto.status)
            }
            "unread_update" -> {
                val dto = json.decodeFromJsonElement(UnreadUpdateDto.serializer(), payload)
                val ownerKey = sessionManager.ownerKey() ?: return
                chatDao.updateUnreadCount(ownerKey, dto.chatId, dto.count)
            }
            "device_event" -> {
                val obj = payload as? JsonObject ?: return
                val deviceId = obj["device_id"]?.jsonPrimitive?.content ?: return
                val event = obj["event"]?.jsonPrimitive?.content ?: return
                if (event == "device_revoked" || event == "key_changed") {
                    trustedKeyStore.markRevoked(deviceId)
                }
            }
            "group_updated" -> {
                chatRepository.refreshChats()
            }
        }
    }

    private suspend fun processIncomingMessage(dto: MessageDto) {
        val context = currentContextOrNull() ?: return
        val entity = remoteMessageDecoder.decode(
            dto = dto,
            ownerKey = context.ownerKey,
            privateKey = context.privateKey,
            currentUserId = context.userId,
        )
        messageDao.upsert(entity)
        val serverId = dto.id
        if (serverId != null && dto.senderId != context.userId) {
            realtimeClient.sendEvent("ack", buildJsonObject { put("message_id", serverId) })
        }
    }

    private suspend fun sendEncryptedPayload(
        chatId: String?,
        recipientUserId: String?,
        type: MessageType,
        innerPayload: ByteArray,
        clientMsgId: String,
    ): AppResult<ConversationMessage> {
        val context = currentContextOrNull() ?: return AppResult.Failure(DomainError.Unauthorized())
        val target = resolveTarget(chatId, recipientUserId, context.userId)
        val resolvedTarget = when (target) {
            is AppResult.Failure -> return target
            is AppResult.Success -> target.value
        }
        val recipients = when (
            val result = loadTrustedRecipients(
                resolvedTarget.participantUserIds,
                currentUserId = context.userId,
                currentDeviceId = context.deviceId,
                currentPublicKeyBase64 = context.publicKeyBase64,
                currentFingerprint = context.fingerprint,
            )
        ) {
            is AppResult.Failure -> return result
            is AppResult.Success -> result.value
        }
        if (recipients.none { it.deviceId == context.deviceId }) {
            return AppResult.Failure(DomainError.Crypto("Ключ текущего устройства не опубликован"))
        }
        if (resolvedTarget.toUserId != null && recipients.none { it.userId == resolvedTarget.toUserId }) {
            return AppResult.Failure(DomainError.Validation("Собеседник ещё не опубликовал ключ шифрования"))
        }
        val aad = AminiE2EE.messageAad(resolvedTarget.chatId, clientMsgId, context.deviceId)
        val envelope = try {
            AminiE2EE.encryptMessagePayload(
                plaintext = innerPayload,
                aad = aad,
                recipients = recipients.map { recipient ->
                    com.aleksejeei.amini.core.crypto.EncryptionRecipient(
                        deviceId = recipient.deviceId,
                        publicKeyBase64 = recipient.publicKey,
                    )
                },
            )
        } catch (error: CryptoException) {
            return AppResult.Failure(DomainError.Crypto(error.message ?: "Не удалось зашифровать сообщение"))
        }
        val keysJson = buildJsonArray {
            envelope.keys.forEach { key ->
                add(
                    buildJsonObject {
                        put("device_id", key.deviceId)
                        put("key", key.keyBase64)
                    },
                )
            }
        }.toString()
        val mentionsJson = JsonArray(emptyList()).toString()
        val innerJson = innerPayload.toString(Charsets.UTF_8)
        val protectedPayload = try {
            localValueCipher.encrypt(innerJson)
        } catch (error: Exception) {
            return AppResult.Failure(DomainError.Crypto("Не удалось защитить локальную копию сообщения"))
        }
        val now = System.currentTimeMillis()
        val outbox = OutboxEntity(
            ownerKey = context.ownerKey,
            clientMsgId = clientMsgId,
            senderDeviceId = context.deviceId,
            chatId = if (resolvedTarget.toUserId == null) resolvedTarget.chatId else null,
            toUserId = resolvedTarget.toUserId,
            type = type.wireValue,
            data = envelope.dataBase64,
            iv = envelope.ivBase64,
            keysJson = keysJson,
            mentionsJson = mentionsJson,
            protectedPayload = protectedPayload,
            createdAt = now,
            state = "pending",
            lastError = null,
        )
        val pendingMessage = MessageEntity(
            ownerKey = context.ownerKey,
            clientMsgId = clientMsgId,
            serverId = null,
            chatId = resolvedTarget.chatId,
            senderId = context.userId,
            senderDeviceId = context.deviceId,
            seq = Long.MAX_VALUE,
            type = type.wireValue,
            protectedPayload = protectedPayload,
            available = true,
            deliveryStatus = DeliveryStatus.SENT.wireValue,
            sendState = SendState.PENDING.name,
            mentionsJson = mentionsJson,
            createdAt = now,
            isMine = true,
            decryptionError = null,
        )
        messageDao.upsert(pendingMessage)
        outboxDao.upsert(outbox)
        val transmission = transmitOutbox(outbox)
        return when (transmission) {
            is AppResult.Failure -> {
                if (!isRetriableTransmissionFailure(transmission.error)) {
                    transmission
                } else {
                    val entity = messageDao.getByClientMsgId(context.ownerKey, context.deviceId, clientMsgId)
                    if (entity == null) {
                        AppResult.Failure(DomainError.Unknown("Не удалось сохранить сообщение локально"))
                    } else {
                        AppResult.Success(messageMapper.toDomain(entity))
                    }
                }
            }
            is AppResult.Success -> {
                chatRepository.getChat(transmission.value.chatId)
                val entity = messageDao.getByClientMsgId(context.ownerKey, context.deviceId, clientMsgId)
                if (entity == null) {
                    AppResult.Failure(DomainError.Unknown("Сообщение сохранено на сервере, но не найдено локально"))
                } else {
                    AppResult.Success(messageMapper.toDomain(entity))
                }
            }
        }
    }

    private suspend fun transmitOutbox(outbox: OutboxEntity): AppResult<MessageSavedDto> = outboxMutex.withLock {
        transmitOutboxLocked(outbox, allowRekey = true)
    }

    private suspend fun transmitOutboxLocked(
        outbox: OutboxEntity,
        allowRekey: Boolean,
    ): AppResult<MessageSavedDto> {
        realtimeClient.start()
        val keys = json.parseToJsonElement(outbox.keysJson)
        val mentions = json.parseToJsonElement(outbox.mentionsJson)
        val payload = buildJsonObject {
            put("client_msg_id", outbox.clientMsgId)
            if (outbox.toUserId != null) {
                put("to", outbox.toUserId)
            } else {
                put("chat_id", outbox.chatId ?: "")
            }
            put("type", outbox.type)
            put("data", outbox.data)
            put("iv", outbox.iv)
            put("keys", keys)
            put("mentions", mentions)
        }
        return try {
            val response = realtimeClient.sendCommand("message", payload)
            if (response.type != "message_saved") {
                AppResult.Failure(DomainError.Unknown("Неожиданный ответ WebSocket"))
            } else {
                val saved = json.decodeFromJsonElement(MessageSavedDto.serializer(), response.payload)
                if (saved.clientMsgId != outbox.clientMsgId) {
                    AppResult.Failure(DomainError.Unknown("Подтверждение относится к другому сообщению"))
                } else {
                    messageDao.markSent(
                        ownerKey = outbox.ownerKey,
                        senderDeviceId = outbox.senderDeviceId,
                        clientMsgId = outbox.clientMsgId,
                        serverId = saved.messageId,
                        chatId = saved.chatId,
                        seq = saved.seq,
                        createdAt = saved.createdAt,
                        deliveryStatus = saved.status,
                        sendState = SendState.SENT.name,
                    )
                    outboxDao.delete(outbox.ownerKey, outbox.clientMsgId)
                    AppResult.Success(saved)
                }
            }
        } catch (error: RealtimeCommandException) {
            when (error.code) {
                "KEY_MISMATCH" -> {
                    val confirmed = checkMessageExists(outbox)
                    if (confirmed is AppResult.Success) {
                        return confirmed
                    }
                    if (allowRekey) {
                        when (val rebuilt = rebuildOutboxForCurrentKeys(outbox)) {
                            is AppResult.Success -> {
                                outboxDao.upsert(rebuilt.value)
                                return transmitOutboxLocked(rebuilt.value, allowRekey = false)
                            }
                            is AppResult.Failure -> {
                                markOutboxFailed(outbox, rebuilt.error.message)
                                return rebuilt
                            }
                        }
                    }
                    markOutboxFailed(outbox, "Набор ключей изменился")
                    AppResult.Failure(DomainError.KeyMismatch())
                }
                "MESSAGE_REJECTED", "BAD_EVENT" -> {
                    markOutboxFailed(outbox, error.message)
                    AppResult.Failure(DomainError.Server(error.code, error.message, 0))
                }
                "TIMEOUT" -> AppResult.Failure(DomainError.Timeout())
                else -> AppResult.Failure(DomainError.Network(error.message))
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            AppResult.Failure(DomainError.Network())
        }
    }

    private suspend fun rebuildOutboxForCurrentKeys(outbox: OutboxEntity): AppResult<OutboxEntity> {
        val context = currentContextOrNull() ?: return AppResult.Failure(DomainError.Unauthorized())
        val innerJson = localValueCipher.decrypt(outbox.protectedPayload)
            ?: return AppResult.Failure(DomainError.Crypto("Не удалось прочитать локальную копию сообщения для повторной упаковки"))
        val target = when (val result = resolveTarget(outbox.chatId, outbox.toUserId, context.userId)) {
            is AppResult.Failure -> return result
            is AppResult.Success -> result.value
        }
        val recipients = when (
            val result = loadTrustedRecipients(
                target.participantUserIds,
                currentUserId = context.userId,
                currentDeviceId = context.deviceId,
                currentPublicKeyBase64 = context.publicKeyBase64,
                currentFingerprint = context.fingerprint,
            )
        ) {
            is AppResult.Failure -> return result
            is AppResult.Success -> result.value
        }
        if (recipients.none { it.deviceId == context.deviceId }) {
            return AppResult.Failure(DomainError.Crypto("Ключ текущего устройства не опубликован"))
        }
        val aad = AminiE2EE.messageAad(target.chatId, outbox.clientMsgId, context.deviceId)
        val envelope = try {
            AminiE2EE.encryptMessagePayload(
                plaintext = innerJson.toByteArray(Charsets.UTF_8),
                aad = aad,
                recipients = recipients.map { recipient ->
                    com.aleksejeei.amini.core.crypto.EncryptionRecipient(
                        deviceId = recipient.deviceId,
                        publicKeyBase64 = recipient.publicKey,
                    )
                },
            )
        } catch (error: CryptoException) {
            return AppResult.Failure(DomainError.Crypto(error.message ?: "Не удалось повторно зашифровать сообщение"))
        }
        val keysJson = buildJsonArray {
            envelope.keys.forEach { key ->
                add(
                    buildJsonObject {
                        put("device_id", key.deviceId)
                        put("key", key.keyBase64)
                    },
                )
            }
        }.toString()
        return AppResult.Success(
            outbox.copy(
                chatId = if (target.toUserId == null) target.chatId else null,
                toUserId = target.toUserId,
                data = envelope.dataBase64,
                iv = envelope.ivBase64,
                keysJson = keysJson,
                state = "pending",
                lastError = null,
            ),
        )
    }

    private suspend fun checkMessageExists(outbox: OutboxEntity): AppResult<MessageSavedDto> {
        val chatId = outbox.chatId ?: outbox.toUserId?.let { recipient ->
            sessionManager.sessionState.value?.userId?.let { own -> AminiE2EE.directChatId(own, recipient) }
        } ?: return AppResult.Failure(DomainError.NotFound())
        val historyResponse = when (val result = executor.call { api.getHistory(chatId = chatId, limit = 50) }) {
            is AppResult.Failure -> return result
            is AppResult.Success -> result.value
        }
        val dto = historyResponse.items.firstOrNull {
            it.clientMsgId == outbox.clientMsgId &&
                it.senderDeviceId == outbox.senderDeviceId &&
                it.id != null
        } ?: return AppResult.Failure(DomainError.NotFound("Сообщение не было сохранено"))
        val saved = MessageSavedDto(
            clientMsgId = dto.clientMsgId,
            messageId = dto.id ?: return AppResult.Failure(DomainError.NotFound()),
            chatId = dto.chatId,
            seq = dto.seq,
            createdAt = dto.createdAt,
            status = dto.status ?: "sent",
            duplicate = true,
        )
        messageDao.markSent(
            ownerKey = outbox.ownerKey,
            senderDeviceId = outbox.senderDeviceId,
            clientMsgId = outbox.clientMsgId,
            serverId = saved.messageId,
            chatId = saved.chatId,
            seq = saved.seq,
            createdAt = saved.createdAt,
            deliveryStatus = saved.status,
            sendState = SendState.SENT.name,
        )
        outboxDao.delete(outbox.ownerKey, outbox.clientMsgId)
        return AppResult.Success(saved)
    }

    private suspend fun markOutboxFailed(outbox: OutboxEntity, error: String) {
        outboxDao.updateState(outbox.ownerKey, outbox.clientMsgId, "failed", error)
        messageDao.updateSendState(outbox.ownerKey, outbox.senderDeviceId, outbox.clientMsgId, SendState.FAILED.name)
    }

    private suspend fun resolveTarget(
        chatId: String?,
        recipientUserId: String?,
        currentUserId: String,
    ): AppResult<MessageTarget> {
        val direct = recipientUserId != null || (chatId != null && isDirectChatId(chatId))
        return if (direct) {
            val recipient = recipientUserId ?: run {
                val ownerKey = sessionManager.ownerKey() ?: return AppResult.Failure(DomainError.Unauthorized())
                val localMembers = chatId?.let { chatDao.getMembers(ownerKey, it) }.orEmpty()
                val localOther = localMembers.firstOrNull { it.userId != currentUserId }?.userId
                if (localOther != null) {
                    localOther
                } else if (chatId != null) {
                    val detail = executor.call { api.getChat(chatId) }
                    detail.getOrNull()?.members.orEmpty().firstOrNull { it.userId != currentUserId }?.userId
                } else {
                    null
                }
            }
            if (recipient == null) return AppResult.Failure(DomainError.Validation("Не выбран собеседник"))
            if (recipient == currentUserId) return AppResult.Failure(DomainError.Validation("Нельзя отправить сообщение самому себе"))
            val computedChatId = AminiE2EE.directChatId(currentUserId, recipient)
            if (chatId != null && isDirectChatId(chatId) && chatId != computedChatId) {
                return AppResult.Failure(DomainError.Validation("Идентификатор личного чата не соответствует собеседнику"))
            }
            AppResult.Success(
                MessageTarget(
                    chatId = computedChatId,
                    toUserId = recipient,
                    participantUserIds = listOf(currentUserId, recipient),
                ),
            )
        } else {
            if (chatId == null) return AppResult.Failure(DomainError.Validation("Не выбран чат"))
            val members = when (val result = executor.call { api.getChat(chatId) }) {
                is AppResult.Success -> result.value.members.orEmpty().map { it.userId }.distinct()
                is AppResult.Failure -> {
                    if (!canUseCachedKeys(result.error)) return result
                    val ownerKey = sessionManager.ownerKey() ?: return AppResult.Failure(DomainError.Unauthorized())
                    val cachedMembers = chatDao.getMembers(ownerKey, chatId).map { it.userId }.distinct()
                    if (cachedMembers.isEmpty()) return result
                    cachedMembers
                }
            }
            if (members.isEmpty()) return AppResult.Failure(DomainError.NotFound("В группе нет участников"))
            AppResult.Success(MessageTarget(chatId = chatId, toUserId = null, participantUserIds = members))
        }
    }

    private suspend fun loadTrustedRecipients(
        userIds: List<String>,
        currentUserId: String,
        currentDeviceId: String,
        currentPublicKeyBase64: String?,
        currentFingerprint: String?,
    ): AppResult<List<RecipientWithUser>> {
        val recipients = mutableListOf<RecipientWithUser>()
        for (userId in userIds.distinct()) {
            val keysResult = executor.call { api.getUserKeys(userId) }
            val devices = when (keysResult) {
                is AppResult.Success -> {
                    val freshDevices = keysResult.value.devices.map { device ->
                        com.aleksejeei.amini.domain.model.DeviceKey(
                            deviceId = device.deviceId,
                            publicKey = device.pubkey,
                            fingerprint = device.fingerprint,
                        )
                    }
                    val trustResult = trustedKeyStore.validateAndTouch(userId, freshDevices)
                    if (trustResult is AppResult.Failure) return trustResult
                    freshDevices
                }
                is AppResult.Failure -> {
                    if (!canUseCachedKeys(keysResult.error)) return keysResult
                    val cached = trustedKeyStore.cachedKeys(userId)
                    if (cached.isEmpty()) return keysResult
                    if (userId == currentUserId && currentPublicKeyBase64 != null && currentFingerprint != null && cached.none { it.deviceId == currentDeviceId }) {
                        cached + com.aleksejeei.amini.domain.model.DeviceKey(
                            deviceId = currentDeviceId,
                            publicKey = currentPublicKeyBase64,
                            fingerprint = currentFingerprint,
                        )
                    } else {
                        cached
                    }
                }
            }
            devices.forEach { device ->
                recipients += RecipientWithUser(
                    userId = userId,
                    deviceId = device.deviceId,
                    publicKey = device.publicKey,
                )
            }
        }
        return AppResult.Success(recipients.distinctBy { it.deviceId })
    }

    private fun isRetriableTransmissionFailure(error: DomainError): Boolean = when (error) {
        is DomainError.Network,
        is DomainError.Timeout,
        -> true
        is DomainError.Server -> error.httpStatus >= 500
        else -> false
    }

    private fun canUseCachedKeys(error: DomainError): Boolean = when (error) {
        is DomainError.Network,
        is DomainError.Timeout,
        is DomainError.RateLimited,
        -> true
        is DomainError.Server -> error.httpStatus >= 500
        else -> false
    }

    private suspend fun currentContextOrNull(): RepositoryContext? {
        val session = sessionManager.sessionState.value ?: return null
        val ownerKey = sessionManager.ownerKey(session) ?: return null
        val identity = deviceKeyManager.loadIdentity(session.serverUrl, session.userId, session.deviceId)
        return RepositoryContext(
            ownerKey = ownerKey,
            userId = session.userId,
            deviceId = session.deviceId,
            privateKey = identity?.keyPair?.private,
            publicKeyBase64 = identity?.publicKeyBase64,
            fingerprint = identity?.fingerprint,
        )
    }

    override fun computeDirectChatId(firstUserId: String, secondUserId: String): String =
        AminiE2EE.directChatId(firstUserId, secondUserId)

    private fun isDirectChatId(chatId: String): Boolean =
        chatId.length == 64 && chatId.all { it in '0'..'9' || it in 'a'..'f' }

    private data class RepositoryContext(
        val ownerKey: String,
        val userId: String,
        val deviceId: String,
        val privateKey: java.security.PrivateKey?,
        val publicKeyBase64: String?,
        val fingerprint: String?,
    )

    private data class MessageTarget(
        val chatId: String,
        val toUserId: String?,
        val participantUserIds: List<String>,
    )

    private data class RecipientWithUser(
        val userId: String,
        val deviceId: String,
        val publicKey: String,
    )

    companion object {
        private const val MAX_FILE_PLAINTEXT_BYTES = 25 * 1024 * 1024 - 16
    }
}
