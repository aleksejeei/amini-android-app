package com.aleksejeei.amini.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "chats", primaryKeys = ["ownerKey", "chatId"])
data class ChatEntity(
    val ownerKey: String,
    val chatId: String,
    val type: String,
    val title: String?,
    val createdBy: String,
    val createdAt: Long,
    val unreadCount: Int,
    val notificationsMuted: Boolean,
)

@Entity(tableName = "chat_members", primaryKeys = ["ownerKey", "chatId", "userId"])
data class ChatMemberEntity(
    val ownerKey: String,
    val chatId: String,
    val userId: String,
    val role: String,
    val joinedAt: Long,
    val visibleFromSeq: Long,
    val lastReadSeq: Long,
    val notificationsMuted: Boolean,
)

@Entity(tableName = "users", primaryKeys = ["ownerKey", "userId"])
data class UserEntity(
    val ownerKey: String,
    val userId: String,
    val username: String,
    val online: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "messages",
    primaryKeys = ["ownerKey", "senderDeviceId", "clientMsgId"],
    indices = [
        Index(value = ["ownerKey", "serverId"], unique = true),
        Index(value = ["ownerKey", "chatId", "seq"]),
    ],
)
data class MessageEntity(
    val ownerKey: String,
    val clientMsgId: String,
    val serverId: String?,
    val chatId: String,
    val senderId: String?,
    val senderDeviceId: String,
    val seq: Long,
    val type: String,
    val protectedPayload: String?,
    val available: Boolean,
    val deliveryStatus: String,
    val sendState: String,
    val mentionsJson: String,
    val createdAt: Long,
    val isMine: Boolean,
    val decryptionError: String?,
)

@Entity(tableName = "outbox", primaryKeys = ["ownerKey", "clientMsgId"])
data class OutboxEntity(
    val ownerKey: String,
    val clientMsgId: String,
    val senderDeviceId: String,
    val chatId: String?,
    val toUserId: String?,
    val type: String,
    val data: String,
    val iv: String,
    val keysJson: String,
    val mentionsJson: String,
    val protectedPayload: String,
    val createdAt: Long,
    val state: String,
    val lastError: String?,
)

@Entity(tableName = "trusted_keys", primaryKeys = ["ownerKey", "userId", "deviceId"])
data class TrustedKeyEntity(
    val ownerKey: String,
    val userId: String,
    val deviceId: String,
    val publicKey: String,
    val fingerprint: String,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val revoked: Boolean = false,
)

@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val ownerKey: String,
    val lastSeq: Long,
    val updatedAt: Long,
)



@Entity(
    tableName = "recovery_states",
    primaryKeys = ["ownerKey", "sourceDeviceId", "targetDeviceId", "targetFingerprint"],
)
data class RecoveryStateEntity(
    val ownerKey: String,
    val sourceDeviceId: String,
    val targetDeviceId: String,
    val targetFingerprint: String,
    val lastSeq: Long,
    val completed: Boolean,
    val updatedAt: Long,
)

@Entity(
    tableName = "recovery_pending_keys",
    primaryKeys = ["ownerKey", "sourceDeviceId", "targetDeviceId", "messageId"],
)
data class RecoveryPendingKeyEntity(
    val ownerKey: String,
    val sourceDeviceId: String,
    val targetDeviceId: String,
    val messageId: String,
    val keyBase64: String,
    val createdAt: Long,
)
