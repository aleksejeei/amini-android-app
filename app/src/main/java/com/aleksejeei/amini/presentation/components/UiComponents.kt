package com.aleksejeei.amini.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aleksejeei.amini.domain.error.DomainError
import com.aleksejeei.amini.domain.model.RealtimeConnectionState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun DomainError.userMessage(): String = when (this) {
    is DomainError.Server -> if (requestId.isNullOrBlank()) message else "$message (ID: $requestId)"
    is DomainError.RateLimited -> retryAfterSeconds?.let { "$message. Повторите через $it с" } ?: message
    else -> message
}

@Composable
fun LoadingBlock(text: String = "Загрузка…") {
    Column(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
        Text(text = text, modifier = Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun ErrorBanner(message: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
fun EmptyBlock(title: String, body: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
fun ConnectionChip(state: RealtimeConnectionState) {
    val text = when (state) {
        RealtimeConnectionState.CONNECTED -> "онлайн"
        RealtimeConnectionState.CONNECTING -> "подключение"
        RealtimeConnectionState.RECONNECTING -> "повторное подключение"
        RealtimeConnectionState.DISCONNECTED -> "офлайн"
    }
    val color = when (state) {
        RealtimeConnectionState.CONNECTED -> MaterialTheme.colorScheme.primaryContainer
        RealtimeConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Surface(color = color, shape = MaterialTheme.shapes.small) {
        Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text = text, style = MaterialTheme.typography.labelSmall)
        }
    }
}

fun formatMessageTime(epochMillis: Long): String {
    if (epochMillis <= 0L || epochMillis == Long.MAX_VALUE) return ""
    val formatter = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
    return formatter.format(Instant.ofEpochMilli(epochMillis))
}

fun formatChatTime(epochMillis: Long?): String {
    if (epochMillis == null || epochMillis <= 0L || epochMillis == Long.MAX_VALUE) return ""
    val dateTime = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
    val now = java.time.LocalDate.now(ZoneId.systemDefault())
    val pattern = if (dateTime.toLocalDate() == now) "HH:mm" else "dd.MM"
    return DateTimeFormatter.ofPattern(pattern).format(dateTime)
}
