package com.aleksejeei.amini.presentation.groups

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aleksejeei.amini.di.AppContainer
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.model.Chat
import com.aleksejeei.amini.domain.model.ChatMember
import com.aleksejeei.amini.domain.model.User
import com.aleksejeei.amini.domain.usecase.AddGroupMemberUseCase
import com.aleksejeei.amini.domain.usecase.ChangeGroupRoleUseCase
import com.aleksejeei.amini.domain.usecase.GetChatUseCase
import com.aleksejeei.amini.domain.usecase.RemoveGroupMemberUseCase
import com.aleksejeei.amini.domain.usecase.SearchUsersUseCase
import com.aleksejeei.amini.domain.usecase.SetChatMutedUseCase
import com.aleksejeei.amini.presentation.components.ErrorBanner
import com.aleksejeei.amini.presentation.components.LoadingBlock
import com.aleksejeei.amini.presentation.components.userMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GroupDetailsUiState(
    val chat: Chat? = null,
    val usernames: Map<String, String> = emptyMap(),
    val loading: Boolean = true,
    val actionInProgress: Boolean = false,
    val searching: Boolean = false,
    val searchResults: List<User> = emptyList(),
    val error: String? = null,
    val info: String? = null,
)

class GroupDetailsViewModel(
    private val chatId: String,
    private val currentUserId: String,
    private val getChatUseCase: GetChatUseCase,
    private val searchUsersUseCase: SearchUsersUseCase,
    private val addGroupMemberUseCase: AddGroupMemberUseCase,
    private val removeGroupMemberUseCase: RemoveGroupMemberUseCase,
    private val changeGroupRoleUseCase: ChangeGroupRoleUseCase,
    private val setChatMutedUseCase: SetChatMutedUseCase,
) : ViewModel() {
    private val mutableState = MutableStateFlow(GroupDetailsUiState())
    val state = mutableState.asStateFlow()

    init {
        load()
    }

    fun load() {
        mutableState.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            when (val result = getChatUseCase(chatId)) {
                is AppResult.Success -> {
                    val directory = searchUsersUseCase("")
                    mutableState.update {
                        it.copy(
                            chat = result.value,
                            usernames = directory.getOrNull()?.associate { user -> user.id to user.username }.orEmpty(),
                            loading = false,
                        )
                    }
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(loading = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun search(query: String) {
        if (query.isBlank() || mutableState.value.searching) return
        mutableState.update { it.copy(searching = true, error = null, info = null) }
        viewModelScope.launch {
            when (val result = searchUsersUseCase(query)) {
                is AppResult.Success -> mutableState.update {
                    it.copy(
                        searching = false,
                        searchResults = result.value.filter { user -> user.id != currentUserId },
                        usernames = it.usernames + result.value.associate { user -> user.id to user.username },
                    )
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(searching = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun addMember(userId: String) = performAction("Участник добавлен") {
        addGroupMemberUseCase(chatId, userId)
    }

    fun removeMember(userId: String) = performAction("Участник исключён") {
        removeGroupMemberUseCase(chatId, userId)
    }

    fun toggleAdmin(member: ChatMember) {
        val newRole = if (member.role == "admin") "member" else "admin"
        performAction(if (newRole == "admin") "Администратор назначен" else "Права администратора сняты") {
            changeGroupRoleUseCase(chatId, member.userId, newRole)
        }
    }

    fun setMuted(muted: Boolean) {
        if (mutableState.value.actionInProgress) return
        mutableState.update { it.copy(actionInProgress = true, error = null, info = null) }
        viewModelScope.launch {
            when (val result = setChatMutedUseCase(chatId, muted)) {
                is AppResult.Success -> mutableState.update {
                    it.copy(
                        actionInProgress = false,
                        chat = it.chat?.copy(notificationsMuted = muted),
                        info = if (muted) "Уведомления отключены" else "Уведомления включены",
                    )
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(actionInProgress = false, error = result.error.userMessage())
                }
            }
        }
    }

    private fun performAction(
        successInfo: String,
        block: suspend () -> AppResult<Unit>,
    ) {
        if (mutableState.value.actionInProgress) return
        mutableState.update { it.copy(actionInProgress = true, error = null, info = null) }
        viewModelScope.launch {
            when (val result = block()) {
                is AppResult.Success -> {
                    when (val chatResult = getChatUseCase(chatId)) {
                        is AppResult.Success -> mutableState.update {
                            it.copy(chat = chatResult.value, actionInProgress = false, info = successInfo)
                        }
                        is AppResult.Failure -> mutableState.update {
                            it.copy(actionInProgress = false, error = chatResult.error.userMessage())
                        }
                    }
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(actionInProgress = false, error = result.error.userMessage())
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupDetailsScreen(
    container: AppContainer,
    chatId: String,
    title: String,
    currentUserId: String,
    onBack: () -> Unit,
) {
    val viewModel: GroupDetailsViewModel = viewModel(
        key = "group-details-$chatId",
        factory = viewModelFactory {
            initializer {
                GroupDetailsViewModel(
                    chatId = chatId,
                    currentUserId = currentUserId,
                    getChatUseCase = container.getChatUseCase,
                    searchUsersUseCase = container.searchUsersUseCase,
                    addGroupMemberUseCase = container.addGroupMemberUseCase,
                    removeGroupMemberUseCase = container.removeGroupMemberUseCase,
                    changeGroupRoleUseCase = container.changeGroupRoleUseCase,
                    setChatMutedUseCase = container.setChatMutedUseCase,
                )
            }
        },
    )
    val state by viewModel.state.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var removeCandidate by remember { mutableStateOf<ChatMember?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
            )
        },
    ) { padding ->
        val chat = state.chat
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            item {
                state.error?.let { ErrorBanner(it, modifier = Modifier.padding(bottom = 8.dp)) }
                state.info?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
            }
            if (state.loading && chat == null) {
                item { LoadingBlock("Загрузка группы…") }
            } else if (chat != null) {
                val ownMember = chat.members.firstOrNull { it.userId == currentUserId }
                val isOwner = ownMember?.role == "owner"
                val canManage = ownMember?.role == "owner" || ownMember?.role == "admin"
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Group, contentDescription = null)
                                Text(
                                    chat.title ?: "Группа",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                            Text(
                                "Участников: ${chat.members.size} • ваша роль: ${roleText(ownMember?.role)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            ) {
                                Text("Отключить уведомления", modifier = Modifier.weight(1f))
                                Switch(
                                    checked = chat.notificationsMuted,
                                    onCheckedChange = viewModel::setMuted,
                                    enabled = !state.actionInProgress,
                                )
                            }
                        }
                    }
                }
                item {
                    Text("Добавить участника", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Имя пользователя") },
                            singleLine = true,
                            enabled = canManage && !state.actionInProgress,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { viewModel.search(query) },
                            enabled = canManage && query.isNotBlank() && !state.searching && !state.actionInProgress,
                        ) {
                            Icon(Icons.Default.Search, contentDescription = "Найти")
                        }
                    }
                    if (!canManage) {
                        Text(
                            "Изменять состав могут владелец и администраторы группы.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                val memberIds = chat.members.map { it.userId }.toSet()
                items(
                    state.searchResults.filter { it.id !in memberIds },
                    key = { "candidate-${it.id}" },
                ) { user ->
                    ListItem(
                        headlineContent = { Text(user.username) },
                        supportingContent = { Text(if (user.online) "онлайн" else "не в сети") },
                        trailingContent = {
                            IconButton(
                                onClick = { viewModel.addMember(user.id) },
                                enabled = canManage && !state.actionInProgress,
                            ) {
                                Icon(Icons.Default.PersonAdd, contentDescription = "Добавить участника")
                            }
                        },
                        modifier = Modifier.clickable(enabled = canManage && !state.actionInProgress) {
                            viewModel.addMember(user.id)
                        },
                    )
                    HorizontalDivider()
                }
                item {
                    Text("Участники", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
                }
                items(chat.members.sortedWith(compareBy<ChatMember> { it.role != "owner" }.thenBy { it.role }.thenBy { it.userId }), key = { it.userId }) { member ->
                    MemberRow(
                        member = member,
                        username = state.usernames[member.userId],
                        isCurrentUser = member.userId == currentUserId,
                        canManage = canManage,
                        canChangeRole = isOwner,
                        actionInProgress = state.actionInProgress,
                        onToggleRole = { viewModel.toggleAdmin(member) },
                        onRemove = { removeCandidate = member },
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    removeCandidate?.let { member ->
        AlertDialog(
            onDismissRequest = { removeCandidate = null },
            title = { Text("Исключить участника?") },
            text = {
                Text(
                    "«${state.usernames[member.userId] ?: member.userId.take(8)}» потеряет доступ к чату и не будет получать новые конверты сообщений. Уже скачанные копии не удаляются.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.removeMember(member.userId)
                        removeCandidate = null
                    },
                    enabled = !state.actionInProgress,
                ) {
                    Text("Исключить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { removeCandidate = null }) {
                    Text("Отмена")
                }
            },
        )
    }
}

@Composable
private fun MemberRow(
    member: ChatMember,
    username: String?,
    isCurrentUser: Boolean,
    canManage: Boolean,
    canChangeRole: Boolean,
    actionInProgress: Boolean,
    onToggleRole: () -> Unit,
    onRemove: () -> Unit,
) {
    val isOwnerMember = member.role == "owner"
    ListItem(
        headlineContent = {
            Text((username ?: member.userId.take(8)) + if (isCurrentUser) " — вы" else "")
        },
        supportingContent = {
            Column {
                Text(roleText(member.role), style = MaterialTheme.typography.bodySmall)
                Text(
                    member.userId,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        trailingContent = {
            if (!isOwnerMember && canManage && !isCurrentUser) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (canChangeRole) {
                        TextButton(onClick = onToggleRole, enabled = !actionInProgress) {
                            Text(if (member.role == "admin") "Снять админа" else "Сделать админом")
                        }
                    }
                    IconButton(onClick = onRemove, enabled = !actionInProgress) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Исключить участника",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
    )
}

private fun roleText(role: String?): String = when (role) {
    "owner" -> "владелец"
    "admin" -> "администратор"
    "member" -> "участник"
    else -> role ?: "неизвестно"
}
