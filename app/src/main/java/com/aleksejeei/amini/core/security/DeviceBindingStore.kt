package com.aleksejeei.amini.core.security

import android.content.Context
import androidx.core.content.edit
import com.aleksejeei.amini.core.crypto.AminiE2EE
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class DeviceBinding(
    val userId: String,
    val deviceId: String,
)

class DeviceBindingStore(context: Context) {
    private val preferences = context.getSharedPreferences("amini_device_bindings", Context.MODE_PRIVATE)
    private val json = Json

    fun save(serverUrl: String, username: String, binding: DeviceBinding) {
        val value = buildJsonObject {
            put("user_id", binding.userId)
            put("device_id", binding.deviceId)
        }.toString()
        preferences.edit { putString(bindingKey(serverUrl, username), value) }
    }

    fun load(serverUrl: String, username: String): DeviceBinding? {
        val raw = preferences.getString(bindingKey(serverUrl, username), null) ?: return null
        return try {
            val obj = json.parseToJsonElement(raw).jsonObject
            val userId = obj["user_id"]?.jsonPrimitive?.content ?: return null
            val deviceId = obj["device_id"]?.jsonPrimitive?.content ?: return null
            DeviceBinding(userId = userId, deviceId = deviceId)
        } catch (error: Exception) {
            null
        }
    }

    fun delete(serverUrl: String, username: String) {
        preferences.edit { remove(bindingKey(serverUrl, username)) }
    }

    private fun bindingKey(serverUrl: String, username: String): String {
        val normalizedUsername = username.trim().lowercase()
        return "binding_" + AminiE2EE.sha256("$serverUrl|$normalizedUsername".toByteArray(Charsets.UTF_8)).toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
