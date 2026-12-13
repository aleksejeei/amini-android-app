package com.aleksejeei.amini.core.crypto

import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AminiE2EEVectorTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val vectors = json.decodeFromString<VectorFile>(
        requireResource("e2ee-vectors.json"),
    )
    private val testPrivateKey = AminiE2EE.decodePrivateKey(
        Base64.getDecoder().decode(requireResource("testrsa2048-pkcs8.b64").trim()),
    )

    @Test
    fun directChatIdMatchesVectorInBothOrders() {
        val vector = vectors.vectors.first { it.name == "direct-text" }
        val sender = vector.message.senderId
        val recipient = vectors.recipient.userId
        assertEquals(vector.message.chatId, AminiE2EE.directChatId(sender, recipient))
        assertEquals(vector.message.chatId, AminiE2EE.directChatId(recipient, sender))
    }

    @Test
    fun recipientPublicKeyAndFingerprintMatchVector() {
        val publicKey = AminiE2EE.decodePublicKey(vectors.recipient.pubkey)
        assertEquals(
            vectors.recipient.fingerprint,
            AminiE2EE.fingerprint(publicKey.encoded),
        )
    }

    @Test
    fun textPayloadSerializationUsesExactVectorJson() {
        val direct = vectors.vectors.first { it.name == "direct-text" }
        val decoded = json.decodeFromString<PayloadProbe>(direct.plaintextUtf8)
        assertEquals(
            direct.plaintextUtf8,
            String(AminiE2EE.encodeTextPayload(decoded.text), StandardCharsets.UTF_8),
        )

        val group = vectors.vectors.first { it.name == "group-text" }
        val groupDecoded = json.decodeFromString<PayloadProbe>(group.plaintextUtf8)
        assertEquals(
            group.plaintextUtf8,
            String(AminiE2EE.encodeTextPayload(groupDecoded.text), StandardCharsets.UTF_8),
        )
    }

    @Test
    fun aesGcmAndAadMatchAllVectors() {
        vectors.vectors.forEach { vector ->
            val aad = AminiE2EE.messageAad(
                vector.message.chatId,
                vector.message.clientMsgId,
                vector.message.senderDeviceId,
            )
            assertEquals(vector.aadUtf8, String(aad, StandardCharsets.UTF_8))

            val aesKey = Base64.getDecoder().decode(vector.aesKeyBase64)
            val iv = Base64.getDecoder().decode(vector.message.iv)
            val plaintext = vector.plaintextUtf8.toByteArray(StandardCharsets.UTF_8)
            val encrypted = AminiE2EE.aesGcmEncrypt(aesKey, iv, plaintext, aad)
            assertEquals(vector.message.data, Base64.getEncoder().encodeToString(encrypted))

            val decrypted = AminiE2EE.decryptMessagePayloadWithAesKey(
                dataBase64 = vector.message.data,
                ivBase64 = vector.message.iv,
                aesKey = aesKey,
                aad = aad,
                expectedKind = vector.message.type,
            )
            assertEquals(vector.plaintextUtf8, decrypted.innerJson)
        }
    }

    @Test
    fun rsaOaepVectorKeysUnwrapToVectorAesKeys() {
        vectors.vectors.forEach { vector ->
            val unwrapped = AminiE2EE.rsaOaepDecrypt(
                testPrivateKey,
                Base64.getDecoder().decode(vector.message.key),
            )
            assertArrayEquals(Base64.getDecoder().decode(vector.aesKeyBase64), unwrapped)

            val decrypted = AminiE2EE.decryptMessagePayload(
                dataBase64 = vector.message.data,
                ivBase64 = vector.message.iv,
                wrappedKeyBase64 = vector.message.key,
                aad = AminiE2EE.messageAad(
                    vector.message.chatId,
                    vector.message.clientMsgId,
                    vector.message.senderDeviceId,
                ),
                privateKey = testPrivateKey,
                expectedKind = vector.message.type,
            )
            assertEquals(vector.plaintextUtf8, decrypted.innerJson)
        }
    }

    @Test
    fun fileVectorDecryptsWithFileAad() {
        val vector = vectors.vectors.first { it.name == "group-file" }
        val messageAad = AminiE2EE.messageAad(
            vector.message.chatId,
            vector.message.clientMsgId,
            vector.message.senderDeviceId,
        )
        val payload = AminiE2EE.parsePayload(vector.plaintextUtf8, "file").second as DecryptedMessageContent.File
        val decryptedFile = AminiE2EE.decryptFileBytes(
            encrypted = Base64.getDecoder().decode(vector.file?.blobBase64),
            fileKeyBase64 = payload.fileKeyBase64,
            fileIvBase64 = payload.fileIvBase64,
            messageAad = messageAad,
        )
        assertArrayEquals(Base64.getDecoder().decode(vector.file?.plaintextBase64), decryptedFile)
    }

    @Test
    fun gcmRejectsWrongAadAndTamperedCiphertext() {
        val vector = vectors.vectors.first { it.name == "direct-text" }
        val aesKey = Base64.getDecoder().decode(vector.aesKeyBase64)
        val iv = Base64.getDecoder().decode(vector.message.iv)
        val correctAad = vector.aadUtf8.toByteArray(StandardCharsets.UTF_8)
        val ciphertext = Base64.getDecoder().decode(vector.message.data)

        assertCryptoFailure {
            AminiE2EE.aesGcmDecrypt(
                aesKey,
                iv,
                ciphertext,
                vector.aadUtf8.replaceFirst('0', '1').toByteArray(StandardCharsets.UTF_8),
            )
        }

        val tampered = ciphertext.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 1).toByte()
        assertCryptoFailure {
            AminiE2EE.aesGcmDecrypt(aesKey, iv, tampered, correctAad)
        }

        assertNotEquals(
            vector.message.data,
            Base64.getEncoder().encodeToString(
                AminiE2EE.aesGcmEncrypt(
                    aesKey,
                    iv,
                    vector.plaintextUtf8.toByteArray(StandardCharsets.UTF_8),
                    correctAad,
                ).also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 1).toByte() },
            ),
        )
    }

    @Test
    fun keyBackupPackagingMatchesDocumentedVector() {
        val salt = hexToBytes("000102030405060708090a0b0c0d0e0f")
        val iv = hexToBytes("101112131415161718191a1b")
        val userId = "11111111-1111-4111-8111-111111111111"
        val deviceId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val plaintext = "test".toByteArray(StandardCharsets.UTF_8)
        val blob = KeyBackupCrypto.encryptBytes(
            plaintext = plaintext,
            password = "test-only",
            userId = userId,
            sourceDeviceId = deviceId,
            salt = salt,
            iv = iv,
        )
        assertEquals("AQABAgMEBQYHCAkKCwwNDg8QERITFBUWFxgZGhtJj35d18JLkvlMcetDBGMUAJwT0w==", blob)
        assertArrayEquals(
            plaintext,
            KeyBackupCrypto.decryptBytes(blob, "test-only", userId, deviceId),
        )
        assertCryptoFailure {
            KeyBackupCrypto.decryptBytes(blob, "wrong-password", userId, deviceId)
        }
    }

    @Test
    fun backupRoundTripValidatesGeneratedRsaKey() {
        val pair = AminiE2EE.generateRsaKeyPair()
        val entry = KeyBackupEntry(
            fingerprint = AminiE2EE.fingerprint(pair.public.encoded),
            pkcs8Base64 = Base64.getEncoder().encodeToString(pair.private.encoded),
        )
        val blob = KeyBackupCrypto.encryptBackup(
            entries = listOf(entry),
            password = "correct horse battery staple",
            userId = "11111111-1111-4111-8111-111111111111",
            sourceDeviceId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
        )
        val keys = KeyBackupCrypto.decryptAndValidateBackup(
            encryptedBlobBase64 = blob,
            password = "correct horse battery staple",
            userId = "11111111-1111-4111-8111-111111111111",
            sourceDeviceId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
        )
        assertEquals(1, keys.size)
        assertEquals(entry.fingerprint, keys.single().fingerprint)
        assertTrue(Base64.getDecoder().decode(blob).size <= KeyBackupCrypto.MAX_DECODED_BLOB_BYTES)
    }

    private fun requireResource(name: String): String =
        requireNotNull(Thread.currentThread().contextClassLoader?.getResource(name)) { "Missing test resource $name" }.readText()

    private fun hexToBytes(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun assertCryptoFailure(block: () -> Unit) {
        try {
            block()
            fail("Expected CryptoException")
        } catch (_: CryptoException) {
        }
    }
}

@Serializable
private data class VectorFile(
    val recipient: VectorRecipient,
    val vectors: List<CryptoVector>,
)

@Serializable
private data class VectorRecipient(
    @SerialName("user_id") val userId: String,
    val pubkey: String,
    val fingerprint: String,
)

@Serializable
private data class CryptoVector(
    val name: String,
    @SerialName("plaintext_utf8") val plaintextUtf8: String,
    @SerialName("aad_utf8") val aadUtf8: String,
    @SerialName("aes_key_base64") val aesKeyBase64: String,
    val message: VectorMessage,
    val file: VectorFileData? = null,
)

@Serializable
private data class VectorMessage(
    @SerialName("chat_id") val chatId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("sender_device_id") val senderDeviceId: String,
    @SerialName("client_msg_id") val clientMsgId: String,
    val type: String,
    val data: String,
    val iv: String,
    val key: String,
)

@Serializable
private data class VectorFileData(
    @SerialName("plaintext_base64") val plaintextBase64: String,
    @SerialName("blob_base64") val blobBase64: String,
)

@Serializable
private data class PayloadProbe(
    val v: Int,
    val kind: String,
    val text: String,
)
