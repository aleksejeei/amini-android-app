package com.aleksejeei.amini.presentation.chat

import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import com.aleksejeei.amini.domain.model.ConversationMessage
import com.aleksejeei.amini.domain.model.DeliveryStatus
import com.aleksejeei.amini.domain.model.DownloadedAttachment
import com.aleksejeei.amini.domain.model.HistoryPage
import com.aleksejeei.amini.domain.model.MessageContent
import com.aleksejeei.amini.domain.model.MessageType
import com.aleksejeei.amini.domain.model.RealtimeConnectionState
import com.aleksejeei.amini.domain.model.SendState
import com.aleksejeei.amini.domain.repository.MessageRepository
import com.aleksejeei.amini.domain.usecase.DownloadAttachmentUseCase
import com.aleksejeei.amini.domain.usecase.LoadHistoryUseCase
import com.aleksejeei.amini.domain.usecase.MarkReadUseCase
import com.aleksejeei.amini.domain.usecase.ObserveMessagesUseCase
import com.aleksejeei.amini.domain.usecase.ObserveRealtimeStateUseCase
import com.aleksejeei.amini.domain.usecase.PrepareEncryptionUseCase
import com.aleksejeei.amini.domain.usecase.SendFileMessageUseCase
import com.aleksejeei.amini.domain.usecase.SendTextMessageUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadOlderUsesOpaqueCursorAndStopsAtEnd() = runTest {
        val repository = FakeMessageRepository()
        repository.historyPages[null] = HistoryPage(emptyList(), nextCursor = "cursor-1")
        repository.historyPages["cursor-1"] = HistoryPage(emptyList(), nextCursor = "")
        val viewModel = createViewModel(repository)

        advanceUntilIdle()
        assertTrue(viewModel.state.value.canLoadOlder)

        viewModel.loadOlder()
        advanceUntilIdle()

        assertEquals(listOf(null, "cursor-1"), repository.historyRequests)
        assertFalse(viewModel.state.value.canLoadOlder)
        assertFalse(viewModel.state.value.loadingOlder)
    }

    @Test
    fun failedReadMarkerIsRetriedWhenRealtimeReconnects() = runTest {
        val repository = FakeMessageRepository()
        repository.historyPages[null] = HistoryPage(emptyList(), nextCursor = "")
        repository.messages.value = listOf(incomingMessage(serverId = "server-message-1"))
        repository.markReadResults.add(AppResult.Failure(DomainError.Network()))
        repository.markReadResults.add(AppResult.Success(Unit))
        createViewModel(repository)

        advanceUntilIdle()
        assertEquals(1, repository.markReadRequests.size)

        repository.realtime.value = RealtimeConnectionState.CONNECTED
        advanceUntilIdle()

        assertEquals(2, repository.markReadRequests.size)
        assertEquals(listOf("server-message-1", "server-message-1"), repository.markReadRequests)
    }

    private fun createViewModel(repository: FakeMessageRepository): ConversationViewModel =
        ConversationViewModel(
            chatId = CHAT_ID,
            recipientUserId = null,
            observeMessagesUseCase = ObserveMessagesUseCase(repository),
            observeRealtimeStateUseCase = ObserveRealtimeStateUseCase(repository),
            loadHistoryUseCase = LoadHistoryUseCase(repository),
            prepareEncryptionUseCase = PrepareEncryptionUseCase(repository),
            sendTextMessageUseCase = SendTextMessageUseCase(repository),
            sendFileMessageUseCase = SendFileMessageUseCase(repository),
            downloadAttachmentUseCase = DownloadAttachmentUseCase(repository),
            markReadUseCase = MarkReadUseCase(repository),
        )

    private fun incomingMessage(serverId: String): ConversationMessage = ConversationMessage(
        serverId = serverId,
        clientMsgId = "client-$serverId",
        chatId = CHAT_ID,
        senderId = "other-user",
        senderDeviceId = "other-device",
        seq = 1,
        type = MessageType.TEXT,
        content = MessageContent.Text("hello"),
        mentions = emptyList(),
        createdAt = 1_000,
        available = true,
        deliveryStatus = DeliveryStatus.SENT,
        sendState = SendState.NONE,
        isMine = false,
    )

    private class FakeMessageRepository : MessageRepository {
        val realtime = MutableStateFlow(RealtimeConnectionState.DISCONNECTED)
        val messages = MutableStateFlow<List<ConversationMessage>>(emptyList())
        val historyPages = mutableMapOf<String?, HistoryPage>()
        val historyRequests = mutableListOf<String?>()
        val markReadRequests = mutableListOf<String>()
        val markReadResults = ArrayDeque<AppResult<Unit>>()

        override val realtimeState: StateFlow<RealtimeConnectionState> = realtime

        override fun observeMessages(chatId: String): Flow<List<ConversationMessage>> = messages

        override suspend fun refreshHistory(chatId: String, before: String?, limit: Int): AppResult<HistoryPage> {
            historyRequests += before
            return historyPages[before]?.let { AppResult.Success(it) }
                ?: AppResult.Success(HistoryPage(emptyList(), nextCursor = ""))
        }

        override suspend fun prepareEncryption(chatId: String?, recipientUserId: String?): AppResult<Unit> =
            AppResult.Success(Unit)

        override suspend fun sendTextMessage(
            chatId: String?,
            recipientUserId: String?,
            text: String,
        ): AppResult<ConversationMessage> = AppResult.Failure(DomainError.Network())

        override suspend fun sendFileMessage(
            chatId: String,
            fileName: String,
            declaredMimeType: String,
            bytes: ByteArray,
        ): AppResult<ConversationMessage> = AppResult.Failure(DomainError.Network())

        override suspend fun downloadAttachment(message: ConversationMessage): AppResult<DownloadedAttachment> =
            AppResult.Failure(DomainError.Network())

        override suspend fun markRead(chatId: String, upToMessageId: String): AppResult<Unit> {
            markReadRequests += upToMessageId
            return markReadResults.removeFirstOrNull() ?: AppResult.Success(Unit)
        }

        override suspend fun syncNow(): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun flushPendingOutbox(): AppResult<Unit> = AppResult.Success(Unit)

        override fun computeDirectChatId(firstUserId: String, secondUserId: String): String =
            listOf(firstUserId, secondUserId).sorted().joinToString(":")
    }

    private companion object {
        const val CHAT_ID = "chat-id"
    }
}
