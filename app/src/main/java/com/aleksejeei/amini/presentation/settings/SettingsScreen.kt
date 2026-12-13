package com.aleksejeei.amini.presentation.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aleksejeei.amini.BuildConfig
import com.aleksejeei.amini.di.AppContainer
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.model.AccountSession
import com.aleksejeei.amini.domain.model.Device
import com.aleksejeei.amini.domain.usecase.ChangePasswordUseCase
import com.aleksejeei.amini.domain.usecase.ClearServerUseCase
import com.aleksejeei.amini.domain.usecase.DeleteAccountUseCase
import com.aleksejeei.amini.domain.usecase.ExportAccountUseCase
import com.aleksejeei.amini.domain.usecase.ListDevicesUseCase
import com.aleksejeei.amini.domain.usecase.LogoutUseCase
import com.aleksejeei.amini.domain.usecase.RenameDeviceUseCase
import com.aleksejeei.amini.domain.usecase.RevokeDeviceUseCase
import com.aleksejeei.amini.presentation.components.ErrorBanner
import com.aleksejeei.amini.presentation.components.LoadingBlock
import com.aleksejeei.amini.presentation.components.MainBottomNavigation
import com.aleksejeei.amini.presentation.components.MainTab
import com.aleksejeei.amini.presentation.components.userMessage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SettingsUiState(
    val devices: List<Device> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val info: String? = null,
    val deviceActionId: String? = null,
    val passwordChangeInProgress: Boolean = false,
    val exportInProgress: Boolean = false,
    val exportJson: String? = null,
    val deleteInProgress: Boolean = false,
    val logoutInProgress: Boolean = false,
    val loggedOut: Boolean = false,
)

