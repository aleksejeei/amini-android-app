package com.aleksejeei.amini.core.realtime

import com.aleksejeei.amini.core.logging.AppLogger
import com.aleksejeei.amini.core.network.SessionManager
import com.aleksejeei.amini.core.security.ServerConfigStore
import com.aleksejeei.amini.domain.model.RealtimeConnectionState
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

@Serializable
data class RealtimeEnvelope(
    val type: String,
    val id: String = "",
    val payload: JsonElement = JsonObject(emptyMap()),
)

data class RealtimeCommandResponse(
    val type: String,
    val payload: JsonElement,
)

class RealtimeCommandException(
    val code: String,
    override val message: String,
) : Exception(message)

class ExponentialBackoff(
    private val initialDelayMs: Long = 1_000L,
    private val maxDelayMs: Long = 30_000L,
    private val jitterFraction: Double = 0.2,
    private val random: Random = Random.Default,
) {
    private var attempt = 0

    fun reset() {
        attempt = 0
    }

    fun nextDelay(): Long {
        val shift = attempt.coerceAtMost(10)
        val base = (initialDelayMs shl shift).coerceAtMost(maxDelayMs)
        attempt += 1
        val jitter = (base * jitterFraction).toLong()
        val offset = if (jitter == 0L) 0L else random.nextLong(-jitter, jitter + 1)
        return (base + offset).coerceIn(initialDelayMs / 2, maxDelayMs)
    }
}

