package com.aleksejeei.amini.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.aleksejeei.amini.data.local.entity.ChatEntity
import com.aleksejeei.amini.data.local.entity.ChatMemberEntity
import com.aleksejeei.amini.data.local.entity.MessageEntity
import com.aleksejeei.amini.data.local.entity.OutboxEntity
import com.aleksejeei.amini.data.local.entity.RecoveryPendingKeyEntity
import com.aleksejeei.amini.data.local.entity.RecoveryStateEntity
import com.aleksejeei.amini.data.local.entity.SyncStateEntity
import com.aleksejeei.amini.data.local.entity.TrustedKeyEntity
import com.aleksejeei.amini.data.local.entity.UserEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Upsert
    suspend fun upsertChat(chat: ChatEntity)

    @Upsert
    suspend fun upsertMembers(members: List<ChatMemberEntity>)

    @Query("DELETE FROM chat_members WHERE ownerKey = :ownerKey AND chatId = :chatId")
    suspend fun deleteMembers(ownerKey: String, chatId: String)

    @Transaction
    suspend fun upsertChatWithMembers(chat: ChatEntity, members: List<ChatMemberEntity>) {
        upsertChat(chat)
        deleteMembers(chat.ownerKey, chat.chatId)
        upsertMembers(members)
    }

    @Query("SELECT * FROM chats WHERE ownerKey = :ownerKey ORDER BY createdAt DESC")
    fun observeChats(ownerKey: String): Flow<List<ChatEntity>>

    @Query("SELECT * FROM chats WHERE ownerKey = :ownerKey AND chatId = :chatId")
    suspend fun getChat(ownerKey: String, chatId: String): ChatEntity?

    @Query("SELECT * FROM chat_members WHERE ownerKey = :ownerKey AND chatId = :chatId")
    suspend fun getMembers(ownerKey: String, chatId: String): List<ChatMemberEntity>

    @Query("SELECT * FROM chat_members WHERE ownerKey = :ownerKey")
    fun observeMembers(ownerKey: String): Flow<List<ChatMemberEntity>>

    @Query("UPDATE chats SET unreadCount = :count WHERE ownerKey = :ownerKey AND chatId = :chatId")
    suspend fun updateUnreadCount(ownerKey: String, chatId: String, count: Int)

    @Query("UPDATE chats SET notificationsMuted = :muted WHERE ownerKey = :ownerKey AND chatId = :chatId")
    suspend fun updateMuted(ownerKey: String, chatId: String, muted: Boolean)
}

@Dao
interface MessageDao {
    @Upsert
    suspend fun upsert(message: MessageEntity)

