package com.aleksejeei.amini.presentation.chat

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Group
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aleksejeei.amini.core.storage.AttachmentContentProvider
import com.aleksejeei.amini.di.AppContainer
import com.aleksejeei.amini.domain.error.AppResult
import com.aleksejeei.amini.domain.error.DomainError
import com.aleksejeei.amini.domain.model.ConversationMessage
import com.aleksejeei.amini.domain.model.DownloadedAttachment
import com.aleksejeei.amini.domain.model.MessageContent
import com.aleksejeei.amini.domain.model.RealtimeConnectionState
import com.aleksejeei.amini.domain.model.SendState
import com.aleksejeei.amini.domain.usecase.DownloadAttachmentUseCase
import com.aleksejeei.amini.domain.usecase.LoadHistoryUseCase
import com.aleksejeei.amini.domain.usecase.MarkReadUseCase
import com.aleksejeei.amini.domain.usecase.ObserveMessagesUseCase
import com.aleksejeei.amini.domain.usecase.ObserveRealtimeStateUseCase
import com.aleksejeei.amini.domain.usecase.PrepareEncryptionUseCase
import com.aleksejeei.amini.domain.usecase.SendFileMessageUseCase
import com.aleksejeei.amini.domain.usecase.SendTextMessageUseCase
import com.aleksejeei.amini.presentation.components.EmptyBlock
import com.aleksejeei.amini.presentation.components.ErrorBanner
import com.aleksejeei.amini.presentation.components.formatMessageTime
import com.aleksejeei.amini.presentation.components.userMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ConversationUiState(
    val messages: List<ConversationMessage> = emptyList(),
    val loadingInitial: Boolean = true,
    val loadingOlder: Boolean = false,
    val canLoadOlder: Boolean = false,
    val sending: Boolean = false,
    val sendingFile: Boolean = false,
    val error: String? = null,
    val downloadingMessageId: String? = null,
    val downloadedAttachment: DownloadedAttachment? = null,
)

