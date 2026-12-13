package com.aleksejeei.amini.presentation.users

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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.aleksejeei.amini.domain.usecase.SearchUsersUseCase
import com.aleksejeei.amini.presentation.components.EmptyBlock
import com.aleksejeei.amini.presentation.components.ErrorBanner
import com.aleksejeei.amini.presentation.components.LoadingBlock
import com.aleksejeei.amini.presentation.components.userMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UserSearchUiState(
    val results: List<User> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val searched: Boolean = false,
)

class UserSearchViewModel(
    private val searchUsersUseCase: SearchUsersUseCase,
) : ViewModel() {
    private val mutableState = MutableStateFlow(UserSearchUiState())
    val state = mutableState.asStateFlow()

    fun search(query: String) {
        if (mutableState.value.loading) return
        mutableState.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            when (val result = searchUsersUseCase(query)) {
                is AppResult.Success -> mutableState.update {
                    it.copy(results = result.value, loading = false, searched = true)
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(loading = false, error = result.error.userMessage(), searched = true)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserSearchScreen(
    container: AppContainer,
    currentUserId: String,
    onBack: () -> Unit,
    onOpenUser: (User) -> Unit,
) {
    val viewModel: UserSearchViewModel = viewModel(
        factory = viewModelFactory {
            initializer { UserSearchViewModel(container.searchUsersUseCase) }
        },
    )
    val state by viewModel.state.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Найти пользователя") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Имя пользователя") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { viewModel.search(query) },
                    enabled = !state.loading,
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Icon(Icons.Default.Search, contentDescription = "Поиск")
                }
            }
            state.error?.let { ErrorBanner(it, modifier = Modifier.padding(top = 12.dp)) }
            if (state.loading) {
                LoadingBlock("Поиск…")
            } else if (state.searched && state.results.none { it.id != currentUserId }) {
                EmptyBlock("Пользователи не найдены", "Проверьте имя или попробуйте другой префикс.")
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize().padding(top = 8.dp)) {
                    items(state.results.filter { it.id != currentUserId }, key = { it.id }) { user ->
                        ListItem(
                            headlineContent = { Text(user.username) },
                            supportingContent = {
                                Text(
                                    if (user.online) "онлайн" else "не в сети",
                                    color = if (user.online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            modifier = Modifier.clickable { onOpenUser(user) },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
