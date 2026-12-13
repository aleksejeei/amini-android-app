package com.aleksejeei.amini.core.crypto

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.math.BigInteger
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

class CryptoException(message: String) : Exception(message)

data class EncryptionRecipient(
    val deviceId: String,
    val publicKeyBase64: String,
)

data class EncryptedMessageKey(
    val deviceId: String,
    val keyBase64: String,
)

data class EncryptedMessageEnvelope(
    val dataBase64: String,
    val ivBase64: String,
    val keys: List<EncryptedMessageKey>,
)

sealed interface DecryptedMessageContent {
    data class Text(val text: String) : DecryptedMessageContent
    data class File(
        val fileId: String,
        val name: String,
        val mime: String,
        val size: Long,
        val fileKeyBase64: String,
        val fileIvBase64: String,
    ) : DecryptedMessageContent
}

data class DecryptedMessagePayload(
    val innerJson: String,
    val kind: String,
    val content: DecryptedMessageContent,
)

object AminiE2EE {
    const val PROFILE = "amini-e2ee-1"
    const val TEXT_LIMIT_CODEPOINTS = 4000
    const val MAX_MESSAGE_CIPHERTEXT_BYTES = 16_384
    private const val AES_KEY_BYTES = 32
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val secureRandom = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }

    fun generateRsaKeyPair(keySize: Int = 2048): KeyPair {
        require(keySize == 2048 || keySize == 3072) { "RSA key size must be 2048 or 3072" }
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(RSAKeyGenParameterSpec(keySize, BigInteger.valueOf(65_537)), secureRandom)
        return generator.generateKeyPair()
    }

    fun publicKeyBase64(publicKey: PublicKey): String = base64Encode(publicKey.encoded)

    fun fingerprint(publicKeyDer: ByteArray): String = sha256(publicKeyDer).toHex()

    fun fingerprintBase64Spki(publicKeyBase64: String): String =
        fingerprint(base64Decode(publicKeyBase64, "public key"))

    fun decodePublicKey(publicKeyBase64: String): PublicKey {
        return try {
            KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(base64Decode(publicKeyBase64, "public key")))
        } catch (error: Exception) {
            throw CryptoException("Неверный публичный ключ устройства")
        }
    }

    fun decodePrivateKey(pkcs8: ByteArray): PrivateKey {
        return try {
            KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
        } catch (error: Exception) {
            throw CryptoException("Неверный закрытый ключ устройства")
        }
    }

    fun directChatId(firstUserId: String, secondUserId: String): String {
        val first = canonicalUuid(firstUserId)
        val second = canonicalUuid(secondUserId)
        val pair = listOf(first, second).sorted()
        return sha256((pair[0] + ":" + pair[1]).toByteArray(Charsets.UTF_8)).toHex()
    }

    fun messageAad(chatId: String, clientMsgId: String, senderDeviceId: String): ByteArray =
        (chatId.lowercase() + ":" + clientMsgId.lowercase() + ":" + senderDeviceId.lowercase())
            .toByteArray(Charsets.UTF_8)

    fun encodeTextPayload(text: String): ByteArray {
        if (text.isEmpty()) throw CryptoException("Сообщение не должно быть пустым")
        if (text.codePointCount(0, text.length) > TEXT_LIMIT_CODEPOINTS) {
            throw CryptoException("Сообщение длиннее 4000 кодовых точек")
        }
        val payload = buildJsonObject {
            put("v", 1)
            put("kind", "text")
            put("text", text)
        }
        return payload.toString().toByteArray(Charsets.UTF_8)
    }

    fun encodeFilePayload(
        fileId: String,
        name: String,
        mime: String,
        size: Long,
        fileKeyBase64: String,
        fileIvBase64: String,
    ): ByteArray {
        val payload = buildJsonObject {
            put("v", 1)
            put("kind", "file")
            put("file_id", canonicalUuid(fileId))
            put("name", name)
            put("mime", mime)
            put("size", size)
            put("file_key", fileKeyBase64)
            put("file_iv", fileIvBase64)
        }
        return payload.toString().toByteArray(Charsets.UTF_8)
    }

    fun encryptMessagePayload(
        plaintext: ByteArray,
        aad: ByteArray,
        recipients: List<EncryptionRecipient>,
    ): EncryptedMessageEnvelope {
        if (plaintext.size + 16 > MAX_MESSAGE_CIPHERTEXT_BYTES) {
            throw CryptoException("Зашифрованное сообщение превышает серверный лимит")
        }
        if (recipients.isEmpty()) throw CryptoException("Нет устройств с опубликованными ключами")
        val aesKey = randomBytes(AES_KEY_BYTES)
        val iv = randomBytes(GCM_IV_BYTES)
        val ciphertextWithTag = aesGcmEncrypt(aesKey, iv, plaintext, aad)
        val wrappedKeys = recipients.distinctBy { it.deviceId }.map { recipient ->
            val publicKey = decodePublicKey(recipient.publicKeyBase64)
            EncryptedMessageKey(
                deviceId = canonicalUuid(recipient.deviceId),
                keyBase64 = base64Encode(rsaOaepEncrypt(publicKey, aesKey)),
            )
        }
        return EncryptedMessageEnvelope(
            dataBase64 = base64Encode(ciphertextWithTag),
            ivBase64 = base64Encode(iv),
            keys = wrappedKeys,
        )
    }

    fun decryptMessagePayload(
        dataBase64: String,
        ivBase64: String,
        wrappedKeyBase64: String,
        aad: ByteArray,
        privateKey: PrivateKey,
        expectedKind: String,
    ): DecryptedMessagePayload {
        val wrappedKey = base64Decode(wrappedKeyBase64, "message key")
        val aesKey = rsaOaepDecrypt(privateKey, wrappedKey)
        return decryptMessagePayloadWithAesKey(dataBase64, ivBase64, aesKey, aad, expectedKind)
    }

    fun decryptMessagePayloadWithAesKey(
        dataBase64: String,
        ivBase64: String,
        aesKey: ByteArray,
        aad: ByteArray,
        expectedKind: String,
    ): DecryptedMessagePayload {
        if (aesKey.size != AES_KEY_BYTES) throw CryptoException("Неверный размер ключа сообщения")
        val data = base64Decode(dataBase64, "message data")
        val iv = base64Decode(ivBase64, "message iv")
        if (iv.size != GCM_IV_BYTES) throw CryptoException("Неверный размер IV сообщения")
        if (data.size <= 16) throw CryptoException("Слишком короткий шифртекст сообщения")
        if (data.size > MAX_MESSAGE_CIPHERTEXT_BYTES) throw CryptoException("Шифртекст сообщения превышает допустимый размер")
        val plaintext = aesGcmDecrypt(aesKey, iv, data, aad)
        val innerJson = plaintext.toString(Charsets.UTF_8)
        val parsed = parsePayload(innerJson, expectedKind)
        return DecryptedMessagePayload(innerJson = innerJson, kind = parsed.first, content = parsed.second)
    }

    fun parsePayload(innerJson: String, expectedKind: String? = null): Pair<String, DecryptedMessageContent> {
        val element = try {
            json.parseToJsonElement(innerJson)
        } catch (error: Exception) {
            throw CryptoException("Содержимое сообщения не является JSON")
        }
        val obj = element as? JsonObject ?: throw CryptoException("Содержимое сообщения имеет неверный формат")
        val version = obj["v"]?.jsonPrimitive?.int ?: throw CryptoException("В содержимом нет версии")
        if (version != 1) throw CryptoException("Неподдерживаемая версия содержимого")
        val kind = obj["kind"]?.jsonPrimitive?.content ?: throw CryptoException("В содержимом нет kind")
        if (expectedKind != null && kind != expectedKind) throw CryptoException("Тип содержимого не совпадает с типом сообщения")
        val content = when (kind) {
            "text" -> {
                val text = obj["text"]?.jsonPrimitive?.content ?: throw CryptoException("В текстовом сообщении нет text")
                if (text.codePointCount(0, text.length) > TEXT_LIMIT_CODEPOINTS) {
                    throw CryptoException("Текстовое сообщение превышает допустимую длину")
                }
                DecryptedMessageContent.Text(text)
            }
            "file" -> {
                val fileId = canonicalUuid(
                    obj["file_id"]?.jsonPrimitive?.content ?: throw CryptoException("Во вложении нет file_id"),
                )
                val name = obj["name"]?.jsonPrimitive?.content ?: throw CryptoException("Во вложении нет имени")
                val mime = obj["mime"]?.jsonPrimitive?.content ?: "application/octet-stream"
                val size = obj["size"]?.jsonPrimitive?.long ?: throw CryptoException("Во вложении нет размера")
                if (size < 0) throw CryptoException("Размер вложения не может быть отрицательным")
                val fileKey = obj["file_key"]?.jsonPrimitive?.content ?: throw CryptoException("Во вложении нет ключа")
                val fileIv = obj["file_iv"]?.jsonPrimitive?.content ?: throw CryptoException("Во вложении нет IV")
                DecryptedMessageContent.File(
                    fileId = fileId,
                    name = name,
                    mime = mime,
                    size = size,
                    fileKeyBase64 = fileKey,
                    fileIvBase64 = fileIv,
                )
            }
            else -> throw CryptoException("Неподдерживаемый тип сообщения")
        }
        return kind to content
    }

    fun encryptFileBytes(plaintext: ByteArray, messageAad: ByteArray): Triple<ByteArray, String, String> {
        val fileKey = randomBytes(AES_KEY_BYTES)
        val fileIv = randomBytes(GCM_IV_BYTES)
        val encrypted = aesGcmEncrypt(fileKey, fileIv, plaintext, fileAad(messageAad))
        return Triple(encrypted, base64Encode(fileKey), base64Encode(fileIv))
    }

    fun decryptFileBytes(
        encrypted: ByteArray,
        fileKeyBase64: String,
        fileIvBase64: String,
        messageAad: ByteArray,
    ): ByteArray {
        val fileKey = base64Decode(fileKeyBase64, "file key")
        val fileIv = base64Decode(fileIvBase64, "file iv")
        if (fileKey.size != AES_KEY_BYTES) throw CryptoException("Неверный размер ключа файла")
        if (fileIv.size != GCM_IV_BYTES) throw CryptoException("Неверный размер IV файла")
        return aesGcmDecrypt(fileKey, fileIv, encrypted, fileAad(messageAad))
    }

    fun fileAad(messageAad: ByteArray): ByteArray =
        "file:".toByteArray(Charsets.UTF_8) + messageAad

    fun randomBytes(size: Int): ByteArray {
        val bytes = ByteArray(size)
        secureRandom.nextBytes(bytes)
        return bytes
    }

    fun aesGcmEncrypt(key: ByteArray, iv: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            cipher.doFinal(plaintext)
        } catch (error: Exception) {
            throw CryptoException("Не удалось зашифровать данные AES-GCM")
        }
    }

    fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, ciphertextWithTag: ByteArray, aad: ByteArray): ByteArray {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            cipher.doFinal(ciphertextWithTag)
        } catch (error: Exception) {
            throw CryptoException("Проверка AES-GCM не прошла")
        }
    }

    fun rsaOaepEncrypt(publicKey: PublicKey, plaintext: ByteArray): ByteArray {
        return try {
            val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
            cipher.init(Cipher.ENCRYPT_MODE, publicKey, oaepSpec(), secureRandom)
            cipher.doFinal(plaintext)
        } catch (error: Exception) {
            throw CryptoException("Не удалось обернуть ключ RSA-OAEP")
        }
    }

    fun rsaOaepDecrypt(privateKey: PrivateKey, wrapped: ByteArray): ByteArray {
        return try {
            val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
            cipher.init(Cipher.DECRYPT_MODE, privateKey, oaepSpec())
            cipher.doFinal(wrapped)
        } catch (error: Exception) {
            throw CryptoException("Не удалось снять RSA-OAEP обёртку")
        }
    }

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun base64Encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun base64Decode(value: String, label: String): ByteArray = try {
        Base64.getDecoder().decode(value)
    } catch (error: IllegalArgumentException) {
        throw CryptoException("Неверный Base64 в поле $label")
    }

    fun ByteArray.toHex(): String = joinToString(separator = "") { byte -> "%02x".format(byte) }

    fun canonicalUuid(value: String): String {
        val normalized = value.trim().lowercase()
        if (!UUID_REGEX.matches(normalized)) throw CryptoException("Неверный формат UUID")
        return normalized
    }

    private val UUID_REGEX = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    private fun oaepSpec(): OAEPParameterSpec = OAEPParameterSpec(
        "SHA-256",
        "MGF1",
        MGF1ParameterSpec.SHA256,
        PSource.PSpecified.DEFAULT,
    )
}
