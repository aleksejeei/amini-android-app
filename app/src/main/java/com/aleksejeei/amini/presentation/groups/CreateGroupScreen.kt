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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aleksejeei.amini.di.AppContainer
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.model.User
import com.aleksejeei.amini.domain.usecase.CreateGroupUseCase
import com.aleksejeei.amini.domain.usecase.SearchUsersUseCase
import com.aleksejeei.amini.presentation.components.ErrorBanner
import com.aleksejeei.amini.presentation.components.userMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CreateGroupUiState(
    val results: List<User> = emptyList(),
    val selectedUserIds: Set<String> = emptySet(),
    val loadingUsers: Boolean = false,
    val creating: Boolean = false,
    val error: String? = null,
    val createdChatId: String? = null,
)

class CreateGroupViewModel(
    private val searchUsersUseCase: SearchUsersUseCase,
    private val createGroupUseCase: CreateGroupUseCase,
) : ViewModel() {
    private val mutableState = MutableStateFlow(CreateGroupUiState())
    val state = mutableState.asStateFlow()

    fun search(query: String) {
        mutableState.update { it.copy(loadingUsers = true, error = null) }
        viewModelScope.launch {
            when (val result = searchUsersUseCase(query)) {
                is AppResult.Success -> mutableState.update { it.copy(results = result.value, loadingUsers = false) }
                is AppResult.Failure -> mutableState.update {
                    it.copy(loadingUsers = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun toggle(userId: String) {
        mutableState.update { state ->
            val updated = if (userId in state.selectedUserIds) {
                state.selectedUserIds - userId
            } else if (state.selectedUserIds.size < 49) {
                state.selectedUserIds + userId
            } else {
                state.selectedUserIds
            }
            state.copy(selectedUserIds = updated)
        }
    }

    fun create(name: String) {
        if (mutableState.value.creating) return
        mutableState.update { it.copy(creating = true, error = null) }
        viewModelScope.launch {
            val result = createGroupUseCase(name, mutableState.value.selectedUserIds.toList())
            mutableState.update {
                when (result) {
                    is AppResult.Success -> it.copy(creating = false, createdChatId = result.value)
                    is AppResult.Failure -> it.copy(creating = false, error = result.error.userMessage())
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateGroupScreen(
    container: AppContainer,
    currentUserId: String,
    onBack: () -> Unit,
    onCreated: (chatId: String, title: String) -> Unit,
) {
    val viewModel: CreateGroupViewModel = viewModel(
        factory = viewModelFactory {
            initializer { CreateGroupViewModel(container.searchUsersUseCase, container.createGroupUseCase) }
        },
    )
    val state by viewModel.state.collectAsState()
    var name by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(state.createdChatId) {
        val chatId = state.createdChatId
        if (chatId != null) onCreated(chatId, name.trim())
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Новая группа") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Название группы") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 12.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Поиск участников") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { viewModel.search(query) },
                    enabled = !state.loadingUsers,
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Icon(Icons.Default.Search, contentDescription = "Поиск")
                }
            }
            Text(
                "Выбрано: ${state.selectedUserIds.size} из 49",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            state.error?.let { ErrorBanner(it, modifier = Modifier.padding(bottom = 8.dp)) }
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(state.results.filter { it.id != currentUserId }, key = { it.id }) { user ->
                    val selected = user.id in state.selectedUserIds
                    ListItem(
                        headlineContent = { Text(user.username) },
                        supportingContent = { Text(if (user.online) "онлайн" else "не в сети") },
                        trailingContent = {
                            if (selected) Icon(Icons.Default.Check, contentDescription = "Выбран")
                        },
                        modifier = Modifier.clickable { viewModel.toggle(user.id) },
                    )
                    HorizontalDivider()
                }
            }
            Button(
                onClick = { viewModel.create(name) },
                enabled = !state.creating && name.isNotBlank(),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            ) {
                Text(if (state.creating) "Создание…" else "Создать группу")
            }
        }
    }
}
