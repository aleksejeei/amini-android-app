package com.aleksejeei.amini.presentation.server

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aleksejeei.amini.di.AppContainer
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.usecase.SetServerUrlUseCase
import com.aleksejeei.amini.presentation.components.userMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ServerUrlUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val saved: Boolean = false,
)

class ServerUrlViewModel(
    private val setServerUrlUseCase: SetServerUrlUseCase,
) : ViewModel() {
    private val mutableState = MutableStateFlow(ServerUrlUiState())
    val state = mutableState.asStateFlow()

    fun save(url: String) {
        if (mutableState.value.loading) return
        mutableState.update { it.copy(loading = true, error = null, saved = false) }
        viewModelScope.launch {
            when (val result = setServerUrlUseCase(url)) {
                is AppResult.Success -> mutableState.update {
                    it.copy(loading = false, error = null, saved = true)
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(loading = false, error = result.error.userMessage(), saved = false)
                }
            }
        }
    }

    fun consumeSaved() {
        mutableState.update { it.copy(saved = false) }
    }

    fun clearFeedback() {
        mutableState.update { it.copy(error = null, saved = false) }
    }
}

@Composable
fun ServerUrlDialog(
    container: AppContainer,
    url: String,
    onUrlChange: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val viewModel: ServerUrlViewModel = viewModel(
        key = "server-url-editor",
        factory = viewModelFactory {
            initializer { ServerUrlViewModel(container.setServerUrlUseCase) }
        },
    )
    val state by viewModel.state.collectAsState()
    val dismissIfIdle: () -> Unit = {
        if (!state.loading) {
            viewModel.clearFeedback()
            onDismiss()
        }
    }

    LaunchedEffect(state.saved) {
        if (state.saved) {
            viewModel.consumeSaved()
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = dismissIfIdle,
        title = { Text("Сервер API") },
        text = {
            Column {
                Text(
                    "Укажите корневой HTTPS-адрес backend-сервера. Путь и токен вводить не нужно.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = onUrlChange,
                    label = { Text("Адрес сервера") },
                    singleLine = true,
                    enabled = !state.loading,
                    isError = state.error != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                )
                state.error?.let { error ->
                    Text(
                        error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { viewModel.save(url) },
                enabled = !state.loading && url.isNotBlank(),
            ) {
                Text(if (state.loading) "Сохранение…" else "Сохранить")
            }
        },
        dismissButton = {
            TextButton(
                onClick = dismissIfIdle,
                enabled = !state.loading,
            ) {
                Text("Отмена")
            }
        },
    )
}