class ConversationViewModel(
    private val chatId: String,
    private val recipientUserId: String?,
    private val observeMessagesUseCase: ObserveMessagesUseCase,
    private val observeRealtimeStateUseCase: ObserveRealtimeStateUseCase,
    private val loadHistoryUseCase: LoadHistoryUseCase,
    private val prepareEncryptionUseCase: PrepareEncryptionUseCase,
    private val sendTextMessageUseCase: SendTextMessageUseCase,
    private val sendFileMessageUseCase: SendFileMessageUseCase,
    private val downloadAttachmentUseCase: DownloadAttachmentUseCase,
    private val markReadUseCase: MarkReadUseCase,
) : ViewModel() {
    private val mutableState = MutableStateFlow(ConversationUiState())
    val state = mutableState.asStateFlow()

    private var nextCursor: String? = null
    private var initialLoadStarted = false
    private var lastMarkedReadServerId: String? = null

    init {
        viewModelScope.launch {
            observeMessagesUseCase(chatId).collect { messages ->
                mutableState.update { it.copy(messages = messages) }
                markLatestIncomingRead(messages)
            }
        }
        refreshInitial()
        viewModelScope.launch {
            observeRealtimeStateUseCase().collect { realtimeState ->
                if (realtimeState == RealtimeConnectionState.CONNECTED) {
                    markLatestIncomingRead(mutableState.value.messages)
                }
            }
        }
        viewModelScope.launch {
            prepareEncryptionUseCase(chatId, recipientUserId)
        }
    }

    fun refreshInitial() {
        if (initialLoadStarted) return
        initialLoadStarted = true
        viewModelScope.launch {
            mutableState.update { it.copy(loadingInitial = true, error = null) }
            when (val result = loadHistoryUseCase(chatId)) {
                is AppResult.Success -> {
                    nextCursor = result.value.nextCursor.ifBlank { null }
                    mutableState.update {
                        it.copy(
                            loadingInitial = false,
                            canLoadOlder = result.value.nextCursor.isNotBlank(),
                        )
                    }
                }
                is AppResult.Failure -> {
                    val isMissingNewDirect = recipientUserId != null && result.error is DomainError.NotFound
                    mutableState.update {
                        it.copy(
                            loadingInitial = false,
                            error = if (isMissingNewDirect) null else result.error.userMessage(),
                        )
                    }
                }
            }
        }
    }

    fun loadOlder() {
        val cursor = nextCursor ?: return
        if (mutableState.value.loadingOlder) return
        mutableState.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            when (val result = loadHistoryUseCase(chatId, cursor)) {
                is AppResult.Success -> {
                    nextCursor = result.value.nextCursor.ifBlank { null }
                    mutableState.update {
                        it.copy(
                            loadingOlder = false,
                            canLoadOlder = result.value.nextCursor.isNotBlank(),
                        )
                    }
                }
                is AppResult.Failure -> mutableState.update {
                    it.copy(loadingOlder = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || mutableState.value.sending) return
        mutableState.update { it.copy(sending = true, error = null) }
        viewModelScope.launch {
            val result = sendTextMessageUseCase(chatId, recipientUserId, trimmed)
            mutableState.update {
                when (result) {
                    is AppResult.Success -> it.copy(sending = false)
                    is AppResult.Failure -> it.copy(sending = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun sendFile(fileName: String, mimeType: String, bytes: ByteArray) {
        if (mutableState.value.sendingFile) return
        mutableState.update { it.copy(sendingFile = true, error = null) }
        viewModelScope.launch {
            val result = sendFileMessageUseCase(chatId, fileName, mimeType, bytes)
            mutableState.update {
                when (result) {
                    is AppResult.Success -> it.copy(sendingFile = false)
                    is AppResult.Failure -> it.copy(sendingFile = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun download(message: ConversationMessage) {
        if (mutableState.value.downloadingMessageId != null) return
        mutableState.update { it.copy(downloadingMessageId = message.clientMsgId, error = null) }
        viewModelScope.launch {
            val result = downloadAttachmentUseCase(message)
            mutableState.update {
                when (result) {
                    is AppResult.Success -> it.copy(
                        downloadingMessageId = null,
                        downloadedAttachment = result.value,
                    )
                    is AppResult.Failure -> it.copy(
                        downloadingMessageId = null,
                        error = result.error.userMessage(),
                    )
                }
            }
        }
    }

    fun clearDownloadedAttachment() {
        mutableState.update { it.copy(downloadedAttachment = null) }
    }

    fun reportError(message: String) {
        mutableState.update { it.copy(error = message) }
    }

    private suspend fun markLatestIncomingRead(messages: List<ConversationMessage>) {
        val latest = messages.lastOrNull { !it.isMine && it.serverId != null } ?: return
        val serverId = latest.serverId ?: return
        if (serverId == lastMarkedReadServerId) return
        val result = markReadUseCase(chatId, serverId)
        if (result is AppResult.Success) {
            lastMarkedReadServerId = serverId
        }
    }
}

private data class PickedAttachment(
    val name: String,
    val mimeType: String,
    val size: Long,
    val bytes: ByteArray?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    container: AppContainer,
    chatId: String,
    recipientUserId: String?,
    title: String,
    isGroup: Boolean,
    onBack: () -> Unit,
    onOpenGroupDetails: () -> Unit,
) {
    val viewModel: ConversationViewModel = viewModel(
        key = "conversation-$chatId",
        factory = viewModelFactory {
            initializer {
                ConversationViewModel(
                    chatId = chatId,
                    recipientUserId = recipientUserId,
                    observeMessagesUseCase = container.observeMessagesUseCase,
                    observeRealtimeStateUseCase = container.observeRealtimeStateUseCase,
                    loadHistoryUseCase = container.loadHistoryUseCase,
                    prepareEncryptionUseCase = container.prepareEncryptionUseCase,
                    sendTextMessageUseCase = container.sendTextMessageUseCase,
                    sendFileMessageUseCase = container.sendFileMessageUseCase,
                    downloadAttachmentUseCase = container.downloadAttachmentUseCase,
                    markReadUseCase = container.markReadUseCase,
                )
            }
        },
    )
    val state by viewModel.state.collectAsState()
    var input by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val attachmentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            coroutineScope.launch(Dispatchers.IO) {
                val picked = readPickedAttachment(context, uri)
                if (picked?.bytes == null) {
                    viewModel.reportError("Не удалось прочитать файл")
                } else if (picked.bytes.size > 25 * 1024 * 1024 - 16) {
                    viewModel.reportError("Файл превышает серверный лимит 25 МиБ")
                } else {
                    viewModel.sendFile(picked.name, picked.mimeType, picked.bytes)
                }
            }
        }
    }

    LaunchedEffect(state.downloadedAttachment) {
        val downloaded = state.downloadedAttachment ?: return@LaunchedEffect
        openDownloadedAttachment(context, downloaded)
        viewModel.clearDownloadedAttachment()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                actions = {
                    if (isGroup) {
                        IconButton(onClick = onOpenGroupDetails) {
                            Icon(Icons.Default.Group, contentDescription = "Управление группой")
                        }
                    }
                },
            )
        },
    ) { padding ->
        val layoutDirection = LocalLayoutDirection.current
        Column(
            modifier = Modifier.fillMaxSize().padding(
                start = padding.calculateStartPadding(layoutDirection),
                top = padding.calculateTopPadding(),
                end = padding.calculateEndPadding(layoutDirection),
            ),
        ) {
            state.error?.let { ErrorBanner(it, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }
            if (state.canLoadOlder) {
                TextButton(
                    onClick = viewModel::loadOlder,
                    enabled = !state.loadingOlder,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text(if (state.loadingOlder) "Загрузка…" else "Загрузить более старые сообщения")
                }
            }
            if (state.loadingInitial && state.messages.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (state.messages.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    EmptyBlock(
                        title = "Нет сообщений",
                        body = "Первое сообщение будет зашифровано на этом устройстве до отправки.",
                    )
                }
            } else {
                LazyColumn(
                    reverseLayout = true,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp).padding(top = 8.dp),
                ) {
                    items(state.messages.asReversed(), key = { "${it.senderDeviceId.orEmpty()}:${it.clientMsgId}" }) { message ->
                        MessageBubble(
                            message = message,
                            downloading = state.downloadingMessageId == message.clientMsgId,
                            onDownload = { viewModel.download(message) },
                        )
                    }
                }
            }
            MessageInputBar(
                input = input,
                sending = state.sending,
                sendingFile = state.sendingFile,
                onInputChange = { input = it },
                onAttach = { attachmentLauncher.launch(arrayOf("*/*")) },
                onSend = {
                    viewModel.send(input)
                    input = ""
                },
            )
        }
    }
}

@Composable
private fun MessageInputBar(
    input: String,
    sending: Boolean,
    sendingFile: Boolean,
    onInputChange: (String) -> Unit,
    onAttach: () -> Unit,
    onSend: () -> Unit,
) {
    val density = LocalDensity.current
    val bottomInset = with(density) {
        maxOf(
            WindowInsets.ime.getBottom(this),
            WindowInsets.navigationBars.getBottom(this),
        ).toDp()
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(top = 8.dp, bottom = 8.dp + bottomInset),
        ) {
            TextField(
                value = input,
                onValueChange = onInputChange,
                placeholder = { Text("Сообщение") },
                maxLines = 4,
                shape = RoundedCornerShape(24.dp),
                leadingIcon = {
                    IconButton(
                        onClick = onAttach,
                        enabled = !sendingFile && !sending,
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = "Прикрепить файл")
                    }
                },
                trailingIcon = {
                    val sendEnabled = input.isNotBlank() && !sending && !sendingFile
                    IconButton(
                        onClick = onSend,
                        enabled = sendEnabled,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Отправить",
                            tint = if (sendEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                            },
                        )
                    }
                },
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
                    focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun MessageBubble(
    message: ConversationMessage,
    downloading: Boolean,
    onDownload: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (message.isMine) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Surface(
            color = if (message.isMine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.widthIn(max = 340.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                when (val content = message.content) {
                    is MessageContent.Text -> Text(content.text, style = MaterialTheme.typography.bodyLarge)
                    is MessageContent.FileAttachment -> {
                        Text(
                            content.name,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${content.mime} • ${formatBytes(content.size)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = onDownload,
                            enabled = !downloading,
                            modifier = Modifier.padding(top = 6.dp),
                        ) {
                            Text(if (downloading) "Проверка…" else "Скачать и открыть")
                        }
                    }
                    MessageContent.Unavailable -> Text(
                        "Сообщение недоступно для этого устройства",
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = FontStyle.Italic,
                    )
                    is MessageContent.Unsupported -> Text(
                        content.reason,
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = FontStyle.Italic,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    Text(
                        formatMessageTime(message.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (message.isMine) {
                        Text(
                            "  " + sendStateText(message),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (message.sendState == SendState.FAILED) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun sendStateText(message: ConversationMessage): String = when (message.sendState) {
    SendState.PENDING -> "отправка"
    SendState.FAILED -> "ошибка"
    SendState.SENT -> when (message.deliveryStatus) {
        com.aleksejeei.amini.domain.model.DeliveryStatus.SENT -> "отправлено"
        com.aleksejeei.amini.domain.model.DeliveryStatus.DELIVERED -> "доставлено"
        com.aleksejeei.amini.domain.model.DeliveryStatus.READ -> "прочитано"
    }
    SendState.NONE -> ""
}

private fun formatBytes(size: Long): String = when {
    size >= 1024 * 1024 -> "%.1f МБ".format(size.toDouble() / (1024 * 1024))
    size >= 1024 -> "%.1f КБ".format(size.toDouble() / 1024)
    else -> "$size Б"
}

private suspend fun readPickedAttachment(context: Context, uri: Uri): PickedAttachment? {
    val resolver = context.applicationContext.contentResolver
    var name = "attachment"
    var size = 0L
    resolver.query(uri, null, null, null, null)?.use { cursor ->
        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
        if (cursor.moveToFirst()) {
            if (nameIndex >= 0) cursor.getString(nameIndex)?.takeIf { it.isNotBlank() }?.let { name = it }
            if (sizeIndex >= 0) size = cursor.getLong(sizeIndex)
        }
    }
    if (size > 25L * 1024L * 1024L) {
        return PickedAttachment(name, resolver.getType(uri) ?: "application/octet-stream", size, null)
    }
    val bytes = resolver.openInputStream(uri)?.use { input -> input.readBytes() } ?: return null
    return PickedAttachment(
        name = name,
        mimeType = resolver.getType(uri)?.substringBefore(';') ?: "application/octet-stream",
        size = size,
        bytes = bytes,
    )
}

private fun openDownloadedAttachment(context: Context, attachment: DownloadedAttachment) {
    val uri = AttachmentContentProvider.contentUri(context.packageName, attachment.fileId, attachment.fileName)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, attachment.mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(intent)
    } catch (error: ActivityNotFoundException) {
        Unit
    }
}
