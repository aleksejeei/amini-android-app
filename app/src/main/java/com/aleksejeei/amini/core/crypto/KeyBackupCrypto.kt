package com.aleksejeei.amini.core.crypto

import java.security.KeyFactory
import java.security.PrivateKey
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.RSAPublicKeySpec
import java.text.Normalizer
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class KeyBackupEntry(
    val fingerprint: String,
    val pkcs8Base64: String,
)

data class ValidatedBackupKey(
    val fingerprint: String,
    val privateKey: PrivateKey,
)

object KeyBackupCrypto {
    private const val VERSION: Byte = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val ITERATIONS = 600_000
    const val MAX_DECODED_BLOB_BYTES = 65_536

    fun encryptBackup(
        entries: List<KeyBackupEntry>,
        password: String,
        userId: String,
        sourceDeviceId: String,
    ): String {
        require(entries.isNotEmpty()) { "Backup must contain at least one key" }
        val keysJson = JsonArray(
            entries.distinctBy { it.fingerprint }.map { entry ->
                buildJsonObject {
                    put("fingerprint", entry.fingerprint)
                    put("pkcs8", entry.pkcs8Base64)
                }
            },
        )
        val plaintext = buildJsonObject { put("keys", keysJson) }.toString().toByteArray(Charsets.UTF_8)
        return encryptBytes(
            plaintext = plaintext,
            password = password,
            userId = userId,
            sourceDeviceId = sourceDeviceId,
            salt = AminiE2EE.randomBytes(SALT_BYTES),
            iv = AminiE2EE.randomBytes(IV_BYTES),
        )
    }

    fun decryptBackup(
        encryptedBlobBase64: String,
        password: String,
        userId: String,
        sourceDeviceId: String,
    ): List<KeyBackupEntry> {
        val plaintext = decryptBytes(encryptedBlobBase64, password, userId, sourceDeviceId)
        val root = try {
            Json.parseToJsonElement(plaintext.toString(Charsets.UTF_8)).jsonObject
        } catch (error: Exception) {
            throw CryptoException("Резервная копия имеет неверный формат")
        }
        val keys = root["keys"]?.jsonArray ?: throw CryptoException("В резервной копии нет ключей")
        if (keys.isEmpty()) throw CryptoException("Резервная копия не содержит ключей")
        return keys.map { element ->
            val obj = element as? JsonObject ?: throw CryptoException("Неверная запись ключа в резервной копии")
            KeyBackupEntry(
                fingerprint = obj["fingerprint"]?.jsonPrimitive?.content ?: throw CryptoException("В записи нет fingerprint"),
                pkcs8Base64 = obj["pkcs8"]?.jsonPrimitive?.content ?: throw CryptoException("В записи нет PKCS#8"),
            )
        }
    }

    fun decryptAndValidateBackup(
        encryptedBlobBase64: String,
        password: String,
        userId: String,
        sourceDeviceId: String,
    ): List<ValidatedBackupKey> {
        return decryptBackup(encryptedBlobBase64, password, userId, sourceDeviceId).map { entry ->
            val pkcs8 = AminiE2EE.base64Decode(entry.pkcs8Base64, "backup private key")
            val privateKey = AminiE2EE.decodePrivateKey(pkcs8)
            val rsaPrivate = privateKey as? RSAPrivateCrtKey
                ?: throw CryptoException("В резервной копии не RSA-ключ в формате PKCS#8 CRT")
            val keySize = rsaPrivate.modulus.bitLength()
            if (keySize != 2048 && keySize != 3072) {
                throw CryptoException("RSA-ключ в резервной копии имеет недопустимую длину")
            }
            val publicKey = KeyFactory.getInstance("RSA").generatePublic(
                RSAPublicKeySpec(rsaPrivate.modulus, rsaPrivate.publicExponent),
            )
            val actualFingerprint = AminiE2EE.fingerprint(publicKey.encoded)
            if (actualFingerprint != entry.fingerprint.lowercase()) {
                throw CryptoException("Fingerprint ключа в резервной копии не соответствует публичному ключу")
            }
            ValidatedBackupKey(actualFingerprint, privateKey)
        }.distinctBy { it.fingerprint }
    }

    fun encryptBytes(
        plaintext: ByteArray,
        password: String,
        userId: String,
        sourceDeviceId: String,
        salt: ByteArray,
        iv: ByteArray,
    ): String {
        require(salt.size == SALT_BYTES) { "Salt must be 16 bytes" }
        require(iv.size == IV_BYTES) { "IV must be 12 bytes" }
        val encrypted = AminiE2EE.aesGcmEncrypt(
            deriveKey(password, salt),
            iv,
            plaintext,
            backupAad(userId, sourceDeviceId),
        )
        val blob = byteArrayOf(VERSION) + salt + iv + encrypted
        require(blob.size <= MAX_DECODED_BLOB_BYTES) { "Backup is too large" }
        return Base64.getEncoder().encodeToString(blob)
    }

    fun decryptBytes(
        encryptedBlobBase64: String,
        password: String,
        userId: String,
        sourceDeviceId: String,
    ): ByteArray {
        val blob = AminiE2EE.base64Decode(encryptedBlobBase64, "key backup")
        if (blob.size > MAX_DECODED_BLOB_BYTES || blob.size < 1 + SALT_BYTES + IV_BYTES + 16 || blob[0] != VERSION) {
            throw CryptoException("Неподдерживаемый формат резервной копии")
        }
        val salt = blob.copyOfRange(1, 1 + SALT_BYTES)
        val iv = blob.copyOfRange(1 + SALT_BYTES, 1 + SALT_BYTES + IV_BYTES)
        val encrypted = blob.copyOfRange(1 + SALT_BYTES + IV_BYTES, blob.size)
        return AminiE2EE.aesGcmDecrypt(
            deriveKey(password, salt),
            iv,
            encrypted,
            backupAad(userId, sourceDeviceId),
        )
    }

    fun backupAad(userId: String, sourceDeviceId: String): ByteArray =
        "amini-key-backup-1:${userId.lowercase()}:${sourceDeviceId.lowercase()}".toByteArray(Charsets.UTF_8)

    private fun deriveKey(password: String, salt: ByteArray): ByteArray {
        val normalized = Normalizer.normalize(password, Normalizer.Form.NFC)
        val spec = PBEKeySpec(normalized.toCharArray(), salt, ITERATIONS, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
