package com.aleksejeei.amini.data.local

import android.content.Context
import androidx.core.content.edit
import com.aleksejeei.amini.domain.model.PendingKeyChange
import java.security.MessageDigest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class PendingKeyChangeRecord(
    val ownerScope: String,
    val userId: String,
    val deviceId: String,
    val currentFingerprint: String,
    val pendingFingerprint: String,
    val pendingPublicKey: String,
    val firstDetectedAt: Long,
)

class PendingKeyChangeStore(context: Context) {
    private val preferences = context.getSharedPreferences("pending_key_changes", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val mutableRecords = MutableStateFlow(loadRecords())

    fun observe(ownerKey: String): Flow<List<PendingKeyChange>> {
        val ownerScope = ownerScope(ownerKey)
        return mutableRecords.map { records ->
            records.filter { it.ownerScope == ownerScope }
                .sortedBy { it.firstDetectedAt }
                .map { record ->
                    PendingKeyChange(
                        userId = record.userId,
                        deviceId = record.deviceId,
                        currentFingerprint = record.currentFingerprint,
                        pendingFingerprint = record.pendingFingerprint,
                        pendingPublicKey = record.pendingPublicKey,
                        firstDetectedAt = record.firstDetectedAt,
                    )
                }
        }
    }

    fun save(
        ownerKey: String,
        userId: String,
        deviceId: String,
        currentFingerprint: String,
        pendingFingerprint: String,
        pendingPublicKey: String,
    ) {
        synchronized(lock) {
            val scope = ownerScope(ownerKey)
            val existing = mutableRecords.value.firstOrNull {
                it.ownerScope == scope && it.userId == userId && it.deviceId == deviceId
            }
            val record = PendingKeyChangeRecord(
                ownerScope = scope,
                userId = userId,
                deviceId = deviceId,
                currentFingerprint = currentFingerprint,
                pendingFingerprint = pendingFingerprint,
                pendingPublicKey = pendingPublicKey,
                firstDetectedAt = existing?.firstDetectedAt ?: System.currentTimeMillis(),
            )
            val updated = mutableRecords.value.filterNot {
                it.ownerScope == scope && it.userId == userId && it.deviceId == deviceId
            } + record
            persist(updated)
        }
    }

    fun get(ownerKey: String, userId: String, deviceId: String): PendingKeyChange? {
        val scope = ownerScope(ownerKey)
        return synchronized(lock) {
            mutableRecords.value.firstOrNull {
                it.ownerScope == scope && it.userId == userId && it.deviceId == deviceId
            }?.let { record ->
                PendingKeyChange(
                    userId = record.userId,
                    deviceId = record.deviceId,
                    currentFingerprint = record.currentFingerprint,
                    pendingFingerprint = record.pendingFingerprint,
                    pendingPublicKey = record.pendingPublicKey,
                    firstDetectedAt = record.firstDetectedAt,
                )
            }
        }
    }

    fun clear(ownerKey: String, userId: String, deviceId: String) {
        synchronized(lock) {
            val scope = ownerScope(ownerKey)
            persist(
                mutableRecords.value.filterNot {
                    it.ownerScope == scope && it.userId == userId && it.deviceId == deviceId
                },
            )
        }
    }

    private fun loadRecords(): List<PendingKeyChangeRecord> {
        val raw = preferences.getString(KEY_RECORDS, null) ?: return emptyList()
        return try {
            json.decodeFromString<List<PendingKeyChangeRecord>>(raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persist(records: List<PendingKeyChangeRecord>) {
        preferences.edit { putString(KEY_RECORDS, json.encodeToString(records)) }
        mutableRecords.value = records
    }

    private fun ownerScope(ownerKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(ownerKey.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }

    private companion object {
        const val KEY_RECORDS = "records"
    }
}