    @Upsert
    suspend fun upsertAll(messages: List<MessageEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(message: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE ownerKey = :ownerKey AND chatId = :chatId ORDER BY seq ASC, createdAt ASC, clientMsgId ASC")
    fun observeMessages(ownerKey: String, chatId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE ownerKey = :ownerKey")
    fun observeAllMessages(ownerKey: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE ownerKey = :ownerKey AND senderDeviceId = :senderDeviceId AND clientMsgId = :clientMsgId")
    suspend fun getByClientMsgId(ownerKey: String, senderDeviceId: String, clientMsgId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE ownerKey = :ownerKey AND serverId = :serverId")
    suspend fun getByServerId(ownerKey: String, serverId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE ownerKey = :ownerKey AND chatId = :chatId ORDER BY seq DESC, createdAt DESC LIMIT 1")
    suspend fun getLatest(ownerKey: String, chatId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE ownerKey = :ownerKey AND chatId = :chatId AND serverId IS NOT NULL ORDER BY seq DESC, createdAt DESC LIMIT 1")
    suspend fun getLatestServerMessage(ownerKey: String, chatId: String): MessageEntity?

    @Query(
        "UPDATE messages SET serverId = :serverId, chatId = :chatId, seq = :seq, createdAt = :createdAt, deliveryStatus = :deliveryStatus, sendState = :sendState WHERE ownerKey = :ownerKey AND senderDeviceId = :senderDeviceId AND clientMsgId = :clientMsgId",
    )
    suspend fun markSent(
        ownerKey: String,
        senderDeviceId: String,
        clientMsgId: String,
        serverId: String,
        chatId: String,
        seq: Long,
        createdAt: Long,
        deliveryStatus: String,
        sendState: String,
    )

    @Query("UPDATE messages SET sendState = :sendState WHERE ownerKey = :ownerKey AND senderDeviceId = :senderDeviceId AND clientMsgId = :clientMsgId")
    suspend fun updateSendState(ownerKey: String, senderDeviceId: String, clientMsgId: String, sendState: String)

    @Query(
        "UPDATE messages SET deliveryStatus = CASE WHEN deliveryStatus = 'read' THEN 'read' ELSE :status END WHERE ownerKey = :ownerKey AND serverId = :serverId",
    )
    suspend fun updateDeliveryStatus(ownerKey: String, serverId: String, status: String)
}

@Dao
interface OutboxDao {
    @Upsert
    suspend fun upsert(outbox: OutboxEntity)

    @Query("SELECT * FROM outbox WHERE ownerKey = :ownerKey AND state = 'pending' ORDER BY createdAt ASC")
    suspend fun pending(ownerKey: String): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE ownerKey = :ownerKey AND clientMsgId = :clientMsgId")
    suspend fun get(ownerKey: String, clientMsgId: String): OutboxEntity?

    @Query("DELETE FROM outbox WHERE ownerKey = :ownerKey AND clientMsgId = :clientMsgId")
    suspend fun delete(ownerKey: String, clientMsgId: String)

    @Query("UPDATE outbox SET state = :state, lastError = :lastError WHERE ownerKey = :ownerKey AND clientMsgId = :clientMsgId")
    suspend fun updateState(ownerKey: String, clientMsgId: String, state: String, lastError: String?)
}

@Dao
interface UserDao {
    @Upsert
    suspend fun upsertAll(users: List<UserEntity>)

    @Upsert
    suspend fun upsert(user: UserEntity)

    @Query("SELECT * FROM users WHERE ownerKey = :ownerKey AND userId = :userId")
    suspend fun get(ownerKey: String, userId: String): UserEntity?

    @Query("SELECT * FROM users WHERE ownerKey = :ownerKey")
    fun observeUsers(ownerKey: String): Flow<List<UserEntity>>

    @Query("UPDATE users SET online = :online, updatedAt = :updatedAt WHERE ownerKey = :ownerKey AND userId = :userId")
    suspend fun updatePresence(ownerKey: String, userId: String, online: Boolean, updatedAt: Long)
}

@Dao
interface TrustedKeyDao {
    @Query("SELECT * FROM trusted_keys WHERE ownerKey = :ownerKey AND userId = :userId AND deviceId = :deviceId")
    suspend fun get(ownerKey: String, userId: String, deviceId: String): TrustedKeyEntity?

    @Query("SELECT * FROM trusted_keys WHERE ownerKey = :ownerKey AND userId = :userId AND revoked = 0 AND publicKey != ''")
    suspend fun forUser(ownerKey: String, userId: String): List<TrustedKeyEntity>

    @Query("SELECT * FROM trusted_keys WHERE ownerKey = :ownerKey AND userId = :userId AND publicKey != ''")
    suspend fun allKeyedForUser(ownerKey: String, userId: String): List<TrustedKeyEntity>

    @Upsert
    suspend fun upsert(entity: TrustedKeyEntity)

    @Query("UPDATE trusted_keys SET revoked = 1, lastSeenAt = :seenAt WHERE ownerKey = :ownerKey AND deviceId = :deviceId")
    suspend fun markRevoked(ownerKey: String, deviceId: String, seenAt: Long)
}

@Dao
interface SyncStateDao {
    @Query("SELECT * FROM sync_state WHERE ownerKey = :ownerKey")
    suspend fun get(ownerKey: String): SyncStateEntity?

    @Upsert
    suspend fun upsert(entity: SyncStateEntity)
}


@Dao
interface RecoveryStateDao {
    @Query(
        "SELECT * FROM recovery_states WHERE ownerKey = :ownerKey AND sourceDeviceId = :sourceDeviceId AND targetDeviceId = :targetDeviceId AND targetFingerprint = :targetFingerprint",
    )
    suspend fun get(
        ownerKey: String,
        sourceDeviceId: String,
        targetDeviceId: String,
        targetFingerprint: String,
    ): RecoveryStateEntity?

    @Upsert
    suspend fun upsert(entity: RecoveryStateEntity)

    @Query(
        "SELECT * FROM recovery_pending_keys WHERE ownerKey = :ownerKey AND sourceDeviceId = :sourceDeviceId AND targetDeviceId = :targetDeviceId ORDER BY createdAt ASC",
    )
    suspend fun pendingKeys(ownerKey: String, sourceDeviceId: String, targetDeviceId: String): List<RecoveryPendingKeyEntity>

    @Upsert
    suspend fun upsertPendingKeys(entities: List<RecoveryPendingKeyEntity>)

    @Query(
        "DELETE FROM recovery_pending_keys WHERE ownerKey = :ownerKey AND sourceDeviceId = :sourceDeviceId AND targetDeviceId = :targetDeviceId AND messageId IN (:messageIds)",
    )
    suspend fun deletePendingKeys(ownerKey: String, sourceDeviceId: String, targetDeviceId: String, messageIds: List<String>)
}
