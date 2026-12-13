package com.aleksejeei.amini.domain.usecase

import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.model.ConversationMessage
import com.aleksejeei.amini.domain.repository.AuthRepository
import com.aleksejeei.amini.domain.repository.ChatRepository
import com.aleksejeei.amini.domain.repository.MessageRepository
import com.aleksejeei.amini.domain.repository.RecoveryRepository
import com.aleksejeei.amini.domain.repository.TrustRepository
import com.aleksejeei.amini.domain.repository.UsersRepository

class SetServerUrlUseCase(private val repository: AuthRepository) {
    suspend operator fun invoke(url: String) = repository.setServerUrl(url)
}

class ClearServerUseCase(private val repository: AuthRepository) {
    suspend operator fun invoke() = repository.clearServerUrl()
}

class RegisterUseCase(private val repository: AuthRepository) {
    suspend operator fun invoke(username: String, password: String) = repository.register(username, password)
}

class LoginUseCase(private val repository: AuthRepository) {
    suspend operator fun invoke(username: String, password: String, deviceName: String) =
        repository.login(username, password, deviceName)
}

class LogoutUseCase(private val repository: AuthRepository) {
    suspend operator fun invoke() = repository.logout()
}

class ChangePasswordUseCase(private val repository: AuthRepository) {
    suspend operator fun invoke(currentPassword: String, newPassword: String) =
        repository.changePassword(currentPassword, newPassword)
}

class ExportAccountUseCase(private val repository: AuthRepository) {
    suspend operator fun invoke() = repository.exportAccount()
}

class DeleteAccountUseCase(private val repository: AuthRepository) {
    suspend operator fun invoke() = repository.deleteAccount()
}

class EnsureDeviceKeyUseCase(private val repository: AuthRepository) {
    suspend operator fun invoke() = repository.ensureDeviceKey()
}

class ObserveChatsUseCase(private val repository: ChatRepository) {
    operator fun invoke() = repository.observeChats()
}

class RefreshChatsUseCase(private val repository: ChatRepository) {
    suspend operator fun invoke() = repository.refreshChats()
}

class SearchUsersUseCase(private val repository: UsersRepository) {
    suspend operator fun invoke(query: String) = repository.searchUsers(query)
}

class ObserveMessagesUseCase(private val repository: MessageRepository) {
    operator fun invoke(chatId: String) = repository.observeMessages(chatId)
}

class LoadHistoryUseCase(private val repository: MessageRepository) {
    suspend operator fun invoke(chatId: String, before: String? = null) = repository.refreshHistory(chatId, before)
}

class PrepareEncryptionUseCase(private val repository: MessageRepository) {
    suspend operator fun invoke(chatId: String?, recipientUserId: String?) = repository.prepareEncryption(chatId, recipientUserId)
}

class SendTextMessageUseCase(private val repository: MessageRepository) {
    suspend operator fun invoke(chatId: String?, recipientUserId: String?, text: String): AppResult<ConversationMessage> =
        repository.sendTextMessage(chatId, recipientUserId, text)
}

class SendFileMessageUseCase(private val repository: MessageRepository) {
    suspend operator fun invoke(chatId: String, fileName: String, declaredMimeType: String, bytes: ByteArray) =
        repository.sendFileMessage(chatId, fileName, declaredMimeType, bytes)
}

class DownloadAttachmentUseCase(private val repository: MessageRepository) {
    suspend operator fun invoke(message: ConversationMessage) = repository.downloadAttachment(message)
}

class MarkReadUseCase(private val repository: MessageRepository) {
    suspend operator fun invoke(chatId: String, upToMessageId: String) = repository.markRead(chatId, upToMessageId)
}

class GetChatUseCase(private val repository: ChatRepository) {
    suspend operator fun invoke(chatId: String) = repository.getChat(chatId)
}

class CreateGroupUseCase(private val repository: ChatRepository) {
    suspend operator fun invoke(name: String, memberIds: List<String>) = repository.createGroup(name, memberIds)
}

class AddGroupMemberUseCase(private val repository: ChatRepository) {
    suspend operator fun invoke(chatId: String, userId: String, role: String = "member") =
        repository.addGroupMember(chatId, userId, role)
}

class RemoveGroupMemberUseCase(private val repository: ChatRepository) {
    suspend operator fun invoke(chatId: String, userId: String) = repository.removeGroupMember(chatId, userId)
}

class ChangeGroupRoleUseCase(private val repository: ChatRepository) {
    suspend operator fun invoke(chatId: String, userId: String, role: String) =
        repository.changeGroupRole(chatId, userId, role)
}

class SetChatMutedUseCase(private val repository: ChatRepository) {
    suspend operator fun invoke(chatId: String, muted: Boolean) = repository.setNotificationsMuted(chatId, muted)
}

class ListDevicesUseCase(private val repository: UsersRepository) {
    suspend operator fun invoke() = repository.listDevices()
}

class RenameDeviceUseCase(private val repository: UsersRepository) {
    suspend operator fun invoke(deviceId: String, name: String) = repository.renameDevice(deviceId, name)
}

class RevokeDeviceUseCase(private val repository: UsersRepository) {
    suspend operator fun invoke(deviceId: String) = repository.revokeDevice(deviceId)
}

class ComputeDirectChatIdUseCase(private val repository: MessageRepository) {
    operator fun invoke(firstUserId: String, secondUserId: String): String =
        repository.computeDirectChatId(firstUserId, secondUserId)
}

class ObserveRealtimeStateUseCase(private val repository: MessageRepository) {
    operator fun invoke() = repository.realtimeState
}


class CreateKeyBackupUseCase(private val repository: RecoveryRepository) {
    suspend operator fun invoke(password: String) = repository.createCurrentDeviceBackup(password)
}

class ListKeyBackupsUseCase(private val repository: RecoveryRepository) {
    suspend operator fun invoke() = repository.listKeyBackups()
}

class RestoreHistoryUseCase(
    private val recoveryRepository: RecoveryRepository,
    private val messageRepository: MessageRepository,
) {
    suspend operator fun invoke(
        sourceDeviceId: String,
        password: String,
        onProgress: suspend (com.aleksejeei.amini.domain.model.RecoveryProgress) -> Unit = {},
    ) = recoveryRepository.restoreHistory(sourceDeviceId, password, onProgress).also { result ->
        if (result is AppResult.Success) {
            result.value.affectedChatIds.forEach { chatId ->
                messageRepository.refreshHistory(chatId)
            }
        }
    }
}


class ObservePendingKeyChangesUseCase(private val repository: TrustRepository) {
    operator fun invoke() = repository.observePendingKeyChanges()
}

class ApproveKeyChangeUseCase(private val repository: TrustRepository) {
    suspend operator fun invoke(userId: String, deviceId: String) = repository.approvePendingKeyChange(userId, deviceId)
}
