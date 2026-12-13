package com.aleksejeei.amini.presentation.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aleksejeei.amini.di.AppContainer
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.usecase.LoginUseCase
import com.aleksejeei.amini.domain.usecase.RegisterUseCase
import com.aleksejeei.amini.presentation.components.ErrorBanner
import com.aleksejeei.amini.presentation.components.userMessage
import com.aleksejeei.amini.presentation.server.ServerUrlDialog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AuthMode {
    LOGIN,
    REGISTER,
}

data class AuthUiState(
    val mode: AuthMode = AuthMode.LOGIN,
    val loading: Boolean = false,
    val error: String? = null,
    val info: String? = null,
)

class AuthViewModel(
    private val loginUseCase: LoginUseCase,
    private val registerUseCase: RegisterUseCase,
) : ViewModel() {
    private val mutableState = MutableStateFlow(AuthUiState())
    val state = mutableState.asStateFlow()

    fun setMode(mode: AuthMode) {
        mutableState.update { it.copy(mode = mode, error = null, info = null) }
    }

    fun login(username: String, password: String, deviceName: String) {
        if (mutableState.value.loading) return
        mutableState.update { it.copy(loading = true, error = null, info = null) }
        viewModelScope.launch {
            val result = loginUseCase(username, password, deviceName)
            mutableState.update {
                when (result) {
                    is AppResult.Success -> it.copy(loading = false)
                    is AppResult.Failure -> it.copy(loading = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun register(username: String, password: String) {
        if (mutableState.value.loading) return
        mutableState.update { it.copy(loading = true, error = null, info = null) }
        viewModelScope.launch {
            val result = registerUseCase(username, password)
            mutableState.update {
                when (result) {
                    is AppResult.Success -> it.copy(
                        mode = AuthMode.LOGIN,
                        loading = false,
                        info = "Аккаунт создан. Теперь войдите с тем же паролем.",
                    )
                    is AppResult.Failure -> it.copy(loading = false, error = result.error.userMessage())
                }
            }
        }
    }
}

@Composable
fun AuthScreen(container: AppContainer, serverUrl: String) {
    val viewModel: AuthViewModel = viewModel(
        factory = viewModelFactory {
            initializer { AuthViewModel(container.loginUseCase, container.registerUseCase) }
        },
    )
    val state by viewModel.state.collectAsState()
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var deviceName by rememberSaveable { mutableStateOf("Android") }
    var showServerDialog by rememberSaveable { mutableStateOf(false) }
    var serverInput by rememberSaveable { mutableStateOf(serverUrl) }

    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Amini", style = MaterialTheme.typography.displaySmall)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 24.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Сервер",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            serverUrl,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(
                        onClick = {
                            serverInput = serverUrl
                            showServerDialog = true
                        },
                    ) {
                        Text("Изменить")
                    }
                }
            }
            Row(modifier = Modifier.padding(bottom = 20.dp)) {
                TextButton(onClick = { viewModel.setMode(AuthMode.LOGIN) }) {
                    Text("Вход", color = if (state.mode == AuthMode.LOGIN) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { viewModel.setMode(AuthMode.REGISTER) }) {
                    Text("Регистрация", color = if (state.mode == AuthMode.REGISTER) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Имя пользователя") },
                singleLine = true,
                enabled = !state.loading,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Пароль") },
                singleLine = true,
                enabled = !state.loading,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            )
            if (state.mode == AuthMode.LOGIN) {
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    label = { Text("Имя устройства") },
                    singleLine = true,
                    enabled = !state.loading,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
                Text(
                    "Если это устройство уже входило в аккаунт, клиент автоматически использует сохранённую привязку устройства.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else {
                Text(
                    "Пароль должен содержать 10–64 символа и соответствовать серверной политике. Регистрируясь, вы принимаете политику конфиденциальности версии 1.0.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            state.error?.let { error -> ErrorBanner(error, modifier = Modifier.padding(top = 16.dp)) }
            state.info?.let { info ->
                Text(
                    info,
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            Button(
                onClick = {
                    if (state.mode == AuthMode.LOGIN) {
                        viewModel.login(username, password, deviceName)
                    } else {
                        viewModel.register(username, password)
                    }
                },
                enabled = !state.loading && username.isNotBlank() && password.isNotBlank(),
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
            ) {
                Text(
                    when {
                        state.loading -> "Подождите…"
                        state.mode == AuthMode.LOGIN -> "Войти"
                        else -> "Создать аккаунт"
                    },
                )
            }
        }
    }

    if (showServerDialog) {
        ServerUrlDialog(
            container = container,
            url = serverInput,
            onUrlChange = { serverInput = it },
            onDismiss = { showServerDialog = false },
        )
    }
}
