package com.aleksejeei.amini.domain.repository

import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.model.AccountSession
import com.aleksejeei.amini.domain.model.Chat
import com.aleksejeei.amini.domain.model.ChatListItem
import com.aleksejeei.amini.domain.model.ConversationMessage
import com.aleksejeei.amini.domain.model.Device
import com.aleksejeei.amini.domain.model.DeviceIdentityInfo
import com.aleksejeei.amini.domain.model.DownloadedAttachment
import com.aleksejeei.amini.domain.model.HistoryPage
import com.aleksejeei.amini.domain.model.KeyBackupInfo
import com.aleksejeei.amini.domain.model.RealtimeConnectionState
import com.aleksejeei.amini.domain.model.RecoveryProgress
import com.aleksejeei.amini.domain.model.PendingKeyChange
import com.aleksejeei.amini.domain.model.RecoveryResult
import com.aleksejeei.amini.domain.model.User
import com.aleksejeei.amini.domain.model.UserKeys
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface AuthRepository {
    val account: StateFlow<AccountSession?>
    val serverUrl: StateFlow<String?>

    suspend fun setServerUrl(url: String): AppResult<String>
    suspend fun clearServerUrl()
    suspend fun register(username: String, password: String): AppResult<User>
    suspend fun login(username: String, password: String, deviceName: String): AppResult<AccountSession>
    suspend fun logout(): AppResult<Unit>
    suspend fun changePassword(currentPassword: String, newPassword: String): AppResult<Unit>
    suspend fun exportAccount(): AppResult<String>
    suspend fun deleteAccount(): AppResult<Unit>
    suspend fun ensureDeviceKey(): AppResult<DeviceIdentityInfo>
}

interface UsersRepository {
    suspend fun searchUsers(query: String, limit: Int = 50): AppResult<List<User>>
    suspend fun getUserKeys(userId: String): AppResult<UserKeys>
    suspend fun listDevices(): AppResult<List<Device>>
    suspend fun renameDevice(deviceId: String, name: String): AppResult<Device>
    suspend fun revokeDevice(deviceId: String): AppResult<Unit>
    suspend fun updatePresence(userId: String, online: Boolean)
    suspend fun getCachedUser(userId: String): User?
}

interface ChatRepository {
    fun observeChats(): Flow<List<ChatListItem>>
    suspend fun refreshChats(): AppResult<Unit>
    suspend fun getChat(chatId: String): AppResult<Chat>
    suspend fun createGroup(name: String, memberIds: List<String>): AppResult<String>
    suspend fun addGroupMember(chatId: String, userId: String, role: String = "member"): AppResult<Unit>
    suspend fun removeGroupMember(chatId: String, userId: String): AppResult<Unit>
    suspend fun changeGroupRole(chatId: String, userId: String, role: String): AppResult<Unit>
    suspend fun setNotificationsMuted(chatId: String, muted: Boolean): AppResult<Unit>
}

interface MessageRepository {
    val realtimeState: StateFlow<RealtimeConnectionState>

    fun observeMessages(chatId: String): Flow<List<ConversationMessage>>
    suspend fun refreshHistory(chatId: String, before: String? = null, limit: Int = 50): AppResult<HistoryPage>
    suspend fun prepareEncryption(chatId: String?, recipientUserId: String?): AppResult<Unit>
    suspend fun sendTextMessage(chatId: String?, recipientUserId: String?, text: String): AppResult<ConversationMessage>
    suspend fun sendFileMessage(
        chatId: String,
        fileName: String,
        declaredMimeType: String,
        bytes: ByteArray,
    ): AppResult<ConversationMessage>
    suspend fun downloadAttachment(message: ConversationMessage): AppResult<DownloadedAttachment>
    suspend fun markRead(chatId: String, upToMessageId: String): AppResult<Unit>
    suspend fun syncNow(): AppResult<Unit>
    suspend fun flushPendingOutbox(): AppResult<Unit>
    fun computeDirectChatId(firstUserId: String, secondUserId: String): String
}


interface RecoveryRepository {
    suspend fun createCurrentDeviceBackup(password: String): AppResult<Unit>
    suspend fun listKeyBackups(): AppResult<List<KeyBackupInfo>>
    suspend fun restoreHistory(
        sourceDeviceId: String,
        password: String,
        onProgress: suspend (RecoveryProgress) -> Unit = {},
    ): AppResult<RecoveryResult>
}


interface TrustRepository {
    fun observePendingKeyChanges(): Flow<List<PendingKeyChange>>
    suspend fun approvePendingKeyChange(userId: String, deviceId: String): AppResult<Unit>
}
