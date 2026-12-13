package com.aleksejeei.amini.data.repository

import com.aleksejeei.amini.core.network.SessionManager
import com.aleksejeei.amini.data.local.dao.ChatDao
import com.aleksejeei.amini.data.local.dao.MessageDao
import com.aleksejeei.amini.data.local.dao.UserDao
import com.aleksejeei.amini.data.local.entity.ChatEntity
import com.aleksejeei.amini.data.local.entity.ChatMemberEntity
import com.aleksejeei.amini.data.local.entity.MessageEntity
import com.aleksejeei.amini.data.local.entity.UserEntity
import com.aleksejeei.amini.data.mapper.MessageEntityMapper
import com.aleksejeei.amini.data.remote.api.AminiApi
import com.aleksejeei.amini.data.remote.api.ApiExecutor
import com.aleksejeei.amini.data.remote.dto.AddMemberRequestDto
import com.aleksejeei.amini.data.remote.dto.ChangeRoleRequestDto
import com.aleksejeei.amini.data.remote.dto.ChatDto
import com.aleksejeei.amini.data.remote.dto.ChatMemberDto
import com.aleksejeei.amini.data.remote.dto.CreateGroupRequestDto
import com.aleksejeei.amini.data.remote.dto.NotificationsMutedRequestDto
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import com.aleksejeei.amini.domain.model.Chat
import com.aleksejeei.amini.domain.model.ChatListItem
import com.aleksejeei.amini.domain.model.ChatMember
import com.aleksejeei.amini.domain.model.ChatType
import com.aleksejeei.amini.domain.model.User
import com.aleksejeei.amini.domain.repository.ChatRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class ChatRepositoryImpl(
    private val api: AminiApi,
    private val executor: ApiExecutor,
    private val chatDao: ChatDao,
    private val messageDao: MessageDao,
    private val userDao: UserDao,
    private val messageMapper: MessageEntityMapper,
    private val sessionManager: SessionManager,
) : ChatRepository {
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeChats(): Flow<List<ChatListItem>> {
        return sessionManager.sessionState.flatMapLatest { session ->
            if (session == null) {
                flowOf(emptyList())
            } else {
                val ownerKey = sessionManager.ownerKey(session)
                if (ownerKey == null) {
                    flowOf(emptyList())
                } else {
                    combine(
                        chatDao.observeChats(ownerKey),
                        chatDao.observeMembers(ownerKey),
                        userDao.observeUsers(ownerKey),
                        messageDao.observeAllMessages(ownerKey),
                    ) { chats, memberEntities, userEntities, messageEntities ->
                        val membersByChat = memberEntities.groupBy { it.chatId }
                        val usersById = userEntities.associateBy { it.userId }
                        val latestByChat = messageEntities.groupBy { it.chatId }
                            .mapValues { entry ->
                                entry.value.maxWithOrNull(
                                    compareBy<MessageEntity> { it.seq }.thenBy { it.createdAt }.thenBy { it.clientMsgId },
                                )
                            }
                        chats.map { entity ->
                            val members = membersByChat[entity.chatId].orEmpty()
                            val otherMember = if (entity.type == ChatType.DIRECT.wireValue) {
                                members.firstOrNull { it.userId != session.userId }
                            } else {
                                null
                            }
                            val otherUser = otherMember?.let { member -> usersById[member.userId] }?.let { userEntity ->
                                User(
                                    id = userEntity.userId,
                                    username = userEntity.username,
                                    online = userEntity.online,
                                    createdAt = userEntity.createdAt,
                                )
                            }
                            val latest = latestByChat[entity.chatId]
                            ChatListItem(
                                chat = entity.toDomain(members),
                                otherUser = otherUser,
                                displayTitle = displayTitle(entity, otherUser?.username),
                                lastMessagePreview = latest?.let(messageMapper::preview),
                                lastMessageAt = latest?.createdAt,
                            )
                        }.sortedWith(
                            compareByDescending<ChatListItem> { it.lastMessageAt ?: 0L }
                                .thenByDescending { it.chat.createdAt },
                        )
                    }
                }
            }
        }
    }

    override suspend fun refreshChats(): AppResult<Unit> = withContext(Dispatchers.IO) {
        val ownerKey = sessionManager.ownerKey()
            ?: return@withContext AppResult.Failure(DomainError.Unauthorized())
        val response = when (val result = executor.call { api.getChats() }) {
            is AppResult.Failure -> return@withContext result
            is AppResult.Success -> result.value
        }
        val detailed = coroutineScope {
            response.items.map { summary ->
                async {
                    val detail = executor.call { api.getChat(summary.id) }
                    detail.getOrNull() ?: summary
                }
            }.awaitAll()
        }
        detailed.forEach { dto ->
            upsertChat(ownerKey, dto)
        }
        val missingUserIds = detailed.flatMap { dto -> dto.members.orEmpty().map { it.userId } }
            .distinct()
            .filter { userId -> userDao.get(ownerKey, userId) == null }
        if (missingUserIds.isNotEmpty()) {
            cacheUserDirectory(ownerKey)
        }
        AppResult.Success(Unit)
    }

    private suspend fun cacheUserDirectory(ownerKey: String) {
        var cursor: String? = null
        repeat(20) {
            val page = when (val directory = executor.call { api.getUsers(query = null, limit = 50, cursor = cursor) }) {
                is AppResult.Failure -> return
                is AppResult.Success -> directory.value
            }
            userDao.upsertAll(
                page.items.map { user ->
                    UserEntity(
                        ownerKey = ownerKey,
                        userId = user.id,
                        username = user.username,
                        online = user.online,
                        createdAt = user.createdAt,
                        updatedAt = System.currentTimeMillis(),
                    )
                },
            )
            cursor = page.nextCursor.ifBlank { null } ?: return
        }
    }

    override suspend fun getChat(chatId: String): AppResult<Chat> = withContext(Dispatchers.IO) {
        val ownerKey = sessionManager.ownerKey()
            ?: return@withContext AppResult.Failure(DomainError.Unauthorized())
        val response = when (val result = executor.call { api.getChat(chatId) }) {
            is AppResult.Failure -> return@withContext result
            is AppResult.Success -> result.value
        }
        upsertChat(ownerKey, response)
        AppResult.Success(response.toDomain())
    }

    override suspend fun createGroup(name: String, memberIds: List<String>): AppResult<String> = withContext(Dispatchers.IO) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return@withContext AppResult.Failure(DomainError.Validation("Укажите название группы"))
        val result = executor.call {
            api.createGroup(CreateGroupRequestDto(name = trimmedName, memberIds = memberIds.distinct()))
        }
        if (result is AppResult.Success) {
            getChat(result.value.chatId)
        }
        result.map { it.chatId }
    }

    override suspend fun addGroupMember(chatId: String, userId: String, role: String): AppResult<Unit> =
        withContext(Dispatchers.IO) {
            val result = executor.empty { api.addGroupMember(chatId, AddMemberRequestDto(userId = userId, role = role)) }
            if (result is AppResult.Success) refreshChats()
            result
        }

    override suspend fun removeGroupMember(chatId: String, userId: String): AppResult<Unit> = withContext(Dispatchers.IO) {
        val result = executor.empty { api.removeGroupMember(chatId, userId) }
        if (result is AppResult.Success) refreshChats()
        result
    }

    override suspend fun changeGroupRole(chatId: String, userId: String, role: String): AppResult<Unit> =
        withContext(Dispatchers.IO) {
            val result = executor.empty { api.changeGroupRole(chatId, userId, ChangeRoleRequestDto(role)) }
            if (result is AppResult.Success) refreshChats()
            result
        }

    override suspend fun setNotificationsMuted(chatId: String, muted: Boolean): AppResult<Unit> = withContext(Dispatchers.IO) {
        val result = executor.empty { api.setNotificationsMuted(chatId, NotificationsMutedRequestDto(muted)) }
        val ownerKey = sessionManager.ownerKey()
        if (result is AppResult.Success && ownerKey != null) {
            chatDao.updateMuted(ownerKey, chatId, muted)
        }
        result
    }

    private suspend fun upsertChat(ownerKey: String, dto: ChatDto) {
        val members = dto.members.orEmpty()
        chatDao.upsertChatWithMembers(
            dto.toEntity(ownerKey),
            members.map { it.toEntity(ownerKey, dto.id) },
        )
    }

    private fun displayTitle(entity: ChatEntity, otherUsername: String?): String {
        if (entity.type == ChatType.GROUP.wireValue) return entity.title?.takeIf { it.isNotBlank() } ?: "Группа"
        return otherUsername ?: entity.title?.takeIf { it.isNotBlank() } ?: "Личный чат"
    }

    private fun ChatDto.toEntity(ownerKey: String): ChatEntity = ChatEntity(
        ownerKey = ownerKey,
        chatId = id,
        type = type,
        title = title,
        createdBy = createdBy,
        createdAt = createdAt,
        unreadCount = unreadCount ?: 0,
        notificationsMuted = notificationsMuted ?: false,
    )

    private fun ChatMemberDto.toEntity(ownerKey: String, chatId: String): ChatMemberEntity = ChatMemberEntity(
        ownerKey = ownerKey,
        chatId = chatId,
        userId = userId,
        role = role,
        joinedAt = joinedAt,
        visibleFromSeq = visibleFromSeq,
        lastReadSeq = lastReadSeq,
        notificationsMuted = notificationsMuted,
    )

    private fun ChatDto.toDomain(): Chat = Chat(
        id = id,
        type = ChatType.fromWire(type),
        title = title,
        createdBy = createdBy,
        createdAt = createdAt,
        unreadCount = unreadCount ?: 0,
        notificationsMuted = notificationsMuted ?: false,
        members = members.orEmpty().map { member ->
            ChatMember(
                userId = member.userId,
                role = member.role,
                joinedAt = member.joinedAt,
                visibleFromSeq = member.visibleFromSeq,
                lastReadSeq = member.lastReadSeq,
                notificationsMuted = member.notificationsMuted,
            )
        },
    )

    private fun ChatEntity.toDomain(members: List<ChatMemberEntity>): Chat = Chat(
        id = chatId,
        type = ChatType.fromWire(type),
        title = title,
        createdBy = createdBy,
        createdAt = createdAt,
        unreadCount = unreadCount,
        notificationsMuted = notificationsMuted,
        members = members.map { member ->
            ChatMember(
                userId = member.userId,
                role = member.role,
                joinedAt = member.joinedAt,
                visibleFromSeq = member.visibleFromSeq,
                lastReadSeq = member.lastReadSeq,
                notificationsMuted = member.notificationsMuted,
            )
        },
    )
}
