package com.aleksejeei.amini.core.crypto

import android.content.Context
import androidx.core.content.edit
import java.security.KeyPair
import java.security.PrivateKey

data class DeviceIdentity(
    val deviceId: String,
    val publicKeyBase64: String,
    val fingerprint: String,
    val keyPair: KeyPair,
    val pkcs8Base64: String,
)

class DeviceKeyStore(
    context: Context,
    private val cipher: LocalValueCipher,
) {
    private val preferences = context.getSharedPreferences("amini_device_keys", Context.MODE_PRIVATE)

    fun save(scopeKey: String, identity: DeviceIdentity) {
        preferences.edit {
            putString(key(scopeKey, "device_id"), identity.deviceId)
            putString(key(scopeKey, "public_key"), identity.publicKeyBase64)
            putString(key(scopeKey, "fingerprint"), identity.fingerprint)
            putString(key(scopeKey, "private_key"), cipher.encrypt(identity.pkcs8Base64))
        }
    }

    fun loadProtected(scopeKey: String): ProtectedDeviceKey? {
        val deviceId = preferences.getString(key(scopeKey, "device_id"), null) ?: return null
        val publicKey = preferences.getString(key(scopeKey, "public_key"), null) ?: return null
        val fingerprint = preferences.getString(key(scopeKey, "fingerprint"), null) ?: return null
        val protectedPrivateKey = preferences.getString(key(scopeKey, "private_key"), null) ?: return null
        return ProtectedDeviceKey(deviceId, publicKey, fingerprint, protectedPrivateKey)
    }

    fun keyExists(scopeKey: String): Boolean = loadProtected(scopeKey) != null

    private fun key(scopeKey: String, field: String): String = "$scopeKey:$field"
}

data class ProtectedDeviceKey(
    val deviceId: String,
    val publicKeyBase64: String,
    val fingerprint: String,
    val protectedPrivateKeyBase64: String,
)

class DeviceKeyManager(
    private val store: DeviceKeyStore,
    private val cipher: LocalValueCipher,
) {
    fun createIdentity(serverUrl: String, userId: String, deviceId: String): DeviceIdentity {
        val keyPair = AminiE2EE.generateRsaKeyPair()
        val publicKeyBase64 = AminiE2EE.publicKeyBase64(keyPair.public)
        val identity = DeviceIdentity(
            deviceId = deviceId,
            publicKeyBase64 = publicKeyBase64,
            fingerprint = AminiE2EE.fingerprint(keyPair.public.encoded),
            keyPair = keyPair,
            pkcs8Base64 = AminiE2EE.base64Encode(keyPair.private.encoded),
        )
        store.save(scopeKey(serverUrl, userId, deviceId), identity)
        return identity
    }

    fun loadIdentity(serverUrl: String, userId: String, deviceId: String): DeviceIdentity? {
        val scope = scopeKey(serverUrl, userId, deviceId)
        val protected = store.loadProtected(scope) ?: return null
        val pkcs8Base64 = cipher.decrypt(protected.protectedPrivateKeyBase64) ?: return null
        val privateKey = try {
            AminiE2EE.decodePrivateKey(AminiE2EE.base64Decode(pkcs8Base64, "private key"))
        } catch (error: CryptoException) {
            return null
        }
        val publicKey = AminiE2EE.decodePublicKey(protected.publicKeyBase64)
        val actualFingerprint = AminiE2EE.fingerprint(publicKey.encoded)
        if (actualFingerprint != protected.fingerprint) return null
        return DeviceIdentity(
            deviceId = protected.deviceId,
            publicKeyBase64 = protected.publicKeyBase64,
            fingerprint = protected.fingerprint,
            keyPair = KeyPair(publicKey, privateKey),
            pkcs8Base64 = pkcs8Base64,
        )
    }

    fun hasIdentity(serverUrl: String, userId: String, deviceId: String): Boolean =
        store.keyExists(scopeKey(serverUrl, userId, deviceId))

    fun privateKey(serverUrl: String, userId: String, deviceId: String): PrivateKey? =
        loadIdentity(serverUrl, userId, deviceId)?.keyPair?.private

    companion object {
        fun scopeKey(serverUrl: String, userId: String, deviceId: String): String =
            AminiE2EE.sha256("$serverUrl|$userId|$deviceId".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
