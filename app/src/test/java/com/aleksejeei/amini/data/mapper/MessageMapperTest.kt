package com.aleksejeei.amini.data.mapper

import com.aleksejeei.amini.core.crypto.AminiE2EE
import com.aleksejeei.amini.core.crypto.EncryptionRecipient
import com.aleksejeei.amini.core.crypto.LocalValueCipher
import com.aleksejeei.amini.data.remote.dto.MessageDto
import com.aleksejeei.amini.domain.model.MessageContent
import com.aleksejeei.amini.domain.model.SendState
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageMapperTest {
    private val plaintextCipher = object : LocalValueCipher {
        override fun encrypt(value: String): String = value
        override fun decrypt(value: String): String = value
    }
    private val decoder = RemoteMessageDecoder(plaintextCipher)
    private val mapper = MessageEntityMapper(plaintextCipher, Json { ignoreUnknownKeys = true })

    @Test
    fun decoderAndMapperRoundTripTextMessage() {
        val recipient = AminiE2EE.generateRsaKeyPair()
        val plaintext = AminiE2EE.encodeTextPayload("Зашифрованное сообщение")
        val chatId = "f".repeat(64)
        val clientMsgId = "cccccccc-cccc-4ccc-8ccc-ccccccccccc0"
        val senderDeviceId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val aad = AminiE2EE.messageAad(chatId, clientMsgId, senderDeviceId)
        val envelope = AminiE2EE.encryptMessagePayload(
            plaintext = plaintext,
            aad = aad,
            recipients = listOf(
                EncryptionRecipient(
                    deviceId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
                    publicKeyBase64 = AminiE2EE.publicKeyBase64(recipient.public),
                ),
            ),
        )
        val dto = MessageDto(
            id = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeee0",
            chatId = chatId,
            senderId = "11111111-1111-4111-8111-111111111111",
            senderDeviceId = senderDeviceId,
            clientMsgId = clientMsgId,
            seq = 42,
            type = "text",
            data = envelope.dataBase64,
            iv = envelope.ivBase64,
            key = envelope.keys.single().keyBase64,
            createdAt = 1_735_689_600_000,
            available = true,
            status = "delivered",
        )

        val entity = decoder.decode(
            dto = dto,
            ownerKey = "owner",
            privateKey = recipient.private,
            currentUserId = "22222222-2222-4222-8222-222222222222",
        )
        assertNull(entity.decryptionError)
        val domain = mapper.toDomain(entity)
        assertEquals(MessageContent.Text("Зашифрованное сообщение"), domain.content)
        assertEquals(SendState.NONE, domain.sendState)
        assertEquals("delivered", domain.deliveryStatus.wireValue)
    }

    @Test
    fun unavailableMessageDoesNotRequireCiphertextOrKey() {
        val dto = MessageDto(
            id = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeee0",
            chatId = "f".repeat(64),
            senderId = "11111111-1111-4111-8111-111111111111",
            senderDeviceId = null,
            clientMsgId = "cccccccc-cccc-4ccc-8ccc-ccccccccccc0",
            seq = 42,
            type = "text",
            createdAt = 1_735_689_600_000,
            available = false,
        )
        val entity = decoder.decode(dto, "owner", null, "22222222-2222-4222-8222-222222222222")
        val domain = mapper.toDomain(entity)
        assertEquals(MessageContent.Unavailable, domain.content)
    }

    @Test
    fun corruptedEnvelopeDoesNotExposePayload() {
        val recipient = AminiE2EE.generateRsaKeyPair()
        val dto = MessageDto(
            id = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeee0",
            chatId = "f".repeat(64),
            senderId = "11111111-1111-4111-8111-111111111111",
            senderDeviceId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
            clientMsgId = "cccccccc-cccc-4ccc-8ccc-ccccccccccc0",
            seq = 42,
            type = "text",
            data = "AAAA",
            iv = "AAAAAAAAAAAAAAAA",
            key = "AAAA",
            createdAt = 1_735_689_600_000,
            available = true,
        )
        val entity = decoder.decode(dto, "owner", recipient.private, "22222222-2222-4222-8222-222222222222")
        assertTrue(entity.decryptionError != null)
        assertTrue(entity.protectedPayload == null)
        assertTrue(mapper.toDomain(entity).content is MessageContent.Unsupported)
    }
}
