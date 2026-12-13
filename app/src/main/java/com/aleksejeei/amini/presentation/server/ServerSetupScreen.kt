package com.aleksejeei.amini.presentation.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.aleksejeei.amini.presentation.components.ErrorBanner
import com.aleksejeei.amini.presentation.components.userMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ServerSetupUiState(
    val loading: Boolean = false,
    val error: String? = null,
)

class ServerSetupViewModel(
    private val setServerUrlUseCase: SetServerUrlUseCase,
) : ViewModel() {
    private val mutableState = MutableStateFlow(ServerSetupUiState())
    val state = mutableState.asStateFlow()

    fun save(url: String) {
        if (mutableState.value.loading) return
        mutableState.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            when (val result = setServerUrlUseCase(url)) {
                is AppResult.Success -> mutableState.update { it.copy(loading = false) }
                is AppResult.Failure -> mutableState.update {
                    it.copy(loading = false, error = result.error.userMessage())
                }
            }
        }
    }
}

@Composable
fun ServerSetupScreen(container: AppContainer) {
    val viewModel: ServerSetupViewModel = viewModel(
        factory = viewModelFactory {
            initializer { ServerSetupViewModel(container.setServerUrlUseCase) }
        },
    )
    val state by viewModel.state.collectAsState()
    var url by rememberSaveable { mutableStateOf("") }

    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Amini", style = MaterialTheme.typography.displaySmall)
            Text(
                "Укажите корневой HTTPS-адрес backend-сервера. Путь и токен вводить не нужно.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
            )
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("https://chat.example.com") },
                singleLine = true,
                enabled = !state.loading,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            state.error?.let { error ->
                ErrorBanner(error, modifier = Modifier.padding(top = 16.dp))
            }
            Button(
                onClick = { viewModel.save(url) },
                enabled = !state.loading && url.isNotBlank(),
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
            ) {
                Text(if (state.loading) "Проверка…" else "Продолжить")
            }
        }
    }
}
