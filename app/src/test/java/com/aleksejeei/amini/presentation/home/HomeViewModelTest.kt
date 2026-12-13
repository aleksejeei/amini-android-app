package com.aleksejeei.amini.presentation.home

import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.model.AccountSession
import com.aleksejeei.amini.domain.model.Chat
import com.aleksejeei.amini.domain.model.ChatListItem
import com.aleksejeei.amini.domain.model.ConversationMessage
import com.aleksejeei.amini.domain.model.Device
import com.aleksejeei.amini.domain.model.DeviceIdentityInfo
import com.aleksejeei.amini.domain.model.DownloadedAttachment
import com.aleksejeei.amini.domain.model.HistoryPage
import com.aleksejeei.amini.domain.model.RealtimeConnectionState
import com.aleksejeei.amini.domain.model.User
import com.aleksejeei.amini.domain.model.UserKeys
import com.aleksejeei.amini.domain.repository.AuthRepository
import com.aleksejeei.amini.domain.repository.ChatRepository
import com.aleksejeei.amini.domain.repository.MessageRepository
import com.aleksejeei.amini.domain.repository.UsersRepository
import com.aleksejeei.amini.domain.usecase.ComputeDirectChatIdUseCase
import com.aleksejeei.amini.domain.usecase.EnsureDeviceKeyUseCase
import com.aleksejeei.amini.domain.usecase.ObserveChatsUseCase
import com.aleksejeei.amini.domain.usecase.ObserveRealtimeStateUseCase
import com.aleksejeei.amini.domain.usecase.RefreshChatsUseCase
import com.aleksejeei.amini.domain.usecase.SearchUsersUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
class HomeViewModelTest {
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
    fun userSearchIsDebouncedAndFiltersCurrentUser() = runTest {
        val usersRepository = FakeUsersRepository()
        usersRepository.result = AppResult.Success(
            listOf(
                User(id = CURRENT_USER_ID, username = "alice-current"),
                User(id = "other-user", username = "alice-other"),
            ),
        )
        val viewModel = createViewModel(usersRepository)
        advanceUntilIdle()

        viewModel.updateSearchQuery("ali")
        assertTrue(viewModel.state.value.userSearchLoading)
        assertTrue(usersRepository.queries.isEmpty())

        advanceTimeBy(349)
        assertTrue(usersRepository.queries.isEmpty())

        advanceTimeBy(1)
        advanceUntilIdle()

        assertEquals(listOf("ali"), usersRepository.queries)
        assertEquals(listOf("other-user"), viewModel.state.value.userSearchResults.map { it.id })
        assertFalse(viewModel.state.value.userSearchLoading)
        assertTrue(viewModel.state.value.userSearchPerformed)
    }

    @Test
    fun editingQueryCancelsPreviousPendingSearch() = runTest {
        val usersRepository = FakeUsersRepository()
        val viewModel = createViewModel(usersRepository)
        advanceUntilIdle()

        viewModel.updateSearchQuery("ali")
        advanceTimeBy(100)
        viewModel.updateSearchQuery("bob")
        advanceUntilIdle()

        assertEquals(listOf("bob"), usersRepository.queries)
    }

    @Test
    fun clearingQueryCancelsPendingSearchAndResetsResults() = runTest {
        val usersRepository = FakeUsersRepository()
        val viewModel = createViewModel(usersRepository)
        advanceUntilIdle()

        viewModel.updateSearchQuery("ali")
        advanceTimeBy(100)
        viewModel.updateSearchQuery("")
        advanceUntilIdle()

        assertTrue(usersRepository.queries.isEmpty())
        assertFalse(viewModel.state.value.userSearchLoading)
        assertFalse(viewModel.state.value.userSearchPerformed)
        assertTrue(viewModel.state.value.userSearchResults.isEmpty())
    }

    private fun createViewModel(usersRepository: FakeUsersRepository): HomeViewModel {
        val chatRepository = FakeChatRepository()
        val messageRepository = FakeMessageRepository()
        val authRepository = FakeAuthRepository()
        return HomeViewModel(
            observeChatsUseCase = ObserveChatsUseCase(chatRepository),
            observeRealtimeStateUseCase = ObserveRealtimeStateUseCase(messageRepository),
            refreshChatsUseCase = RefreshChatsUseCase(chatRepository),
            ensureDeviceKeyUseCase = EnsureDeviceKeyUseCase(authRepository),
            searchUsersUseCase = SearchUsersUseCase(usersRepository),
            computeDirectChatIdUseCase = ComputeDirectChatIdUseCase(messageRepository),
            currentUserId = CURRENT_USER_ID,
        )
    }