class SettingsViewModel(
    private val listDevicesUseCase: ListDevicesUseCase,
    private val renameDeviceUseCase: RenameDeviceUseCase,
    private val revokeDeviceUseCase: RevokeDeviceUseCase,
    private val changePasswordUseCase: ChangePasswordUseCase,
    private val exportAccountUseCase: ExportAccountUseCase,
    private val deleteAccountUseCase: DeleteAccountUseCase,
    private val logoutUseCase: LogoutUseCase,
    private val clearServerUseCase: ClearServerUseCase,
) : ViewModel() {
    private val mutableState = MutableStateFlow(SettingsUiState())
    val state = mutableState.asStateFlow()

    init {
        loadDevices()
    }

    fun loadDevices() {
        mutableState.update { it.copy(loading = true, error = null, info = null) }
        viewModelScope.launch {
            applyDevicesResult(listDevicesUseCase(), showLoading = true)
        }
    }

    fun renameDevice(deviceId: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || mutableState.value.deviceActionId != null) return
        mutableState.update { it.copy(deviceActionId = deviceId, error = null, info = null) }
        viewModelScope.launch {
            when (val result = renameDeviceUseCase(deviceId, trimmed)) {
                is AppResult.Success -> applyDevicesResult(
                    result = listDevicesUseCase(),
                    showLoading = false,
                    successInfo = "Имя устройства обновлено",
                )
                is AppResult.Failure -> mutableState.update {
                    it.copy(deviceActionId = null, error = result.error.userMessage())
                }
            }
        }
    }

    fun revokeDevice(deviceId: String) {
        if (mutableState.value.deviceActionId != null) return
        mutableState.update { it.copy(deviceActionId = deviceId, error = null, info = null) }
        viewModelScope.launch {
            when (val result = revokeDeviceUseCase(deviceId)) {
                is AppResult.Success -> applyDevicesResult(
                    result = listDevicesUseCase(),
                    showLoading = false,
                    successInfo = "Устройство отозвано",
                )
                is AppResult.Failure -> mutableState.update {
                    it.copy(deviceActionId = null, error = result.error.userMessage())
                }
            }
        }
    }

    private fun applyDevicesResult(
        result: AppResult<List<Device>>,
        showLoading: Boolean,
        successInfo: String? = null,
    ) {
        mutableState.update {
            when (result) {
                is AppResult.Success -> it.copy(
                    devices = result.value,
                    loading = false,
                    deviceActionId = null,
                    info = successInfo,
                )
                is AppResult.Failure -> it.copy(
                    loading = if (showLoading) false else it.loading,
                    deviceActionId = null,
                    error = result.error.userMessage(),
                )
            }
        }
    }

    fun changePassword(currentPassword: String, newPassword: String) {
        if (mutableState.value.passwordChangeInProgress || mutableState.value.logoutInProgress) return
        if (currentPassword.isBlank() || newPassword.isBlank()) {
            mutableState.update { it.copy(error = "Заполните текущий и новый пароль") }
            return
        }
        mutableState.update { it.copy(passwordChangeInProgress = true, error = null, info = null) }
        viewModelScope.launch {
            when (val result = changePasswordUseCase(currentPassword, newPassword)) {
                is AppResult.Success -> mutableState.update {
                    it.copy(passwordChangeInProgress = false)
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(passwordChangeInProgress = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun prepareExport() {
        if (mutableState.value.exportInProgress || mutableState.value.deleteInProgress) return
        mutableState.update { it.copy(exportInProgress = true, exportJson = null, error = null, info = null) }
        viewModelScope.launch {
            when (val result = exportAccountUseCase()) {
                is AppResult.Success -> mutableState.update {
                    it.copy(exportInProgress = false, exportJson = result.value)
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(exportInProgress = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun clearExportJson() {
        mutableState.update { it.copy(exportJson = null) }
    }

    fun reportExportWritten() {
        mutableState.update { it.copy(info = "Экспорт сохранён", error = null) }
    }

    fun reportExportWriteFailed() {
        mutableState.update { it.copy(error = "Не удалось сохранить файл экспорта") }
    }

    fun deleteAccount() {
        if (mutableState.value.deleteInProgress || mutableState.value.logoutInProgress) return
        mutableState.update { it.copy(deleteInProgress = true, error = null, info = null) }
        viewModelScope.launch {
            when (val result = deleteAccountUseCase()) {
                is AppResult.Success -> mutableState.update {
                    it.copy(deleteInProgress = false, loggedOut = true)
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(deleteInProgress = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun changeServer() {
        if (mutableState.value.logoutInProgress) return
        mutableState.update { it.copy(logoutInProgress = true, error = null) }
        viewModelScope.launch {
            logoutUseCase()
            clearServerUseCase()
        }
    }

    fun logout() {
        if (mutableState.value.logoutInProgress) return
        mutableState.update { it.copy(logoutInProgress = true, error = null) }
        viewModelScope.launch {
            val result = logoutUseCase()
            mutableState.update {
                when (result) {
                    is AppResult.Success -> it.copy(logoutInProgress = false, loggedOut = true)
                    is AppResult.Failure -> it.copy(logoutInProgress = false, error = result.error.userMessage())
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    account: AccountSession,
    onBack: () -> Unit,
    onOpenChats: () -> Unit,
    onOpenSecurity: () -> Unit,
) {
    val viewModel: SettingsViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                SettingsViewModel(
                    listDevicesUseCase = container.listDevicesUseCase,
                    renameDeviceUseCase = container.renameDeviceUseCase,
                    revokeDeviceUseCase = container.revokeDeviceUseCase,
                    changePasswordUseCase = container.changePasswordUseCase,
                    exportAccountUseCase = container.exportAccountUseCase,
                    deleteAccountUseCase = container.deleteAccountUseCase,
                    logoutUseCase = container.logoutUseCase,
                    clearServerUseCase = container.clearServerUseCase,
                )
            }
        },
    )
    val state by viewModel.state.collectAsState()
    var showServerChangeConfirmation by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Device?>(null) }
    var revokeTarget by remember { mutableStateOf<Device?>(null) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val exportJson = pendingExportJson
        pendingExportJson = null
        viewModel.clearExportJson()
        if (uri != null && exportJson != null) {
            coroutineScope.launch {
                val written = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                            output.write(exportJson.toByteArray(Charsets.UTF_8))
                        } != null
                    } catch (error: Exception) {
                        false
                    }
                }
                if (written) viewModel.reportExportWritten() else viewModel.reportExportWriteFailed()
            }
        }
    }

    LaunchedEffect(state.exportJson) {
        val exportJson = state.exportJson ?: return@LaunchedEffect
        pendingExportJson = exportJson
        exportLauncher.launch("amini-export-${account.username}.json")
    }

    LaunchedEffect(state.loggedOut) {
        if (state.loggedOut) onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Настройки") },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            MainBottomNavigation(
                selectedTab = MainTab.SETTINGS,
                onChatsClick = onOpenChats,
                onSettingsClick = {},
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Аккаунт", style = MaterialTheme.typography.titleMedium)
                        InfoRow("Пользователь", account.username)
                        InfoRow("Сервер", account.serverUrl)
                        InfoRow("Устройство", account.deviceName)
                        InfoRow("ID устройства", account.deviceId, monospace = true)
                        InfoRow("Версия приложения", BuildConfig.VERSION_NAME)
                    }
                }
            }
            item {
                Row(modifier = Modifier.padding(top = 24.dp, bottom = 8.dp)) {
                    Icon(Icons.Default.Devices, contentDescription = null)
                    Text("Устройства", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
                }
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
            if (state.loading) {
                item { LoadingBlock("Загрузка устройств…") }
            } else {
                items(state.devices, key = { it.deviceId }) { device ->
                    DeviceRow(
                        device = device,
                        actionInProgress = state.deviceActionId != null,
                        onRename = { renameTarget = device },
                        onRevoke = { revokeTarget = device },
                    )
                    HorizontalDivider()
                }
            }
            item {
                Button(
                    onClick = onOpenSecurity,
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                ) {
                    Text("Ключи и восстановление")
                }
                Button(
                    onClick = { showPasswordDialog = true },
                    enabled = !state.logoutInProgress && !state.passwordChangeInProgress,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) {
                    Text(if (state.passwordChangeInProgress) "Смена пароля…" else "Сменить пароль")
                }
                Button(
                    onClick = { showServerChangeConfirmation = true },
                    enabled = !state.logoutInProgress,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) {
                    Text("Сменить сервер")
                }
                Button(
                    onClick = viewModel::prepareExport,
                    enabled = !state.exportInProgress && !state.deleteInProgress && !state.logoutInProgress,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) {
                    Text(if (state.exportInProgress) "Подготовка экспорта…" else "Экспортировать данные аккаунта")
                }
                Button(
                    onClick = { showDeleteAccountDialog = true },
                    enabled = !state.deleteInProgress && !state.logoutInProgress,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) {
                    Text(if (state.deleteInProgress) "Удаление аккаунта…" else "Удалить аккаунт")
                }
                Button(
                    onClick = viewModel::logout,
                    enabled = !state.logoutInProgress && !state.deleteInProgress,
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                    Text(if (state.logoutInProgress) "Выход…" else "  Выйти из аккаунта")
                }
                Text(
                    "Выход удаляет access token и закрывает соединение на этом устройстве. Другие устройства можно отозвать в списке выше.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }

    renameTarget?.let { device ->
        var newName by remember(device.deviceId) { mutableStateOf(device.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Переименовать устройство") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = { Text("Название") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.renameDevice(device.deviceId, newName)
                        renameTarget = null
                    },
                    enabled = newName.isNotBlank() && state.deviceActionId == null,
                ) {
                    Text("Сохранить")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Отмена")
                }
            },
        )
    }

    revokeTarget?.let { device ->
        AlertDialog(
            onDismissRequest = { revokeTarget = null },
            title = { Text("Отозвать устройство?") },
            text = {
                Text(
                    "«${device.name}» потеряет доступ к аккаунту, а его активные сессии будут отключены. " +
                        "Уже скачанные на нём сообщения не удаляются.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.revokeDevice(device.deviceId)
                        revokeTarget = null
                    },
                    enabled = state.deviceActionId == null,
                ) {
                    Text("Отозвать", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { revokeTarget = null }) {
                    Text("Отмена")
                }
            },
        )
    }

    if (showDeleteAccountDialog) {
        var confirmation by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showDeleteAccountDialog = false },
            title = { Text("Удалить аккаунт безвозвратно?") },
            text = {
                Column {
                    Text(
                        "Сервер анонимизирует аккаунт, отзовёт все устройства и сессии. Сообщения, уже полученные другими участниками, не удаляются. Для подтверждения введите УДАЛИТЬ или DELETE.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = confirmation,
                        onValueChange = { confirmation = it },
                        label = { Text("УДАЛИТЬ") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteAccountDialog = false
                        viewModel.deleteAccount()
                    },
                    enabled = (confirmation == "УДАЛИТЬ" || confirmation == "DELETE") && !state.deleteInProgress,
                ) {
                    Text("Удалить навсегда", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAccountDialog = false }) {
                    Text("Отмена")
                }
            },
        )
    }

    if (showPasswordDialog) {
        var currentPassword by remember { mutableStateOf("") }
        var newPassword by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false },
            title = { Text("Сменить пароль") },
            text = {
                Column {
                    Text(
                        "После успешной смены все сессии аккаунта будут завершены. Ключи устройства и пароль резервной копии не изменятся.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = currentPassword,
                        onValueChange = { currentPassword = it },
                        label = { Text("Текущий пароль") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it },
                        label = { Text("Новый пароль") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.changePassword(currentPassword, newPassword)
                        showPasswordDialog = false
                    },
                    enabled = currentPassword.isNotBlank() && newPassword.isNotBlank() && !state.passwordChangeInProgress,
                ) {
                    Text("Сменить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasswordDialog = false }) {
                    Text("Отмена")
                }
            },
        )
    }

    if (showServerChangeConfirmation) {
        AlertDialog(
            onDismissRequest = { showServerChangeConfirmation = false },
            title = { Text("Сменить сервер?") },
            text = { Text("Текущая сессия будет завершена. Локальные ключи и кэш останутся изолированными для этого сервера и аккаунта.") },
            confirmButton = {
                TextButton(onClick = {
                    showServerChangeConfirmation = false
                    viewModel.changeServer()
                }) {
                    Text("Сменить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showServerChangeConfirmation = false }) {
                    Text("Отмена")
                }
            },
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String, monospace: Boolean = false) {
    Column(modifier = Modifier.padding(top = 10.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (monospace) FontFamily.Monospace else null,
        )
    }
}

@Composable
private fun DeviceRow(
    device: Device,
    actionInProgress: Boolean,
    onRename: () -> Unit,
    onRevoke: () -> Unit,
) {
    ListItem(
        headlineContent = {
            Text(
                buildString {
                    append(device.name)
                    if (device.current) append(" — это устройство")
                    if (device.revokedAt != null) append(" — отозвано")
                },
            )
        },
        supportingContent = {
            Column {
                Text(
                    device.fingerprint.chunked(8).take(4).joinToString(" "),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    device.lastSeenAt?.let { "Активно: " + formatDate(it) } ?: "Активность неизвестна",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                device.revokedAt?.let {
                    Text(
                        "Отозвано: " + formatDate(it),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onRename, enabled = !actionInProgress && device.revokedAt == null) {
                    Icon(Icons.Default.Edit, contentDescription = "Переименовать устройство")
                }
                if (!device.current && device.revokedAt == null) {
                    IconButton(onClick = onRevoke, enabled = !actionInProgress) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Отозвать устройство",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
    )
}

private fun formatDate(epochMillis: Long): String =
    DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(epochMillis))
