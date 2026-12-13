package com.aleksejeei.amini.presentation.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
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
import com.aleksejeei.amini.domain.model.User
import com.aleksejeei.amini.domain.usecase.ComputeDirectChatIdUseCase
import com.aleksejeei.amini.domain.usecase.EnsureDeviceKeyUseCase
import com.aleksejeei.amini.domain.usecase.ObserveChatsUseCase
import com.aleksejeei.amini.domain.usecase.ObserveRealtimeStateUseCase
import com.aleksejeei.amini.domain.usecase.RefreshChatsUseCase
import com.aleksejeei.amini.domain.usecase.SearchUsersUseCase
import com.aleksejeei.amini.presentation.components.AminiDropdownMenu
import com.aleksejeei.amini.presentation.components.AminiDropdownMenuItem
import com.aleksejeei.amini.presentation.components.ChatAvatar
import com.aleksejeei.amini.presentation.components.ConnectionStatus
import com.aleksejeei.amini.presentation.components.EmptyBlock
import com.aleksejeei.amini.presentation.components.ErrorBanner
import com.aleksejeei.amini.presentation.components.LoadingBlock
import com.aleksejeei.amini.presentation.components.MainBottomNavigation
import com.aleksejeei.amini.presentation.components.MainTab
import com.aleksejeei.amini.presentation.components.formatChatTime
import com.aleksejeei.amini.presentation.components.userMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    val searchQuery: String = "",
    val userSearchResults: List<User> = emptyList(),
    val userSearchLoading: Boolean = false,
    val userSearchError: String? = null,
    val userSearchPerformed: Boolean = false,
)

