package com.aleksejeei.amini.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class ConsentDto(
    val accepted: Boolean,
    @SerialName("policy_version") val policyVersion: String,
)

@Serializable
data class RegisterRequestDto(
    val username: String,
    val password: String,
    val consent: ConsentDto,
)

@Serializable
data class UserDto(
    val id: String,
    val username: String,
    val online: Boolean = false,
    @SerialName("created_at") val createdAt: Long = 0L,
)

@Serializable
data class UsersResponseDto(
    val items: List<UserDto> = emptyList(),
    @SerialName("next_cursor") val nextCursor: String = "",
)

@Serializable
data class DeviceLoginDto(
    val name: String? = null,
    @SerialName("device_id") val deviceId: String? = null,
)

@Serializable
data class ChangePasswordRequestDto(
    @SerialName("current_password") val currentPassword: String,
    @SerialName("new_password") val newPassword: String,
)

@Serializable
data class LoginRequestDto(
    val username: String,
    val password: String,
    val device: DeviceLoginDto,
)

@Serializable
data class LoginResponseDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("token_type") val tokenType: String,
    @SerialName("expires_in") val expiresIn: Long,
    @SerialName("device_id") val deviceId: String,
    val user: UserDto,
)

@Serializable
data class RefreshResponseDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("token_type") val tokenType: String,
    @SerialName("expires_in") val expiresIn: Long,
)

@Serializable
data class UserKeysResponseDto(
    @SerialName("user_id") val userId: String,
    val devices: List<DeviceKeyDto> = emptyList(),
)

@Serializable
data class DeviceKeyDto(
    @SerialName("device_id") val deviceId: String,
    val pubkey: String,
    val fingerprint: String,
)

@Serializable
data class DevicesResponseDto(
    val items: List<DeviceDto> = emptyList(),
)

@Serializable
data class DeviceDto(
    @SerialName("device_id") val deviceId: String,
    @SerialName("user_id") val userId: String,
    val name: String,
    val pubkey: String = "",
    val fingerprint: String = "",
    @SerialName("created_at") val createdAt: Long = 0L,
    @SerialName("last_seen_at") val lastSeenAt: Long? = null,
    @SerialName("revoked_at") val revokedAt: Long? = null,
    val current: Boolean = false,
)

@Serializable
data class PublishDeviceKeyRequestDto(
    val pubkey: String,
)

@Serializable
data class PublishDeviceKeyResponseDto(
    @SerialName("device_id") val deviceId: String,
    val fingerprint: String,
)

@Serializable
data class RenameDeviceRequestDto(
    val name: String,
)

@Serializable
data class ChatDto(
    val id: String,
    val type: String,
    val title: String? = null,
    @SerialName("created_by") val createdBy: String,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("unread_count") val unreadCount: Int? = null,
    @SerialName("notifications_muted") val notificationsMuted: Boolean? = null,
    val members: List<ChatMemberDto>? = null,
)

@Serializable
data class ChatMemberDto(
    @SerialName("user_id") val userId: String,
    val role: String,
    @SerialName("joined_at") val joinedAt: Long,
    @SerialName("visible_from_seq") val visibleFromSeq: Long,
    @SerialName("last_read_seq") val lastReadSeq: Long,
    @SerialName("notifications_muted") val notificationsMuted: Boolean,
)

@Serializable
data class ChatsResponseDto(
    val items: List<ChatDto> = emptyList(),
)

@Serializable
data class CreateGroupRequestDto(
    val name: String,
    @SerialName("member_ids") val memberIds: List<String>,
)

@Serializable
data class CreateGroupResponseDto(
    @SerialName("chat_id") val chatId: String,
)

@Serializable
data class AddMemberRequestDto(
    @SerialName("user_id") val userId: String,
    val role: String = "member",
)

@Serializable
data class ChangeRoleRequestDto(
    val role: String,
)

@Serializable
data class NotificationsMutedRequestDto(
    val muted: Boolean,
)