    private class FakeUsersRepository : UsersRepository {
        val queries = mutableListOf<String>()
        var result: AppResult<List<User>> = AppResult.Success(emptyList())

        override suspend fun searchUsers(query: String, limit: Int): AppResult<List<User>> {
            queries += query
            return result
        }

        override suspend fun getUserKeys(userId: String): AppResult<UserKeys> = unsupported()

        override suspend fun listDevices(): AppResult<List<Device>> = unsupported()

        override suspend fun renameDevice(deviceId: String, name: String): AppResult<Device> = unsupported()

        override suspend fun revokeDevice(deviceId: String): AppResult<Unit> = unsupported()

        override suspend fun updatePresence(userId: String, online: Boolean) = Unit

        override suspend fun getCachedUser(userId: String): User? = null
    }

    private class FakeChatRepository : ChatRepository {
        private val chats = MutableStateFlow<List<ChatListItem>>(emptyList())

        override fun observeChats(): Flow<List<ChatListItem>> = chats

        override suspend fun refreshChats(): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun getChat(chatId: String): AppResult<Chat> = unsupported()

        override suspend fun createGroup(name: String, memberIds: List<String>): AppResult<String> = unsupported()

        override suspend fun addGroupMember(chatId: String, userId: String, role: String): AppResult<Unit> = unsupported()

        override suspend fun removeGroupMember(chatId: String, userId: String): AppResult<Unit> = unsupported()

        override suspend fun changeGroupRole(chatId: String, userId: String, role: String): AppResult<Unit> = unsupported()

        override suspend fun setNotificationsMuted(chatId: String, muted: Boolean): AppResult<Unit> = unsupported()
    }

    private class FakeMessageRepository : MessageRepository {
        override val realtimeState: StateFlow<RealtimeConnectionState> =
            MutableStateFlow(RealtimeConnectionState.DISCONNECTED)

        override fun observeMessages(chatId: String): Flow<List<ConversationMessage>> = unsupported()

        override suspend fun refreshHistory(chatId: String, before: String?, limit: Int): AppResult<HistoryPage> = unsupported()

        override suspend fun prepareEncryption(chatId: String?, recipientUserId: String?): AppResult<Unit> = unsupported()

        override suspend fun sendTextMessage(
            chatId: String?,
            recipientUserId: String?,
            text: String,
        ): AppResult<ConversationMessage> = unsupported()

        override suspend fun sendFileMessage(
            chatId: String,
            fileName: String,
            declaredMimeType: String,
            bytes: ByteArray,
        ): AppResult<ConversationMessage> = unsupported()

        override suspend fun downloadAttachment(message: ConversationMessage): AppResult<DownloadedAttachment> = unsupported()

        override suspend fun markRead(chatId: String, upToMessageId: String): AppResult<Unit> = unsupported()

        override suspend fun syncNow(): AppResult<Unit> = unsupported()

        override suspend fun flushPendingOutbox(): AppResult<Unit> = unsupported()

        override fun computeDirectChatId(firstUserId: String, secondUserId: String): String =
            listOf(firstUserId, secondUserId).sorted().joinToString(":")
    }

    private class FakeAuthRepository : AuthRepository {
        override val account: StateFlow<AccountSession?> = MutableStateFlow(null)
        override val serverUrl: StateFlow<String> = MutableStateFlow("https://api.cdnfolder.ru")

        override suspend fun setServerUrl(url: String): AppResult<String> = unsupported()

        override suspend fun clearServerUrl() = unsupported<Unit>()

        override suspend fun register(username: String, password: String): AppResult<User> = unsupported()

        override suspend fun login(username: String, password: String, deviceName: String): AppResult<AccountSession> = unsupported()

        override suspend fun logout(): AppResult<Unit> = unsupported()

        override suspend fun changePassword(currentPassword: String, newPassword: String): AppResult<Unit> = unsupported()

        override suspend fun exportAccount(): AppResult<String> = unsupported()

        override suspend fun deleteAccount(): AppResult<Unit> = unsupported()

        override suspend fun ensureDeviceKey(): AppResult<DeviceIdentityInfo> = AppResult.Success(
            DeviceIdentityInfo(
                deviceId = "device-id",
                publicKeyBase64 = "public-key",
                fingerprint = "fingerprint",
                alreadyExisted = false,
            ),
        )
    }

    private companion object {
        const val CURRENT_USER_ID = "current-user"

        fun <T> unsupported(): T = throw UnsupportedOperationException()
    }
}