class HomeViewModel(
    observeChatsUseCase: ObserveChatsUseCase,
    observeRealtimeStateUseCase: ObserveRealtimeStateUseCase,
    private val refreshChatsUseCase: RefreshChatsUseCase,
    private val ensureDeviceKeyUseCase: EnsureDeviceKeyUseCase,
    private val searchUsersUseCase: SearchUsersUseCase,
    private val computeDirectChatIdUseCase: ComputeDirectChatIdUseCase,
    private val currentUserId: String,
) : ViewModel() {
    val chats = observeChatsUseCase().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )
    val realtimeState = observeRealtimeStateUseCase()

    private val mutableState = MutableStateFlow(HomeUiState())
    val state = mutableState.asStateFlow()
    private var userSearchJob: Job? = null

    init {
        refreshAll()
    }

    fun updateSearchQuery(query: String) {
        userSearchJob?.cancel()
        val normalizedQuery = query.trim()
        mutableState.update {
            it.copy(
                searchQuery = query,
                userSearchResults = emptyList(),
                userSearchError = null,
                userSearchPerformed = false,
                userSearchLoading = normalizedQuery.isNotEmpty(),
            )
        }
        if (normalizedQuery.isEmpty()) return
        userSearchJob = viewModelScope.launch {
            delay(350)
            when (val result = searchUsersUseCase(normalizedQuery)) {
                is AppResult.Success -> mutableState.update {
                    it.copy(
                        userSearchResults = result.value.filter { user -> user.id != currentUserId },
                        userSearchLoading = false,
                        userSearchPerformed = true,
                    )
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(
                        userSearchLoading = false,
                        userSearchError = result.error.userMessage(),
                        userSearchPerformed = true,
                    )
                }
            }
        }
    }

    fun directChatIdFor(userId: String): String = computeDirectChatIdUseCase(currentUserId, userId)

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
    currentUserId: String,
    onOpenChat: (chatId: String, recipientId: String?, title: String, isGroup: Boolean) -> Unit,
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
                    searchUsersUseCase = container.searchUsersUseCase,
                    computeDirectChatIdUseCase = container.computeDirectChatIdUseCase,
                    currentUserId = currentUserId,
                )
            }
        },
    )
    val chats by viewModel.chats.collectAsState()
    val state by viewModel.state.collectAsState()
    val connection by viewModel.realtimeState.collectAsState()
    var actionsMenuExpanded by remember { mutableStateOf(false) }
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    BackHandler(enabled = state.searchQuery.isNotBlank()) {
        viewModel.updateSearchQuery("")
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Чаты", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        ConnectionStatus(connection)
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            searchFocusRequester.requestFocus()
                            keyboardController?.show()
                        },
                    ) {
                        Icon(Icons.Default.Search, contentDescription = "Поиск чатов и пользователей")
                    }
                    IconButton(onClick = { actionsMenuExpanded = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Действия")
                    }
                    AminiDropdownMenu(
                        expanded = actionsMenuExpanded,
                        onDismissRequest = { actionsMenuExpanded = false },
                    ) {
                        AminiDropdownMenuItem(
                            text = "Создать группу",
                            icon = Icons.Default.GroupAdd,
                            onClick = {
                                actionsMenuExpanded = false
                                onCreateGroup()
                            },
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            MainBottomNavigation(
                selectedTab = MainTab.CHATS,
                onChatsClick = {},
                onSettingsClick = onOpenSettings,
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            state.keyError?.let { ErrorBanner(it, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
            state.error?.let { ErrorBanner(it, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
            HomeSearchField(
                value = state.searchQuery,
                onValueChange = viewModel::updateSearchQuery,
                onClear = { viewModel.updateSearchQuery("") },
                focusRequester = searchFocusRequester,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )

            val normalizedQuery = state.searchQuery.trim()
            val filteredChats = if (normalizedQuery.isBlank()) {
                chats
            } else {
                chats.filter { item ->
                    item.displayTitle.contains(normalizedQuery, ignoreCase = true) ||
                        item.otherUser?.username?.contains(normalizedQuery, ignoreCase = true) == true ||
                        item.lastMessagePreview?.contains(normalizedQuery, ignoreCase = true) == true
                }
            }
            val chatUserIds = filteredChats.mapNotNull { it.otherUser?.id }.toSet()
            val directoryUsers = state.userSearchResults.filter { it.id !in chatUserIds }

            if (state.refreshing && chats.isEmpty()) {
                LoadingBlock("Загрузка чатов…")
            } else if (normalizedQuery.isEmpty() && chats.isEmpty()) {
                ChatsEmptyState(modifier = Modifier.weight(1f))
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    if (normalizedQuery.isNotEmpty() && filteredChats.isNotEmpty()) {
                        item { SearchSectionHeader("Чаты") }
                    }
                    items(filteredChats, key = { "chat:${it.chat.id}" }) { item ->
                        ChatRow(
                            item = item,
                            onClick = {
                                onOpenChat(item.chat.id, item.otherUser?.id, item.displayTitle, item.chat.type == ChatType.GROUP)
                            },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                    }

                    if (normalizedQuery.isNotEmpty()) {
                        state.userSearchError?.let { error ->
                            item {
                                ErrorBanner(
                                    error,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                        }
                        if (state.userSearchLoading) {
                            item { LoadingBlock("Поиск пользователей…") }
                        }
                        if (directoryUsers.isNotEmpty()) {
                            item { SearchSectionHeader("Пользователи") }
                            items(directoryUsers, key = { "user:${it.id}" }) { user ->
                                UserResultRow(
                                    user = user,
                                    onClick = {
                                        onOpenChat(
                                            viewModel.directChatIdFor(user.id),
                                            user.id,
                                            user.username,
                                            false,
                                        )
                                    },
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                            }
                        }
                        if (!state.userSearchLoading &&
                            state.userSearchPerformed &&
                            state.userSearchError == null &&
                            filteredChats.isEmpty() &&
                            directoryUsers.isEmpty()
                        ) {
                            item {
                                EmptyBlock(
                                    title = "Ничего не найдено",
                                    body = "Попробуйте изменить поисковый запрос.",
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onClear: () -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.focusRequester(focusRequester),
        placeholder = { Text("Поиск чатов и пользователей") },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = if (value.isNotEmpty()) {
            {
                IconButton(onClick = onClear) {
                    Icon(Icons.Default.Close, contentDescription = "Очистить поиск")
                }
            }
        } else {
            null
        },
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        colors = TextFieldDefaults.colors(
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            cursorColor = MaterialTheme.colorScheme.primary,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            focusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unfocusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
    )
}

@Composable
private fun SearchSectionHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 6.dp),
    )
}

@Composable
private fun UserResultRow(user: User, onClick: () -> Unit) {
    ListItem(
        leadingContent = {
            ChatAvatar(title = user.username, type = ChatType.DIRECT)
        },
        headlineContent = {
            Text(user.username, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            Text(
                if (user.online) "онлайн" else "не в сети",
                color = if (user.online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun ChatsEmptyState(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier.size(220.dp).background(
                    Brush.radialGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.06f),
                            Color.Transparent,
                        ),
                    ),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier.size(96.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Chat,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(42.dp),
                    )
                }
            }
            Text(
                "Пока нет чатов",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 20.dp),
            )
            Text(
                "Найдите пользователя и отправьте первое сквозное зашифрованное сообщение.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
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
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}
