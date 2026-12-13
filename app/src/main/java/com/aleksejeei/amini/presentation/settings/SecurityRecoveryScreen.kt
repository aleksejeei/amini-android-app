package com.aleksejeei.amini.presentation.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aleksejeei.amini.di.AppContainer
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.model.AccountSession
import com.aleksejeei.amini.domain.model.KeyBackupInfo
import com.aleksejeei.amini.domain.model.PendingKeyChange
import com.aleksejeei.amini.domain.model.RecoveryProgress
import com.aleksejeei.amini.domain.usecase.ApproveKeyChangeUseCase
import com.aleksejeei.amini.domain.usecase.CreateKeyBackupUseCase
import com.aleksejeei.amini.domain.usecase.ListKeyBackupsUseCase
import com.aleksejeei.amini.domain.usecase.ObservePendingKeyChangesUseCase
import com.aleksejeei.amini.domain.usecase.RestoreHistoryUseCase
import com.aleksejeei.amini.presentation.components.EmptyBlock
import com.aleksejeei.amini.presentation.components.ErrorBanner
import com.aleksejeei.amini.presentation.components.LoadingBlock
import com.aleksejeei.amini.presentation.components.userMessage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SecurityRecoveryUiState(
    val backups: List<KeyBackupInfo> = emptyList(),
    val pendingKeyChanges: List<PendingKeyChange> = emptyList(),
    val loading: Boolean = true,
    val working: Boolean = false,
    val error: String? = null,
    val info: String? = null,
    val selectedBackupDeviceId: String? = null,
    val progress: RecoveryProgress? = null,
)