@Serializable
data class MessageDto(
    val id: String? = null,
    @SerialName("chat_id") val chatId: String,
    @SerialName("sender_id") val senderId: String? = null,
    @SerialName("sender_device_id") val senderDeviceId: String? = null,
    @SerialName("client_msg_id") val clientMsgId: String,
    val seq: Long = 0L,
    val type: String,
    val data: String? = null,
    val iv: String? = null,
    val key: String? = null,
    val mentions: List<String> = emptyList(),
    @SerialName("created_at") val createdAt: Long,
    val available: Boolean? = null,
    val status: String? = null,
)

@Serializable
data class HistoryResponseDto(
    val items: List<MessageDto> = emptyList(),
    @SerialName("next_cursor") val nextCursor: String = "",
)

@Serializable
data class SyncEventDto(
    val seq: Long,
    val type: String,
    val payload: JsonElement,
)

@Serializable
data class SyncResponseDto(
    val events: List<SyncEventDto> = emptyList(),
    @SerialName("last_seq") val lastSeq: Long,
    @SerialName("has_more") val hasMore: Boolean,
)

@Serializable
data class MessageSavedDto(
    @SerialName("client_msg_id") val clientMsgId: String,
    @SerialName("message_id") val messageId: String,
    @SerialName("chat_id") val chatId: String,
    val seq: Long,
    @SerialName("created_at") val createdAt: Long,
    val status: String = "sent",
    val duplicate: Boolean = false,
)

@Serializable
data class StatusUpdateDto(
    @SerialName("message_id") val messageId: String,
    @SerialName("chat_id") val chatId: String,
    val status: String,
    val by: String? = null,
    val at: Long = 0L,
)

@Serializable
data class UnreadUpdateDto(
    @SerialName("chat_id") val chatId: String,
    val count: Int,
)

@Serializable
data class GroupUpdatedDto(
    @SerialName("chat_id") val chatId: String,
    val action: String,
    val name: String? = null,
    @SerialName("user_id") val userId: String? = null,
    val role: String? = null,
)

@Serializable
data class PresenceDto(
    @SerialName("user_id") val userId: String,
    val online: Boolean,
)

@Serializable
data class FileUploadResponseDto(
    @SerialName("file_id") val fileId: String,
    val size: Long,
)

@Serializable
data class KeyBackupDto(
    @SerialName("device_id") val deviceId: String,
    @SerialName("encrypted_blob") val encryptedBlob: String,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long,
)

@Serializable
data class KeyBackupRequestDto(
    @SerialName("encrypted_blob") val encryptedBlob: String,
)

@Serializable
data class KeyBackupsResponseDto(
    val items: List<KeyBackupDto> = emptyList(),
)


@Serializable
data class RecoveryMessageDto(
    @SerialName("message_id") val messageId: String,
    val seq: Long,
    @SerialName("chat_id") val chatId: String,
    @SerialName("sender_device_id") val senderDeviceId: String,
    @SerialName("client_msg_id") val clientMsgId: String,
    val type: String,
    val data: String,
    val iv: String,
    val key: String,
)

@Serializable
data class RecoveryPageDto(
    @SerialName("source_device_id") val sourceDeviceId: String,
    @SerialName("target_device_id") val targetDeviceId: String,
    @SerialName("target_fingerprint") val targetFingerprint: String,
    val items: List<RecoveryMessageDto> = emptyList(),
    @SerialName("last_seq") val lastSeq: Long,
    @SerialName("has_more") val hasMore: Boolean,
)

@Serializable
data class RecoveryKeyDto(
    @SerialName("message_id") val messageId: String,
    val key: String,
)

@Serializable
data class RecoverySubmitRequestDto(
    @SerialName("source_device_id") val sourceDeviceId: String,
    @SerialName("target_fingerprint") val targetFingerprint: String,
    val keys: List<RecoveryKeyDto>,
)

@Serializable
data class RecoverySubmitResponseDto(
    val accepted: Int,
)

@Serializable
data class ApiErrorDetailDto(
    val field: String? = null,
    val reason: String? = null,
)

@Serializable
data class ApiErrorBodyDto(
    val code: String,
    val message: String,
    @SerialName("request_id") val requestId: String? = null,
    val details: List<ApiErrorDetailDto>? = null,
)

@Serializable
data class ApiErrorResponseDto(
    val error: ApiErrorBodyDto,
)