class RealtimeClient(
    private val okHttpClient: OkHttpClient,
    private val sessionManager: SessionManager,
    private val serverConfigStore: ServerConfigStore,
    private val json: Json,
    private val externalScope: CoroutineScope,
    private val reconnectBackoff: ExponentialBackoff = ExponentialBackoff(),
    private val logger: AppLogger? = null,
) {
    private val mutableState = MutableStateFlow(RealtimeConnectionState.DISCONNECTED)
    val state: StateFlow<RealtimeConnectionState> = mutableState.asStateFlow()

    private val eventChannel = Channel<RealtimeEnvelope>(Channel.UNLIMITED)
    val events: Flow<RealtimeEnvelope> = eventChannel.receiveAsFlow()

    private val pendingResponses = ConcurrentHashMap<String, CompletableDeferred<RealtimeCommandResponse>>()

    @Volatile
    private var lifecycleJob: Job? = null

    @Volatile
    private var currentWebSocket: WebSocket? = null

    @Volatile
    private var manuallyStopped = true

    @Volatile
    private var reauthJob: Job? = null

    fun start() {
        if (lifecycleJob?.isActive == true) return
        manuallyStopped = false
        lifecycleJob = externalScope.launch(SupervisorJob(externalScope.coroutineContext[Job]) + Dispatchers.IO) {
            connectionLoop()
        }
    }

    fun stop() {
        manuallyStopped = true
        lifecycleJob?.cancel()
        currentWebSocket?.close(1000, "client stopped")
        currentWebSocket = null
        failPending(IOException("WebSocket stopped"))
        mutableState.value = RealtimeConnectionState.DISCONNECTED
    }

    suspend fun awaitConnected(timeoutMs: Long = 10_000L): Boolean {
        return try {
            withTimeout(timeoutMs) {
                state.first { it == RealtimeConnectionState.CONNECTED }
            }
            true
        } catch (error: Exception) {
            false
        }
    }

    suspend fun sendCommand(
        type: String,
        payload: JsonObject,
        timeoutMs: Long = 12_000L,
    ): RealtimeCommandResponse {
        if (!awaitConnected()) {
            throw RealtimeCommandException("NOT_CONNECTED", "WebSocket не подключён")
        }
        val requestId = "$type-${UUID.randomUUID()}"
        val deferred = CompletableDeferred<RealtimeCommandResponse>()
        pendingResponses[requestId] = deferred
        val envelope = buildJsonObject {
            put("type", type)
            put("id", requestId)
            put("payload", payload)
        }
        val sent = currentWebSocket?.send(envelope.toString()) == true
        if (!sent) {
            pendingResponses.remove(requestId)
            throw RealtimeCommandException("NOT_CONNECTED", "Не удалось отправить WebSocket-событие")
        }
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (error: TimeoutCancellationException) {
            throw RealtimeCommandException("TIMEOUT", "Сервер не подтвердил операцию вовремя")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            when (error) {
                is RealtimeCommandException -> throw error
                else -> throw RealtimeCommandException("TIMEOUT", "Сервер не подтвердил операцию вовремя")
            }
        } finally {
            pendingResponses.remove(requestId)
        }
    }

    fun sendEvent(type: String, payload: JsonObject): Boolean {
        if (state.value != RealtimeConnectionState.CONNECTED) return false
        val envelope = buildJsonObject {
            put("type", type)
            put("id", "$type-${UUID.randomUUID()}")
            put("payload", payload)
        }
        return currentWebSocket?.send(envelope.toString()) == true
    }

    private suspend fun connectionLoop() {
        reconnectBackoff.reset()
        while (coroutineContext.isActive && !manuallyStopped) {
            val token = sessionManager.validAccessToken()
            val serverUrl = serverConfigStore.serverUrl.value
            if (token == null || serverUrl == null) break
            mutableState.value = if (reconnectBackoffIsFresh()) {
                RealtimeConnectionState.CONNECTING
            } else {
                RealtimeConnectionState.RECONNECTING
            }
            val closeSignal = CompletableDeferred<Unit>()
            openSocket(serverUrl, token, closeSignal)
            try {
                closeSignal.await()
            } catch (error: CancellationException) {
                currentWebSocket?.close(1000, "client scope cancelled")
                throw error
            }
            authenticated(false)
            failPending(IOException("WebSocket disconnected"))
            if (manuallyStopped || sessionManager.sessionState.value == null) break
            mutableState.value = RealtimeConnectionState.RECONNECTING
            delay(reconnectBackoff.nextDelay())
        }
        mutableState.value = RealtimeConnectionState.DISCONNECTED
    }

    private var connectionAttempts = 0

    private fun reconnectBackoffIsFresh(): Boolean = connectionAttempts == 0

    private fun openSocket(serverUrl: String, token: String, closeSignal: CompletableDeferred<Unit>) {
        connectionAttempts += 1
        val wsUrl = serverUrl.replaceFirst("http", "ws") + "/ws"
        val request = Request.Builder().url(wsUrl).build()
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                currentWebSocket = webSocket
                val auth = buildJsonObject {
                    put("type", "auth")
                    put("id", "auth-${UUID.randomUUID()}")
                    put("payload", buildJsonObject { put("token", token) })
                }
                if (!webSocket.send(auth.toString())) {
                    closeSignal.complete(Unit)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val envelope = try {
                    json.decodeFromString(RealtimeEnvelope.serializer(), text)
                } catch (error: Exception) {
                    logger?.warning("RealtimeClient", "Malformed WebSocket frame dropped")
                    return
                }
                handleEnvelope(webSocket, envelope, token, closeSignal)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                closeSignal.complete(Unit)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (code == 4401) {
                    externalScope.launch { sessionManager.refreshIfNeeded(token) }
                }
                if (code == 4403) {
                    sessionManager.clearSession()
                }
                closeSignal.complete(Unit)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                closeSignal.complete(Unit)
            }
        }
        try {
            okHttpClient.newWebSocket(request, listener)
        } catch (error: Exception) {
            closeSignal.complete(Unit)
        }
    }

    private fun handleEnvelope(
        webSocket: WebSocket,
        envelope: RealtimeEnvelope,
        tokenUsed: String,
        closeSignal: CompletableDeferred<Unit>,
    ) {
        eventChannel.trySend(envelope)
        val pending = pendingResponses.remove(envelope.id)
        if (pending != null) {
            if (envelope.type == "error") {
                val payloadObject = envelope.payload as? JsonObject
                val code = payloadObject?.get("code")?.jsonPrimitive?.content ?: "WS_ERROR"
                val message = payloadObject?.get("message")?.jsonPrimitive?.content ?: "WebSocket operation rejected"
                pending.completeExceptionally(RealtimeCommandException(code, message))
            } else {
                pending.complete(RealtimeCommandResponse(envelope.type, envelope.payload))
            }
        }
        when (envelope.type) {
            "auth_ok" -> {
                if (validateAuthOk(envelope.payload)) {
                    authenticated(true)
                    reconnectBackoff.reset()
                    connectionAttempts = 0
                } else {
                    webSocket.close(4401, "unexpected websocket identity")
                    closeSignal.complete(Unit)
                }
            }
            "token_expiring" -> refreshAndReauth(tokenUsed)
        }
    }

    private fun validateAuthOk(payload: JsonElement): Boolean {
        val session = sessionManager.sessionState.value ?: return false
        val obj = payload as? JsonObject ?: return false
        val userId = obj["user_id"]?.jsonPrimitive?.content
        val deviceId = obj["device_id"]?.jsonPrimitive?.content
        return userId == session.userId && deviceId == session.deviceId
    }

    private fun authenticated(value: Boolean) {
        mutableState.value = if (value) RealtimeConnectionState.CONNECTED else RealtimeConnectionState.RECONNECTING
    }

    private fun refreshAndReauth(tokenUsed: String) {
        if (reauthJob?.isActive == true) return
        reauthJob = externalScope.launch(Dispatchers.IO) {
            val newToken = sessionManager.refreshIfNeeded(tokenUsed) ?: return@launch
            try {
                sendCommand("reauth", buildJsonObject { put("token", newToken) })
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                currentWebSocket?.close(4401, "reauth failed")
            }
        }
    }

    private fun failPending(error: Throwable) {
        pendingResponses.values.forEach { deferred -> deferred.completeExceptionally(error) }
        pendingResponses.clear()
    }
}