class SecurityRecoveryViewModel(
    private val createKeyBackupUseCase: CreateKeyBackupUseCase,
    private val listKeyBackupsUseCase: ListKeyBackupsUseCase,
    private val restoreHistoryUseCase: RestoreHistoryUseCase,
    private val observePendingKeyChangesUseCase: ObservePendingKeyChangesUseCase,
    private val approveKeyChangeUseCase: ApproveKeyChangeUseCase,
) : ViewModel() {
    private val mutableState = MutableStateFlow(SecurityRecoveryUiState())
    val state = mutableState.asStateFlow()

    init {
        loadBackups()
        viewModelScope.launch {
            observePendingKeyChangesUseCase().collect { changes ->
                mutableState.update { it.copy(pendingKeyChanges = changes) }
            }
        }
    }

    fun loadBackups() {
        mutableState.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            when (val result = listKeyBackupsUseCase()) {
                is AppResult.Success -> mutableState.update {
                    it.copy(backups = result.value, loading = false)
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(loading = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun selectBackup(deviceId: String) {
        mutableState.update { it.copy(selectedBackupDeviceId = deviceId, error = null, info = null) }
    }

    fun createBackup(password: String) {
        if (mutableState.value.working) return
        mutableState.update { it.copy(working = true, error = null, info = null) }
        viewModelScope.launch {
            val result = createKeyBackupUseCase(password)
            when (result) {
                is AppResult.Success -> {
                    mutableState.update {
                        it.copy(
                            working = false,
                            info = "Зашифрованная резервная копия текущего устройства сохранена на сервере.",
                        )
                    }
                    loadBackups()
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(working = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun approveKeyChange(userId: String, deviceId: String) {
        if (mutableState.value.working) return
        mutableState.update { it.copy(working = true, error = null, info = null) }
        viewModelScope.launch {
            when (val result = approveKeyChangeUseCase(userId, deviceId)) {
                is AppResult.Success -> mutableState.update {
                    it.copy(working = false, info = "Новый отпечаток ключа подтверждён.")
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(working = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun restore(password: String) {
        val sourceDeviceId = mutableState.value.selectedBackupDeviceId ?: return
        if (mutableState.value.working) return
        mutableState.update { it.copy(working = true, error = null, info = null, progress = null) }
        viewModelScope.launch {
            val result = restoreHistoryUseCase(sourceDeviceId, password) { progress ->
                mutableState.update { it.copy(progress = progress) }
            }
            mutableState.update {
                when (result) {
                    is AppResult.Success -> it.copy(
                        working = false,
                        info = "Восстановление завершено: перенесено ${result.value.accepted}, пропущено ${result.value.skipped}.",
                    )
                    is AppResult.Failure -> it.copy(working = false, error = result.error.userMessage())
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecurityRecoveryScreen(
    container: AppContainer,
    account: AccountSession,
    onBack: () -> Unit,
) {
    val viewModel: SecurityRecoveryViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                SecurityRecoveryViewModel(
                    createKeyBackupUseCase = container.createKeyBackupUseCase,
                    listKeyBackupsUseCase = container.listKeyBackupsUseCase,
                    restoreHistoryUseCase = container.restoreHistoryUseCase,
                    observePendingKeyChangesUseCase = container.observePendingKeyChangesUseCase,
                    approveKeyChangeUseCase = container.approveKeyChangeUseCase,
                )
            }
        },
    )
    val state by viewModel.state.collectAsState()
    var backupPassword by remember { mutableStateOf("") }
    var restorePassword by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Ключи и восстановление") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            item {
                state.error?.let { ErrorBanner(it, modifier = Modifier.padding(bottom = 12.dp)) }
                state.info?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                if (state.working) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp))
                }
                Card(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Проверка ключей", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Новые ключи принимаются по принципу доверия при первом контакте. Если отпечаток уже известного устройства меняется, отправка блокируется до ручной проверки.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                        if (state.pendingKeyChanges.isEmpty()) {
                            Text(
                                "Изменения ключей, ожидающие подтверждения, отсутствуют.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        } else {
                            state.pendingKeyChanges.forEach { change ->
                                PendingKeyChangeRow(
                                    change = change,
                                    enabled = !state.working,
                                    onApprove = { viewModel.approveKeyChange(change.userId, change.deviceId) },
                                )
                            }
                        }
                    }
                }
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row {
                            Icon(Icons.Default.Key, contentDescription = null)
                            Text("Резервная копия этого устройства", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
                        }
                        Text(
                            "Закрытый ключ шифруется отдельной парольной фразой на этом устройстве. Сервер получает только непрозрачный encrypted_blob и не может прочитать ключ.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                        OutlinedTextField(
                            value = backupPassword,
                            onValueChange = { backupPassword = it },
                            label = { Text("Новый пароль резервной копии") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            enabled = !state.working,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = { viewModel.createBackup(backupPassword) },
                            enabled = !state.working && backupPassword.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        ) {
                            Text("Создать или заменить копию")
                        }
                    }
                }
            }
            item {
                Text("Доступные копии", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
                Text(
                    "Выберите копию другого устройства, введите её отдельный пароль и перенесите конверты старых сообщений на текущее устройство.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            if (state.loading) {
                item { LoadingBlock("Загрузка копий…") }
            } else if (state.backups.isEmpty()) {
                item { EmptyBlock("Копий нет", "Создайте копию на устройстве, с которого потребуется восстанавливать историю.") }
            } else {
                items(state.backups, key = { it.deviceId }) { backup ->
                    BackupRow(
                        backup = backup,
                        selected = backup.deviceId == state.selectedBackupDeviceId,
                        onClick = { viewModel.selectBackup(backup.deviceId) },
                    )
                    HorizontalDivider()
                }
            }
            item {
                val selected = state.selectedBackupDeviceId
                val restorable = selected != null && selected != account.deviceId
                OutlinedTextField(
                    value = restorePassword,
                    onValueChange = { restorePassword = it },
                    label = { Text("Пароль выбранной копии") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    enabled = !state.working && restorable,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                )
                state.progress?.let { progress ->
                    Text(
                        "Проверено ${progress.scanned}, перенесено ${progress.accepted}, пропущено ${progress.skipped}, seq ${progress.afterSeq}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Button(
                    onClick = { viewModel.restore(restorePassword) },
                    enabled = !state.working && restorable && restorePassword.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) {
                    Icon(Icons.Default.Restore, contentDescription = null)
                    Text(if (state.working) "  Восстановление…" else "  Восстановить историю")
                }
                if (selected == account.deviceId) {
                    Text(
                        "Копия текущего устройства не нужна для восстановления на него же. Выберите копию другого устройства.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}


@Composable
private fun PendingKeyChangeRow(
    change: PendingKeyChange,
    enabled: Boolean,
    onApprove: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text("Устройство ${change.deviceId.take(8)}", style = MaterialTheme.typography.titleSmall)
        Text(
            change.deviceId,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Пользователь: ${change.userId}",
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Текущий отпечаток:\n${change.currentFingerprint}",
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            "Новый отпечаток:\n${change.pendingFingerprint}",
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            "Сравните новый отпечаток с владельцем устройства по независимому каналу. Подтверждайте только при полном совпадении.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        Button(
            onClick = onApprove,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) {
            Text("Проверено, принять новый ключ")
        }
        HorizontalDivider(modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun BackupRow(
    backup: KeyBackupInfo,
    selected: Boolean,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = {
            Text(if (backup.currentDevice) "Текущее устройство" else "Устройство ${backup.deviceId.take(8)}")
        },
        supportingContent = {
            Column {
                Text(
                    backup.deviceId,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Обновлено: " + DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
                        .withZone(ZoneId.systemDefault())
                        .format(Instant.ofEpochMilli(backup.updatedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        trailingContent = {
            if (selected) {
                Icon(Icons.Default.CheckCircle, contentDescription = "Выбрано", tint = MaterialTheme.colorScheme.primary)
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
