package com.aleksejeei.amini.domain.model

data class User(
    val id: String,
    val username: String,
    val online: Boolean = false,
    val createdAt: Long = 0L,
)

data class DeviceKey(
    val deviceId: String,
    val publicKey: String,
    val fingerprint: String,
)

data class UserKeys(
    val userId: String,
    val devices: List<DeviceKey>,
)

data class Device(
    val deviceId: String,
    val userId: String,
    val name: String,
    val publicKey: String,
    val fingerprint: String,
    val createdAt: Long,
    val lastSeenAt: Long?,
    val revokedAt: Long?,
    val current: Boolean,
)

data class AccountSession(
    val serverUrl: String,
    val userId: String,
    val username: String,
    val deviceId: String,
    val deviceName: String,
)

data class DeviceIdentityInfo(
    val deviceId: String,
    val publicKeyBase64: String,
    val fingerprint: String,
    val alreadyExisted: Boolean,
)

enum class ChatType(val wireValue: String) {
    DIRECT("direct"),
    GROUP("group");

    companion object {
        fun fromWire(value: String): ChatType = if (value == GROUP.wireValue) GROUP else DIRECT
    }
}

data class ChatMember(
    val userId: String,
    val role: String,
    val joinedAt: Long,
    val visibleFromSeq: Long,
    val lastReadSeq: Long,
    val notificationsMuted: Boolean,
)

data class Chat(
    val id: String,
    val type: ChatType,
    val title: String?,
    val createdBy: String,
    val createdAt: Long,
    val unreadCount: Int,
    val notificationsMuted: Boolean,
    val members: List<ChatMember> = emptyList(),
)

data class ChatListItem(
    val chat: Chat,
    val otherUser: User?,
    val displayTitle: String,
    val lastMessagePreview: String?,
    val lastMessageAt: Long?,
)

enum class MessageType(val wireValue: String) {
    TEXT("text"),
    FILE("file");

    companion object {
        fun fromWire(value: String): MessageType = if (value == FILE.wireValue) FILE else TEXT
    }
}

enum class DeliveryStatus(val wireValue: String) {
    SENT("sent"),
    DELIVERED("delivered"),
    READ("read");

    companion object {
        fun fromWire(value: String?): DeliveryStatus = when (value) {
            DELIVERED.wireValue -> DELIVERED
            READ.wireValue -> READ
            else -> SENT
        }
    }
}

enum class SendState {
    NONE,
    PENDING,
    SENT,
    FAILED,
}

sealed interface MessageContent {
    data class Text(val text: String) : MessageContent
    data class FileAttachment(
        val fileId: String,
        val name: String,
        val mime: String,
        val size: Long,
        val fileKeyBase64: String,
        val fileIvBase64: String,
    ) : MessageContent
    data object Unavailable : MessageContent
    data class Unsupported(val reason: String) : MessageContent
}

data class ConversationMessage(
    val serverId: String?,
    val clientMsgId: String,
    val chatId: String,
    val senderId: String?,
    val senderDeviceId: String?,
    val seq: Long,
    val type: MessageType,
    val content: MessageContent,
    val mentions: List<String>,
    val createdAt: Long,
    val available: Boolean,
    val deliveryStatus: DeliveryStatus,
    val sendState: SendState,
    val isMine: Boolean,
    val decryptionError: String? = null,
)

data class HistoryPage(
    val messages: List<ConversationMessage>,
    val nextCursor: String,
)

data class DownloadedAttachment(
    val fileId: String,
    val fileName: String,
    val mime: String,
    val size: Long,
)

enum class RealtimeConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
}

data class ServerHealth(
    val status: String,
)


data class KeyBackupInfo(
    val deviceId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val currentDevice: Boolean,
)

data class RecoveryProgress(
    val scanned: Int,
    val accepted: Int,
    val skipped: Int,
    val afterSeq: Long,
)

data class RecoveryResult(
    val sourceDeviceId: String,
    val scanned: Int,
    val accepted: Int,
    val skipped: Int,
    val affectedChatIds: List<String>,
    val completed: Boolean,
)

data class PendingKeyChange(
    val userId: String,
    val deviceId: String,
    val currentFingerprint: String,
    val pendingFingerprint: String,
    val pendingPublicKey: String,
    val firstDetectedAt: Long,
)
