package com.aleksejeei.amini.presentation.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aleksejeei.amini.di.AppContainer
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.model.ChatListItem
import com.aleksejeei.amini.domain.model.ChatType
import com.aleksejeei.amini.domain.model.RealtimeConnectionState
import com.aleksejeei.amini.domain.usecase.EnsureDeviceKeyUseCase
import com.aleksejeei.amini.domain.usecase.ObserveChatsUseCase
import com.aleksejeei.amini.domain.usecase.ObserveRealtimeStateUseCase
import com.aleksejeei.amini.domain.usecase.RefreshChatsUseCase
import com.aleksejeei.amini.presentation.components.ChatAvatar
import com.aleksejeei.amini.presentation.components.ConnectionChip
import com.aleksejeei.amini.presentation.components.EmptyBlock
import com.aleksejeei.amini.presentation.components.ErrorBanner
import com.aleksejeei.amini.presentation.components.LoadingBlock
import com.aleksejeei.amini.presentation.components.formatChatTime
import com.aleksejeei.amini.presentation.components.userMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val refreshing: Boolean = false,
    val error: String? = null,
    val keyError: String? = null,
    val deviceReady: Boolean = false,
)

class HomeViewModel(
    observeChatsUseCase: ObserveChatsUseCase,
    observeRealtimeStateUseCase: ObserveRealtimeStateUseCase,
    private val refreshChatsUseCase: RefreshChatsUseCase,
    private val ensureDeviceKeyUseCase: EnsureDeviceKeyUseCase,
) : ViewModel() {
    val chats = observeChatsUseCase().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )
    val realtimeState = observeRealtimeStateUseCase()

    private val mutableState = MutableStateFlow(HomeUiState())
    val state = mutableState.asStateFlow()

    init {
        refreshAll()
    }

    fun refreshAll() {
        if (mutableState.value.refreshing) return
        mutableState.update { it.copy(refreshing = true, error = null) }
        viewModelScope.launch {
            val keyResult = ensureDeviceKeyUseCase()
            mutableState.update {
                when (keyResult) {
                    is AppResult.Success -> it.copy(deviceReady = true, keyError = null)
                    is AppResult.Failure -> it.copy(deviceReady = false, keyError = keyResult.error.userMessage())
                }
            }
            when (val result = refreshChatsUseCase()) {
                is AppResult.Success -> mutableState.update { it.copy(refreshing = false, error = null) }
                is AppResult.Failure -> mutableState.update {
                    it.copy(refreshing = false, error = result.error.userMessage())
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    container: AppContainer,
    onOpenChat: (chatId: String, recipientId: String?, title: String, isGroup: Boolean) -> Unit,
    onOpenUserSearch: () -> Unit,
    onCreateGroup: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val viewModel: HomeViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                HomeViewModel(
                    observeChatsUseCase = container.observeChatsUseCase,
                    observeRealtimeStateUseCase = container.observeRealtimeStateUseCase,
                    refreshChatsUseCase = container.refreshChatsUseCase,
                    ensureDeviceKeyUseCase = container.ensureDeviceKeyUseCase,
                )
            }
        },
    )
    val chats by viewModel.chats.collectAsState()
    val state by viewModel.state.collectAsState()
    val connection by viewModel.realtimeState.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Amini", fontWeight = FontWeight.Bold)
                        ConnectionChip(connection)
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refreshAll) {
                        Icon(Icons.Default.Refresh, contentDescription = "Обновить")
                    }
                    IconButton(onClick = onCreateGroup) {
                        Icon(Icons.Default.GroupAdd, contentDescription = "Создать группу")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Настройки")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onOpenUserSearch) {
                Icon(Icons.Default.PersonAdd, contentDescription = "Новый чат")
            }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            state.keyError?.let { ErrorBanner(it, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
            state.error?.let { ErrorBanner(it, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
            if (state.refreshing && chats.isEmpty()) {
                LoadingBlock("Загрузка чатов…")
            } else if (chats.isEmpty()) {
                EmptyBlock(
                    title = "Пока нет чатов",
                    body = "Найдите пользователя и отправьте первое сквозное зашифрованное сообщение.",
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(chats, key = { it.chat.id }) { item ->
                        ChatRow(
                            item = item,
                            onClick = {
                                onOpenChat(item.chat.id, item.otherUser?.id, item.displayTitle, item.chat.type == ChatType.GROUP)
                            },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatRow(item: ChatListItem, onClick: () -> Unit) {
    ListItem(
        leadingContent = {
            ChatAvatar(title = item.displayTitle, type = item.chat.type)
        },
        headlineContent = {
            Text(item.displayTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            Text(
                item.lastMessagePreview ?: "Нет сообщений",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End) {
                Text(formatChatTime(item.lastMessageAt), style = MaterialTheme.typography.labelSmall)
                if (item.chat.unreadCount > 0) {
                    Badge(modifier = Modifier.padding(top = 4.dp)) {
                        Text(item.chat.unreadCount.toString())
                    }
                }
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
