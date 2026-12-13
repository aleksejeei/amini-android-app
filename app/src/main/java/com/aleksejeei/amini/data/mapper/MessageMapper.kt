package com.aleksejeei.amini.data.mapper

import com.aleksejeei.amini.core.crypto.AminiE2EE
import com.aleksejeei.amini.core.crypto.CryptoException
import com.aleksejeei.amini.core.crypto.DecryptedMessageContent
import com.aleksejeei.amini.core.crypto.LocalValueCipher
import com.aleksejeei.amini.data.local.entity.MessageEntity
import com.aleksejeei.amini.data.remote.dto.MessageDto
import com.aleksejeei.amini.domain.model.ConversationMessage
import com.aleksejeei.amini.domain.model.DeliveryStatus
import com.aleksejeei.amini.domain.model.MessageContent
import com.aleksejeei.amini.domain.model.MessageType
import com.aleksejeei.amini.domain.model.SendState
import java.security.PrivateKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive

class RemoteMessageDecoder(
    private val localValueCipher: LocalValueCipher,
) {
    fun decode(
        dto: MessageDto,
        ownerKey: String,
        privateKey: PrivateKey?,
        currentUserId: String,
    ): MessageEntity {
        val type = MessageType.fromWire(dto.type)
        val isMine = dto.senderId == currentUserId
        val available = dto.available ?: true
        if (!available) {
            return baseEntity(dto, ownerKey, type, isMine, false, null, "Для этого устройства нет ключа сообщения")
        }
        val senderDeviceId = dto.senderDeviceId
        val data = dto.data
        val iv = dto.iv
        val wrappedKey = dto.key
        if (senderDeviceId == null || data == null || iv == null || wrappedKey == null || privateKey == null) {
            return baseEntity(dto, ownerKey, type, isMine, true, null, "Недостаточно данных для расшифровки")
        }
        return try {
            val aad = AminiE2EE.messageAad(dto.chatId, dto.clientMsgId, senderDeviceId)
            val decrypted = AminiE2EE.decryptMessagePayload(
                dataBase64 = data,
                ivBase64 = iv,
                wrappedKeyBase64 = wrappedKey,
                aad = aad,
                privateKey = privateKey,
                expectedKind = type.wireValue,
            )
            baseEntity(
                dto = dto,
                ownerKey = ownerKey,
                type = type,
                isMine = isMine,
                available = true,
                protectedPayload = localValueCipher.encrypt(decrypted.innerJson),
                decryptionError = null,
            )
        } catch (error: CryptoException) {
            baseEntity(dto, ownerKey, type, isMine, true, null, error.message ?: "Не удалось расшифровать сообщение")
        } catch (error: Exception) {
            baseEntity(dto, ownerKey, type, isMine, true, null, "Не удалось расшифровать сообщение")
        }
    }

    private fun baseEntity(
        dto: MessageDto,
        ownerKey: String,
        type: MessageType,
        isMine: Boolean,
        available: Boolean,
        protectedPayload: String?,
        decryptionError: String?,
    ): MessageEntity = MessageEntity(
        ownerKey = ownerKey,
        clientMsgId = dto.clientMsgId,
        serverId = dto.id,
        chatId = dto.chatId,
        senderId = dto.senderId,
        senderDeviceId = dto.senderDeviceId.orEmpty(),
        seq = dto.seq,
        type = type.wireValue,
        protectedPayload = protectedPayload,
        available = available,
        deliveryStatus = dto.status ?: DeliveryStatus.SENT.wireValue,
        sendState = if (isMine) SendState.SENT.name else SendState.NONE.name,
        mentionsJson = Json.encodeToString(dto.mentions),
        createdAt = dto.createdAt,
        isMine = isMine,
        decryptionError = decryptionError,
    )
}

class MessageEntityMapper(
    private val localValueCipher: LocalValueCipher,
    private val json: Json,
) {
    fun toDomain(entity: MessageEntity): ConversationMessage {
        val content = decodeContent(entity)
        return ConversationMessage(
            serverId = entity.serverId,
            clientMsgId = entity.clientMsgId,
            chatId = entity.chatId,
            senderId = entity.senderId,
            senderDeviceId = entity.senderDeviceId.ifBlank { null },
            seq = entity.seq,
            type = MessageType.fromWire(entity.type),
            content = content,
            mentions = decodeMentions(entity.mentionsJson),
            createdAt = entity.createdAt,
            available = entity.available,
            deliveryStatus = DeliveryStatus.fromWire(entity.deliveryStatus),
            sendState = runCatching { SendState.valueOf(entity.sendState) }.getOrDefault(SendState.NONE),
            isMine = entity.isMine,
            decryptionError = entity.decryptionError,
        )
    }

    fun preview(entity: MessageEntity): String? {
        return when (val content = decodeContent(entity)) {
            is MessageContent.Text -> content.text.lineSequence().firstOrNull()?.take(120)
            is MessageContent.FileAttachment -> "Вложение: ${content.name}"
            is MessageContent.Unavailable -> "Сообщение недоступно"
            is MessageContent.Unsupported -> content.reason
        }
    }

    fun decodeContent(entity: MessageEntity): MessageContent {
        if (!entity.available) return MessageContent.Unavailable
        val protectedPayload = entity.protectedPayload
            ?: return MessageContent.Unsupported(entity.decryptionError ?: "Сообщение недоступно")
        val innerJson = localValueCipher.decrypt(protectedPayload)
            ?: return MessageContent.Unsupported("Локальные данные сообщения повреждены")
        return try {
            when (val decoded = AminiE2EE.parsePayload(innerJson, entity.type).second) {
                is DecryptedMessageContent.Text -> MessageContent.Text(decoded.text)
                is DecryptedMessageContent.File -> MessageContent.FileAttachment(
                    fileId = decoded.fileId,
                    name = decoded.name,
                    mime = decoded.mime,
                    size = decoded.size,
                    fileKeyBase64 = decoded.fileKeyBase64,
                    fileIvBase64 = decoded.fileIvBase64,
                )
            }
        } catch (error: CryptoException) {
            MessageContent.Unsupported(error.message ?: "Неподдерживаемое сообщение")
        }
    }

    private fun decodeMentions(raw: String): List<String> {
        return try {
            (json.parseToJsonElement(raw) as? JsonArray)?.mapNotNull { element ->
                runCatching { element.jsonPrimitive.content }.getOrNull()
            }.orEmpty()
        } catch (error: Exception) {
            emptyList()
        }
    }
}
