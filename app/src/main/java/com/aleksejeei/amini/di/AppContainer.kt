package com.aleksejeei.amini.di

import android.content.Context
import com.aleksejeei.amini.BuildConfig
import com.aleksejeei.amini.core.crypto.AndroidKeyStoreLocalValueCipher
import com.aleksejeei.amini.core.crypto.DeviceKeyManager
import com.aleksejeei.amini.core.crypto.DeviceKeyStore
import com.aleksejeei.amini.core.logging.AppLogger
import com.aleksejeei.amini.core.network.BearerAuthInterceptor
import com.aleksejeei.amini.core.network.DynamicBaseUrlInterceptor
import com.aleksejeei.amini.core.network.RefreshCookieJar
import com.aleksejeei.amini.core.network.SessionManager
import com.aleksejeei.amini.core.network.TokenAuthenticator
import com.aleksejeei.amini.core.realtime.ExponentialBackoff
import com.aleksejeei.amini.core.realtime.RealtimeClient
import com.aleksejeei.amini.core.security.DeviceBindingStore
import com.aleksejeei.amini.core.security.ServerConfigStore
import com.aleksejeei.amini.core.security.SessionStore
import com.aleksejeei.amini.core.storage.AttachmentStore
import com.aleksejeei.amini.data.local.PendingKeyChangeStore
import com.aleksejeei.amini.data.local.database.AminiDatabase
import com.aleksejeei.amini.data.mapper.MessageEntityMapper
import com.aleksejeei.amini.data.mapper.RemoteMessageDecoder
import com.aleksejeei.amini.data.remote.api.AminiApi
import com.aleksejeei.amini.data.remote.api.ApiExecutor
import com.aleksejeei.amini.data.remote.api.RetrofitAccessTokenRefresher
import com.aleksejeei.amini.data.repository.AuthRepositoryImpl
import com.aleksejeei.amini.data.repository.ChatRepositoryImpl
import com.aleksejeei.amini.data.repository.MessageRepositoryImpl
import com.aleksejeei.amini.data.repository.RecoveryRepositoryImpl
import com.aleksejeei.amini.data.repository.TrustedKeyStore
import com.aleksejeei.amini.data.repository.UsersRepositoryImpl
import com.aleksejeei.amini.data.sync.RealtimeEventProcessor
import com.aleksejeei.amini.data.sync.SessionSyncCoordinator
import com.aleksejeei.amini.domain.repository.AuthRepository
import com.aleksejeei.amini.domain.repository.ChatRepository
import com.aleksejeei.amini.domain.repository.MessageRepository
import com.aleksejeei.amini.domain.repository.RecoveryRepository
import com.aleksejeei.amini.domain.repository.UsersRepository
import com.aleksejeei.amini.domain.usecase.ApproveKeyChangeUseCase
import com.aleksejeei.amini.domain.usecase.ChangePasswordUseCase
import com.aleksejeei.amini.domain.usecase.ClearServerUseCase
import com.aleksejeei.amini.domain.usecase.DeleteAccountUseCase
import com.aleksejeei.amini.domain.usecase.ComputeDirectChatIdUseCase
import com.aleksejeei.amini.domain.usecase.CreateKeyBackupUseCase
import com.aleksejeei.amini.domain.usecase.CreateGroupUseCase
import com.aleksejeei.amini.domain.usecase.SetChatMutedUseCase
import com.aleksejeei.amini.domain.usecase.RemoveGroupMemberUseCase
import com.aleksejeei.amini.domain.usecase.GetChatUseCase
import com.aleksejeei.amini.domain.usecase.ChangeGroupRoleUseCase
import com.aleksejeei.amini.domain.usecase.AddGroupMemberUseCase
import com.aleksejeei.amini.domain.usecase.DownloadAttachmentUseCase
import com.aleksejeei.amini.domain.usecase.EnsureDeviceKeyUseCase
import com.aleksejeei.amini.domain.usecase.ExportAccountUseCase
import com.aleksejeei.amini.domain.usecase.ListDevicesUseCase
import com.aleksejeei.amini.domain.usecase.ListKeyBackupsUseCase
import com.aleksejeei.amini.domain.usecase.LoadHistoryUseCase
import com.aleksejeei.amini.domain.usecase.LoginUseCase
import com.aleksejeei.amini.domain.usecase.LogoutUseCase
import com.aleksejeei.amini.domain.usecase.MarkReadUseCase
import com.aleksejeei.amini.domain.usecase.ObserveChatsUseCase
import com.aleksejeei.amini.domain.usecase.ObserveMessagesUseCase
import com.aleksejeei.amini.domain.usecase.ObservePendingKeyChangesUseCase
import com.aleksejeei.amini.domain.usecase.ObserveRealtimeStateUseCase
import com.aleksejeei.amini.domain.usecase.PrepareEncryptionUseCase
import com.aleksejeei.amini.domain.usecase.RefreshChatsUseCase
import com.aleksejeei.amini.domain.usecase.RegisterUseCase
import com.aleksejeei.amini.domain.usecase.RenameDeviceUseCase
import com.aleksejeei.amini.domain.usecase.RevokeDeviceUseCase
import com.aleksejeei.amini.domain.usecase.RestoreHistoryUseCase
import com.aleksejeei.amini.domain.usecase.SearchUsersUseCase
import com.aleksejeei.amini.domain.usecase.SendFileMessageUseCase
import com.aleksejeei.amini.domain.usecase.SendTextMessageUseCase
import com.aleksejeei.amini.domain.usecase.SetServerUrlUseCase
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private val localValueCipher = AndroidKeyStoreLocalValueCipher()
    val appLogger by lazy { AppLogger(BuildConfig.DEBUG) }
    val serverConfigStore = ServerConfigStore(appContext)
    private val sessionStore = SessionStore(appContext, localValueCipher)

    private val apiExecutor = ApiExecutor(json)
    private val accessTokenRefresherLazy = lazy { RetrofitAccessTokenRefresher(api, apiExecutor) }
    val sessionManager = SessionManager(sessionStore, accessTokenRefresherLazy)

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .cookieJar(RefreshCookieJar(sessionStore))
            .addInterceptor(DynamicBaseUrlInterceptor(serverConfigStore))
            .addInterceptor(BearerAuthInterceptor(sessionManager))
            .authenticator(TokenAuthenticator(sessionManager))
            .build()
    }

    private val retrofit: Retrofit by lazy {
        Retrofit.Builder()
            .baseUrl("https://amini-placeholder.invalid/")
            .client(okHttpClient)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
    }

    private val api: AminiApi by lazy { retrofit.create(AminiApi::class.java) }

    private val database: AminiDatabase by lazy { AminiDatabase.build(appContext) }
    private val deviceKeyStore = DeviceKeyStore(appContext, localValueCipher)
    private val deviceKeyManager = DeviceKeyManager(deviceKeyStore, localValueCipher)
    private val deviceBindingStore = DeviceBindingStore(appContext)
    private val attachmentStore = AttachmentStore(appContext)
    private val pendingKeyChangeStore = PendingKeyChangeStore(appContext)

    private val remoteMessageDecoder = RemoteMessageDecoder(localValueCipher)
    private val messageMapper = MessageEntityMapper(localValueCipher, json)

    val authRepository: AuthRepository by lazy {
        AuthRepositoryImpl(
            api = api,
            executor = apiExecutor,
            serverConfigStore = serverConfigStore,
            sessionManager = sessionManager,
            deviceBindingStore = deviceBindingStore,
            deviceKeyManager = deviceKeyManager,
        )
    }

    val usersRepository: UsersRepository by lazy {
        UsersRepositoryImpl(
            api = api,
            executor = apiExecutor,
            userDao = database.userDao(),
            sessionManager = sessionManager,
        )
    }

    val chatRepository: ChatRepository by lazy {
        ChatRepositoryImpl(
            api = api,
            executor = apiExecutor,
            chatDao = database.chatDao(),
            messageDao = database.messageDao(),
            userDao = database.userDao(),
            messageMapper = messageMapper,
            sessionManager = sessionManager,
        )
    }


    val recoveryRepository: RecoveryRepository by lazy {
        RecoveryRepositoryImpl(
            api = api,
            executor = apiExecutor,
            sessionManager = sessionManager,
            deviceKeyManager = deviceKeyManager,
            recoveryStateDao = database.recoveryStateDao(),
        )
    }

    val realtimeClient: RealtimeClient by lazy {
        RealtimeClient(
            okHttpClient = okHttpClient,
            sessionManager = sessionManager,
            serverConfigStore = serverConfigStore,
            json = json,
            externalScope = applicationScope,
            reconnectBackoff = ExponentialBackoff(),
            logger = appLogger,
        )
    }

    private val trustedKeyStore by lazy {
        TrustedKeyStore(database.trustedKeyDao(), pendingKeyChangeStore, sessionManager)
    }

    private val messageRepositoryImpl: MessageRepositoryImpl by lazy {
        MessageRepositoryImpl(
            api = api,
            executor = apiExecutor,
            realtimeClient = realtimeClient,
            sessionManager = sessionManager,
            chatRepository = chatRepository,
            deviceKeyManager = deviceKeyManager,
            trustedKeyStore = trustedKeyStore,
            messageDao = database.messageDao(),
            outboxDao = database.outboxDao(),
            syncStateDao = database.syncStateDao(),
            chatDao = database.chatDao(),
            remoteMessageDecoder = remoteMessageDecoder,
            messageMapper = messageMapper,
            localValueCipher = localValueCipher,
            attachmentStore = attachmentStore,
            json = json,
        )
    }

    val messageRepository: MessageRepository
        get() = messageRepositoryImpl

    private val realtimeEventProcessor: RealtimeEventProcessor by lazy {
        RealtimeEventProcessor(
            realtimeClient = realtimeClient,
            messageRepository = messageRepositoryImpl,
            chatRepository = chatRepository,
            usersRepository = usersRepository,
            json = json,
            externalScope = applicationScope,
            logger = appLogger,
        )
    }

    private val sessionSyncCoordinator: SessionSyncCoordinator by lazy {
        SessionSyncCoordinator(
            sessionManager = sessionManager,
            realtimeClient = realtimeClient,
            externalScope = applicationScope,
        )
    }

    val setServerUrlUseCase by lazy { SetServerUrlUseCase(authRepository) }
    val clearServerUseCase by lazy { ClearServerUseCase(authRepository) }
    val registerUseCase by lazy { RegisterUseCase(authRepository) }
    val loginUseCase by lazy { LoginUseCase(authRepository) }
    val logoutUseCase by lazy { LogoutUseCase(authRepository) }
    val changePasswordUseCase by lazy { ChangePasswordUseCase(authRepository) }
    val exportAccountUseCase by lazy { ExportAccountUseCase(authRepository) }
    val deleteAccountUseCase by lazy { DeleteAccountUseCase(authRepository) }
    val ensureDeviceKeyUseCase by lazy { EnsureDeviceKeyUseCase(authRepository) }
    val observeChatsUseCase by lazy { ObserveChatsUseCase(chatRepository) }
    val refreshChatsUseCase by lazy { RefreshChatsUseCase(chatRepository) }
    val searchUsersUseCase by lazy { SearchUsersUseCase(usersRepository) }
    val observeMessagesUseCase by lazy { ObserveMessagesUseCase(messageRepository) }
    val loadHistoryUseCase by lazy { LoadHistoryUseCase(messageRepository) }
    val prepareEncryptionUseCase by lazy { PrepareEncryptionUseCase(messageRepository) }
    val sendTextMessageUseCase by lazy { SendTextMessageUseCase(messageRepository) }
    val sendFileMessageUseCase by lazy { SendFileMessageUseCase(messageRepository) }
    val downloadAttachmentUseCase by lazy { DownloadAttachmentUseCase(messageRepository) }
    val markReadUseCase by lazy { MarkReadUseCase(messageRepository) }
    val getChatUseCase by lazy { GetChatUseCase(chatRepository) }
    val createGroupUseCase by lazy { CreateGroupUseCase(chatRepository) }
    val addGroupMemberUseCase by lazy { AddGroupMemberUseCase(chatRepository) }
    val removeGroupMemberUseCase by lazy { RemoveGroupMemberUseCase(chatRepository) }
    val changeGroupRoleUseCase by lazy { ChangeGroupRoleUseCase(chatRepository) }
    val setChatMutedUseCase by lazy { SetChatMutedUseCase(chatRepository) }
    val listDevicesUseCase by lazy { ListDevicesUseCase(usersRepository) }
    val renameDeviceUseCase by lazy { RenameDeviceUseCase(usersRepository) }
    val revokeDeviceUseCase by lazy { RevokeDeviceUseCase(usersRepository) }
    val computeDirectChatIdUseCase by lazy { ComputeDirectChatIdUseCase(messageRepository) }
    val observeRealtimeStateUseCase by lazy { ObserveRealtimeStateUseCase(messageRepository) }
    val createKeyBackupUseCase by lazy { CreateKeyBackupUseCase(recoveryRepository) }
    val listKeyBackupsUseCase by lazy { ListKeyBackupsUseCase(recoveryRepository) }
    val restoreHistoryUseCase by lazy { RestoreHistoryUseCase(recoveryRepository, messageRepository) }
    val observePendingKeyChangesUseCase by lazy { ObservePendingKeyChangesUseCase(trustedKeyStore) }
    val approveKeyChangeUseCase by lazy { ApproveKeyChangeUseCase(trustedKeyStore) }

    fun startBackgroundSynchronization() {
        realtimeEventProcessor.start()
        sessionSyncCoordinator.start()
    }
}
