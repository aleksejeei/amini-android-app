package com.aleksejeei.amini.core.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface LocalValueCipher {
    fun encrypt(value: String): String
    fun decrypt(value: String): String?
}

interface LocalBinaryCipher {
    fun encryptBytes(value: ByteArray): ByteArray
    fun decryptBytes(value: ByteArray): ByteArray?
}

class AndroidKeyStoreLocalValueCipher(
    private val alias: String = "amini_local_value_cipher_v1",
) : LocalValueCipher, LocalBinaryCipher {
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Synchronized
    override fun encrypt(value: String): String =
        Base64.getEncoder().encodeToString(encryptBytes(value.toByteArray(Charsets.UTF_8)))

    @Synchronized
    override fun decrypt(value: String): String? {
        return try {
            decryptBytes(Base64.getDecoder().decode(value))?.toString(Charsets.UTF_8)
        } catch (error: Exception) {
            null
        }
    }

    @Synchronized
    override fun encryptBytes(value: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(value)
        return cipher.iv + encrypted
    }

    @Synchronized
    override fun decryptBytes(value: ByteArray): ByteArray? {
        return try {
            if (value.size <= 28) return null
            val iv = value.copyOfRange(0, 12)
            val encrypted = value.copyOfRange(12, value.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            cipher.doFinal(encrypted)
        } catch (error: Exception) {
            null
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val existing = keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
