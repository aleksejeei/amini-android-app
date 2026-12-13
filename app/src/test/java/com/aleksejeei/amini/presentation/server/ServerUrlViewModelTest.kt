package com.aleksejeei.amini.presentation.server

import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import com.aleksejeei.amini.domain.model.AccountSession
import com.aleksejeei.amini.domain.model.DeviceIdentityInfo
import com.aleksejeei.amini.domain.model.User
import com.aleksejeei.amini.domain.repository.AuthRepository
import com.aleksejeei.amini.domain.usecase.SetServerUrlUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class ServerUrlViewModelTest {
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
    fun successfulSaveMarksServerAsSaved() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = ServerUrlViewModel(SetServerUrlUseCase(repository))

        viewModel.save("https://api.example.com")
        advanceUntilIdle()

        assertEquals(listOf("https://api.example.com"), repository.savedUrls)
        assertFalse(viewModel.state.value.loading)
        assertTrue(viewModel.state.value.saved)
        assertEquals(null, viewModel.state.value.error)

        viewModel.consumeSaved()
        assertFalse(viewModel.state.value.saved)
    }

    @Test
    fun failedSaveKeepsDialogOpenAndShowsError() = runTest {
        val repository = FakeAuthRepository()
        repository.result = AppResult.Failure(DomainError.Validation("Неверный адрес сервера"))
        val viewModel = ServerUrlViewModel(SetServerUrlUseCase(repository))

        viewModel.save("bad-url")
        advanceUntilIdle()

        assertFalse(viewModel.state.value.loading)
        assertFalse(viewModel.state.value.saved)
        assertEquals("Неверный адрес сервера", viewModel.state.value.error)
    }

    private class FakeAuthRepository : AuthRepository {
        val savedUrls = mutableListOf<String>()
        var result: AppResult<String> = AppResult.Success("https://api.example.com")

        override val account: StateFlow<AccountSession?> = MutableStateFlow(null)
        override val serverUrl: StateFlow<String> = MutableStateFlow("https://api.cdnfolder.ru")

        override suspend fun setServerUrl(url: String): AppResult<String> {
            savedUrls += url
            return result
        }

        override suspend fun clearServerUrl() = Unit

        override suspend fun register(username: String, password: String): AppResult<User> = unsupported()

        override suspend fun login(username: String, password: String, deviceName: String): AppResult<AccountSession> = unsupported()

        override suspend fun logout(): AppResult<Unit> = unsupported()

        override suspend fun changePassword(currentPassword: String, newPassword: String): AppResult<Unit> = unsupported()

        override suspend fun exportAccount(): AppResult<String> = unsupported()

        override suspend fun deleteAccount(): AppResult<Unit> = unsupported()

        override suspend fun ensureDeviceKey(): AppResult<DeviceIdentityInfo> = unsupported()
    }

    private companion object {
        fun <T> unsupported(): T = throw UnsupportedOperationException()
    }
}
