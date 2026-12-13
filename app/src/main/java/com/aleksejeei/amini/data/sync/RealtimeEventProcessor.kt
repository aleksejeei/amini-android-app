package com.aleksejeei.amini.data.sync

import com.aleksejeei.amini.core.logging.AppLogger
import com.aleksejeei.amini.core.network.SessionManager
import com.aleksejeei.amini.core.realtime.RealtimeClient
import com.aleksejeei.amini.data.remote.dto.PresenceDto
import com.aleksejeei.amini.data.repository.MessageRepositoryImpl
import com.aleksejeei.amini.domain.repository.ChatRepository
import com.aleksejeei.amini.domain.repository.UsersRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

class RealtimeEventProcessor(
    private val realtimeClient: RealtimeClient,
    private val messageRepository: MessageRepositoryImpl,
    private val chatRepository: ChatRepository,
    private val usersRepository: UsersRepository,
    private val json: Json,
    private val externalScope: CoroutineScope,
    private val logger: AppLogger,
) {
    @Volatile
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = externalScope.launch(SupervisorJob(externalScope.coroutineContext[Job]) + Dispatchers.IO) {
            realtimeClient.events.collect { envelope ->
                try {
                    handle(envelope.type, envelope.payload)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    logger.warning("RealtimeEventProcessor", "Realtime event processing failed; falling back to sync")
                    messageRepository.syncNow()
                }
            }
        }
    }

    private suspend fun handle(type: String, payload: kotlinx.serialization.json.JsonElement) {
        when (type) {
            "auth_ok" -> {
                chatRepository.refreshChats()
                messageRepository.syncNow()
                messageRepository.flushPendingOutbox()
            }
            "message", "message_sync", "status_update", "unread_update", "device_event" -> {
                messageRepository.processRealtimeEvent(type, payload)
            }
            "group_updated" -> {
                chatRepository.refreshChats()
            }
            "presence" -> {
                val presence = json.decodeFromJsonElement(PresenceDto.serializer(), payload)
                usersRepository.updatePresence(presence.userId, presence.online)
            }
        }
    }
}

class SessionSyncCoordinator(
    private val sessionManager: SessionManager,
    private val realtimeClient: RealtimeClient,
    private val externalScope: CoroutineScope,
) {
    @Volatile
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = externalScope.launch(SupervisorJob(externalScope.coroutineContext[Job]) + Dispatchers.IO) {
            sessionManager.sessionState.collectLatest { session ->
                if (session == null) {
                    realtimeClient.stop()
                } else {
                    realtimeClient.start()
                }
            }
        }
    }
}
